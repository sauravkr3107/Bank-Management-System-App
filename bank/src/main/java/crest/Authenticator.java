package crest;

import jakarta.servlet.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.apache.commons.codec.binary.Base32;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class Authenticator {
    private final Customers customers;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final SecretKeySpec key;
    private final SecureRandom random=new SecureRandom();
    private record Setup(String identity,byte[] secret,long expires) {}
    private record Factor(byte[] encrypted,long step,byte[] recovery) {}

    Authenticator(Customers customers,JdbcTemplate db,TransactionTemplate tx,Environment env) throws java.io.IOException {
        this.customers=customers;this.db=db;this.tx=tx;
        String value=env.getProperty("MFA_KEY");
        if (value==null && env.matchesProfiles("local")) {
            Path path=Path.of(System.getProperty("crest.local-dir","../.local"),"mfa.key");
            if (!Files.exists(path)) Files.writeString(path,HexFormat.of().formatHex(bytes(32)),StandardOpenOption.CREATE_NEW);
            value=Files.readString(path).strip();
        }
        if (value==null || !value.matches("[0-9a-fA-F]{64}")) throw new IllegalStateException("Set MFA_KEY to 32 random bytes in hex");
        key=new SecretKeySpec(HexFormat.of().parseHex(value),"AES");
    }

    private byte[] bytes(int length) {
        var result=new byte[length];random.nextBytes(result);return result;
    }
    private long now() {return Instant.now().getEpochSecond();}
    private byte[] crypt(UUID account,byte[] data,boolean encrypt) {
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce=encrypt?bytes(12):Arrays.copyOf(data,12);
            cipher.init(encrypt?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,nonce));
            cipher.updateAAD(account.toString().getBytes(StandardCharsets.US_ASCII));
            if (!encrypt) return cipher.doFinal(data,12,data.length-12);
            var ciphertext=cipher.doFinal(data);
            return ByteBuffer.allocate(12+ciphertext.length).put(nonce).put(ciphertext).array();
        } catch (GeneralSecurityException ex) {throw new IllegalStateException("Authenticator key unavailable",ex);}
    }
    private static byte[] digest(String value) {
        try {return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));}
        catch (GeneralSecurityException e) {throw new IllegalStateException(e);}
    }
    static String code(byte[] secret,long step) {
        try {
            Mac mac=Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret,"HmacSHA1"));
            byte[] hash=mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int number=ByteBuffer.wrap(hash).getInt(hash[hash.length-1]&15)&0x7fffffff;
            return String.format(Locale.ROOT,"%06d",number%1000000);
        } catch (GeneralSecurityException ex) {throw new IllegalStateException(ex);}
    }
    private long match(byte[] secret,String token,long last) {
        long step=now()/30;
        for(long i=step+1;i>=step-1;i--)
            if (i>last && code(secret,i).equals(token)) return i;
        throw new ResponseStatusException(BAD_REQUEST,"Invalid or already used code. Try the next code.");
    }
    boolean enabled(UUID id) {
        return db.queryForObject("select exists(select 1 from authenticator where account=?)",Boolean.class,id);
    }
    private void recordEvent(UUID account,String action) {
        db.update("insert into security_event(owner,action) values(?,?)",account,action);
    }
    void primary(HttpSession session,String identity,String method) {
        session.removeAttribute("identity");
        session.removeAttribute("pending");
        session.removeAttribute("setup");
        session.setAttribute("primaryAt",now());
        session.setAttribute("loginTag",UUID.randomUUID().toString());
        UUID id=UUID.fromString(identity.split(":")[0]);
        session.setAttribute("primaryMethod",method);
        boolean pending=enabled(id);
        if(!pending) recordEvent(id,method+" sign-in");
        session.setAttribute(pending?"pending":"identity",identity);
    }
    private void recent(HttpSession session) {
        if (!(session.getAttribute("primaryAt") instanceof Long time) || now()-time>300)
            throw new ResponseStatusException(BAD_REQUEST,"Sign out and sign in again to continue.");
    }
    private void limit(UUID account) {
        if (!customers.allow("mfa:"+account,8))
            throw new ResponseStatusException(TOO_MANY_REQUESTS,"Try again in 15 minutes.");
    }
    private void revoke(UUID account,int revision) {
        if (db.update("update customer set revision=revision+1 where account=? and revision=? and not suspended",account,revision)!=1)
            throw new ResponseStatusException(UNAUTHORIZED,"Sign in again.");
    }
    void signOutOthers(HttpServletRequest request) {
        var session=request.getSession();
        var member=customers.current(session);
        recent(session);
        tx.executeWithoutResult(status->{
            revoke(member.account(),member.revision());
            recordEvent(member.account(),"Other sessions signed out");
            db.update("""
                insert into notification(owner,title,message)
                values(?,'Security update','Other sessions were signed out.')
                """,member.account());
        });
        request.changeSessionId();
        session.removeAttribute("setup");
        session.setAttribute("identity",member.account()+":"+(member.revision()+1));
    }

    String setup(HttpSession session) {
        var member=customers.current(session);
        recent(session);
        if (enabled(member.account())) throw new ResponseStatusException(CONFLICT,"Already enabled.");
        var secret=bytes(20);
        session.setAttribute("setup",new Setup(member.identity(),secret,now()+300));
        return new Base32().encodeToString(secret);
    }
    String enable(HttpSession session,String token) {
        var member=customers.current(session);
        if (!(session.getAttribute("setup") instanceof Setup setup) || setup.expires()<now() || !setup.identity().equals(member.identity()))
            throw new ResponseStatusException(BAD_REQUEST,"Restart authenticator setup.");
        UUID id=member.account();
        limit(id);
        long step=match(setup.secret(),token,-1);
        String recovery=HexFormat.of().formatHex(bytes(16));
        tx.executeWithoutResult(status->{
            revoke(id,member.revision());
            db.update("insert into authenticator values(?,?,?,?)",id,crypt(id,setup.secret(),true),step,digest(recovery));
            recordEvent(id,"Authenticator enabled");
        });
        session.removeAttribute("setup");
        session.setAttribute("identity",id+":"+(member.revision()+1));
        return recovery;
    }
    void verify(HttpServletRequest request,String token,boolean disable) {
        HttpSession session=request.getSession();
        String identity=(String)session.getAttribute(disable?"identity":"pending");
        if (identity==null) throw new ResponseStatusException(BAD_REQUEST,"Sign in again.");
        if (!disable) recent(session);
        UUID id=UUID.fromString(identity.split(":")[0]);
        int revision=Integer.parseInt(identity.split(":")[1]);
        limit(id);
        boolean removed=Boolean.TRUE.equals(tx.execute(status->{
            var factor=db.query("""
                select encrypted,last_step,recovery from authenticator a join customer c using(account)
                where account=? and revision=? and not suspended for update of c,a
                """,(r,n)->new Factor(r.getBytes(1),r.getLong(2),r.getBytes(3)),id,revision)
                .stream().findFirst().orElseThrow(()->new ResponseStatusException(UNAUTHORIZED,"Sign in again."));
            boolean recovered=MessageDigest.isEqual(factor.recovery(),digest(token));
            if (!recovered) {
                long step=match(crypt(id,factor.encrypted(),false),token,factor.step());
                db.update("update authenticator set last_step=? where account=?",step,id);
            }
            if(!disable) recordEvent(id,session.getAttribute("primaryMethod")+" sign-in with "+
                (recovered?"recovery code":"authenticator"));
            if (!disable && !recovered) return false;
            revoke(id,revision);
            db.update("delete from authenticator where account=?",id);
            recordEvent(id,recovered?"Authenticator removed by recovery code":"Authenticator disabled");
            return true;
        }));
        request.changeSessionId();
        session.removeAttribute("pending");
        session.setAttribute("identity",id+":"+(removed?revision+1:revision));
    }
}
