package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="deposit_quote")
public class DepositQuote {
    @Id UUID id;
    UUID owner;
    LocalDate opened;
    @Column(length=2) String kind;
    long amount;
    int rateBps;
    @OneToMany(mappedBy="quote") @OrderBy("months")
    List<QuoteTerm> terms;
    protected DepositQuote() {}
}

@Entity
@Table(name="quote_term")
class QuoteTerm {
    @Id UUID id;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="quote_id")
    DepositQuote quote;
    int months;
    LocalDate maturity;
    long principal,interest;
    protected QuoteTerm() {}
}

interface DepositQuotes extends Repository<DepositQuote,UUID> {
    @EntityGraph(attributePaths="terms")
    List<DepositQuote> findByOwnerOrderByOpenedDescId(UUID owner);
}

@org.springframework.stereotype.Service
class QuoteStore {
    record Input(LocalDate opened,Savings.Kind kind,long amount,int rateBps) {}
    record Term(int months,LocalDate maturity,long principal,long interest) {}
    record Comparison(UUID id,Input input,List<Term> terms) {}
    private final JdbcTemplate db;
    private final DepositQuotes quotes;
    QuoteStore(JdbcTemplate db,DepositQuotes quotes) { this.db=db;this.quotes=quotes; }

    List<Comparison> list(UUID owner) {
        return quotes.findByOwnerOrderByOpenedDescId(owner).stream().map(q->new Comparison(q.id,
            new Input(q.opened,Savings.Kind.valueOf(q.kind),q.amount,q.rateBps),
            q.terms.stream().map(t->new Term(t.months,t.maturity,t.principal,t.interest)).toList())).toList();
    }

    @Transactional
    public void save(UUID owner,Input input,List<Term> terms) {
        db.queryForObject("select account from customer where account=? for update",UUID.class,owner);
        UUID id=UUID.randomUUID();
        if(db.update("""
            insert into deposit_quote(id,owner,opened,kind,amount,rate_bps)
            values(?,?,?,?,?,?) on conflict do nothing
            """,id,owner,input.opened,input.kind.name(),input.amount,input.rateBps)==0) return;
        if(db.queryForObject("select count(*) from deposit_quote where owner=?",Integer.class,owner)>10)
            throw new ResponseStatusException(CONFLICT,"Remove a saved comparison first. You can keep ten.");
        db.batchUpdate("insert into quote_term(id,quote_id,months,maturity,principal,interest) values(?,?,?,?,?,?)",
            terms.stream().map(t->new Object[]{UUID.randomUUID(),id,t.months,t.maturity,t.principal,t.interest}).toList());
    }

    void remove(UUID owner,UUID id) {
        db.update("delete from deposit_quote where owner=? and id=?",owner,id);
    }
}

@RestController
@RequestMapping("/api/quotes")
class QuoteController {
    private final Customers customers;
    private final QuoteStore store;
    private final RestClient client;
    QuoteController(Customers customers,QuoteStore store,@Value("${QUOTES_KEY}") String key) {
        this.customers=customers;this.store=store;
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated quotes key");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(5));
        client=RestClient.builder().baseUrl("http://127.0.0.1:8094").requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private UUID owner(HttpSession session) {
        var member=customers.current(session);
        if(member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN);
        return member.account();
    }
    @GetMapping
    List<QuoteStore.Comparison> list(HttpSession session) { return store.list(owner(session)); }
    @PostMapping("/{id}/remove")
    void remove(HttpSession session,@PathVariable UUID id) { store.remove(owner(session),id); }
    @PostMapping
    QuoteStore.Comparison compare(HttpSession session,@RequestParam Savings.Kind kind,@RequestParam long amount,
                                  @RequestParam(defaultValue="false") boolean save) {
        UUID owner=owner(session);
        if(amount<10000 || amount>100000000) throw new ResponseStatusException(BAD_REQUEST,"Enter ₹100 to ₹10,00,000.");
        var input=new QuoteStore.Input(LocalDate.now(CustomerTools.IST),kind,amount,Savings.rate(kind));
        QuoteStore.Term[] terms;
        try {
            terms=client.post().uri("/compare").body(input).retrieve().body(QuoteStore.Term[].class);
        } catch(RestClientException unavailable) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Estimates are temporarily unavailable.");
        }
        if(terms==null || terms.length!=5) throw new ResponseStatusException(BAD_GATEWAY);
        if(save) store.save(owner,input,List.of(terms));
        return new QuoteStore.Comparison(null,input,List.of(terms));
    }
}
