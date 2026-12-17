package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.repository.Repository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="support_case")
public class SupportCase {
    @Id UUID id;
    UUID owner;
    @Column(length=16) String topic;
    @Column(length=48) String team;
    LocalDate due;
    Instant opened;
    boolean closed;
    @Version int revision;
    protected SupportCase() {}
}

@Entity
@Table(name="case_message")
class CaseMessage {
    @Id long id;
    UUID ticket,author;
    @Column(length=600) String body;
    Instant sent;
    protected CaseMessage() {}
}

@Entity
@Table(name="case_event")
class CaseEvent {
    @Id long id;
    UUID ticket,actor;
    @Column(length=16) String action;
    Instant occurred;
    protected CaseEvent() {}
}

interface Cases extends Repository<SupportCase,UUID> {
    Optional<SupportCase> findById(UUID id);
}
interface CaseMessages extends Repository<CaseMessage,Long> {
    List<CaseMessage> findByTicketOrderById(UUID ticket);
}
interface CaseEvents extends Repository<CaseEvent,Long> {
    List<CaseEvent> findByTicketOrderById(UUID ticket);
}

@RestController
@RequestMapping("/api/support")
class SupportController {
    enum Topic { SECURITY, PAYMENT, LOAN, DEPOSIT, OTHER }
    enum Action { REPLY, RESOLVE, REOPEN }
    record Route(String team,LocalDate due) {}
    record Row(UUID id,String topic,String team,LocalDate due,Instant opened,boolean closed,String customer) {}
    record Line(boolean staff,String text,Instant date) {}
    record ThreadView(int revision,boolean closed,List<Line> messages,List<Line> events) {}
    private final Customers customers;
    private final Cases cases;
    private final CaseMessages messages;
    private final CaseEvents events;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RestClient client;

    SupportController(Customers customers,Cases cases,CaseMessages messages,CaseEvents events,
                      JdbcTemplate db,TransactionTemplate tx,@Value("${SUPPORT_KEY}") String key) {
        this.customers=customers;this.cases=cases;this.messages=messages;this.events=events;
        this.db=db;this.tx=tx;
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated support key");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(3));
        client=RestClient.builder().baseUrl("http://127.0.0.1:8096").requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private Customers.Member member(HttpSession session) {
        var user=customers.current(session);
        if(user.teller()) throw new ResponseStatusException(FORBIDDEN);
        return user;
    }
    private SupportCase ticket(Customers.Member user,UUID id) {
        return cases.findById(id).filter(t->user.admin() || user.account().equals(t.owner))
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    private String clean(String body) {
        if(body==null || body.strip().length()<3 || body.length()>600 || body.indexOf('\0')>=0)
            throw new ResponseStatusException(BAD_REQUEST,"Enter a message of 3–600 characters.");
        return body.strip();
    }
    @GetMapping
    List<Row> list(HttpSession session,@RequestParam(defaultValue="0") int page) {
        var user=member(session);
        if(page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            select s.*,c.email from support_case s join customer c on c.account=s.owner
            where ? or s.owner=? order by s.closed,s.due nulls first,s.opened,s.id limit 20 offset ?
            """,(r,n)->new Row(r.getObject("id",UUID.class),r.getString("topic"),r.getString("team"),
                r.getObject("due",LocalDate.class),r.getTimestamp("opened").toInstant(),r.getBoolean("closed"),
                user.admin()?r.getString("email"):null),user.admin(),user.account(),page*20);
    }
    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public ThreadView read(HttpSession session,@PathVariable UUID id) {
        var t=ticket(member(session),id);
        return new ThreadView(t.revision,t.closed,
            messages.findByTicketOrderById(id).stream().map(m->new Line(!m.author.equals(t.owner),m.body,m.sent)).toList(),
            events.findByTicketOrderById(id).stream().map(e->new Line(!e.actor.equals(t.owner),e.action,e.occurred)).toList());
    }
    Route route(Topic topic,Instant opened) {
        try {
            var result=client.post().uri("/route").body(Map.of("topic",topic,"opened",opened)).retrieve().body(Route.class);
            if(result!=null && result.team()!=null && result.due()!=null) return result;
        } catch(RestClientException unavailable) {
            // Keep intake available even when routing is offline.
        }
        return new Route("General queue",null);
    }
    @PostMapping
    void open(HttpSession session,@RequestParam UUID id,@RequestParam Topic topic,@RequestParam String body) {
        var user=member(session);
        if(user.admin()) throw new ResponseStatusException(FORBIDDEN);
        var text=clean(body);
        if(!customers.allow("support:"+user.account(),15)) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        var opened=Instant.now();
        var route=route(topic,opened);
        tx.executeWithoutResult(status->{
            if(db.update("""
                insert into support_case(id,owner,topic,team,due,opened) values(?,?,?,?,?,?)
                on conflict do nothing
                """,id,user.account(),topic.name(),route.team(),route.due(),opened.atOffset(ZoneOffset.UTC))==0) {
                var existing=ticket(user,id);
                if(!existing.topic.equals(topic.name()) || !messages.findByTicketOrderById(id).getFirst().body.equals(text))
                    throw new ResponseStatusException(CONFLICT,"Case reference already used.");
                return;
            }
            db.update("insert into case_message(ticket,author,body) values(?,?,?)",id,user.account(),text);
            db.update("insert into case_event(ticket,actor,action) values(?,?,'Opened')",id,user.account());
        });
    }
    @PostMapping("/{id}")
    @Transactional
    public void update(HttpSession session,@PathVariable UUID id,@RequestParam int revision,
                       @RequestParam Action action,@RequestParam(defaultValue="") String body) {
        var user=member(session);
        var t=ticket(user,id);
        if(action==Action.RESOLVE && !user.admin() || action==Action.REOPEN && user.admin())
            throw new ResponseStatusException(FORBIDDEN);
        if(t.closed!=(action==Action.REOPEN) || revision!=t.revision ||
            db.update("update support_case set revision=revision+1,closed=? where id=? and revision=?",
                action==Action.RESOLVE,id,revision)!=1)
            throw new ResponseStatusException(CONFLICT,"Case changed. Refresh before continuing.");
        if(action!=Action.REOPEN)
            db.update("insert into case_message(ticket,author,body) values(?,?,?)",id,user.account(),clean(body));
        if(action!=Action.REPLY)
            db.update("insert into case_event(ticket,actor,action) values(?,?,?)",id,user.account(),
                action==Action.RESOLVE?"Resolved":"Reopened");
        if(user.admin()) db.update("insert into notification(owner,title,message) values(?,'Support update',?)",
            t.owner,t.topic+" case "+id.toString().substring(0,8)+(action==Action.RESOLVE?" resolved.":" has a reply.")+" Open Support to read it.");
    }
}
