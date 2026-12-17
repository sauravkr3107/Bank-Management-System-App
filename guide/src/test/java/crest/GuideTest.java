package crest;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuideTest {
    @Test void comparisonsRequireTwoDistinctTopics() {
        for(String question:java.util.List.of("Which is appropriate for monitoring my balance versus my savings goal?",
            "Savings goal vs account balance","Compare account balance and savings goal")) {
            var result=Guide.retrieve(question);
            assertTrue(result.direct(),question);
            assertTrue(result.source().contains("Guide · Savings goal"));
            assertTrue(result.source().contains("Guide · Account balance and history"));
        }
        assertFalse(Guide.retrieve("Compare deposit returns").source().contains("\n\nGuide"));
    }
    @Test void newWorkflowsUseSpecificAnswersWithoutModelGeneration() {
        var goal=Guide.retrieve("Explain briefly whether a savings goal locks my funds.");
        assertTrue(goal.direct() && goal.source().contains("never locks funds"));
        for(var query:java.util.Map.of(
            "How do I split a bill?","Split expenses",
            "How do I download a PDF receipt?","Transaction receipts",
            "How can I add a bill reminder?","Monthly bill reminders",
            "How do I contact support?","Support cases",
            "How do I set a monthly budget?","Monthly budget",
            "How do I cancel a payment request?","Payment requests",
            "Compare deposit returns","Compare deposit returns").entrySet()){
            var result=Guide.retrieve(query.getKey());
            assertTrue(result.direct() && result.source().startsWith("Guide · "+query.getValue()+"\n"),query.getKey());
        }
    }
    @Test void commonQuestionsReturnGuideWithoutGeneration() {
        for(var query:java.util.Map.of(
            "How do I freeze my debit card?","Virtual debit card",
            "What are my transfer limits?","Transfer limits",
            "How can I download my PDF statement?","Monthly statements",
            "How do I sign out other devices?","Sign out other devices",
            "FD or RD","Fixed and recurring deposits",
            "How do I reset my PIN?","Forgot PIN",
            "How do I set up MFA?","Two-step sign-in",
            "UPI payments","UPI payments").entrySet()){
            var result=Guide.retrieve(query.getKey());
            assertTrue(result.direct() && result.source().startsWith("Guide · "+query.getValue()+"\n"),query.getKey());
        }
        assertTrue(Guide.search("spin").isEmpty());
    }
    @Test void searchSelectsRelevantGuide() {
        assertEquals("Forgot PIN",Guide.search("How can I reset my PIN?").getFirst().title());
        assertEquals("Transfer limits",Guide.search("What are my transfer limits?").getFirst().title());
        assertTrue(Guide.search("zoology").isEmpty());
        for(String question:new String[]{"How do I set a savings goal?","View my security history","View EMI repayment schedule"})
            assertTrue(Guide.retrieve(question).direct(),question);
    }
    @Test void toolRequiresServiceAuthAndRejectsBrowserOrigins() throws Exception {
        String key="x".repeat(32);
        var service=new Guide(key);
        assertEquals(403,service.lookup("",null,"transfer limits").getStatusCode().value());
        assertEquals(403,service.lookup("Bearer "+key,"https://example.com","transfer limits").getStatusCode().value());
        assertTrue(service.lookup("Bearer "+key,null,"transfer limits").getBody().context().contains("₹10,000"));
    }
}
