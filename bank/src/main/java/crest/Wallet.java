package crest;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class Wallet {
    record Details(String address,String suffix,boolean frozen,long dailyLimit,long spent) {}
    record Settings(BigDecimal limit,Boolean frozen,String pin) {}
    record Alert(UUID id,Instant date,String sender,String recipient,String operation,long amount,
                 String reason,String resolution,String reviewer,Instant reviewed,int recent) {}
    enum Status { ALL, OPEN, REVIEWED }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Ledger ledger;
    private final SecureRandom random=new SecureRandom();

    Wallet(JdbcTemplate db,TransactionTemplate tx,Ledger ledger) {
        this.db=db;this.tx=tx;this.ledger=ledger;
    }

    private void customer(Member member) {
        if (member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN,"Customer access required.");
    }

    Details details(Member member) {
        customer(member);
        var midnight=java.time.LocalDate.now(CustomerTools.IST).atStartOfDay(CustomerTools.IST).toInstant();
        return db.queryForObject("""
            select a.address,v.suffix,coalesce(v.frozen,false),coalesce(v.daily_limit,0),
                (select coalesce(sum(p.cents),0) from payment p where p.sender=c.account
                 and p.operation='CARD' and p.created_at>=?)
            from customer c left join upi_address a on a.owner=c.account
            left join virtual_card v on v.owner=c.account where c.account=?
            """,(rs,row)->new Details(rs.getString(1),rs.getString(2),rs.getBoolean(3),
                rs.getLong(4),rs.getLong(5)),java.sql.Timestamp.from(midnight),member.account());
    }

    private void lock(Member member) {
        if (!db.queryForObject("""
            select revision=? and not suspended and not administrator and not teller
            from customer where account=? for no key update
            """,Boolean.class,member.revision(),member.account()))
            throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
    }

    Details register(Member member,String handle,String pin) {
        customer(member);
        String name=handle.strip().toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z][a-z0-9]{2,23}"))
            throw new ResponseStatusException(BAD_REQUEST,"Use 3–24 letters or numbers, starting with a letter.");
        ledger.verifyPin(member,pin);
        return tx.execute(status->{
            lock(member);
            if (db.update("insert into upi_address values(?,?) on conflict do nothing",member.account(),name+"@crest")==0)
                throw new ResponseStatusException(CONFLICT,"Address unavailable or already registered.");
            return details(member);
        });
    }

    Details card(Member member,Settings settings) {
        customer(member);
        BigDecimal limit=settings.limit();
        if (settings.frozen()==null || limit==null || limit.scale()>2 ||
            limit.compareTo(BigDecimal.ONE)<0 || limit.compareTo(BigDecimal.valueOf(10000))>0)
            throw new ResponseStatusException(BAD_REQUEST,"Daily limit must be ₹1–₹10,000.");
        ledger.verifyPin(member,settings.pin());
        return tx.execute(status->{
            lock(member);
            db.update("""
                insert into virtual_card(owner,suffix,frozen,daily_limit) values(?,?,?,?)
                on conflict(owner) do update set frozen=excluded.frozen,daily_limit=excluded.daily_limit
                """,member.account(),String.format(Locale.ROOT,"%04d",random.nextInt(10000)),
                settings.frozen(),limit.movePointRight(2).longValueExact());
            return details(member);
        });
    }

    List<Alert> alerts(Member member,int page,Status status) {
        if (!member.admin()) throw new ResponseStatusException(FORBIDDEN,"Administrator access required.");
        if (page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        String filter=switch(status) {
            case ALL -> "";
            case OPEN -> " where a.reviewed is null ";
            case REVIEWED -> " where a.reviewed is not null ";
        };
        return db.query("""
            select p.id,p.created_at,s.email as sender,d.email as recipient,p.operation,p.cents,
                a.reason,a.resolution,r.email as reviewer,a.reviewed,
                case when a.reviewed is null then (select count(*) from (
                    select 1 from payment q where q.sender=p.sender and q.operation in ('TRANSFER','UPI','CARD')
                    and q.created_at between p.created_at-interval '5 minutes' and p.created_at limit 5
                ) recent_payments) else 0 end as recent
            from payment_alert a join payment p on p.id=a.payment_id
            join customer s on s.account=p.sender join customer d on d.account=p.recipient
            left join customer r on r.account=a.reviewer
            """+filter+" order by (a.reviewed is null) desc,p.created_at desc,p.id limit 20 offset ?",
            (rs,row)->{
                var reviewed=rs.getTimestamp("reviewed");
                return new Alert(rs.getObject("id",UUID.class),rs.getTimestamp("created_at").toInstant(),
                    rs.getString("sender"),rs.getString("recipient"),rs.getString("operation"),
                    rs.getLong("cents"),rs.getString("reason"),rs.getString("resolution"),
                    rs.getString("reviewer"),reviewed==null?null:reviewed.toInstant(),rs.getInt("recent"));
            },page*20);
    }

    void resolve(Member member,UUID id,String resolution) {
        if (!member.admin()) throw new ResponseStatusException(FORBIDDEN,"Administrator access required.");
        if (resolution.strip().length()<5 || resolution.length()>200)
            throw new ResponseStatusException(BAD_REQUEST,"Provide a review note of 5–200 characters.");
        if (db.update("""
            update payment_alert set reviewer=?,reviewed=clock_timestamp(),resolution=?
            where payment_id=? and reviewed is null and exists(
                select 1 from customer where account=? and administrator and not suspended and revision=?)
            """,member.account(),resolution.strip(),id,member.account(),member.revision())!=1)
            throw new ResponseStatusException(CONFLICT,"Alert unavailable or already reviewed.");
    }
}
