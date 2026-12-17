package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Insights {
    public static void main(String[] args) { SpringApplication.run(Insights.class,args); }
    private final byte[] bearer;
    Insights(@Value("${INSIGHTS_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated insights key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }

    record Spending(LocalDate day,long spent,long previous,long budget) {}
    record Forecast(long projected,long change,Long remaining,Long daily) {}

    @PostMapping("/forecast")
    ResponseEntity<Forecast> forecast(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Spending data) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(data.day==null || data.spent<0 || data.spent>Long.MAX_VALUE/32 || data.previous<0 ||
            data.budget<0 || data.budget>10_000_000_000L) return ResponseEntity.badRequest().build();
        int elapsed=data.day.getDayOfMonth(),days=data.day.lengthOfMonth();
        long projected=(data.spent*days+elapsed/2)/elapsed;
        Long remaining=data.budget==0?null:data.budget-data.spent;
        Long daily=remaining==null?null:Math.max(remaining,0)/(days-elapsed+1);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new Forecast(projected,data.spent-data.previous,remaining,daily));
    }
}
