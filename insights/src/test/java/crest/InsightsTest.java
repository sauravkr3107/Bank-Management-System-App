package crest;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InsightsTest {
    private final String key="k".repeat(32);
    private final Insights service=new Insights(key);

    @Test void leapFebruaryUsesActualDaysAndRoundsOnlyAtTheEnd() {
        var spending=new Insights.Spending(LocalDate.of(2028,2,10),1005,1500,3000);
        var result=service.forecast("Bearer "+key,null,spending).getBody();
        assertEquals(new Insights.Forecast(2915,-495,1995L,99L),result);
    }

    @Test void lastDayDistinguishesNoBudgetFromOverspending() {
        var day=LocalDate.of(2026,4,30);
        assertEquals(new Insights.Forecast(500,500,null,null),
            service.forecast("Bearer "+key,null,new Insights.Spending(day,500,0,0)).getBody());
        assertEquals(new Insights.Forecast(500,500,-200L,0L),
            service.forecast("Bearer "+key,null,new Insights.Spending(day,500,0,300)).getBody());
    }

    @Test void rejectsInvalidTotalsAndDirectBrowserCalls() {
        var data=new Insights.Spending(LocalDate.now(),-1,0,0);
        assertEquals(403,service.forecast("",null,data).getStatusCode().value());
        assertEquals(403,service.forecast("Bearer "+key,"http://localhost",data).getStatusCode().value());
        assertEquals(400,service.forecast("Bearer "+key,null,data).getStatusCode().value());
    }
}
