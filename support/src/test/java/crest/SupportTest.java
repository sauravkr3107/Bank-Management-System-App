package crest;

import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SupportTest {
    String key="s".repeat(32);
    Support service=new Support(key);
    Instant friday=Instant.parse("2026-12-17T18:30:00Z");
    @Test void usesIstAndSkipsWeekendsExceptForSecurity() {
        var security=new Support.Request(Support.Topic.SECURITY,friday);
        assertEquals(new Support.Route("Account security",LocalDate.of(2026,12,18)),
            service.route("Bearer "+key,null,security).getBody());
        var payment=new Support.Request(Support.Topic.PAYMENT,friday);
        assertEquals(new Support.Route("Payment operations",LocalDate.of(2026,12,21)),
            service.route("Bearer "+key,null,payment).getBody());
    }
    @Test void rejectsBrowserAndMissingCredentials() {
        var input=new Support.Request(Support.Topic.LOAN,friday);
        assertEquals(403,service.route("",null,input).getStatusCode().value());
        assertEquals(403,service.route("Bearer "+key,"http://localhost",input).getStatusCode().value());
    }
}
