package crest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class Savings {
    enum Kind { FD, RD }
    enum Action { PAY, CLOSE }
    record Open(UUID id,Kind kind,BigDecimal amount,int months,String pin) {}
    record Request(Action action,int paid,String pin) {}
    record Plan(UUID id,Kind kind,long amount,int months,int rateBps,LocalDate opened,LocalDate maturity,
                int paid,long principal,long interest,long payout,LocalDate nextDue,boolean payable,boolean mature) {}
    private final JdbcTemplate db;
    private final Ledger ledger;
    private final TransactionTemplate tx;
    Savings(JdbcTemplate db,Ledger ledger,TransactionTemplate tx) {
        this.db=db;this.ledger=ledger;this.tx=tx;
    }

    private UUID customer(Member owner) {
        if (owner.admin() || owner.teller()) throw new ResponseStatusException(FORBIDDEN,"Customer access required.");
        return owner.account();
    }

    private void lock(Member owner) {
        if (!db.queryForObject("""
            select revision=? and not suspended and not administrator and not teller
            from customer where account=? for no key update
            """,Boolean.class,owner.revision(),owner.account()))
            throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
    }

    List<Plan> list(Member owner) {
        return db.query("""
            select s.*,current_date as today,(s.opened+make_interval(months=>s.months))::date as maturity,
              count(*) filter(where e.installment>0) as paid,
              coalesce(max(e.paise) filter(where e.installment=0),0) as payout,
              round(sum((-e.paise)::numeric * s.rate_bps *
                greatest(0,(s.opened+make_interval(months=>s.months))::date-e.created_at::date))
                filter(where e.installment>0)/3650000) as interest
            from savings_plan s join savings_entry e on e.plan=s.id where s.owner=?
            group by s.id order by s.opened desc,s.id
            """,(r,n)->{
                Kind kind=Kind.valueOf(r.getString("kind"));
                int paid=r.getInt("paid"),months=r.getInt("months");
                LocalDate opened=r.getObject("opened",LocalDate.class),today=r.getObject("today",LocalDate.class);
                LocalDate maturity=r.getObject("maturity",LocalDate.class);
                long amount=r.getLong("amount"),payout=r.getLong("payout");
                boolean mature=!today.isBefore(maturity);
                var due=kind==Kind.RD && paid<months && payout==0 && !mature?opened.plusMonths(paid):null;
                return new Plan(r.getObject("id",UUID.class),kind,amount,months,r.getInt("rate_bps"),
                    opened,maturity,paid,amount*paid,r.getLong("interest"),payout,due,due!=null&&!today.isBefore(due),mature);
            },customer(owner));
    }

    private void contribute(UUID account,UUID plan,int number,long amount) {
        long available=db.queryForObject("select coalesce(sum(paise),0) from account_activity where account=?",Long.class,account);
        if (amount>available) throw new ResponseStatusException(CONFLICT,"Insufficient available funds.");
        db.update("insert into savings_entry(id,plan,installment,paise) values(?,?,?,?)",UUID.randomUUID(),plan,number,-amount);
    }

    static int rate(Kind kind) { return kind==Kind.FD?650:600; }

    List<Plan> open(Member owner,Open input) {
        UUID account=customer(owner);
        if (input.id()==null || input.kind()==null || !Set.of(3,6,12,24,36).contains(input.months()) ||
            input.amount()==null || input.amount().scale()>2 || input.amount().compareTo(BigDecimal.valueOf(100))<0 ||
            input.amount().compareTo(BigDecimal.valueOf(1000000))>0)
            throw new ResponseStatusException(BAD_REQUEST,"Choose a valid term and enter ₹100 to ₹10,00,000.");
        ledger.verifyPin(owner,input.pin());
        long amount=input.amount().movePointRight(2).longValueExact();
        return tx.execute(status->{
            lock(owner);
            int inserted=db.update("""
                insert into savings_plan(id,owner,kind,amount,months,rate_bps)
                values(?,?,?,?,?,?) on conflict do nothing
                """,input.id(),account,input.kind().name(),amount,input.months(),rate(input.kind()));
            if (inserted==1) contribute(account,input.id(),1,amount);
            else if (!db.queryForObject("""
                select exists(select 1 from savings_plan where id=? and owner=? and kind=? and amount=? and months=?)
                """,Boolean.class,input.id(),account,input.kind().name(),amount,input.months()))
                throw new ResponseStatusException(CONFLICT,"Deposit reference already used.");
            return list(owner);
        });
    }

    List<Plan> update(Member owner,UUID id,Request input) {
        UUID account=customer(owner);
        ledger.verifyPin(owner,input.pin());
        return tx.execute(status->{
            lock(owner);
            Plan plan=list(owner).stream().filter(p->p.id().equals(id)).findFirst()
                .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Deposit not found."));
            if (plan.payout()!=0 || plan.paid()!=input.paid())
                throw new ResponseStatusException(CONFLICT,"Deposit changed. Refresh before continuing.");
            if (input.action()==Action.PAY && plan.payable())
                contribute(account,id,plan.paid()+1,plan.amount());
            else if (input.action()==Action.CLOSE)
                db.update("insert into savings_entry(id,plan,installment,paise) values(?,?,0,?)",
                    UUID.randomUUID(),id,plan.principal()+(plan.mature()?plan.interest():0));
            else throw new ResponseStatusException(CONFLICT,"No instalment is due.");
            return list(owner);
        });
    }
}
