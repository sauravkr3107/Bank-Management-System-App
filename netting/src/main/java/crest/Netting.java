package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Netting {
    public static void main(String[] args) { SpringApplication.run(Netting.class,args); }
    private final byte[] bearer;
    Netting(@Value("${NETTING_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated netting key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    record Step(int debtor,int creditor,long amount) {}

    @PostMapping("/settle")
    ResponseEntity<List<Step>> settle(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody long[] balances) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(balances.length<2 || balances.length>12 ||
            Arrays.stream(balances).anyMatch(b->b < -100000000000L || b>100000000000L) ||
            Arrays.stream(balances).sum()!=0) return ResponseEntity.badRequest().build();
        var remaining=balances.clone();
        var steps=new ArrayList<Step>();
        while(true) {
            int low=0,high=0;
            for(int i=1;i<remaining.length;i++) {
                if(remaining[i]<remaining[low]) low=i;
                if(remaining[i]>remaining[high]) high=i;
            }
            if(remaining[low]==0) break;
            long amount=Math.min(-remaining[low],remaining[high]);
            steps.add(new Step(low,high,amount));
            remaining[low]+=amount;
            remaining[high]-=amount;
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(steps);
    }
}
