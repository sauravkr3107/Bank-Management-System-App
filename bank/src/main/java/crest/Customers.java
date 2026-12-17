package crest;

import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class Customers {
    final JdbcTemplate db;
    final BCryptPasswordEncoder encoder;
    final CodeDelivery mail;
    final SecureRandom random = new SecureRandom();

    Customers(JdbcTemplate db, BCryptPasswordEncoder encoder, CodeDelivery mail) {
        this.db=db; this.encoder=encoder; this.mail=mail;
    }

    static String email(String raw) {
        String value=raw.strip().toLowerCase(Locale.ROOT);
        if (value.length()>254 || !value.matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+"))
            throw new ResponseStatusException(BAD_REQUEST,"Enter a valid email address.");
        return value;
    }

    record Member(UUID account,String name,String email,int revision,boolean hasPin,boolean teller,boolean admin) {
        String identity() { return account+":"+revision; }
    }

    Member current(HttpSession session) {
        String id=(String)session.getAttribute("identity");
        var rows=db.query("""
            select account,display_name,email,revision,pin_hash is not null,teller,administrator from customer
            where account=? and revision=? and not suspended
            """,(rs,n)->new Member(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getInt(4),rs.getBoolean(5),rs.getBoolean(6),rs.getBoolean(7)),
            id==null?null:UUID.fromString(id.split(":")[0]),id==null?null:Integer.valueOf(id.split(":")[1]));
        if (rows.isEmpty()) {
            session.invalidate();
            throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
        }
        return rows.getFirst();
    }

    UserDetails login(String username) {
        String key=username.strip().toLowerCase(Locale.ROOT);
        if (key.length()>254 || !allow("login:"+key,10)) throw new UsernameNotFoundException("Invalid login");
        return db.query("""
            select account,revision,password_hash from customer where email=? and password_hash is not null and not suspended
            """,(rs,n)->User.withUsername(rs.getString(1)+":"+rs.getInt(2)).password(rs.getString(3))
            .roles("CUSTOMER").build(),key).stream().findFirst().orElseThrow(()->new UsernameNotFoundException("Invalid login"));
    }

    void signedIn(String identity) {
        db.update("delete from throttle where bucket=(select 'login:'||email from customer where account=?)",
            UUID.fromString(identity.split(":")[0]));
    }

    @Transactional
    public String google(org.springframework.security.oauth2.core.oidc.user.OidcUser user) {
        if (!Boolean.TRUE.equals(user.getEmailVerified()) || user.getEmail()==null ||
            user.getSubject()==null || user.getSubject().isBlank()) throw new ResponseStatusException(FORBIDDEN);
        String address=email(user.getEmail());
        db.update("""
            insert into customer(account,email,display_name,google_id) values(?,?,left(?,64),?) on conflict do nothing
            """,UUID.randomUUID(),address,Objects.requireNonNullElse(user.getFullName(),address),user.getSubject());
        return db.query("select account::text||':'||revision from customer where google_id=? and email=? and not suspended",
            (rs,n)->rs.getString(1),user.getSubject(),address).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(CONFLICT));
    }

    boolean allow(String key,int max) {
        if (random.nextInt(100)==0) db.update("delete from throttle where expires<now()");
        return db.queryForObject("""
            insert into throttle values(?,1,now()+interval '15 minutes')
            on conflict(bucket) do update set
            attempts=case when throttle.expires<=now() then 1 else throttle.attempts+1 end,
            expires=case when throttle.expires<=now() then excluded.expires else throttle.expires end
            returning attempts
            """,Integer.class,key)<=max;
    }

    enum Purpose { REGISTER, PASSWORD, PIN }

    private byte[] digest(String code) {
        try { return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    long request(String raw,Purpose purpose) {
        String address=email(raw);
        if (!allow("request:"+address,4)) throw new ResponseStatusException(TOO_MANY_REQUESTS,"Try again in 15 minutes.");
        byte[] bytes=new byte[16];
        random.nextBytes(bytes);
        String token=HexFormat.of().formatHex(bytes);
        long expiresAt=db.queryForObject("""
            insert into challenge values(?,?,?,now()+interval '10 minutes')
            on conflict(email) do update set digest=excluded.digest,purpose=excluded.purpose,expires=excluded.expires
            returning floor(extract(epoch from expires)*1000)::bigint
            """,Long.class,address,purpose.name(),digest(token));
        try {
            mail.send(address,purpose,token);
        } catch (CodeDelivery.Unavailable failure) {
            // A concurrent resend may already have replaced this challenge.
            db.update("delete from challenge where email=? and digest=?",address,digest(token));
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Code delivery failed. Please try again later.");
        }
        return Math.max(0,expiresAt-System.currentTimeMillis());
    }

    @Transactional
    public void finish(String raw,Purpose purpose,String token,String name,String secret,String pin) {
        String address=email(raw);
        if (db.update("delete from challenge where email=? and purpose=? and digest=? and expires>now()",
            address,purpose.name(),digest(token.strip()))!=1)
            throw new ResponseStatusException(BAD_REQUEST,"Invalid or expired code.");
        if (purpose!=Purpose.PIN && (secret.length()<12 || secret.getBytes(StandardCharsets.UTF_8).length>72))
            throw new ResponseStatusException(BAD_REQUEST,"Use at least 12 characters and at most 72 bytes.");
        if (purpose!=Purpose.PASSWORD && !pin.matches("[0-9]{6}"))
            throw new ResponseStatusException(BAD_REQUEST,"Enter a six-digit PIN.");
        int count=switch(purpose) {
            case REGISTER -> {
                if (name.isBlank() || name.length()>64) throw new ResponseStatusException(BAD_REQUEST,"Enter your name.");
                yield db.update("""
                    insert into customer(account,email,display_name,password_hash,pin_hash) values(?,?,?,?,?) on conflict do nothing
                    """,UUID.randomUUID(),address,name.strip(),encoder.encode(secret),encoder.encode(pin));
            }
            case PASSWORD -> db.update("""
                update customer set password_hash=?, revision=revision+1 where email=? and password_hash is not null
                """,encoder.encode(secret),address);
            case PIN -> db.update("update customer set pin_hash=?,revision=revision+1 where email=?",encoder.encode(pin),address);
        };
        if (count!=1) throw new ResponseStatusException(CONFLICT,"Check the email and sign-in method.");
        db.update("delete from throttle where bucket=?","login:"+address);
    }
}

