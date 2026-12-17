package crest;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class Administration {
    private final JdbcTemplate db;
    private final AccountEvents events;
    Administration(JdbcTemplate db,AccountEvents events) { this.db=db;this.events=events; }

    record Customer(UUID account,String name,String email,boolean suspended,int revision) {}
    record Change(Boolean suspended,Integer revision,String reason) {}
    record Event(long id,String actor,String customer,boolean suspended,String reason,Instant date) {}
    record Directory(long total,long suspended,List<Customer> customers,boolean more) {}

    private void authorize(Customers.Member member, int page) {
        if (!member.admin()) throw new ResponseStatusException(FORBIDDEN,"Administrator access required.");
        if (page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST,"Invalid page.");
    }

    Directory directory(Customers.Member member,String search,int page) {
        authorize(member,page);
        if (search.length()>254) throw new ResponseStatusException(BAD_REQUEST,"Search term too long.");
        var rows=db.query("""
            select account,display_name,email,suspended,revision from customer
            where not administrator and not teller and strpos(lower(display_name||' '||email),lower(?))>0
            order by lower(display_name),account limit 21 offset ?
            """,(r,n)->new Customer(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getBoolean(4),r.getInt(5)),
            search.strip(),page*20);
        return db.queryForObject("""
            select count(*),count(*) filter(where suspended) from customer where not administrator and not teller
            """,(r,n)->new Directory(r.getLong(1),r.getLong(2),rows.stream().limit(20).toList(),rows.size()>20));
    }

    List<Event> history(Customers.Member member,UUID account,int page) {
        authorize(member,page);
        return events.findBySubjectAccountOrderByIdDesc(account,org.springframework.data.domain.PageRequest.of(page,20))
            .stream().map(e->new Event(e.id,e.actor.email,e.subject.email,e.suspended,e.reason,e.createdAt)).toList();
    }

    List<Event> history(Customers.Member member,int page) {
        authorize(member,page);
        return db.query("""
            select e.id,a.email,c.email,e.suspended,e.reason,e.created_at from account_event e
            join customer a on e.actor=a.account join customer c on e.subject=c.account
            order by e.id desc limit 20 offset ?
            """,(r,n)->new Event(r.getLong(1),r.getString(2),r.getString(3),r.getBoolean(4),
            r.getString(5),r.getTimestamp(6).toInstant()),page*20);
    }

    @Transactional
    public void change(Customers.Member member,UUID account,Change change) {
        authorize(member,0);
        if (change.suspended()==null || change.revision()==null || change.reason()==null ||
            change.reason().strip().length()<5 || change.reason().length()>250)
            throw new ResponseStatusException(BAD_REQUEST,"Enter a reason between 5 and 250 characters.");
        if (!db.queryForObject("""
            select administrator and not suspended and revision=? from customer where account=? for share
            """,Boolean.class,member.revision(),member.account()))
            throw new ResponseStatusException(FORBIDDEN,"Administrator access required.");
        int updated=db.update("""
            update customer set suspended=?,revision=revision+1
            where account=? and not administrator and not teller and suspended<>? and revision=?
            """,change.suspended(),account,change.suspended(),change.revision());
        if (updated!=1) throw new ResponseStatusException(CONFLICT,"Account unavailable or changed. Refresh and try again.");
        db.update("insert into account_event(actor,subject,suspended,reason) values(?,?,?,?)",
            member.account(),account,change.suspended(),change.reason().strip());
    }
}
