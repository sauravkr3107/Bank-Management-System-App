package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Triage {
    public static void main(String[] args) { SpringApplication.run(Triage.class,args); }
    private final byte[] bearer;

    Triage(@Value("${TRIAGE_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated triage key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }

    record Signals(long amount,int recent,boolean overdue) {
        String priority() {
            if(overdue || (amount>=500000 && recent>=3) || recent>=5) return "High";
            if(amount>=500000 || recent>=4) return "Medium";
            return "Standard";
        }
    }

    @PostMapping("/priorities")
    ResponseEntity<List<String>> prioritize(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody List<Signals> batch) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(batch.isEmpty() || batch.size()>20 || batch.stream().anyMatch(s->
            s==null || s.amount<1 || s.amount>1000000 || s.recent<1))
            return ResponseEntity.badRequest().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(batch.stream().map(Signals::priority).toList());
    }
}
