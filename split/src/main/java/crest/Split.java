package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Split {
    public static void main(String[] args) { SpringApplication.run(Split.class,args); }
    private final byte[] bearer;
    Split(@Value("${SPLIT_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated split key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    record Expense(long amount,int[] weights) {}

    @PostMapping("/allocate")
    ResponseEntity<long[]> allocate(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Expense expense) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        int[] weights=expense.weights;
        if(expense.amount<1 || expense.amount>100000000 || weights==null || weights.length<2 || weights.length>12 ||
            Arrays.stream(weights).anyMatch(w->w<0 || w>100)) return ResponseEntity.badRequest().build();
        int total=Arrays.stream(weights).sum();
        if(total==0) return ResponseEntity.badRequest().build();
        long[] shares=new long[weights.length];
        long[] fractions=new long[weights.length];
        for(int i=0;i<weights.length;i++) {
            long numerator=expense.amount*weights[i];
            shares[i]=numerator/total;
            fractions[i]=numerator%total;
        }
        // Largest remainders receive spare paise; input order breaks ties.
        IntStream.range(0,weights.length).boxed().sorted(Comparator.<Integer>comparingLong(i->fractions[i]).reversed())
            .limit(expense.amount-Arrays.stream(shares).sum()).forEach(i->shares[i]++);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(shares);
    }
}
