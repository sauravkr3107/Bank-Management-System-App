package crest;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TriageTest {
    private final String key="t".repeat(32);
    private final Triage service=new Triage(key);
    private final List<Triage.Signals> batch=List.of(new Triage.Signals(499999,3,false),
        new Triage.Signals(500000,1,false),new Triage.Signals(500000,3,false),
        new Triage.Signals(100,3,true),new Triage.Signals(1,5,false));

    @Test void combinesUrgencyAndPaymentSignalsInInputOrder() {
        assertEquals(List.of("Standard","Medium","High","High","High"),
            service.prioritize("Bearer "+key,null,batch).getBody());
    }
    @Test void rejectsBrowserOriginsBadKeysAndOversizedBatches() {
        assertEquals(403,service.prioritize("Bearer "+key,"http://localhost",batch).getStatusCode().value());
        assertEquals(403,service.prioritize("",null,batch).getStatusCode().value());
        assertEquals(400,service.prioritize("Bearer "+key,null,Collections.nCopies(21,batch.getFirst())).getStatusCode().value());
    }
}
