package crest;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QuotesTest {
    final String key="q".repeat(32);
    final Quotes quotes=new Quotes(key);
    final LocalDate day=LocalDate.of(2024,1,31);
    @Test void leapYearAndMonthlyDatesStayAnchoredToOpeningDay() {
        var rd=new Quotes.Input(day,"RD",36500,600);
        var result=quotes.compare("Bearer "+key,null,rd).getBody();
        assertEquals(5,result.size());
        // Jan 31, Feb 29 and Mar 31 earn for 90 + 61 + 30 days.
        assertEquals(new Quotes.Term(3,LocalDate.of(2024,4,30),109500,1086),result.getFirst());
        var fd=new Quotes.Input(day,"FD",100000,650);
        assertEquals(6518,quotes.compare("Bearer "+key,null,fd).getBody().get(2).interest());
    }
    @Test void rejectsBadAmountsAndUnauthorizedRequests() {
        var input=new Quotes.Input(day,"FD",9999,650);
        assertEquals(400,quotes.compare("Bearer "+key,null,input).getStatusCode().value());
        assertEquals(403,quotes.compare("",null,input).getStatusCode().value());
        assertEquals(403,quotes.compare("Bearer "+key,"http://localhost",input).getStatusCode().value());
    }
}
