package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Support {
    public static void main(String[] args) { SpringApplication.run(Support.class,args); }
    private final byte[] bearer;
    Support(@Value("${SUPPORT_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated support key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    enum Topic { SECURITY, PAYMENT, LOAN, DEPOSIT, OTHER }
    record Request(Topic topic,Instant opened) {}
    record Route(String team,LocalDate due) {}

    @PostMapping("/route")
    ResponseEntity<Route> route(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Request request) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(request.topic==null || request.opened==null) return ResponseEntity.badRequest().build();
        var day=request.opened.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate();
        Route route=switch(request.topic) {
            case SECURITY -> new Route("Account security",day);
            case PAYMENT -> new Route("Payment operations",afterWeekdays(day,1));
            case LOAN -> new Route("Lending",afterWeekdays(day,2));
            case DEPOSIT -> new Route("Savings",afterWeekdays(day,2));
            case OTHER -> new Route("Customer care",afterWeekdays(day,3));
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(route);
    }
    private static LocalDate afterWeekdays(LocalDate day,int count) {
        while(count>0) {
            day=day.plusDays(1);
            if(day.getDayOfWeek().getValue()<=5) count--;
        }
        return day;
    }
}
