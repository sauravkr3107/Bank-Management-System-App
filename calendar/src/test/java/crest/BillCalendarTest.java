package crest;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BillCalendarTest {
    String key="c".repeat(32);
    BillCalendar service=new BillCalendar(key);
    @Test void skipsPastDatesAndReturnsToThe31stAfterFebruary() {
        var input=new BillCalendar.Schedule(UUID.randomUUID(),"क".repeat(40)+",A;B",31,LocalDate.of(2024,2,1));
        var file=new String(service.events("Bearer "+key,null,input).getBody(),StandardCharsets.UTF_8);
        assertEquals(12,file.lines().filter(s->s.equals("BEGIN:VEVENT")).count());
        assertTrue(file.contains("DTSTART;VALUE=DATE:20240229"));
        assertTrue(file.contains("DTSTART;VALUE=DATE:20240331"));
        assertTrue(file.contains("DTSTART;VALUE=DATE:20250131"));
        assertTrue(file.lines().allMatch(s->s.getBytes(StandardCharsets.UTF_8).length<=75));
        assertTrue(file.replace("\r\n ","").contains("क".repeat(40)+"\\,A\\;B"));
    }
    @Test void rejectsExtraCalendarFieldsAndDirectCalls() {
        var input=new BillCalendar.Schedule(UUID.randomUUID(),"Rent\r\nEND:VEVENT",1,LocalDate.now());
        assertEquals(403,service.events("",null,input).getStatusCode().value());
        assertEquals(403,service.events("Bearer "+key,"http://localhost",input).getStatusCode().value());
        assertEquals(400,service.events("Bearer "+key,null,input).getStatusCode().value());
    }
}
