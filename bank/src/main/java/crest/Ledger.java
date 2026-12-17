package crest;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class Ledger {
    private final JdbcTemplate db;
    private final Customers customers;
    private final PaymentWriter writer;
    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder;
    Ledger(JdbcTemplate db, Customers customers,PaymentWriter writer,org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder) {
        this.db=db; this.customers=customers; this.writer=writer; this.encoder=encoder;
    }

    record Entry(UUID id,String party,long paise,String memo,Instant date) {}
    static final org.springframework.jdbc.core.RowMapper<Entry> ENTRY_MAPPER=(r,n)->
        new Entry(r.getObject("id",UUID.class),r.getString("party"),r.getLong("paise"),
            r.getString("note"),r.getTimestamp("created_at").toInstant());
    record MonthFlow(YearMonth month,long receivedPaise,long spentPaise) {}
    record Statement(Member owner,long balancePaise,long receivedPaise,long spentPaise,List<Entry> entries,
                     long unread,List<MonthFlow> cashFlow,SavingsGoal.Goal goal) {}
    record Transfer(UUID id,String recipient,BigDecimal amount,String memo,String pin) {}
    enum Operation { TRANSFER, DEPOSIT, WITHDRAWAL, UPI, CARD }

    List<Entry> activity(Member owner,int page) {
        return activity(owner,page,20);
    }

    private List<Entry> activity(Member owner,int page,int size) {
        if (page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        UUID id=owner.account();
        return db.query("""
            select id,party,paise,note,created_at from account_activity
            where account=? order by created_at desc,id limit ? offset ?
            """,ENTRY_MAPPER,id,size,page*size);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Statement statement(Member owner,int page) {
        return statement(owner,page,20);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Statement overview(jakarta.servlet.http.HttpSession session) {
        var owner=customers.current(session);
        if(owner.admin()) return new Statement(owner,0,0,0,List.of(),0,List.of(),null);
        return statement(owner,0,5);
    }

    private Statement statement(Member owner,int page,int size) {
        var entries=activity(owner,page,size);
        UUID id=owner.account();
        // One scan: older activity contributes to the balance but not to the six displayed months.
        var current=YearMonth.now(CustomerTools.IST);
        var first=current.minusMonths(5);
        var months=new LinkedHashMap<YearMonth,MonthFlow>();
        for(int i=0;i<6;i++) {
            var month=first.plusMonths(i);
            months.put(month,new MonthFlow(month,0,0));
        }
        long balance=db.query("""
            select case when created_at>=? then date_trunc('month',created_at at time zone 'Asia/Kolkata')::date end,
                   sum(paise),coalesce(sum(paise) filter(where paise>0),0),
                   coalesce(sum(-paise) filter(where paise<0),0)
            from account_activity where account=? group by 1
            """,rows->{
                long total=0;
                while(rows.next()) {
                    total=Math.addExact(total,rows.getLong(2));
                    var date=rows.getObject(1,java.time.LocalDate.class);
                    if(date!=null) {
                        var month=YearMonth.from(date);
                        months.replace(month,new MonthFlow(month,rows.getLong(3),rows.getLong(4)));
                    }
                }
                return total;
            },first.atDay(1).atStartOfDay(CustomerTools.IST).toOffsetDateTime(),id);
        var latest=months.get(current);
        return db.queryForObject("""
            select inbox.unread,coalesce(g.label,''),coalesce(g.target,0)
            from (select count(*) as unread from notification where owner=? and not seen) inbox
            left join savings_goal g on g.owner=?
            """,(r,n)->new Statement(owner,balance,latest.receivedPaise(),latest.spentPaise(),entries,
                r.getLong(1),List.copyOf(months.values()),owner.admin()||owner.teller()?null:
                new SavingsGoal.Goal(r.getString(2),r.getLong(3))),id,id);
    }

    UUID send(Member owner,Transfer t) {
        return execute(owner,t,Operation.TRANSFER);
    }

    UUID execute(Member owner,Transfer t,Operation operation) {
        boolean cash=operation==Operation.DEPOSIT || operation==Operation.WITHDRAWAL;
        if (owner.admin() || owner.teller()!=cash) throw new ResponseStatusException(FORBIDDEN,"Operation not permitted.");
        if (owner.teller() && (t.memo()==null || !t.memo().matches("[A-Z0-9-]{6,40}")))
            throw new ResponseStatusException(BAD_REQUEST,"Use a unique receipt of 6–40 uppercase letters, numbers or hyphens.");
        if (t.id()==null || t.recipient()==null || t.amount()==null || t.amount().scale()>2 ||
            t.amount().signum()<=0 || t.amount().compareTo(BigDecimal.valueOf(10000))>0 ||
            t.memo()==null || t.memo().length()>100 || t.pin()==null || !t.pin().matches("[0-9]{6}"))
            throw new ResponseStatusException(BAD_REQUEST,"Check amount (₹0.01–₹10,000), note and six-digit PIN.");
        verifyPin(owner,t.pin());
        if (operation==Operation.UPI) {
            var recipient=db.query("""
                select c.email from upi_address a join customer c on c.account=a.owner
                where a.address=? and exists(select 1 from upi_address where owner=?)
                """,(r,n)->r.getString(1),t.recipient().strip().toLowerCase(Locale.ROOT),owner.account());
            if (recipient.isEmpty()) throw new ResponseStatusException(BAD_REQUEST,"Check both Crest UPI addresses.");
            return writer.post(owner,t,recipient.getFirst(),operation);
        }
        return writer.post(owner,t,Customers.email(t.recipient()),operation);
    }

    void verifyPin(Member owner,String pin) {
        if (pin==null || !pin.matches("[0-9]{6}")) throw new ResponseStatusException(BAD_REQUEST,"Enter a six-digit PIN.");
        if (!customers.allow("pin:"+owner.account(),5))
            throw new ResponseStatusException(TOO_MANY_REQUESTS,"Too many PIN attempts. Try again in 15 minutes.");
        String hash=db.queryForObject("select pin_hash from customer where account=?",String.class,owner.account());
        if (hash==null || !encoder.matches(pin,hash))
            throw new ResponseStatusException(FORBIDDEN,"Incorrect PIN.");
        db.update("delete from throttle where bucket=?","pin:"+owner.account());
    }

}

@Service
class PaymentWriter {
    private final JdbcTemplate db;
    PaymentWriter(JdbcTemplate db) { this.db=db; }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public UUID post(Member member,Ledger.Transfer t,String email,Ledger.Operation operation) {
        UUID actor=member.account();
        long cents=t.amount().movePointRight(2).longValueExact();
        // Lock both sides in UUID order so transfers and suspensions cannot race.
        var participants=db.query("""
            select account from customer where not suspended and not administrator and
            ((account=? and revision=? and teller=?) or (email=? and account<>? and not teller))
            order by account for no key update
            """,(r,n)->r.getObject(1,UUID.class),actor,member.revision(),member.teller(),email,actor);
        if (!participants.remove(actor)) throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
        if (participants.isEmpty()) throw new ResponseStatusException(BAD_REQUEST,"Choose an active Crest customer.");
        boolean withdrawal=operation==Ledger.Operation.WITHDRAWAL;
        UUID from=withdrawal?participants.getFirst():actor;
        UUID to=withdrawal?actor:participants.getFirst();
        var prior=db.query("""
            select sender=? and recipient=? and cents=? and memo=? and operation=? from payment where id=?
            """,(r,n)->r.getBoolean(1),from,to,cents,t.memo(),operation.name(),t.id());
        if (!prior.isEmpty()) {
            if (!prior.getFirst()) throw new ResponseStatusException(CONFLICT,"Payment reference already used.");
            return t.id();
        }
        if (operation==Ledger.Operation.CARD) {
            boolean allowed=db.queryForObject("""
                select exists(select 1 from virtual_card where owner=? and not frozen
                and daily_limit>=?+(select coalesce(sum(cents),0) from payment
                    where sender=? and operation='CARD' and created_at>=date_trunc('day',statement_timestamp())))
                """,Boolean.class,actor,cents,actor);
            if (!allowed) throw new ResponseStatusException(CONFLICT,"Card unavailable, frozen or daily limit exceeded.");
        }
        long balance=db.queryForObject("""
            select coalesce(sum(paise),0) from account_activity where account=?
            """,Long.class,from);
        if (operation!=Ledger.Operation.DEPOSIT && balance<cents)
            throw new ResponseStatusException(CONFLICT,"Insufficient available funds.");
        if (db.update("""
            insert into payment(id,sender,recipient,cents,memo,operation) values(?,?,?,?,?,?) on conflict do nothing
            """,t.id(),from,to,cents,t.memo(),operation.name())!=1)
            throw new ResponseStatusException(CONFLICT,"Receipt or payment reference already used.");
        if (!member.teller()) {
            boolean rapid=db.queryForObject("""
                select exists(select 1 from payment where sender=? and operation in ('TRANSFER','UPI','CARD')
                    and created_at>=statement_timestamp()-interval '5 minutes' offset 2)
                """,Boolean.class,actor);
            if (rapid || cents>=500000) {
                String reason=rapid?"Three or more payments within five minutes":"Payment of ₹5,000 or more";
                db.update("insert into payment_alert(payment_id,reason) values(?,?)",t.id(),reason);
            }
        }
        return t.id();
    }
}
