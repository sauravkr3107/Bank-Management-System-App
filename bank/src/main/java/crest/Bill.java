package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.repository.Repository;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
public class Bill {
    @Id UUID id;
    UUID owner;
    @Column(length=48) String label;
    long amount;
    int dueDay;
    protected Bill() {}
    LocalDate due(LocalDate today) { return today.withDayOfMonth(Math.min(today.lengthOfMonth(),dueDay)); }
}

@Entity
@Table(name="bill_mark")
class BillMark {
    @Id UUID id;
    UUID billId;
    LocalDate due;
    Instant markedAt;
    protected BillMark() {}
}

interface Bills extends Repository<Bill,UUID> {
    List<Bill> findByOwnerOrderByDueDayAscLabel(UUID owner);
    Optional<Bill> findByIdAndOwner(UUID id,UUID owner);
}
interface BillMarks extends Repository<BillMark,UUID> {
    List<BillMark> findByBillIdInAndDueBetween(List<UUID> ids,LocalDate start,LocalDate end);
}

@RestController
@RequestMapping("/api/bills")
class BillController {
    record Item(UUID id,String label,long amount,int day,LocalDate due,boolean paid) {}
    record Month(LocalDate today,List<Item> items) {}
    record Schedule(UUID id,String label,int day,LocalDate start) {}
    private final Customers customers;
    private final Bills bills;
    private final BillMarks marks;
    private final JdbcTemplate db;
    private final RestClient calendar;

    BillController(Customers customers,Bills bills,BillMarks marks,JdbcTemplate db,@Value("${CALENDAR_KEY}") String key) {
        this.customers=customers;this.bills=bills;this.marks=marks;this.db=db;
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated calendar key");
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(5));
        calendar=RestClient.builder().baseUrl("http://127.0.0.1:8095").requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private UUID owner(HttpSession session) {
        var member=customers.current(session);
        if(member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN);
        return member.account();
    }
    private Bill bill(HttpSession session,UUID id) {
        return bills.findByIdAndOwner(id,owner(session)).orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    @GetMapping
    Month list(HttpSession session) {
        var today=LocalDate.now(CustomerTools.IST);
        var rows=bills.findByOwnerOrderByDueDayAscLabel(owner(session));
        if(rows.isEmpty()) return new Month(today,List.of());
        var paid=new HashSet<UUID>();
        for(var mark:marks.findByBillIdInAndDueBetween(rows.stream().map(b->b.id).toList(),
            today.withDayOfMonth(1),today.withDayOfMonth(today.lengthOfMonth()))) paid.add(mark.billId);
        return new Month(today,rows.stream().map(b->new Item(b.id,b.label,b.amount,b.dueDay,b.due(today),paid.contains(b.id))).toList());
    }
    @PostMapping
    @Transactional
    public void add(HttpSession session,@RequestParam String label,@RequestParam long amount,@RequestParam int day) {
        var owner=owner(session);
        if(label.isBlank() || label.length()>48 || label.chars().anyMatch(Character::isISOControl) ||
           amount<1 || amount>1000000000 || day<1 || day>31)
            throw new ResponseStatusException(BAD_REQUEST,"Check the bill name, amount and day.");
        db.queryForObject("select account from customer where account=? for update",UUID.class,owner);
        if(db.queryForObject("select count(*) from bill where owner=?",Integer.class,owner)>=30)
            throw new ResponseStatusException(CONFLICT,"You can keep up to 30 reminders.");
        if(db.update("insert into bill(id,owner,label,amount,due_day) values(?,?,?,?,?) on conflict do nothing",
            UUID.randomUUID(),owner,label.strip(),amount,day)==0)
            throw new ResponseStatusException(CONFLICT,"A reminder with this name and day already exists.");
    }
    @PostMapping("/{id}/mark")
    @Transactional
    public void mark(HttpSession session,@PathVariable UUID id,@RequestParam LocalDate due,@RequestParam boolean paid) {
        var b=bill(session,id);
        if(!due.equals(b.due(LocalDate.now(CustomerTools.IST))))
            throw new ResponseStatusException(CONFLICT,"Month changed. Refresh reminders.");
        if(paid) db.update("""
            insert into bill_mark(id,bill_id,due) select ?,id,? from bill where id=? and owner=?
            on conflict do nothing
            """,UUID.randomUUID(),due,id,b.owner);
        else db.update("delete from bill_mark where bill_id=? and due=?",id,due);
    }
    @PostMapping("/{id}/remove")
    void remove(HttpSession session,@PathVariable UUID id) {
        db.update("delete from bill where id=? and owner=?",id,owner(session));
    }
    @GetMapping("/{id}/calendar")
    ResponseEntity<byte[]> export(HttpSession session,@PathVariable UUID id) {
        var b=bill(session,id);
        var today=LocalDate.now(CustomerTools.IST);
        if(!marks.findByBillIdInAndDueBetween(List.of(id),b.due(today),b.due(today)).isEmpty())
            today=today.withDayOfMonth(1).plusMonths(1);
        byte[] data;
        try {
            data=calendar.post().uri("/events").body(new Schedule(id,b.label,b.dueDay,today)).retrieve().body(byte[].class);
        } catch(RestClientException unavailable) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Calendar export unavailable.");
        }
        if(data==null || data.length==0) throw new ResponseStatusException(BAD_GATEWAY);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"Crest-bill.ics\"")
            .contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8")).body(data);
    }
}
