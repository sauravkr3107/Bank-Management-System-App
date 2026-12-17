package crest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NettingTest {
    String key="n".repeat(32);
    Netting service=new Netting(key);
    @Test void everySuggestedRepaymentReducesDebtAndClosesTheGroup() {
        long[] amounts={-120,-130,100,150,0};
        var steps=service.settle("Bearer "+key,null,amounts).getBody();
        assertEquals(3,steps.size());
        for(var step:steps) {
            assertTrue(step.amount()>0 && amounts[step.debtor()]<0 && amounts[step.creditor()]>0);
            amounts[step.debtor()]+=step.amount();
            amounts[step.creditor()]-=step.amount();
        }
        assertArrayEquals(new long[5],amounts);
        assertTrue(service.settle("Bearer "+key,null,amounts).getBody().isEmpty());
    }
    @Test void rejectsUnbalancedTotalsAndDirectCalls() {
        long[] data={1,-2};
        assertEquals(403,service.settle("",null,data).getStatusCode().value());
        assertEquals(403,service.settle("Bearer "+key,"http://localhost",data).getStatusCode().value());
        assertEquals(400,service.settle("Bearer "+key,null,data).getStatusCode().value());
    }
}
