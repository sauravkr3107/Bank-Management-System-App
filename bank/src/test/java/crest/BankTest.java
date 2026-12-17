package crest;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static crest.Customers.Purpose.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@ActiveProfiles({"local","google"})
@EnabledIfSystemProperty(named="bank.integration",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BankTest {
    static final String schema="test_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry props) throws Exception {
        GoogleStub.configure(props);
        var local=new Properties();
        try(var input=Files.newInputStream(Path.of("../.local/bank.properties"))){local.load(input);}
        props.add("spring.datasource.url",()->"jdbc:postgresql://127.0.0.1:55439/crest?currentSchema="+schema);
        props.add("spring.datasource.password",()->local.getProperty("DB_PASSWORD"));
        props.add("spring.datasource.username",()->"crest");
        props.add("spring.flyway.schemas",()->schema);
        props.add("REPORTS_KEY",()->"test-only-reports-key-00000000000000");
        props.add("PLANNING_KEY",()->"test-only-planning-key-00000000000000");
        props.add("INSIGHTS_KEY",()->"test-only-insights-key-00000000000000");
        props.add("TRIAGE_KEY",()->"test-only-triage-key-000000000000000");
        props.add("RECEIPTS_KEY",()->"test-only-receipts-key-00000000000000");
        props.add("QUOTES_KEY",()->"test-only-quotes-key-00000000000000000");
        props.add("CALENDAR_KEY",()->"test-only-calendar-key-00000000000000");
        props.add("SUPPORT_KEY",()->"test-only-support-key-000000000000000");
        props.add("SPLIT_KEY",()->"test-only-split-key-00000000000000000");
        props.add("NETTING_KEY",()->"test-only-netting-key-000000000000000");
    }
    @Autowired JdbcTemplate db;
    @Autowired Ledger ledger;
    @Autowired Customers customers;
    @Autowired Administration admin;
    @Autowired CustomerTools tools;
    @Autowired Savings savings;
    @Autowired Loans loans;
    @Autowired Kyc kyc;
    @Autowired Wallet wallet;
    @Autowired Inbox inbox;
    @Autowired ActivitySearch search;
    @Autowired ProductHistory history;
    @Autowired BudgetController budget;
    @Autowired RequestController requests;
    @Autowired NoteController notes;
    @Autowired Authenticator mfa;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper mapper;
    @org.springframework.test.context.bean.override.convention.TestBean(name="encoder")
    BCryptPasswordEncoder encoder;
    static BCryptPasswordEncoder encoder() { return new BCryptPasswordEncoder(4); }
    private static final Map<String,String> codes=new ConcurrentHashMap<>();
    @org.springframework.test.context.bean.override.convention.TestBean
    CodeDelivery delivery;
    static CodeDelivery delivery() {
        return (address,purpose,token)->codes.put(address+" "+purpose,token);
    }

    @AfterAll void cleanup(){GoogleStub.server.stop(0);db.execute("drop schema "+schema+" cascade");}

    @Test void oidcCallbackChecksStateAndUsesSignedClaimsWithoutUserInfo() throws Exception {
        var callback="/login/oauth2/code/google";
        mvc.perform(get(callback).param("state","unknown").param("code","test"))
            .andExpect(redirectedUrl("/?error=session"));
        for(String code:List.of("reject","success")) {
            var session=new MockHttpSession();
            var redirect=mvc.perform(get("/oauth2/authorization/google").session(session))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
            var params=org.springframework.web.util.UriComponentsBuilder.fromUriString(redirect).build().getQueryParams();
            GoogleStub.nonce=params.getFirst("nonce");
            assertNotNull(GoogleStub.nonce);
            var state=java.net.URLDecoder.decode(params.getFirst("state"),java.nio.charset.StandardCharsets.UTF_8);
            var result=mvc.perform(get(callback).session(session).param("state",state).param("code",code));
            if(code.equals("reject")) {
                result.andExpect(redirectedUrl("/?error=client"));
                assertNull(session.getAttribute("identity"));
            } else {
                result.andExpect(redirectedUrl("/"));
                assertEquals("callback@example.test",customers.current(session).email());
                mvc.perform(get("/api/overview").session(session)).andExpect(status().isOk());
            }
        }
    }

    private static org.springframework.security.oauth2.core.oidc.user.OidcUser googleUser(
            String subject,String email,boolean verified) {
        var token=org.springframework.security.oauth2.core.oidc.OidcIdToken.withTokenValue("test")
            .subject(subject).claim("email_verified",verified);
        if (email!=null) token.claim("email",email);
        return new org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser(
            List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER")),token.build());
    }

    @Test void googleRequiresVerifiedEmailAndNeverLinksByEmailAlone() {
        String email="oidc@example.test";
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("one",null,true)));
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("one",email,false)));
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("one","admin@crest.test",true)));
        var identity=customers.google(googleUser("one",email,true));
        assertEquals(identity,customers.google(googleUser("one",email,true)));
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("two",email,true)));
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("one","other@example.test",true)));
        db.update("update customer set suspended=true where email=?",email);
        assertThrows(ResponseStatusException.class,()->customers.google(googleUser("one",email,true)));
    }

    @Test void failedMailDeliveryRevokesOnlyTheUndeliveredCode() {
        var service=new Customers(db,encoder,(address,purpose,code)->{throw new CodeDelivery.Unavailable();});
        var failure=assertThrows(ResponseStatusException.class,()->service.request("delivery@example.test",PASSWORD));
        assertEquals(503,failure.getStatusCode().value());
        assertEquals(0,db.queryForObject("select count(*) from challenge where email='delivery@example.test'",Integer.class));
    }

    private MockHttpSession session(String email) {
        var session=new MockHttpSession();
        session.setAttribute("identity",customers.login(email).getUsername());
        return session;
    }

    @Test void inboxIsPrivateAndPaymentRetriesDoNotDuplicateNotices() {
        UUID id=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'inbox@example.test','Inbox',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,id);
        var owner=session("inbox@example.test");
        var teller=customers.current(session("teller@crest.test"));
        var deposit=new Ledger.Transfer(UUID.randomUUID(),"inbox@example.test",BigDecimal.valueOf(125),"INBOX-001","615842");
        ledger.execute(teller,deposit,Ledger.Operation.DEPOSIT);
        ledger.execute(teller,deposit,Ledger.Operation.DEPOSIT);
        var messages=inbox.list(owner,0);
        assertEquals(1,messages.unread());
        var entry=messages.items().getFirst();
        assertEquals(12500L,entry.paise());
        inbox.read(session("maya@crest.test"),entry.id(),false);
        assertEquals(1,inbox.count(owner).unread());
        assertThrows(ResponseStatusException.class,()->ledger.send(customers.current(owner),
            new Ledger.Transfer(UUID.randomUUID(),"maya@crest.test",BigDecimal.valueOf(200),"Too much","483920")));
        assertEquals(1,inbox.count(owner).unread());
        wallet.card(customers.current(owner),new Wallet.Settings(BigDecimal.TEN,false,"483920"));
        assertEquals(1,inbox.read(owner,entry.id(),true).unread());
        var card=inbox.list(owner,0).items().getFirst();
        assertEquals("Virtual card updated",card.title());
        assertEquals(0,inbox.read(owner,card.id(),false).unread());
    }

    @Test void walletEnforcesCardControlsAndLogsHighValueAndRapidPayments() {
        UUID id=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'wallet@example.test','Wallet',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,id);
        db.update("""
            insert into payment(id,sender,recipient,cents,memo)
            select ?,account,?,600000,'Opening' from customer where email='studio@crest.test'
            """,UUID.randomUUID(),id);
        var member=customers.current(session("wallet@example.test"));
        var admin=customers.current(session("admin@crest.test"));
        String pin="483920";
        assertThrows(ResponseStatusException.class,()->wallet.register(member,"maya",pin));
        assertEquals("wallet@crest",wallet.register(member,"wallet",pin).address());
        var upi=new Ledger.Transfer(UUID.randomUUID(),"maya@crest",BigDecimal.valueOf(5000),"Test",pin);
        ledger.execute(member,upi,Ledger.Operation.UPI);
        ledger.execute(member,upi,Ledger.Operation.UPI);
        assertEquals(100000,ledger.statement(member,0).balancePaise());
        var purchase=new Ledger.Transfer(UUID.randomUUID(),"market@crest.test",BigDecimal.TEN,"Shop",pin);
        var limit=BigDecimal.valueOf(15);
        var frozen=wallet.card(member,new Wallet.Settings(limit,true,pin));
        assertThrows(ResponseStatusException.class,()->ledger.execute(member,purchase,Ledger.Operation.CARD));
        assertEquals(frozen.suffix(),wallet.card(member,new Wallet.Settings(limit,false,pin)).suffix());
        ledger.execute(member,purchase,Ledger.Operation.CARD);
        var second=new Ledger.Transfer(UUID.randomUUID(),purchase.recipient(),BigDecimal.TEN,"Shop",pin);
        assertThrows(ResponseStatusException.class,()->ledger.execute(member,second,Ledger.Operation.CARD));
        assertEquals(1000,wallet.details(member).spent());
        var small=new Ledger.Transfer(UUID.randomUUID(),"maya@crest",BigDecimal.ONE,"Test",pin);
        ledger.execute(member,small,Ledger.Operation.UPI);
        assertEquals(98900,ledger.statement(member,0).balancePaise());
        assertThrows(ResponseStatusException.class,()->wallet.alerts(member,0,Wallet.Status.ALL));
        var flagged=wallet.alerts(admin,0,Wallet.Status.OPEN).stream().filter(a->a.sender().equals(member.email())).toList();
        assertEquals(2,flagged.size());
        assertEquals(3,flagged.stream().filter(a->a.id().equals(small.id())).findFirst().orElseThrow().recent());
        var row=mapper.valueToTree(new AlertPriority.Row(flagged.getFirst(),"High"));
        assertEquals("High",row.path("priority").asText());
        assertEquals(flagged.getFirst().id().toString(),row.path("id").asText());
        var reviewer=session("admin@crest.test");
        var customer=session("wallet@example.test");
        assertThrows(ResponseStatusException.class,()->notes.add(customer,upi.id(),"Private note"));
        assertThrows(ResponseStatusException.class,()->notes.list(customer,upi.id(),0));
        notes.add(reviewer,upi.id(),"Awaiting confirmation");
        assertTrue(notes.list(reviewer,small.id(),0).isEmpty());
        assertEquals(admin.email(),notes.list(reviewer,upi.id(),0).getFirst().author());
        assertThrows(ResponseStatusException.class,()->wallet.resolve(member,upi.id(),"Not authorised"));
        wallet.resolve(admin,upi.id(),"Customer confirmed");
        assertThrows(ResponseStatusException.class,()->notes.add(reviewer,upi.id(),"Too late"));
        assertEquals("Awaiting confirmation",notes.list(reviewer,upi.id(),0).getFirst().note());
        assertFalse(wallet.alerts(admin,0,Wallet.Status.OPEN).stream().anyMatch(a->a.id().equals(upi.id())));
        var reviewed=wallet.alerts(admin,0,Wallet.Status.REVIEWED).stream().filter(a->a.id().equals(upi.id())).findFirst().orElseThrow();
        assertEquals(admin.email(),reviewed.reviewer());
        assertNotNull(reviewed.reviewed());
        assertThrows(ResponseStatusException.class,()->wallet.resolve(admin,upi.id(),"Repeated decision"));
    }

    @Test void simultaneousCardPurchasesShareOneDailyLimit() throws Exception {
        UUID account=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'cardrace@example.test','Card test',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,account);
        db.update("""
            insert into payment(id,sender,recipient,cents,memo)
            select ?,account,?,100000,'Opening' from customer where email='studio@crest.test'
            """,UUID.randomUUID(),account);
        var owner=customers.current(session("cardrace@example.test"));
        assertNull(wallet.details(owner).suffix());
        wallet.card(owner,new Wallet.Settings(BigDecimal.valueOf(100),false,"483920"));
        var gate=new CyclicBarrier(2);
        List<Future<Ledger.Transfer>> results=new ArrayList<>();
        try(var pool=Executors.newFixedThreadPool(2)) {
            for(String recipient:List.of("market@crest.test","metro@crest.test")) {
                results.add(pool.submit(()->{
                    var purchase=new Ledger.Transfer(UUID.randomUUID(),recipient,BigDecimal.valueOf(75),"Card test","483920");
                    gate.await(15,TimeUnit.SECONDS);
                    try { ledger.execute(owner,purchase,Ledger.Operation.CARD);return purchase; }
                    catch(ResponseStatusException ex) {
                        assertEquals(409,ex.getStatusCode().value());
                        assertTrue(ex.getReason().contains("daily limit"));
                        return null;
                    }
                }));
            }
        }
        var first=results.getFirst().get();
        var second=results.getLast().get();
        assertTrue((first==null)!=(second==null));
        var winner=first==null?second:first;
        assertEquals(winner.id(),ledger.execute(owner,winner,Ledger.Operation.CARD));
        assertEquals(7500,wallet.details(owner).spent());
        assertEquals(92500,ledger.statement(owner,0).balancePaise());
    }

    @Test void kycIsPrivateAndRejectedCustomersCanReapply() {
        var applicant=customers.current(session("market@crest.test"));
        var other=customers.current(session("maya@crest.test"));
        var staff=customers.current(session("admin@crest.test"));
        var id=kyc.submit(applicant);
        assertTrue(kyc.list(other,0).isEmpty());
        assertEquals(id,kyc.list(staff,0).getFirst().id());
        assertThrows(ResponseStatusException.class,()->kyc.submit(applicant));
        assertThrows(ResponseStatusException.class,()->kyc.decide(applicant,id,true,"Invalid approval"));
        kyc.decide(staff,id,false,"Retry simulation");
        assertThrows(ResponseStatusException.class,()->kyc.decide(staff,id,true,"Second decision"));
        kyc.decide(staff,kyc.submit(applicant),true,"Reviewed demo reference");
        assertThrows(ResponseStatusException.class,()->kyc.submit(applicant));
        assertEquals(Boolean.TRUE,kyc.list(applicant,0).getFirst().approved());
    }

    private String csrf(MockHttpSession session) throws Exception {
        var response=mvc.perform(get("/api/csrf").session(session)).andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString()).get("token").asText();
    }
    private MockHttpSession signIn() throws Exception {
        return signIn("factor@example.test");
    }
    private MockHttpSession signIn(String email) throws Exception {
        return signIn(email,"CrestDemo!2026");
    }
    private MockHttpSession signIn(String email,String password) throws Exception {
        var session=new MockHttpSession();
        mvc.perform(post("/login").session(session).param("_csrf",csrf(session))
            .param("username",email).param("password",password)).andExpect(status().isNoContent());
        return session;
    }
    @Test void dashboardsEnforceRoleBoundariesOnTheServer() throws Exception {
        var customer=signIn("saurav@crest.test");
        var teller=signIn("teller@crest.test","CrestBranch!2026");
        var administrator=signIn("admin@crest.test","CrestAdmin!2026");
        for(String path:List.of("/api/admin/customers","/api/admin/history","/api/admin/alerts")){
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).session(customer)).andExpect(status().isForbidden());
            mvc.perform(get(path).session(teller)).andExpect(status().isForbidden());
            mvc.perform(get(path).session(administrator)).andExpect(status().isOk());
        }
        for(String path:List.of("/api/bills","/api/quotes","/api/requests","/api/wallet","/api/goal","/api/budget","/api/beneficiaries","/api/statements/pdf?month=2020-01")){
            mvc.perform(get(path).session(teller)).andExpect(status().isForbidden());
            mvc.perform(get(path).session(administrator)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/kyc").session(teller)).andExpect(status().isForbidden());
        mvc.perform(get("/api/wallet").session(customer)).andExpect(status().isOk());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void budgetComparesIstDaysAcrossShortMonthsAndStaysPrivate() throws Exception {
        var owner=signIn("saurav@crest.test");
        var other=signIn("maya@crest.test");
        var from=customers.current(owner).account();
        var to=customers.current(other).account();
        var day=java.time.LocalDate.of(2024,3,31);
        db.update("""
            insert into payment(id,sender,recipient,cents,memo,operation,created_at)
            select gen_random_uuid(),?,?,amount,'Budget',kind,stamp::timestamptz from (values
            (100,'TRANSFER','2024-02-29 23:59:59+05:30'),(200,'UPI','2024-03-01 00:00+05:30'),
            (300,'CARD','2024-03-31 23:59:59+05:30'),(400,'TRANSFER','2024-04-01 00:00+05:30')) t(amount,kind,stamp)
            """,from,to);
        mvc.perform(post("/api/budget").session(owner).param("paise","1000")).andExpect(status().isForbidden());
        mvc.perform(post("/api/budget").session(owner).param("_csrf",csrf(owner)).param("paise","1000"))
            .andExpect(status().isOk());
        assertEquals(new BudgetController.Spending(day,500,100,1000),budget.spending(from,day));
        assertEquals(new BudgetController.Spending(day,0,0,0),budget.spending(to,day));
        budget.remove(owner);
        assertEquals(0,budget.spending(from,day).budget());
    }

    @Test void savingsGoalsArePrivateAndNeverMoveFunds() throws Exception {
        var owner=signIn("saurav@crest.test");
        var other=signIn("maya@crest.test");
        var member=customers.current(owner);
        long balance=ledger.statement(member,0).balancePaise();
        String route="/api/goal";
        String body="{\"label\":\"Travel\",\"target\":2000000}";
        mvc.perform(post(route).session(owner).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        mvc.perform(post(route).session(owner).header("X-CSRF-TOKEN",csrf(owner))
            .contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(get(route).session(other)).andExpect(jsonPath("$.target").value(0));
        mvc.perform(get("/api/overview").session(other)).andExpect(jsonPath("$.goal.target").value(0));
        mvc.perform(get("/api/overview").session(owner)).andExpect(jsonPath("$.goal.label").value("Travel"))
            .andExpect(jsonPath("$.goal.target").value(2000000));
        mvc.perform(post(route+"/remove").session(other).param("_csrf",csrf(other))).andExpect(status().isOk());
        mvc.perform(post(route).session(owner).header("X-CSRF-TOKEN",csrf(owner))
            .contentType("application/json").content(body.replace("2000000","-1"))).andExpect(status().isBadRequest());
        mvc.perform(get(route).session(owner)).andExpect(jsonPath("$.target").value(2000000));
        assertEquals(balance,ledger.statement(member,0).balancePaise());
        mvc.perform(post(route+"/remove").session(owner).param("_csrf",csrf(owner))).andExpect(status().isOk());
        mvc.perform(get(route).session(owner)).andExpect(jsonPath("$.target").value(0));
    }

    @Autowired QuoteStore quoteStore;
    @Autowired BillController bills;
    @Autowired SupportController support;
    @Autowired GroupStore groups;
    @Test void groupExpensesArePrivateReversibleAndNeverDebitTheLedger() throws Exception {
        var session=signIn("saurav@crest.test");
        var member=customers.current(session);
        var owner=member.account();
        var other=customers.current(session("maya@crest.test")).account();
        long before=ledger.statement(member,0).balancePaise();
        mvc.perform(post("/api/groups").session(session)).andExpect(status().isForbidden());
        assertThrows(ResponseStatusException.class,()->groups.create(owner,"Trip",List.of("Sam","sam")));
        var id=groups.create(owner,"Trip",List.of("Sam","Kim","Lee"));
        assertThrows(ResponseStatusException.class,()->groups.read(other,id));
        assertThrows(ResponseStatusException.class,()->groups.remove(other,id,0));
        var cost=new GroupController.Cost(0,"Taxi",0,10000,new int[]{1,1,1});
        long[] shares={3334,3333,3333};
        groups.expense(owner,id,cost,shares);
        assertThrows(ResponseStatusException.class,()->groups.expense(owner,id,cost,shares));
        var book=groups.read(owner,id);
        assertArrayEquals(shares,book.lines().getFirst().shares());
        assertArrayEquals(new long[]{6666,-3333,-3333},book.balances());
        assertThrows(ResponseStatusException.class,()->groups.repay(owner,id,1,new GroupController.Step(1,0,3334)));
        groups.repay(owner,id,1,new GroupController.Step(1,0,3333));
        groups.repay(owner,id,2,new GroupController.Step(2,0,3333));
        assertArrayEquals(new long[3],groups.read(owner,id).balances());
        groups.undo(owner,id,3);
        assertArrayEquals(new long[]{3333,0,-3333},groups.read(owner,id).balances());
        assertTrue(groups.read(owner,id).lines().getFirst().undone());
        groups.remove(owner,id,4);
        assertTrue(groups.list(owner).isEmpty());
        assertEquals(0,db.queryForObject("select count(*) from cost_share where cost_id=?",Integer.class,book.lines().getFirst().id()));
        assertEquals(before,ledger.statement(member,0).balancePaise());
    }
    @Test void privateCasesRejectStaleRepliesAndKeepHistoryAfterReopening() {
        var owner=session("saurav@crest.test");
        var other=session("maya@crest.test");
        var admin=session("admin@crest.test");
        var id=UUID.randomUUID();
        var reply=SupportController.Action.REPLY;
        var resolve=SupportController.Action.RESOLVE;
        var reopen=SupportController.Action.REOPEN;
        long unread=inbox.count(owner).unread();
        for(int i=0;i<2;i++) support.open(owner,id,SupportController.Topic.PAYMENT,"Where is my receipt?");
        assertTrue(support.list(admin,0).stream().anyMatch(t->t.id().equals(id)));
        assertTrue(support.list(other,0).stream().noneMatch(t->t.id().equals(id)));
        assertThrows(ResponseStatusException.class,()->support.read(other,id));
        assertThrows(ResponseStatusException.class,()->support.update(other,id,0,reply,"Hello"));
        assertThrows(ResponseStatusException.class,()->support.update(owner,id,0,resolve,"Done"));
        assertThrows(ResponseStatusException.class,()->support.update(admin,id,0,resolve,""));
        support.update(admin,id,0,reply,"Open Activity.");
        assertThrows(ResponseStatusException.class,()->support.update(admin,id,0,reply,"Duplicate"));
        support.update(admin,id,1,resolve,"Expand the transaction to download the receipt.");
        assertTrue(support.read(owner,id).closed());
        assertEquals(unread+2,inbox.count(owner).unread());
        assertThrows(ResponseStatusException.class,()->support.update(owner,id,2,reply,"More"));
        support.update(owner,id,2,reopen,"");
        var thread=support.read(owner,id);
        assertFalse(thread.closed());
        assertEquals(3,thread.messages().size());
        assertEquals(List.of("Opened","Resolved","Reopened"),thread.events().stream().map(SupportController.Line::text).toList());
    }
    @Test void billMarksArePrivateReversibleAndNeverDebitTheLedger() throws Exception {
        var owner=signIn("saurav@crest.test");
        var other=signIn("maya@crest.test");
        var member=customers.current(owner);
        long before=ledger.statement(member,0).balancePaise();
        bills.add(owner,"Rent",1200000,31);
        var month=bills.list(owner);
        var item=month.items().getFirst();
        assertEquals(month.today().lengthOfMonth(),item.due().getDayOfMonth());
        assertTrue(bills.list(other).items().isEmpty());
        assertThrows(ResponseStatusException.class,()->bills.export(other,item.id()));
        assertThrows(ResponseStatusException.class,()->bills.mark(other,item.id(),item.due(),true));
        assertThrows(ResponseStatusException.class,()->bills.mark(owner,item.id(),item.due().minusMonths(1),true));
        bills.remove(other,item.id());
        bills.mark(owner,item.id(),item.due(),true);
        bills.mark(owner,item.id(),item.due(),true);
        assertTrue(bills.list(owner).items().getFirst().paid());
        bills.mark(owner,item.id(),item.due(),false);
        assertFalse(bills.list(owner).items().getFirst().paid());
        bills.remove(owner,item.id());
        assertTrue(bills.list(owner).items().isEmpty());
        assertEquals(before,ledger.statement(member,0).balancePaise());
    }
    @Test void savedComparisonsArePrivateIdempotentAndRemovedTogether() throws Exception {
        var user=signIn("saurav@crest.test");
        var owner=customers.current(user).account();
        var other=customers.current(signIn("maya@crest.test")).account();
        var day=java.time.LocalDate.of(2026,1,1);
        var input=new QuoteStore.Input(day,Savings.Kind.FD,100000,650);
        var terms=List.of(new QuoteStore.Term(12,day.plusYears(1),100000,6500));
        quoteStore.save(owner,input,terms);
        quoteStore.save(owner,input,terms);
        assertEquals(1,quoteStore.list(owner).size());
        assertTrue(quoteStore.list(other).isEmpty());
        var id=quoteStore.list(owner).getFirst().id();
        quoteStore.remove(other,id);
        mvc.perform(get("/api/quotes").session(user)).andExpect(jsonPath("$[0].terms[0].interest").value(6500));
        quoteStore.remove(owner,id);
        assertEquals(0,db.queryForObject("select count(*) from quote_term where quote_id=?",Integer.class,id));
    }

    @Test void receiptChecksAreScopedToTheIssuingAccount() throws Exception {
        var owner=signIn("saurav@crest.test");
        var other=signIn("maya@crest.test");
        String hash="ab".repeat(32);
        UUID id=UUID.randomUUID();
        db.update("insert into receipt_record(owner,digest,reference) values(?,?,?)",customers.current(owner).account(),hash,id);
        String path="/api/receipts/verify";
        mvc.perform(post(path).session(owner).param("digest",hash)).andExpect(status().isForbidden());
        mvc.perform(post(path).session(owner).param("_csrf",csrf(owner)).param("digest",hash))
            .andExpect(status().isOk()).andExpect(jsonPath("$.reference").value(id.toString()));
        mvc.perform(post(path).session(other).param("_csrf",csrf(other)).param("digest",hash))
            .andExpect(status().isOk()).andExpect(jsonPath("$.matched").value(false));
        mvc.perform(post("/api/receipts/"+id).session(other).param("_csrf",csrf(other))).andExpect(status().isNotFound());
    }

    @Test void requestsRequireConsentAndConcurrentApprovalsOnlyPayOnce() throws Exception {
        for(String name:List.of("requester","payer","outsider"))
            db.update("""
                insert into customer(account,email,display_name,password_hash,pin_hash)
                select ?,?,?,password_hash,pin_hash from customer where email='saurav@crest.test'
                """,UUID.randomUUID(),name+"@example.test",name);
        var owner=session("requester@example.test");
        var payer=session("payer@example.test");
        var outsider=session("outsider@example.test");
        var id=UUID.randomUUID();
        var request=new RequestController.Create(id,"payer@example.test",new BigDecimal("100.50"),"Dinner");
        requests.create(owner,request);
        requests.create(owner,request);
        assertEquals(1,inbox.count(payer).unread());
        assertTrue(requests.list(outsider,0).isEmpty());
        assertTrue(requests.list(payer,0).getFirst().incoming());
        assertThrows(ResponseStatusException.class,()->requests.decide(outsider,id,RequestController.Action.DECLINE,""));
        assertThrows(ResponseStatusException.class,()->requests.decide(payer,id,RequestController.Action.CANCEL,""));
        assertThrows(ResponseStatusException.class,()->requests.decide(payer,id,RequestController.Action.PAY,"000000"));
        assertThrows(ResponseStatusException.class,()->requests.decide(payer,id,RequestController.Action.PAY,"483920"));
        assertEquals("PENDING",requests.list(owner,0).getFirst().status());
        db.update("""
            insert into payment(id,sender,recipient,cents,memo)
            select ?,account,?,20000,'Opening' from customer where email='studio@crest.test'
            """,UUID.randomUUID(),customers.current(payer).account());
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            Callable<Void> pay=()->{
                start.await();
                requests.decide(payer,id,RequestController.Action.PAY,"483920");
                return null;
            };
            var first=pool.submit(pay);
            var second=pool.submit(pay);
            start.countDown();
            first.get(15,TimeUnit.SECONDS);
            second.get(15,TimeUnit.SECONDS);
        }
        var paid=requests.list(owner,0).getFirst();
        assertEquals("PAID",paid.status());
        assertNotNull(paid.paymentId());
        assertEquals(10050,ledger.statement(customers.current(owner),0).balancePaise());
        assertEquals(9950,ledger.statement(customers.current(payer),0).balancePaise());
        assertThrows(ResponseStatusException.class,()->requests.decide(owner,id,RequestController.Action.CANCEL,""));
        for(var action:List.of(RequestController.Action.CANCEL,RequestController.Action.DECLINE)) {
            var next=UUID.randomUUID();
            requests.create(owner,new RequestController.Create(next,"payer@example.test",BigDecimal.ONE,""));
            requests.decide(action==RequestController.Action.CANCEL?owner:payer,next,action,"");
            assertThrows(ResponseStatusException.class,()->requests.decide(payer,next,RequestController.Action.PAY,"483920"));
        }
        assertEquals(9950,ledger.statement(customers.current(payer),0).balancePaise());
    }

    @Test void cashDeskAndCustomerTransfersCannotBeInterchanged() throws Exception {
        var customer=signIn("saurav@crest.test");
        var teller=signIn("teller@crest.test","CrestBranch!2026");
        var payment=new Ledger.Transfer(UUID.randomUUID(),"maya@crest.test",BigDecimal.TEN,"ROLE-TEST","483920");
        String body=mapper.writeValueAsString(payment);
        mvc.perform(post("/api/teller/DEPOSIT").session(customer).param("_csrf",csrf(customer))
            .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/transfers").session(teller).param("_csrf",csrf(teller))
            .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/transfers").session(customer).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        assertEquals(0,db.queryForObject("select count(*) from payment where id=?",Integer.class,payment.id()));
    }
    @Test void onlyVersionedFrontendScriptsAreCached() throws Exception {
        var page=mvc.perform(get("/index.html")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var scripts=java.util.regex.Pattern.compile("src=\"(/webjars/[^\"]+)\"").matcher(page);
        int count=0;
        while(scripts.find()){
            mvc.perform(get(scripts.group(1))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("immutable")));
            count++;
        }
        assertEquals(3,count);
        var signedIn=signIn("saurav@crest.test");
        for(String path:List.of("/app.js","/api/csrf","/api/account","/api/wallet","/api/notifications"))
            mvc.perform(get(path).session(signedIn)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")));
    }

    @Test void jsonLoginRotatesCsrfAndLogoutClearsCookieWithoutRedirect() throws Exception {
        var session=new MockHttpSession();
        String old=csrf(session);
        var response=mvc.perform(post("/login").session(session).accept("application/json")
            .header("X-CSRF-TOKEN",old).param("username","saurav@crest.test").param("password","CrestDemo!2026"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.signedIn").value(true))
            .andExpect(jsonPath("$.pending").value(false)).andExpect(jsonPath("$.loginTag").isNotEmpty())
            .andExpect(header().string("Referrer-Policy","no-referrer"))
            .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
            .andReturn().getResponse();
        var fresh=mapper.readTree(response.getContentAsString()).required("token").asText();
        mvc.perform(post("/api/sessions/extend").session(session).header("X-CSRF-TOKEN",old))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/sessions/extend").session(session).header("X-CSRF-TOKEN",fresh))
            .andExpect(status().isOk());
        mvc.perform(post("/logout").session(session).accept("application/json").header("X-CSRF-TOKEN",fresh))
            .andExpect(status().isNoContent()).andExpect(cookie().maxAge("CRESTSESSION",0));
        assertTrue(session.isInvalid());
    }
    @Test void sensitivePostParametersAreRejectedInUrlsBeforeAuthentication() throws Exception {
        for(String route:List.of("/login?password=test","/api/mfa/verify?code=test","/api/reset?email=test&pin=test",
                "/api/code?_csrf=test","/api/wallet/upi?%70in=test"))
            mvc.perform(post(java.net.URI.create(route))).andExpect(status().isBadRequest());
    }
    @Test void extendingRequiresCsrfAndAnActiveLogin() throws Exception {
        var session=signIn("saurav@crest.test");
        session.setMaxInactiveInterval(900);
        String route="/api/sessions/extend";
        mvc.perform(post(route).session(session)).andExpect(status().isForbidden());
        mvc.perform(post(route).session(session).param("_csrf",csrf(session)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.idleSeconds").value(900));
        var anonymous=new MockHttpSession();
        mvc.perform(post(route).session(anonymous).param("_csrf",csrf(anonymous)))
            .andExpect(status().isUnauthorized());
    }
    @Test void securityHistoryIsPrivateBoundedAndNewestFirst() throws Exception {
        String route="/api/sessions/history";
        mvc.perform(get(route)).andExpect(status().isUnauthorized());
        var owner=signIn("saurav@crest.test");
        var account=customers.current(owner).account();
        db.update("""
            insert into security_event(owner,action)
            select ?,'Example '||i from generate_series(1,24) i order by i
            """,account);
        db.update("insert into security_event(owner,action) select account,'Private' from customer where email='maya@crest.test'");
        mvc.perform(get(route).session(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(20))
            .andExpect(jsonPath("$[0].action").value("Example 24"))
            .andExpect(jsonPath("$[19].action").value("Example 5"))
            .andExpect(jsonPath("$[0].owner").doesNotExist());
    }
    @Test void revokeOthersKeepsCurrentSessionAndRejectsOldSessions() throws Exception {
        String email="sessions@example.test";
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,?,'Sessions',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,UUID.randomUUID(),email);
        var here=signIn(email);
        var other=signIn(email);
        String route="/api/sessions/revoke-others";
        mvc.perform(post(route).session(here)).andExpect(status().isForbidden());
        mvc.perform(get("/api/activity").session(other)).andExpect(status().isOk());
        String oldId=here.getId();
        mvc.perform(post(route).session(here).param("_csrf",csrf(here))).andExpect(status().isOk());
        assertNotEquals(oldId,here.getId());
        mvc.perform(get("/api/sessions/history").session(here))
            .andExpect(jsonPath("$[0].action").value("Other sessions signed out"));
        mvc.perform(post("/api/sessions/extend").session(other).param("_csrf",csrf(other))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/account").session(here)).andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(1));
        here.setAttribute("primaryAt",0L);
        mvc.perform(post(route).session(here).param("_csrf",csrf(here))).andExpect(status().isBadRequest());
    }
    @Test void authenticatorGatesBankingAndRecoveryIsSingleUse() throws Exception {
        assertEquals("287082",Authenticator.code("12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII),1));
        var id=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'factor@example.test','Factor',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,id);
        var first=signIn();
        byte[] key=new org.apache.commons.codec.binary.Base32().decode(mfa.setup(first));
        long step=java.time.Instant.now().getEpochSecond()/30;
        var used=Authenticator.code(key,step);
        String recovery=mfa.enable(first,used);
        var pending=signIn();
        assertNotNull(pending.getAttribute("pending"));
        mvc.perform(post("/api/sessions/extend").session(pending).param("_csrf",csrf(pending))).andExpect(status().isForbidden());
        mvc.perform(get("/api/account").session(pending)).andExpect(status().isForbidden());
        mvc.perform(get("/api/overview").session(pending)).andExpect(status().isForbidden());
        String token=csrf(pending);
        mvc.perform(post("/api/mfa/verify").session(pending).param("_csrf",token).param("code",used))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/sessions/history").session(pending)).andExpect(status().isForbidden());
        assertEquals(2,db.queryForObject("select count(*) from security_event where owner=?",Integer.class,id));
        String fresh=Authenticator.code(key,Math.max(step+1,java.time.Instant.now().getEpochSecond()/30));
        mvc.perform(post("/api/mfa/verify").session(pending).param("_csrf",token).param("code",fresh))
            .andExpect(status().isOk());
        mvc.perform(get("/api/account").session(pending)).andExpect(status().isOk());
        var backup=signIn();
        mvc.perform(post("/api/mfa/verify").session(backup).param("_csrf",csrf(backup)).param("code",recovery))
            .andExpect(status().isOk());
        assertFalse(mfa.enabled(id));
        assertThrows(ResponseStatusException.class,()->customers.current(pending));
        assertEquals(id,customers.current(backup).account());
        mvc.perform(get("/api/sessions/history").session(backup))
            .andExpect(jsonPath("$[0].action").value("Authenticator removed by recovery code"))
            .andExpect(jsonPath("$[1].action").value("Password sign-in with recovery code"))
            .andExpect(jsonPath("$[2].action").value("Password sign-in with authenticator"));
    }

    @Test void loanDecisionsDisburseOnceAndRepaymentsRespectOwnershipAndFunds() {
        UUID account=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'borrower@example.test','Borrower',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,account);
        var owner=customers.current(session("borrower@example.test"));
        var admin=customers.current(session("admin@crest.test"));
        var other=customers.current(session("maya@crest.test"));
        String pin="483920";
        var first=new Loans.Application(UUID.randomUUID(),BigDecimal.valueOf(5000),6,"Equipment",pin);
        var second=new Loans.Application(UUID.randomUUID(),first.amount(),6,"Equipment",pin);
        var approval=new Loans.Decision(true,"Review passed");
        loans.apply(owner,first);
        assertThrows(ResponseStatusException.class,()->loans.apply(owner,second));
        assertThrows(ResponseStatusException.class,()->loans.decide(owner,first.id(),approval));
        loans.decide(admin,first.id(),new Loans.Decision(false,"Missing documents"));
        assertEquals(0,ledger.statement(owner,0).balancePaise());
        loans.apply(owner,second);
        loans.decide(admin,second.id(),approval);
        assertThrows(ResponseStatusException.class,()->loans.decide(admin,second.id(),approval));
        assertEquals(500000,ledger.statement(owner,0).balancePaise());
        assertTrue(loans.list(other,0).isEmpty());
        var monthly=loans.list(owner,0).getFirst();
        assertNotNull(monthly.nextDue());
        assertEquals(Math.round(500000*.0075/(1-Math.pow(1.0075,-6))),monthly.emi());
        var payment=new Loans.Payment(1,pin);
        assertThrows(ResponseStatusException.class,()->loans.repay(other,second.id(),payment));
        for(int i=1;i<=5;i++) loans.repay(owner,second.id(),new Loans.Payment(i,pin));
        assertThrows(ResponseStatusException.class,()->loans.repay(owner,second.id(),payment));
        var last=new Loans.Payment(6,pin);
        assertThrows(ResponseStatusException.class,()->loans.repay(owner,second.id(),last));
        assertEquals(5,loans.list(owner,0).getFirst().paid());
        db.update("""
            insert into payment(id,sender,recipient,cents,memo)
            select ?,account,?,50000,'Funds' from customer where email='studio@crest.test'
            """,UUID.randomUUID(),account);
        loans.repay(owner,second.id(),last);
        assertEquals("PAID",loans.list(owner,0).stream().filter(l->l.id().equals(second.id())).findFirst().orElseThrow().status());
        assertEquals(550000-6*monthly.emi(),ledger.statement(owner,0).balancePaise());
        var payments=history.loan(session("borrower@example.test"),second.id());
        assertEquals(7,payments.size());
        assertEquals(500000,payments.getFirst().paise());
        assertEquals("EMI 6",payments.getLast().label());
        assertEquals(500000-6*monthly.emi(),payments.stream().mapToLong(ProductHistory.Item::paise).sum());
        assertEquals(404,assertThrows(ResponseStatusException.class,
            ()->history.loan(session("maya@crest.test"),second.id())).getStatusCode().value());
    }

    @Test void depositsReserveFundsAndOnlyMaturePlansEarnInterest() {
        UUID account=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'depositor@example.test','Depositor',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,account);
        db.update("""
            insert into payment(id,sender,recipient,cents,memo)
            select ?,account,?,50000,'Opening' from customer where email='studio@crest.test'
            """,UUID.randomUUID(),account);
        var owner=customers.current(session("depositor@example.test"));
        String pin="483920";
        var fd=new Savings.Open(UUID.randomUUID(),Savings.Kind.FD,new BigDecimal("500"),12,pin);
        savings.open(owner,fd);
        assertEquals(1,savings.open(owner,fd).size());
        assertEquals(0,ledger.statement(owner,0).balancePaise());
        assertThrows(ResponseStatusException.class,()->ledger.send(owner,
            new Ledger.Transfer(UUID.randomUUID(),"maya@crest.test",BigDecimal.ONE,"reserved",pin)));
        var rd=new Savings.Open(UUID.randomUUID(),Savings.Kind.RD,new BigDecimal("100"),6,pin);
        assertThrows(ResponseStatusException.class,()->savings.open(owner,rd));
        assertEquals(1,savings.list(owner).size());
        db.update("update savings_plan set opened=date '2025-01-01' where id=?",fd.id());
        db.update("update savings_entry set created_at=date '2025-01-01' where plan=?",fd.id());
        var close=new Savings.Request(Savings.Action.CLOSE,1,pin);
        assertEquals(53250,savings.update(owner,fd.id(),close).getFirst().payout());
        assertThrows(ResponseStatusException.class,()->savings.update(owner,fd.id(),close));
        savings.open(owner,rd);
        var pay=new Savings.Request(Savings.Action.PAY,1,pin);
        assertThrows(ResponseStatusException.class,()->savings.update(owner,rd.id(),pay));
        db.update("update savings_plan set opened=current_date-35 where id=?",rd.id());
        savings.update(owner,rd.id(),pay);
        assertThrows(ResponseStatusException.class,()->savings.update(owner,rd.id(),pay));
        assertEquals(33250,ledger.statement(owner,0).balancePaise());
        savings.update(owner,rd.id(),new Savings.Request(Savings.Action.CLOSE,2,pin));
        assertEquals(53250,ledger.statement(owner,0).balancePaise());
        assertEquals(53250,tools.statement(owner,java.time.YearMonth.now(CustomerTools.IST)).closing());
        var entries=history.deposit(session("depositor@example.test"),rd.id());
        assertEquals(List.of(-10000L,-10000L,20000L),entries.stream().map(ProductHistory.Item::paise).toList());
        assertEquals("Closure",entries.getLast().label());
        assertEquals(404,assertThrows(ResponseStatusException.class,
            ()->history.deposit(session("maya@crest.test"),rd.id())).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,
            ()->history.deposit(session("admin@crest.test"),rd.id())).getStatusCode().value());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void recentTransfersRequireAnOwnedBeneficiaryAndExcludeOtherPayments() {
        var sender=customers.current(session("studio@crest.test"));
        var payee=customers.current(session("metro@crest.test"));
        tools.save(sender,payee.email());
        for(int i=1;i<=6;i++) {
            db.update("""
                insert into payment(id,sender,recipient,cents,memo,created_at)
                values(?,?,?,?,?,now()+? * interval '1 second')
                """,UUID.randomUUID(),sender.account(),payee.account(),i,"Payment "+i,i);
        }
        db.update("""
            insert into payment(id,sender,recipient,cents,memo,operation,created_at)
            values(?,?,?,99,'UPI','UPI',now()+interval '1 minute')
            """,UUID.randomUUID(),sender.account(),payee.account());
        var rows=tools.recent(sender,payee.account());
        assertEquals(List.of(-6L,-5L,-4L,-3L,-2L),rows.stream().map(CustomerTools.Transfer::paise).toList());
        assertEquals("Payment 6",rows.getFirst().label());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->tools.recent(payee,sender.account())).getStatusCode().value());
    }

    @Test void beneficiariesArePrivateAndCannotIncludeStaffOrSelf() {
        var maya=customers.current(session("maya@crest.test"));
        var metro=customers.current(session("metro@crest.test"));
        assertThrows(ResponseStatusException.class,()->tools.save(maya,maya.email()));
        assertThrows(ResponseStatusException.class,()->tools.save(maya,"admin@crest.test"));
        var payee=tools.save(maya,metro.email()).getFirst();
        assertEquals(metro.account(),payee.id());
        assertThrows(ResponseStatusException.class,()->tools.save(maya,metro.email()));
        assertTrue(tools.remove(metro,payee.id()).isEmpty());
        assertEquals(1,tools.list(maya).size());
        assertTrue(tools.remove(maya,payee.id()).isEmpty());
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void searchScopesResultsByAccountDirectionAndInclusiveIstDay() {
        var owner=session("metro@crest.test");
        var sender=session("market@crest.test");
        var other=session("studio@crest.test");
        var day=java.time.LocalDate.of(2020,1,1);
        var start=day.atStartOfDay(CustomerTools.IST).toOffsetDateTime();
        var from=customers.current(sender).account();
        var to=customers.current(owner).account();
        for(int i=-1;i<=21;i++) {
            db.update("insert into payment(id,sender,recipient,cents,memo,created_at) values(?,?,?,?,?,?)",
                UUID.randomUUID(),from,to,100,"Find%_me",i==21?start.plusDays(1):start.plusSeconds(i));
        }
        var incoming=new ActivitySearch.Filter("FIND%_",day,day,ActivitySearch.Direction.IN,0);
        var first=search.search(owner,incoming);
        assertEquals(20,first.items().size());
        assertTrue(first.more());
        assertTrue(search.search(sender,incoming).items().isEmpty());
        assertTrue(search.search(other,incoming).items().isEmpty());
        var tail=search.search(sender,new ActivitySearch.Filter("find%_",day,day,ActivitySearch.Direction.OUT,1));
        assertEquals(1,tail.items().size());
        assertFalse(tail.more());
        assertEquals(start.toInstant(),tail.items().getFirst().date());
        var ref=tail.items().getFirst().id().toString();
        assertEquals(1,search.search(owner,new ActivitySearch.Filter(ref,null,null,null,0)).items().size());
        assertThrows(ResponseStatusException.class,()->search.search(owner,new ActivitySearch.Filter("",day.plusDays(1),day,null,0)));
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void sixMonthFlowIncludesEmptyMonthsAndReconcilesWithStatement() {
        UUID id=UUID.randomUUID();
        db.update("""
            insert into customer(account,email,display_name,password_hash,pin_hash)
            select ?,'flow@example.test','Flow',password_hash,pin_hash from customer where email='saurav@crest.test'
            """,id);
        var owner=customers.current(session("flow@example.test"));
        var other=customers.current(session("studio@crest.test")).account();
        var current=java.time.YearMonth.now(CustomerTools.IST);
        var start=current.atDay(1).atStartOfDay(CustomerTools.IST).toOffsetDateTime();
        String insert="insert into payment(id,sender,recipient,cents,memo,created_at) values(?,?,?,?,?,?)";
        db.update(insert,UUID.randomUUID(),other,id,10000,"Opening",start.minusMonths(5).minusSeconds(1));
        db.update(insert,UUID.randomUUID(),other,id,500,"First",start.minusMonths(5));
        db.update(insert,UUID.randomUUID(),id,other,350,"Previous",start.minusSeconds(1));
        db.update(insert,UUID.randomUUID(),other,id,250,"Current",start);
        var summary=ledger.statement(owner,0);
        var months=summary.cashFlow();
        assertEquals(6,months.size());
        assertEquals(new Ledger.MonthFlow(current.minusMonths(5),500,0),months.getFirst());
        assertEquals(new Ledger.MonthFlow(current.minusMonths(4),0,0),months.get(1));
        assertEquals(new Ledger.MonthFlow(current.minusMonths(1),0,350),months.get(4));
        assertEquals(new Ledger.MonthFlow(current,250,0),months.getLast());
        assertEquals(10400,summary.balancePaise());
        assertEquals(tools.statement(owner,current).closing(),summary.balancePaise());
    }

    @Test void monthlyExportsReconcileAtIstMonthBoundaries() throws Exception {
        var owner=customers.current(session("metro@crest.test"));
        var other=customers.current(session("market@crest.test"));
        var month=java.time.YearMonth.now(CustomerTools.IST).minusMonths(12);
        var start=month.atDay(1).atStartOfDay(CustomerTools.IST).toOffsetDateTime();
        for (int i=-1;i<=21;i++) {
            db.update("insert into payment(id,sender,recipient,cents,memo,created_at) values(?,?,?,?,?,?)",
                UUID.randomUUID(),other.account(),owner.account(),125,"=1+2",i==21?start.plusMonths(1):start.plusSeconds(i));
        }
        var statement=tools.statement(owner,month);
        assertEquals(125,statement.opening());
        assertEquals(2750,statement.closing());
        assertEquals(21,statement.entries().size());
        assertEquals("=1+2",statement.entries().getFirst().memo());
    }

    @Test void suspensionRevokesSessionsBlocksPaymentsAndAuditsOnlyCommittedChanges() {
        var staff=customers.current(session("admin@crest.test"));
        var teller=customers.current(session("teller@crest.test"));
        var old=session("market@crest.test");
        var market=customers.current(old);
        var suspend=new Administration.Change(true,market.revision(),"Identity review");
        assertThrows(ResponseStatusException.class,()->admin.directory(market,"",0));
        assertThrows(ResponseStatusException.class,()->admin.history(teller,0));
        assertThrows(ResponseStatusException.class,()->admin.change(teller,market.account(),suspend));
        assertThrows(ResponseStatusException.class,()->admin.change(staff,teller.account(),suspend));
        assertThrows(ResponseStatusException.class,()->admin.change(staff,market.account(),
            new Administration.Change(true,market.revision()," ")));
        admin.change(staff,market.account(),suspend);
        assertThrows(ResponseStatusException.class,()->customers.current(old));
        assertThrows(org.springframework.security.core.userdetails.UsernameNotFoundException.class,()->customers.login(market.email()));
        var transfer=new Ledger.Transfer(UUID.randomUUID(),market.email(),BigDecimal.ONE,"REVIEW-1","615842");
        assertThrows(ResponseStatusException.class,()->ledger.execute(teller,transfer,Ledger.Operation.DEPOSIT));
        assertThrows(ResponseStatusException.class,()->admin.change(staff,market.account(),suspend));
        var result=admin.directory(staff,"Green Market",0).customers().getFirst();
        assertTrue(result.suspended());
        admin.change(staff,market.account(),new Administration.Change(false,result.revision(),"Identity verified"));
        assertEquals(market.account(),customers.current(session(market.email())).account());
        var history=admin.history(staff,0);
        assertEquals(2,history.size());
        assertFalse(history.getFirst().suspended());
        assertEquals(staff.email(),history.getFirst().actor());
        assertEquals("Identity review",history.getLast().reason());
        assertEquals(history,admin.history(staff,market.account(),0));
        assertTrue(admin.history(staff,teller.account(),0).isEmpty());
        assertThrows(ResponseStatusException.class,()->admin.history(teller,market.account(),0));
    }

    @Test void tellerCashUsesUniqueReceiptsAndEnforcesPermissions() {
        var session=new MockHttpSession();
        session.setAttribute("identity",customers.login("teller@crest.test").getUsername());
        var teller=customers.current(session);
        session.setAttribute("identity",customers.login("metro@crest.test").getUsername());
        var customer=customers.current(session);
        var t=new Ledger.Transfer(UUID.randomUUID(),customer.email(),BigDecimal.TEN,"CASH-001","615842");
        long initial=ledger.statement(customer,0).balancePaise();
        assertThrows(ResponseStatusException.class,()->ledger.execute(customer,t,Ledger.Operation.DEPOSIT));
        assertThrows(ResponseStatusException.class,()->ledger.send(teller,t));
        ledger.execute(teller,t,Ledger.Operation.DEPOSIT);
        assertEquals(initial+1000,ledger.statement(customer,0).balancePaise());
        var duplicate=new Ledger.Transfer(UUID.randomUUID(),customer.email(),BigDecimal.TEN,t.memo(),t.pin());
        assertThrows(ResponseStatusException.class,()->ledger.execute(teller,duplicate,Ledger.Operation.DEPOSIT));
        var withdrawal=new Ledger.Transfer(UUID.randomUUID(),customer.email(),BigDecimal.TEN,"CASH-002",t.pin());
        ledger.execute(teller,withdrawal,Ledger.Operation.WITHDRAWAL);
        assertEquals(initial,ledger.statement(customer,0).balancePaise());
    }

    @Test void concurrentDebitsCannotOverdrawAndRetriesAreIdempotent() throws Exception {
        var session=new MockHttpSession();
        session.setAttribute("identity",customers.login("saurav@crest.test").getUsername());
        var member=customers.current(session);
        long initial=ledger.statement(member,0).balancePaise();
        var gate=new CountDownLatch(1);
        List<Future<Ledger.Transfer>> attempts=new ArrayList<>();
        try(var pool=Executors.newFixedThreadPool(2)) {
            for(int i=0;i<2;i++) attempts.add(pool.submit(()->{
                gate.await();
                var t=new Ledger.Transfer(UUID.randomUUID(),"maya@crest.test",new BigDecimal("9000"),"test","483920");
                try {ledger.send(member,t);return t;}
                catch(ResponseStatusException ex){assertEquals("Insufficient available funds.",ex.getReason());return null;}
            }));
            gate.countDown();
        }
        var winners=new ArrayList<Ledger.Transfer>();
        for(var result:attempts) if(result.get()!=null) winners.add(result.get());
        assertEquals(1,winners.size());
        var t=winners.getFirst();
        assertEquals(t.id(),ledger.send(member,t));
        assertEquals(initial-900000,ledger.statement(member,0).balancePaise());
        var invalid=new Ledger.Transfer(UUID.randomUUID(),t.recipient(),BigDecimal.ONE,"","000000");
        assertThrows(ResponseStatusException.class,()->ledger.send(member,invalid));
    }

    String code(String email,Customers.Purpose purpose) throws Exception {
        customers.request(email,purpose);
        return latestCode(email,purpose);
    }
    String latestCode(String email,Customers.Purpose purpose) throws Exception {
        return Objects.requireNonNull(codes.get(email+" "+purpose));
    }
    @Test void resendInvalidatesPreviousCodeAndExpiryIsEnforced() throws Exception {
        String email=UUID.randomUUID()+"@example.test";
        String old=code(email,REGISTER);
        var session=new MockHttpSession();
        mvc.perform(post("/api/code").session(session).param("_csrf",csrf(session))
            .param("email",email).param("purpose","REGISTER"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.validForMs").value(org.hamcrest.Matchers.greaterThan(0)));
        var latest=latestCode(email,REGISTER);
        assertNotEquals(old,latest);
        assertThrows(ResponseStatusException.class,()->customers.finish(email,REGISTER,old,"Test","Test-only-passphrase!","123456"));
        db.update("update challenge set expires=now()-interval '1 second' where email=?",email);
        assertThrows(ResponseStatusException.class,()->customers.finish(email,REGISTER,latest,"Test","Test-only-passphrase!","123456"));
    }

    @Test void recoveryIsSingleUseAndRevokesSessions() throws Exception {
        String email=UUID.randomUUID()+"@example.test",pass="Test-only-passphrase!";
        customers.finish(email,REGISTER,code(email,REGISTER),"Customer",pass,"123456");
        var session=new MockHttpSession();
        session.setAttribute("identity",customers.login(email).getUsername());
        assertTrue(customers.current(session).hasPin());
        String reset=code(email,PASSWORD);
        assertThrows(ResponseStatusException.class,()->customers.finish(email,PIN,reset,"","","234567"));
        customers.finish(email,PASSWORD,reset,"",pass+"2","");
        assertThrows(ResponseStatusException.class,()->customers.current(session));
        assertThrows(ResponseStatusException.class,()->customers.finish(email,PASSWORD,reset,"",pass,""));
        assertTrue(encoder.matches(pass+"2",customers.login(email).getPassword()));
        customers.finish(email,PIN,code(email,PIN),"","","234567");
        assertEquals(List.of("Password reset","Transfer PIN changed"),db.queryForList("""
            select action from security_event join customer on owner=account where email=? order by id
            """,String.class,email));
        assertTrue(encoder.matches("234567",db.queryForObject("select pin_hash from customer where email=?",String.class,email)));
    }
}
