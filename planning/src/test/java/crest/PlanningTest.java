package crest;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class PlanningTest {
    private final String key="test-planning-key-0000000000000000";
    private final Planning service=new Planning(key);

    @Test void principalReconcilesEvenAtRoundingAndTermLimits() {
        for(int rate:new int[]{0,1,900,12000}) for(long amount:new long[]{100,50000000,10000000000L}) {
            var rows=service.schedule("Bearer "+key,null,amount,rate,480);
            assertEquals(480,rows.size());
            long balance=amount;
            for(var row:rows) {
                assertTrue(row.principal()>=0 && row.interest()>=0);
                if(rate==0) assertEquals(0,row.interest());
                balance-=row.principal();
                assertEquals(balance,row.balance());
            }
            assertEquals(0,balance);
        }
    }

    @Test void monthlyInterestUsesOutstandingPrincipal() {
        var rows=service.schedule("Bearer "+key,null,1000000,1200,2);
        assertEquals(10000,rows.getFirst().interest());
        assertEquals(497512,rows.getFirst().principal());
        assertEquals(5025,rows.getLast().interest());
    }

    @Test void rejectsBrowserRequestsWrongCredentialsAndOversizedTerms() {
        assertEquals(403,assertThrows(ResponseStatusException.class,
            ()->service.schedule("Bearer "+key,"http://localhost",100,0,12)).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,
            ()->service.schedule("",null,100,0,12)).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,
            ()->service.schedule("Bearer "+key,null,100,0,481)).getStatusCode().value());
    }
}
