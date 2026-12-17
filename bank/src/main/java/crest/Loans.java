package crest;

import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class Loans {
    private final JdbcTemplate db;
    private final Ledger ledger;
    private final TransactionTemplate tx;

    Loans(JdbcTemplate db,Ledger ledger,TransactionTemplate tx) {
        this.db=db;this.ledger=ledger;this.tx=tx;
    }

    record Application(UUID id,BigDecimal amount,int months,String purpose,String pin) {}
    record Decision(Boolean approve,String reason) {}
    record Payment(int installment,String pin) {}
    record Loan(UUID id,String email,long principal,int months,long emi,String purpose,String status,
                int paid,String reason,LocalDate submitted,LocalDate nextDue) {}

    static long emi(long paise,int months) {
        // 9% annual rate, reducing balance. Round the contractual EMI once to paise.
        BigDecimal rate=new BigDecimal("0.0075"),factor=BigDecimal.ONE.add(rate).pow(months);
        return BigDecimal.valueOf(paise).multiply(rate).multiply(factor)
            .divide(factor.subtract(BigDecimal.ONE),0,RoundingMode.HALF_UP).longValueExact();
    }

    private void check(Member member,boolean admin) {
        if (member.teller() || member.admin()!=admin) throw new ResponseStatusException(FORBIDDEN,"Operation not permitted.");
    }

    private void lock(Member member) {
        if (!db.queryForObject("""
            select revision=? and administrator=? and not suspended and not teller
            from customer where account=? for no key update
            """,Boolean.class,member.revision(),member.admin(),member.account()))
            throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
    }

    List<Loan> list(Member member,int page) {
        if (member.teller()) throw new ResponseStatusException(FORBIDDEN);
        if (page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            select l.*,c.email,case when status='ACTIVE' then
                (reviewed::date+make_interval(months=>paid+1))::date end as due
            from loan l join customer c on c.account=l.borrower
            where ? or borrower=? order by (status='PENDING') desc,(status='ACTIVE') desc,submitted desc,id
            limit 20 offset ?
            """,(r,n)->new Loan(r.getObject("id",UUID.class),r.getString("email"),r.getLong("principal"),
            r.getInt("months"),r.getLong("emi"),r.getString("purpose"),r.getString("status"),r.getInt("paid"),
            r.getString("reason"),r.getObject("submitted",OffsetDateTime.class).atZoneSameInstant(CustomerTools.IST).toLocalDate(),
            r.getObject("due",LocalDate.class)),member.admin(),member.account(),page*20);
    }

    void apply(Member owner,Application a) {
        check(owner,false);
        if (a.id()==null || a.amount()==null || a.amount().scale()>2 || a.amount().compareTo(BigDecimal.valueOf(5000))<0 ||
            a.amount().compareTo(BigDecimal.valueOf(500000))>0 || !Set.of(6,12,24,36).contains(a.months()) ||
            a.purpose()==null || a.purpose().strip().length()<3 || a.purpose().length()>100)
            throw new ResponseStatusException(BAD_REQUEST,"Enter ₹5,000–₹5,00,000, a valid term and a purpose.");
        ledger.verifyPin(owner,a.pin());
        long amount=a.amount().movePointRight(2).longValueExact();
        tx.executeWithoutResult(status->{
            lock(owner);
            int created=db.update("""
                insert into loan(id,borrower,principal,months,emi,purpose) values(?,?,?,?,?,?) on conflict do nothing
                """,a.id(),owner.account(),amount,a.months(),emi(amount,a.months()),a.purpose().strip());
            if (created==0 && !db.queryForObject("""
                select exists(select 1 from loan where id=? and borrower=? and principal=? and months=? and purpose=?)
                """,Boolean.class,a.id(),owner.account(),amount,a.months(),a.purpose().strip()))
                throw new ResponseStatusException(CONFLICT,"Only one pending or active loan is allowed.");
        });
    }

    void decide(Member admin,UUID id,Decision d) {
        check(admin,true);
        if (d.approve()==null || d.reason()==null || d.reason().strip().length()<5 || d.reason().length()>200)
            throw new ResponseStatusException(BAD_REQUEST,"Give a decision reason of 5–200 characters.");
        tx.executeWithoutResult(status->{
            lock(admin);
            var target=db.query("""
                select l.principal from loan l join customer c on l.borrower=c.account
                where l.id=? and l.status='PENDING' and not c.suspended and not c.administrator and not c.teller
                for no key update of c,l
                """,(r,n)->r.getLong(1),id);
            if (target.isEmpty()) throw new ResponseStatusException(CONFLICT,"Application already reviewed or customer unavailable.");
            db.update("update loan set reviewer=?,reviewed=clock_timestamp(),reason=?,status=? where id=?",
                admin.account(),d.reason().strip(),d.approve()?"ACTIVE":"DECLINED",id);
            if (d.approve()) post(id,0,target.getFirst());
        });
    }

    void repay(Member owner,UUID id,Payment p) {
        check(owner,false);
        ledger.verifyPin(owner,p.pin());
        tx.executeWithoutResult(status->{
            lock(owner);
            var rows=db.query("""
                update loan set paid=paid+1,status=case when paid+1=months then 'PAID' else 'ACTIVE' end
                where id=? and borrower=? and status='ACTIVE' and paid+1=? returning emi
                """,(r,n)->r.getLong(1),id,owner.account(),p.installment());
            if (rows.isEmpty()) throw new ResponseStatusException(CONFLICT,"Instalment unavailable. Refresh the loan list.");
            long balance=db.queryForObject("select coalesce(sum(paise),0) from account_activity where account=?",Long.class,owner.account());
            if (balance<rows.getFirst()) throw new ResponseStatusException(CONFLICT,"Insufficient available funds.");
            post(id,p.installment(),-rows.getFirst());
        });
    }

    private void post(UUID id,int installment,long amount) {
        db.update("insert into loan_entry(id,loan_id,installment,paise) values(?,?,?,?)",UUID.randomUUID(),id,installment,amount);
    }
}
