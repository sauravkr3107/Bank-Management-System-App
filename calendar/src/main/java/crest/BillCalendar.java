package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class BillCalendar {
    public static void main(String[] args) { SpringApplication.run(BillCalendar.class,args); }
    private final byte[] bearer;
    BillCalendar(@Value("${CALENDAR_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated calendar key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }
    record Schedule(UUID id,String label,int day,LocalDate start) {}
    private static final DateTimeFormatter UTC=DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    @PostMapping("/events")
    ResponseEntity<byte[]> events(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody Schedule s) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(s.id==null || s.start==null || s.start.getYear()<1900 || s.start.getYear()>9997 ||
           s.day<1 || s.day>31 || s.label==null || s.label.isBlank() || s.label.length()>48 ||
           s.label.chars().anyMatch(Character::isISOControl)) return ResponseEntity.badRequest().build();
        String label=s.label.replace("\\","\\\\").replace(",","\\,").replace(";","\\;");
        String stamp=UTC.format(Instant.now());
        var text=new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Crest Bank//Bills//EN\r\n");
        var month=YearMonth.from(s.start);
        for(int count=0;count<12;month=month.plusMonths(1)) {
            var date=month.atDay(Math.min(s.day,month.lengthOfMonth()));
            if(date.isBefore(s.start)) continue;
            String day=date.format(DateTimeFormatter.BASIC_ISO_DATE);
            text.append("BEGIN:VEVENT\r\nUID:").append(s.id).append('-').append(day).append("@crest.test\r\n")
                .append("DTSTAMP:").append(stamp).append("\r\nDTSTART;VALUE=DATE:").append(day).append("\r\n");
            // Fold by UTF-8 octets without splitting a character.
            int width=0;
            for(int cp:("SUMMARY:Bill due: "+label).codePoints().toArray()) {
                int n=cp<128?1:cp<2048?2:cp<65536?3:4;
                if(width+n>75) { text.append("\r\n ");width=1; }
                text.appendCodePoint(cp);width+=n;
            }
            text.append("\r\nBEGIN:VALARM\r\nACTION:DISPLAY\r\nDESCRIPTION:Bill due tomorrow\r\n")
                .append("TRIGGER:-PT15H\r\nEND:VALARM\r\nEND:VEVENT\r\n");
            count++;
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8"))
            .body(text.append("END:VCALENDAR\r\n").toString().getBytes(StandardCharsets.UTF_8));
    }
}
