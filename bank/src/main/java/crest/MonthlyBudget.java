package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.repository.CrudRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="monthly_budget")
public class MonthlyBudget {
    @Id UUID owner;
    long paise;
    protected MonthlyBudget() {}
    MonthlyBudget(UUID owner,long paise) { this.owner=owner;this.paise=paise; }
}

interface Budgets extends CrudRepository<MonthlyBudget,UUID> {}

@RestController
@RequestMapping("/api/budget")
class BudgetController {
    record Spending(LocalDate day,long spent,long previous,long budget) {}
    record Forecast(long projected,long change,Long remaining,Long daily) {}
    record Summary(Spending spending,Forecast forecast) {}
    private final Customers customers;
    private final Budgets budgets;
    private final JdbcTemplate db;
    private final RestClient insights;

    BudgetController(Customers customers,Budgets budgets,JdbcTemplate db,@Value("${INSIGHTS_KEY}") String key) {
        this.customers=customers;this.budgets=budgets;this.db=db;
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated insights key");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(5));
        insights=RestClient.builder().baseUrl("http://127.0.0.1:8091").requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private UUID owner(HttpSession session) {
        var member=customers.current(session);
        if(member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN);
        return member.account();
    }
    Spending spending(UUID owner,LocalDate day) {
        var first=day.withDayOfMonth(1);
        long budget=budgets.findById(owner).map(b->b.paise).orElse(0L);
        return db.queryForObject("""
            select coalesce(sum(cents) filter(where created_at>=?),0),
                   coalesce(sum(cents) filter(where created_at<?),0)
            from payment where sender=? and operation in ('TRANSFER','UPI','CARD')
                and created_at>=? and created_at<?
            """,(r,n)->new Spending(day,r.getLong(1),r.getLong(2),budget),
            midnight(first),midnight(day.minusMonths(1).plusDays(1)),owner,
            midnight(first.minusMonths(1)),midnight(day.plusDays(1)));
    }
    private static OffsetDateTime midnight(LocalDate date) {
        return date.atStartOfDay(CustomerTools.IST).toOffsetDateTime();
    }
    @GetMapping
    Summary get(HttpSession session) {
        var data=spending(owner(session),LocalDate.now(CustomerTools.IST));
        try {
            return new Summary(data,insights.post().uri("/forecast").body(data).retrieve().body(Forecast.class));
        } catch(RestClientException unavailable) {
            return new Summary(data,null);
        }
    }
    @PostMapping
    void save(HttpSession session,@RequestParam long paise) {
        var id=owner(session);
        if(paise<100 || paise>10_000_000_000L) throw new ResponseStatusException(BAD_REQUEST);
        budgets.save(new MonthlyBudget(id,paise));
    }
    @PostMapping("/remove")
    void remove(HttpSession session) { budgets.deleteById(owner(session)); }
}
