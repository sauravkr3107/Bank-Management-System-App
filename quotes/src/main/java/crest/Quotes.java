package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Quotes {
    public static void main(String[] args) { SpringApplication.run(Quotes.class,args); }
    private final byte[] bearer;
    Quotes(@Value("${QUOTES_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated quotes key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    record Input(LocalDate opened,String kind,long amount,int rateBps) {}
    record Term(int months,LocalDate maturity,long principal,long interest) {}

    @PostMapping("/compare")
    ResponseEntity<List<Term>> compare(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Input input) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(input.opened==null || input.opened.getYear()<1900 || input.opened.getYear()>9996 ||
            !("FD".equals(input.kind)||"RD".equals(input.kind)) || input.amount<10000 ||
            input.amount>100000000 || input.rateBps<1 || input.rateBps>10000)
            return ResponseEntity.badRequest().build();
        var terms=new ArrayList<Term>();
        for(int months:List.of(3,6,12,24,36)) {
            var maturity=input.opened.plusMonths(months);
            int payments=input.kind.equals("RD")?months:1;
            long days=0;
            for(int i=0;i<payments;i++)
                days+=ChronoUnit.DAYS.between(input.opened.plusMonths(i),maturity);
            // Match the ledger: actual days / 365, round once after summing contributions.
            long interest=(days*input.amount*input.rateBps+1825000)/3650000;
            terms.add(new Term(months,maturity,payments*input.amount,interest));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(terms);
    }
}
