package crest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Explicitly run with -Dtest=DesktopIT against the running local demo. */
class DesktopIT {
    private static final URI BANK=URI.create("http://127.0.0.1:8097");
    private final ObjectMapper mapper=new ObjectMapper();
    private String token;

    private HttpResponse<byte[]> request(HttpClient client,String path,String form,int expected) throws Exception {
        var builder=HttpRequest.newBuilder(BANK.resolve(path)).timeout(Duration.ofSeconds(55));
        if(path.equals("/login") || path.equals("/logout")) builder.header("Accept","application/json");
        if(form!=null) builder.header("X-CSRF-TOKEN",token)
            .header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form));
        var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(expected,response.statusCode(),path);
        return response;
    }

    private JsonNode session(HttpClient client) throws Exception {
        var config=mapper.readTree(request(client,"/api/csrf",null,200).body());
        assertTrue(config.path("local").asBoolean(),"Run only against the local demo");
        token=config.required("token").asText();
        return config;
    }

    @Test void triageLabelsOnlyPendingAlertsWithoutPostingPayments() throws Exception {
        var props=new java.util.Properties();
        try(var stream=java.nio.file.Files.newInputStream(java.nio.file.Path.of("../.local/triage.properties"))) {
            props.load(stream);
        }
        var client=new AlertPriority(props.getProperty("TRIAGE_KEY"));
        var now=Instant.now();
        var reviewed=new Wallet.Alert(java.util.UUID.randomUUID(),now,"a","b","UPI",100,"","Done","admin",now,0);
        var pending=new Wallet.Alert(java.util.UUID.randomUUID(),now,"a","b","UPI",500000,"",null,null,null,3);
        var result=client.annotate(java.util.List.of(reviewed,pending));
        assertNull(result.getFirst().priority());
        assertEquals("High",result.getLast().priority());
    }

    @Test void calendarExportsTwelveUpcomingDates() throws Exception {
        var props=new java.util.Properties();
        try(var stream=java.nio.file.Files.newInputStream(java.nio.file.Path.of("../.local/calendar.properties"))) {
            props.load(stream);
        }
        try(var client=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:8095/events"))
                .timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+props.getProperty("CALENDAR_KEY"))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString("""
                    {"id":"00000000-0000-0000-0000-000000000001","label":"Rent","day":10,"start":"2026-12-11"}
                    """)).build();
            var response=client.send(req,HttpResponse.BodyHandlers.ofString());
            assertEquals(200,response.statusCode());
            assertEquals(12,response.body().lines().filter(s->s.startsWith("DTSTART")).count());
            assertTrue(response.body().contains("DTSTART;VALUE=DATE:20270110"));
            assertFalse(response.body().contains("DTSTART;VALUE=DATE:20261210"));
        }
    }

    @Test void supportRoutesPaymentQuestionsWithoutCustomerData() throws Exception {
        var props=new java.util.Properties();
        try(var stream=java.nio.file.Files.newInputStream(java.nio.file.Path.of("../.local/support.properties"))) {
            props.load(stream);
        }
        var client=new SupportController(null,null,null,null,null,null,props.getProperty("SUPPORT_KEY"));
        assertEquals(new SupportController.Route("Payment operations",LocalDate.of(2026,12,21)),
            client.route(SupportController.Topic.PAYMENT,Instant.parse("2026-12-18T12:00:00Z")));
    }

    @Test void weightedSharesAndNettingWorkTogether() throws Exception {
        var props=new java.util.Properties();
        for(String name:new String[]{"split","netting"}) {
            try(var stream=java.nio.file.Files.newInputStream(java.nio.file.Path.of("../.local/"+name+".properties"))) {
                props.load(stream);
            }
        }
        var client=new GroupController(null,null,props.getProperty("SPLIT_KEY"),props.getProperty("NETTING_KEY"));
        var shares=client.allocate(10001,new int[]{1,2,1});
        assertArrayEquals(new long[]{2500,5001,2500},shares);
        var steps=client.steps(new long[]{10001-shares[0],-shares[1],-shares[2]});
        assertArrayEquals(new GroupController.Step[]{new GroupController.Step(1,0,5001),new GroupController.Step(2,0,2500)},steps);
    }

    @Test void demoServicesWorkTogether() throws Exception {
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .cookieHandler(new CookieManager()).proxy(HttpClient.Builder.NO_PROXY).build()) {
            request(client,"/api/account",null,401);
            session(client);
            var login=request(client,"/login","username=saurav%40crest.test&password=CrestDemo%212026",200);
            try {
                var auth=mapper.readTree(login.body());
                token=auth.required("token").asText();
                assertTrue(login.headers().allValues("Set-Cookie").stream()
                    .anyMatch(c->c.startsWith("CRESTSESSION=") && c.contains("HttpOnly") && c.contains("SameSite=Lax")));
                assertTrue(auth.path("signedIn").asBoolean(),"Expected the default demo login without MFA");
                var account=mapper.readTree(request(client,"/api/account",null,200).body());
                assertEquals("Saurav Kumar",account.at("/owner/name").asText());
                assertTrue(mapper.readTree(request(client,"/api/groups",null,200).body()).isArray());
                assertTrue(mapper.readTree(request(client,"/api/support",null,200).body()).isArray());
                assertTrue(mapper.readTree(request(client,"/api/bills",null,200).body()).required("items").isArray());
                var quote=mapper.readTree(request(client,"/api/quotes","kind=RD&amount=10000",200).body());
                assertEquals(5,quote.required("terms").size());
                assertEquals(360000,quote.at("/terms/4/principal").asLong());
                assertTrue(quote.at("/terms/4/interest").asLong()>0);
                var overview=mapper.readTree(request(client,"/api/overview",null,200).body());
                for(String field:new String[]{"owner","balancePaise","cashFlow","unread"})
                    assertEquals(account.required(field),overview.required(field));
                assertEquals(Math.min(5,account.required("entries").size()),overview.required("entries").size());
                for(int i=0;i<overview.get("entries").size();i++)
                    assertEquals(account.get("entries").get(i),overview.get("entries").get(i));
                assertEquals(mapper.readTree(request(client,"/api/goal",null,200).body()),overview.required("goal"));
                var ref=overview.at("/entries/0/id").asText();
                var receipt=request(client,"/api/receipts/"+ref,"",200);
                assertEquals("application/pdf",receipt.headers().firstValue("Content-Type").orElseThrow());
                var bytes=receipt.body();
                var sha=java.security.MessageDigest.getInstance("SHA-256");
                String verify="/api/receipts/verify";
                var valid=mapper.readTree(request(client,verify,"digest="+HexFormat.of().formatHex(sha.digest(bytes)),200).body());
                assertEquals(ref,valid.required("reference").asText());
                bytes[0]^=1;
                var changed=mapper.readTree(request(client,verify,"digest="+HexFormat.of().formatHex(sha.digest(bytes)),200).body());
                assertFalse(changed.required("matched").asBoolean());
                assertTrue(mapper.readTree(request(client,"/api/requests",null,200).body()).isArray());
                var budget=mapper.readTree(request(client,"/api/budget",null,200).body());
                assertTrue(budget.at("/forecast/projected").isIntegralNumber());
                assertTrue(budget.at("/forecast/projected").longValue()>=budget.at("/spending/spent").longValue());
                var history=mapper.readTree(request(client,"/api/sessions/history",null,200).body());
                assertEquals("Password sign-in",history.get(0).required("action").asText());
                assertEquals(6,account.required("cashFlow").size());
                String unknown=java.util.UUID.randomUUID().toString();
                for(String product:new String[]{"loans","deposits","beneficiaries"}) {
                    request(client,"/api/"+product+"/"+unknown+"/history",null,404);
                }
                request(client,"/api/admin/history?account="+unknown,null,403);
                request(client,"/api/admin/customers",null,403);
                var schedule=mapper.readTree(request(client,"/api/planning/schedule",
                    "paise=1000000&basisPoints=1200&months=2",200).body());
                assertEquals(2,schedule.size());
                assertEquals(10000,schedule.get(0).required("interest").asLong());
                assertEquals(0,schedule.get(1).required("balance").asLong());
                var chat=request(client,"/api/chat","question=What+are+the+transfer+limits%3F",200);
                assertTrue(mapper.readTree(chat.body()).required("answer").asText().contains("₹10,000"));
                var goal=request(client,"/api/chat","question=How+do+I+set+a+savings+goal%3F",200);
                assertTrue(mapper.readTree(goal.body()).required("answer").asText().startsWith("Guide · Savings goal"));
                var funds=request(client,"/api/chat","question=Explain+briefly+whether+a+savings+goal+locks+my+funds.",200);
                assertTrue(mapper.readTree(funds.body()).required("answer").asText().contains("never locks funds"));
                long start=System.nanoTime();
                var comparison=request(client,"/api/chat",
                    "question=Which+is+appropriate+for+monitoring+my+balance+versus+my+savings+goal%3F",200);
                long elapsed=Duration.ofNanos(System.nanoTime()-start).toMillis();
                var answer=mapper.readTree(comparison.body()).required("answer").asText();
                assertTrue(answer.contains("Guide · Savings goal") && answer.contains("Guide · Account balance and history"));
                System.out.println("Balance and goal comparison: "+elapsed+" ms");
                var split=request(client,"/api/chat","question=How+do+I+split+a+bill%3F",200);
                assertTrue(mapper.readTree(split.body()).required("answer").asText().startsWith("Guide · Split expenses"));
                String month=YearMonth.now(ZoneId.of("Asia/Kolkata")).toString();
                for(String format:new String[]{"pdf","xls"}) {
                    var file=request(client,"/api/statements/"+format+"?month="+month,null,200);
                    assertTrue(file.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
                    assertTrue(file.headers().firstValue("Content-Disposition").orElse("").contains("Crest-"+month+"."+format));
                    assertEquals(format.equals("pdf")?"25504446":"d0cf11e0",HexFormat.of().formatHex(file.body(),0,4));
                }
            } finally {
                request(client,"/logout","",204);
                request(client,"/api/overview",null,401);
            }
            request(client,"/api/account",null,401);
        }
    }
}
