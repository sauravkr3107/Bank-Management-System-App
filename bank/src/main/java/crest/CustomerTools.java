package crest;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class CustomerTools {
    static final ZoneId IST=ZoneId.of("Asia/Kolkata");
    private final JdbcTemplate db;
    private final jakarta.persistence.EntityManager em;
    CustomerTools(JdbcTemplate db,jakarta.persistence.EntityManager em) { this.db=db;this.em=em; }

    private UUID customer(Member owner) {
        if (owner.admin() || owner.teller()) throw new ResponseStatusException(FORBIDDEN,"Customer access required.");
        return owner.account();
    }

    record Payee(UUID id,String name,String email,boolean available) {}
    record Transfer(UUID id,String label,long paise,Instant date) {}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Transfer> recent(Member owner,UUID payee) {
        UUID account=customer(owner);
        if(em.find(Beneficiary.class,new Beneficiary.Key(account,payee))==null)
            throw new ResponseStatusException(NOT_FOUND,"Beneficiary not found.");
        return db.query("""
            select id,memo,cents,created_at from payment
            where sender=? and recipient=? and operation='TRANSFER'
            order by created_at desc,id limit 5
            """,(r,n)->new Transfer(r.getObject(1,UUID.class),r.getString(2).isBlank()?"Transfer":r.getString(2),
                -r.getLong(3),r.getTimestamp(4).toInstant()),account,payee);
    }

    List<Payee> list(Member owner) {
        return db.query("""
            select c.account,c.display_name,c.email,not c.suspended from beneficiary b
            join customer c on b.payee=c.account
            where b.owner=? and not c.teller and not c.administrator order by lower(c.display_name),c.email
            """,(r,n)->new Payee(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getBoolean(4)),customer(owner));
    }

    @Transactional
    public List<Payee> save(Member owner,String email) {
        UUID id=customer(owner);
        int count=db.update("""
            insert into beneficiary(owner,payee)
            select ?,account from customer where email=? and account<>?
            and not suspended and not teller and not administrator on conflict do nothing
            """,id,Customers.email(email),id);
        if (count==0) throw new ResponseStatusException(BAD_REQUEST,"Choose another active customer who isn’t already saved.");
        return list(owner);
    }

    @Transactional
    public List<Payee> remove(Member owner,UUID payee) {
        db.update("delete from beneficiary where owner=? and payee=?",customer(owner),payee);
        return list(owner);
    }

    record Monthly(String account,YearMonth month,long opening,List<Ledger.Entry> entries) {
        long closing() { return opening+entries.stream().mapToLong(Ledger.Entry::paise).sum(); }
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Monthly statement(Member owner,YearMonth month) {
        UUID id=customer(owner);
        if (month.getYear()<1900 || month.isAfter(YearMonth.now(IST)))
            throw new ResponseStatusException(BAD_REQUEST,"Choose the current month or an earlier one.");
        var start=month.atDay(1).atStartOfDay(IST).toOffsetDateTime();
        var end=month.plusMonths(1).atDay(1).atStartOfDay(IST).toOffsetDateTime();
        long opening=db.queryForObject("""
            select coalesce(sum(paise),0) from account_activity where account=? and created_at<?
            """,Long.class,id,start);
        var entries=db.query("""
            select id,party,paise,note,created_at from account_activity
            where account=? and created_at>=? and created_at<? order by created_at,id limit 2501
            """,(r,n)->new Ledger.Entry(r.getObject(1,UUID.class),r.getString(2),r.getLong(3),
            r.getString(4),r.getTimestamp(5).toInstant()),id,start,end);
        if (entries.size()>2500) throw new ResponseStatusException(UNPROCESSABLE_ENTITY,"Monthly export exceeds 2,500 transactions.");
        return new Monthly(id.toString().substring(32).toUpperCase(Locale.ROOT),month,opening,entries);
    }
}
