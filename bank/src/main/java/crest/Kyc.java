package crest;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import crest.Customers.Member;

@Service
class Kyc {
    private final JdbcTemplate db;
    Kyc(JdbcTemplate db) {this.db=db;}
    record Review(UUID id,String name,String email,String reference,Instant submitted,Boolean approved,String reason) {}

    List<Review> list(Member member,int page) {
        if (member.teller()) throw new ResponseStatusException(FORBIDDEN);
        if (page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return db.query("""
            select k.id,c.display_name,c.email,k.reference,k.submitted,k.approved,k.reason
            from kyc_request k join customer c on c.account=k.subject
            where ? or k.subject=?
            order by (k.approved is null) desc,k.submitted desc,k.id limit 20 offset ?
            """,(rs,row)->new Review(rs.getObject("id",UUID.class),rs.getString("display_name"),
                rs.getString("email"),rs.getString("reference"),rs.getTimestamp("submitted").toInstant(),
                rs.getObject("approved",Boolean.class),rs.getString("reason")),
            member.admin(),member.account(),page*20);
    }

    UUID submit(Member customer) {
        if (customer.admin() || customer.teller()) throw new ResponseStatusException(FORBIDDEN);
        UUID id=UUID.randomUUID();
        String reference="DEMO-"+id.toString().substring(0,8).toUpperCase(Locale.ROOT);
        int rows=db.update("""
            insert into kyc_request(id,subject,reference)
            select ?,account,? from customer where account=? and revision=? and not suspended
            and not administrator and not teller on conflict do nothing
            """,id,reference,customer.account(),customer.revision());
        if (rows==0) throw new ResponseStatusException(CONFLICT,"Request already pending or approved.");
        return id;
    }

    @Transactional
    public void decide(Member admin,UUID id,boolean approved,String reason) {
        if (!admin.admin()) throw new ResponseStatusException(FORBIDDEN);
        if (reason.strip().length()<5 || reason.length()>200)
            throw new ResponseStatusException(BAD_REQUEST,"Provide a reason of 5–200 characters.");
        if (!db.queryForObject("""
            select administrator and not suspended and revision=? from customer where account=? for share
            """,Boolean.class,admin.revision(),admin.account())) throw new ResponseStatusException(FORBIDDEN);
        int count=db.update("""
            update kyc_request set reviewer=?,reviewed=clock_timestamp(),approved=?,reason=?
            where id=? and approved is null and subject<>?
            """,admin.account(),approved,reason.strip(),id,admin.account());
        if (count!=1) throw new ResponseStatusException(CONFLICT,"Request no longer available for review.");
    }
}
