package crest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplitTest {
    String key="s".repeat(32);
    Split service=new Split(key);
    @Test void conservesPaiseWithTiesFractionsAndExclusions() {
        assertArrayEquals(new long[]{3334,3333,3333},service.allocate("Bearer "+key,null,
            new Split.Expense(10000,new int[]{1,1,1})).getBody());
        assertArrayEquals(new long[]{0,1,0},service.allocate("Bearer "+key,null,
            new Split.Expense(1,new int[]{1,2,0})).getBody());
    }
    @Test void rejectsMissingKeyBrowserAndEmptyAllocation() {
        var data=new Split.Expense(100,new int[]{0,0});
        assertEquals(403,service.allocate("",null,data).getStatusCode().value());
        assertEquals(403,service.allocate("Bearer "+key,"http://localhost",data).getStatusCode().value());
        assertEquals(400,service.allocate("Bearer "+key,null,data).getStatusCode().value());
    }
}
