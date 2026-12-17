package crest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AssistantTest {
    @Test void slowModelReturnsBothPassagesAndDoesNotStartAnotherInference() {
        var release=new java.util.concurrent.CountDownLatch(1);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var slow=new Assistant("a".repeat(32),"b".repeat(32),"test") {
            @Override Result retrieve(String question) { return new Result("One: First\nTwo: Second","",false); }
            @Override String choose(String context,String question) {
                calls.incrementAndGet();
                try { release.await(10,java.util.concurrent.TimeUnit.SECONDS); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); }
                return "\"A\"";
            }
        };
        try {
            assertTimeout(java.time.Duration.ofSeconds(4),()->{
                for(int i=0;i<2;i++)
                    assertEquals("Guide · One\nFirst\n\nGuide · Two\nSecond",slow.answer("Question",true));
            });
            assertEquals(1,calls.get());
        } finally { release.countDown(); }
    }
    private final String key="x".repeat(32);
    private final Assistant service=new Assistant(key,"g".repeat(32),"test"){
        @Override Result retrieve(String question) {
            return new Result("Transfer limits: ₹10,000","Guide · Transfer limits\n₹10,000",true);
        }
    };

    @Test void directAnswersSkipOllama() {
        assertEquals("Guide · Transfer limits\n₹10,000",service.answer("Transfer limits",true));
        assertEquals("Transfer limits: ₹10,000",service.answer("Transfer limits",false));
    }

    @Test void modelMaySelectButNeverRewriteBankPolicy() {
        String context="Goal: Funds stay available.\nTransfer: ₹10,000 maximum.";
        assertEquals("Guide · Transfer\n₹10,000 maximum.",Assistant.selected(context,"\"B\""));
        assertEquals(context,Assistant.selected(context,"\"A\" Your funds will be locked."));
        assertEquals(context,Assistant.selected(context,"Your funds will be locked."));
        assertTrue(Assistant.selected(context,"\"BOTH\"").contains("Funds stay available."));
    }

    @Test void toolRequiresServiceAuthAndRejectsBrowserOrigins() throws Exception {
        var request=new ObjectMapper().readTree("""
            {"jsonrpc":"2.0","method":"tools/call","id":2,"params":{"name":"search_guide","arguments":{"question":"transfer limits"}}}
            """);
        assertEquals(403,service.rpc("",null,request).getStatusCode().value());
        assertEquals(403,service.rpc("Bearer "+key,"https://example.com",request).getStatusCode().value());
        assertTrue(service.rpc("Bearer "+key,null,request).getBody().toString().contains("₹10,000"));
    }
}
