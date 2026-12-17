package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="payment_request")
public class PaymentRequest {
    @Id UUID id;
    UUID requester,payer,paymentId;
    long paise;
    @Column(length=100) String note;
    @Column(length=12) String status;
    Instant createdAt;
    protected PaymentRequest() {}
}

interface PaymentRequests extends Repository<PaymentRequest,UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PaymentRequest> findById(UUID id);
}

@RestController
@RequestMapping("/api/requests")
class RequestController {
    record Item(UUID id,boolean incoming,String email,long paise,String note,Instant date,String status,UUID paymentId) {}
    record Create(UUID id,String email,BigDecimal amount,String note) {}
    enum Action { PAY, DECLINE, CANCEL }
    private final Customers customers;
    private final Ledger ledger;
    private final PaymentWriter writer;
    private final PaymentRequests requests;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    RequestController(Customers customers,Ledger ledger,PaymentWriter writer,PaymentRequests requests,
                      JdbcTemplate db,TransactionTemplate tx) {
        this.customers=customers;this.ledger=ledger;this.writer=writer;
        this.requests=requests;this.db=db;this.tx=tx;
    }
    private Customers.Member customer(HttpSession session) {
        var member=customers.current(session);
        if(member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN);
        return member;
    }
    @GetMapping
    List<Item> list(HttpSession session,@RequestParam(defaultValue="0") int page) {
        var account=customer(session).account();
        if(page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            select r.*,r.payer=? as incoming,c.email from payment_request r
            join customer c on c.account=case when r.payer=? then r.requester else r.payer end
            where r.requester=? or r.payer=?
            order by (r.status='PENDING') desc,r.created_at desc,r.id limit 20 offset ?
            """,(r,n)->new Item(r.getObject("id",UUID.class),r.getBoolean("incoming"),r.getString("email"),
                r.getLong("paise"),r.getString("note"),r.getTimestamp("created_at").toInstant(),
                r.getString("status"),r.getObject("payment_id",UUID.class)),account,account,account,account,page*20);
    }
    @PostMapping
    void create(HttpSession session,@RequestBody Create input) {
        var owner=customer(session);
        if(input.id==null || input.email==null || input.amount==null || input.amount.scale()>2 ||
            input.amount.signum()<=0 || input.amount.compareTo(BigDecimal.valueOf(10000))>0 ||
            input.note==null || input.note.length()>100 || input.note.indexOf('\0')>=0)
            throw new ResponseStatusException(BAD_REQUEST,"Check the email, amount (₹0.01–₹10,000) and note.");
        String email=Customers.email(input.email);
        long paise=input.amount.movePointRight(2).longValueExact();
        if(!customers.allow("requests:"+owner.account(),20)) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        tx.executeWithoutResult(status->{
            var ids=db.query("""
                insert into payment_request(id,requester,payer,paise,note)
                select ?,?,account,?,? from customer where email=? and account<>?
                    and not suspended and not administrator and not teller
                on conflict do nothing returning payer
                """,(r,n)->r.getObject(1,UUID.class),input.id,owner.account(),paise,input.note,email,owner.account());
            if(ids.isEmpty()) {
                boolean retry=db.queryForObject("""
                    select exists(select 1 from payment_request r join customer c on c.account=r.payer
                    where r.id=? and r.requester=? and c.email=? and r.paise=? and r.note=?)
                    """,Boolean.class,input.id,owner.account(),email,paise,input.note);
                if(!retry) throw new ResponseStatusException(CONFLICT,"Check the recipient or refresh and try again.");
                return;
            }
            db.update("insert into notification(owner,title,message) values(?,'Payment request',?)",
                ids.getFirst(),owner.email()+" requested money. Open Receive to review. No funds have moved.");
        });
    }
    @PostMapping("/{id}")
    void decide(HttpSession session,@PathVariable UUID id,@RequestParam Action action,
                @RequestParam(defaultValue="") String pin) {
        var member=customer(session);
        if(action==Action.PAY) ledger.verifyPin(member,pin);
        tx.executeWithoutResult(status->{
            var request=requests.findById(id).orElseThrow(()->new ResponseStatusException(NOT_FOUND));
            boolean cancel=action==Action.CANCEL;
            if(!member.account().equals(cancel?request.requester:request.payer)) throw new ResponseStatusException(NOT_FOUND);
            String next=switch(action){case PAY->"PAID";case CANCEL->"CANCELLED";case DECLINE->"DECLINED";};
            if(next.equals(request.status)) return;
            if(!request.status.equals("PENDING")) throw new ResponseStatusException(CONFLICT,"Request already resolved. Refresh the list.");
            if(action==Action.PAY) {
                String email=db.queryForObject("select email from customer where account=?",String.class,request.requester);
                var transfer=new Ledger.Transfer(UUID.randomUUID(),email,BigDecimal.valueOf(request.paise,2),request.note,pin);
                request.paymentId=writer.post(member,transfer,email,Ledger.Operation.TRANSFER);
            } else {
                db.update("insert into notification(owner,title,message) values(?,'Payment request',?)",
                    cancel?request.payer:request.requester,member.email()+(cancel?" cancelled a request.":" declined a request."));
            }
            request.status=next;
        });
    }
}
