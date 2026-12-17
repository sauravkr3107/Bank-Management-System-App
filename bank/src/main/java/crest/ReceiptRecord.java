package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.security.*;
import java.time.*;
import java.util.*;
import org.hibernate.annotations.Immutable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Immutable
@Table(name="receipt_record")
public class ReceiptRecord {
    @Embeddable
    public record Key(UUID owner,@Column(length=64) String digest) implements java.io.Serializable {}
    @EmbeddedId Key key;
    UUID reference;
    Instant issuedAt;
    protected ReceiptRecord() {}
}

@RestController
@RequestMapping("/api/receipts")
class ReceiptController {
    record Receipt(String account,UUID id,String party,long paise,Instant date) {}
    record Result(boolean matched,UUID reference,Instant issuedAt) {}
    private final Customers customers;
    private final JdbcTemplate db;
    private final EntityManager em;
    private final RestClient renderer;
    ReceiptController(Customers customers,JdbcTemplate db,EntityManager em,@Value("${RECEIPTS_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated receipts key");
        this.customers=customers;this.db=db;this.em=em;
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(20));
        renderer=RestClient.builder().baseUrl("http://127.0.0.1:8093").requestFactory(transport)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key).build();
    }
    private UUID owner(HttpSession session) {
        var user=customers.current(session);
        if(user.admin() || user.teller()) throw new ResponseStatusException(FORBIDDEN);
        return user.account();
    }
    @PostMapping("/{id}")
    ResponseEntity<byte[]> download(HttpSession session,@PathVariable UUID id) throws NoSuchAlgorithmException {
        var account=owner(session);
        var rows=db.query("""
            select party,paise,created_at from account_activity where account=? and id=? limit 2
            """,(r,n)->new Receipt(account.toString().substring(32).toUpperCase(Locale.ROOT),id,
                r.getString(1),r.getLong(2),r.getTimestamp(3).toInstant()),account,id);
        if(rows.size()!=1) throw new ResponseStatusException(NOT_FOUND);
        byte[] file;
        try {
            file=renderer.post().uri("/receipt").body(rows.getFirst()).retrieve().body(byte[].class);
        } catch(RestClientException unavailable) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Receipt service unavailable.");
        }
        if(file==null || file.length<5 || file[0]!='%' || file[1]!='P' || file[2]!='D' || file[3]!='F')
            throw new ResponseStatusException(BAD_GATEWAY);
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file));
        db.update("insert into receipt_record(owner,digest,reference) values(?,?,?) on conflict do nothing",account,digest,id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"Crest-receipt-"+id+".pdf\"").body(file);
    }
    @PostMapping("/verify")
    Result verify(HttpSession session,@RequestParam String digest) {
        var account=owner(session);
        if(!digest.matches("[0-9a-f]{64}")) throw new ResponseStatusException(BAD_REQUEST);
        var row=em.find(ReceiptRecord.class,new ReceiptRecord.Key(account,digest));
        return row==null?new Result(false,null,null):new Result(true,row.reference,row.issuedAt);
    }
}
