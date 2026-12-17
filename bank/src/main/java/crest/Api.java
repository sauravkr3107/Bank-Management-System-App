package crest;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class Api {
    private final Customers customers;
    private final Ledger ledger;
    private final Administration admin;
    private final CustomerTools tools;
    private final Savings savings;
    private final Loans loans;
    private final Authenticator mfa;
    private final Kyc kyc;
    private final Wallet wallet;
    private final java.util.concurrent.Semaphore exporting=new java.util.concurrent.Semaphore(1);
    private final Environment env;
    private final RestClient mcp;
    private volatile boolean mcpReady;
    private final RestClient reports;
    private final RestClient planning;
    private final AlertPriority priority;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    Api(Customers customers,Ledger ledger,Administration admin,CustomerTools tools,Savings savings,Loans loans,
        Authenticator mfa,Kyc kyc,Wallet wallet,Environment env,@Value("${ASSISTANT_KEY}") String key,
        @Value("${REPORTS_KEY}") String reportsKey,@Value("${PLANNING_KEY}") String planningKey,
        com.fasterxml.jackson.databind.ObjectMapper mapper,AlertPriority priority) {
        this.priority=priority;
        if(planningKey.length()<32 || planningKey.equals(key) || planningKey.equals(reportsKey))
            throw new IllegalArgumentException("Set a dedicated planning key");
        var planner=new JdkClientHttpRequestFactory();
        planner.setReadTimeout(Duration.ofSeconds(8));
        planning=RestClient.builder().requestFactory(planner).baseUrl("http://127.0.0.1:8088")
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+planningKey).build();
        if(reportsKey.length()<32 || reportsKey.equals(key)) throw new IllegalArgumentException("Set a dedicated reports key");
        this.mapper=mapper;
        var transport=new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(45));
        reports=RestClient.builder().requestFactory(transport).baseUrl("http://127.0.0.1:8087/statements")
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+reportsKey).build();
        this.wallet=wallet;
        this.mfa=mfa;
        this.kyc=kyc;
        this.loans=loans;
        this.savings=savings;
        this.tools=tools;
        this.admin=admin;
        this.customers=customers; this.ledger=ledger; this.env=env;
        var factory=new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(42));
        mcp=RestClient.builder().requestFactory(factory).baseUrl("http://127.0.0.1:8086/mcp")
            .defaultHeader("Authorization","Bearer "+key).build();
    }

    @PostMapping("/planning/schedule")
    JsonNode schedule(HttpSession session,@RequestParam long paise,@RequestParam int basisPoints,@RequestParam int months) {
        if(customers.current(session).admin()) throw new ResponseStatusException(FORBIDDEN);
        if(paise<100 || paise>10_000_000_000L || basisPoints<0 || basisPoints>12000 || months<1 || months>480)
            throw new ResponseStatusException(BAD_REQUEST,"Check loan amount, rate and tenure.");
        try {
            return planning.post().uri("/schedule?paise={p}&basisPoints={b}&months={m}",paise,basisPoints,months)
                .retrieve().body(JsonNode.class);
        } catch(org.springframework.web.client.RestClientException unavailable) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Schedule unavailable. Please try again.");
        }
    }

    @GetMapping("/csrf")
    Object bootstrap(CsrfToken csrf,HttpSession session) {
        return sessionState(csrf,session,env);
    }
    static Map<String,Object> sessionState(CsrfToken csrf,HttpSession session,Environment env) {
        return Map.of("token",csrf.getToken(),"local",env.matchesProfiles("local"),"google",env.matchesProfiles("google"),
            "mailbox",env.matchesProfiles("local") && !env.containsProperty("crest.test-recipient"),
            "signedIn",session.getAttribute("identity")!=null,"pending",session.getAttribute("pending")!=null,
            "idleSeconds",session.getMaxInactiveInterval(),"loginTag",Objects.toString(session.getAttribute("loginTag"),""));
    }
    @PostMapping("/sessions/extend")
    Object extend(HttpSession session) {
        customers.current(session);
        return Map.of("idleSeconds",session.getMaxInactiveInterval());
    }
    @PostMapping("/sessions/revoke-others")
    Object signOutOthers(HttpServletRequest request) {
        mfa.signOutOthers(request);
        return Map.of("revoked",true);
    }

    @GetMapping("/activity")
    List<Ledger.Entry> activity(HttpSession session,@RequestParam(defaultValue="0") int page) {
        return ledger.activity(customers.current(session),page);
    }

    @GetMapping("/wallet")
    Object wallet(HttpSession session) { return wallet.details(customers.current(session)); }

    @PostMapping("/wallet/upi")
    Object address(HttpSession session,@RequestParam String handle,@RequestParam String pin) {
        return wallet.register(customers.current(session),handle,pin);
    }

    @PostMapping("/wallet/card")
    Object card(HttpSession session,@RequestBody Wallet.Settings settings) {
        return wallet.card(customers.current(session),settings);
    }

    @PostMapping("/wallet/pay/{channel}")
    Object pay(HttpSession session,@PathVariable Ledger.Operation channel,@RequestBody Ledger.Transfer transfer) {
        if (channel!=Ledger.Operation.UPI && channel!=Ledger.Operation.CARD) throw new ResponseStatusException(BAD_REQUEST);
        return Map.of("id",ledger.execute(customers.current(session),transfer,channel));
    }

    @GetMapping("/admin/alerts")
    Object alerts(HttpSession session,@RequestParam(defaultValue="0") int page,
                  @RequestParam(defaultValue="ALL") Wallet.Status status) {
        return priority.annotate(wallet.alerts(customers.current(session),page,status));
    }

    @PostMapping("/admin/alerts/{id}")
    Object reviewAlert(HttpSession session,@PathVariable UUID id,@RequestParam String resolution) {
        wallet.resolve(customers.current(session),id,resolution);
        return Map.of("id",id);
    }

    @GetMapping("/mfa")
    Object factor(HttpSession session) {
        return Map.of("enabled",mfa.enabled(customers.current(session).account()));
    }
    @PostMapping("/mfa/setup")
    Object setup(HttpSession session) {
        return Map.of("secret",mfa.setup(session));
    }
    @PostMapping("/mfa/enable")
    Object enable(HttpSession session,@RequestParam String code) {
        return Map.of("recovery",mfa.enable(session,code.strip()));
    }
    @PostMapping("/mfa/verify")
    Object verify(HttpServletRequest request,@RequestParam String code) {
        mfa.verify(request,code.strip(),false);
        return Map.of("verified",true);
    }
    @PostMapping("/mfa/disable")
    Object disable(HttpServletRequest request,@RequestParam String code) {
        mfa.verify(request,code.strip(),true);
        return Map.of("enabled",false);
    }
    @GetMapping("/kyc")
    Object kyc(HttpSession session,@RequestParam(defaultValue="0") int page) {
        return kyc.list(customers.current(session),page);
    }
    @PostMapping("/kyc")
    Object submitKyc(HttpSession session) {
        return Map.of("id",kyc.submit(customers.current(session)));
    }
    @PostMapping("/admin/kyc/{id}")
    Object decideKyc(HttpSession session,@PathVariable UUID id,@RequestParam boolean approved,@RequestParam String reason) {
        kyc.decide(customers.current(session),id,approved,reason);
        return Map.of("id",id);
    }
    @PostMapping("/code")
    Object code(@RequestParam String email,@RequestParam Customers.Purpose purpose,HttpServletRequest req) {
        if (!customers.allow("mail:"+req.getRemoteAddr(),30)) throw new ResponseStatusException(TOO_MANY_REQUESTS,"Try later.");
        long validForMs=customers.request(email,purpose);
        return Map.of("sent",true,"validForMs",validForMs);
    }
    @PostMapping("/reset")
    Object reset(@RequestParam String email,@RequestParam Customers.Purpose purpose,@RequestParam String code,
                 @RequestParam(defaultValue="") String name,@RequestParam(defaultValue="") String password,
                 @RequestParam(defaultValue="") String pin,HttpSession session) {
        customers.finish(email,purpose,code,name,password,pin);
        session.invalidate();
        return Map.of("updated",true);
    }
    @GetMapping("/overview")
    Ledger.Statement overview(HttpSession session) {
        return ledger.overview(session);
    }
    @GetMapping("/account")
    Ledger.Statement account(HttpSession session,@RequestParam(defaultValue="0") int page) {
        return ledger.statement(customers.current(session),page);
    }
    @GetMapping("/loans")
    Object loans(HttpSession session,@RequestParam(defaultValue="0") int page) {
        return loans.list(customers.current(session),page);
    }

    @PostMapping("/loans")
    Object apply(HttpSession session,@RequestBody Loans.Application application) {
        loans.apply(customers.current(session),application);
        return Map.of("id",application.id());
    }

    @PostMapping("/admin/loans/{id}")
    Object review(HttpSession session,@PathVariable UUID id,@RequestBody Loans.Decision decision) {
        loans.decide(customers.current(session),id,decision);
        return Map.of("id",id);
    }

    @PostMapping("/loans/{id}/repay")
    Object repay(HttpSession session,@PathVariable UUID id,@RequestBody Loans.Payment payment) {
        loans.repay(customers.current(session),id,payment);
        return Map.of("id",id);
    }

    @GetMapping("/deposits")
    Object deposits(HttpSession session) { return savings.list(customers.current(session)); }

    @PostMapping("/deposits")
    Object open(HttpSession session,@RequestBody Savings.Open input) {
        return savings.open(customers.current(session),input);
    }

    @PostMapping("/deposits/{id}")
    Object update(HttpSession session,@PathVariable UUID id,@RequestBody Savings.Request input) {
        return savings.update(customers.current(session),id,input);
    }

    @GetMapping("/beneficiaries")
    Object payees(HttpSession session) { return tools.list(customers.current(session)); }

    @PostMapping("/beneficiaries")
    Object save(HttpSession session,@RequestParam String email) { return tools.save(customers.current(session),email); }

    @GetMapping("/beneficiaries/{id}/history")
    Object recentTransfers(HttpSession session,@PathVariable UUID id) {
        return tools.recent(customers.current(session),id);
    }

    @PostMapping("/beneficiaries/{id}/remove")
    Object remove(HttpSession session,@PathVariable UUID id) { return tools.remove(customers.current(session),id); }

    @GetMapping("/statements/{format}")
    ResponseEntity<byte[]> export(HttpSession session,@PathVariable String format,@RequestParam String month) throws java.io.IOException {
        var member=customers.current(session);
        if (!Set.of("pdf","xls").contains(format) || !month.matches("[0-9]{4}-(0[1-9]|1[0-2])"))
            throw new ResponseStatusException(BAD_REQUEST,"Choose a month and file type.");
        if (!exporting.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS,"Another statement is being prepared. Try again shortly.");
        try {
            var statement=tools.statement(member,java.time.YearMonth.parse(month));
            boolean pdf=format.equals("pdf");
            byte[] file;
            try {
                file=reports.post().uri("/{format}",format).contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.writeValueAsBytes(statement)).retrieve().body(byte[].class);
            } catch (org.springframework.web.client.RestClientException unavailable) {
                throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Statement service unavailable. Try again shortly.");
            }
            if(file==null || file.length==0) throw new ResponseStatusException(BAD_GATEWAY,"Statement unavailable.");
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"Crest-"+month+"."+format+"\"")
                .contentType(pdf?MediaType.APPLICATION_PDF:MediaType.parseMediaType("application/vnd.ms-excel"))
                .body(file);
        } finally { exporting.release(); }
    }

    @GetMapping("/admin/customers")
    Object directory(HttpSession session,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        return admin.directory(customers.current(session),search,page);
    }
    @GetMapping("/admin/history")
    Object history(HttpSession session,@RequestParam(defaultValue="0") int page,@RequestParam(required=false) UUID account) {
        var member=customers.current(session);
        return account==null?admin.history(member,page):admin.history(member,account,page);
    }
    @PostMapping("/admin/customers/{account}/status")
    Object status(HttpSession session,@PathVariable UUID account,@RequestBody Administration.Change change) {
        admin.change(customers.current(session),account,change);
        return Map.of("updated",true);
    }
    @PostMapping("/transfers")
    Object transfer(@RequestBody Ledger.Transfer transfer,HttpSession session) {
        return Map.of("id",ledger.send(customers.current(session),transfer));
    }
    private JsonNode call(Object body) {
        return mcp.post().accept(MediaType.APPLICATION_JSON,MediaType.TEXT_EVENT_STREAM)
            .header("MCP-Protocol-Version","2025-06-18").body(body).retrieve().body(JsonNode.class);
    }
    // One shared client talks to a stateless server; no customer data is part of initialization.
    private synchronized void initializeMcp() {
        if(mcpReady) return;
        var init=call(Map.of("jsonrpc","2.0","id",1,"method","initialize","params",Map.of("protocolVersion","2025-06-18",
            "capabilities",Map.of(),"clientInfo",Map.of("name","crest-bank","version","1.0"))));
        if(!init.has("result")) throw new IllegalStateException();
        call(Map.of("jsonrpc","2.0","method","notifications/initialized"));
        mcpReady=true;
    }
    @PostMapping("/chat")
    Object chat(HttpSession session,@RequestParam String question) {
        var user=customers.current(session);
        if (question.isBlank() || question.length()>500 || question.matches("(?s).*\\d{6,}.*"))
            throw new ResponseStatusException(BAD_REQUEST,"Ask a short question without private codes or numbers.");
        if (!customers.allow("chat:"+user.account(),30)) throw new ResponseStatusException(TOO_MANY_REQUESTS,"Try later.");
        try {
            if(!mcpReady) initializeMcp();
            var reply=call(Map.of("jsonrpc","2.0","id",2,"method","tools/call",
                "params",Map.of("name","ask_guide","arguments",Map.of("question",question))));
            return Map.of("answer",reply.required("result").required("content").required(0).required("text").asText());
        } catch (RuntimeException e) {
            mcpReady=false;
            throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Assistant unavailable. Please try again later.");
        }
    }
    @PostMapping("/teller/{operation}")
    Object cash(@PathVariable Ledger.Operation operation,@RequestBody Ledger.Transfer transfer,HttpSession session) {
        var member=customers.current(session);
        if (!member.teller()) throw new ResponseStatusException(FORBIDDEN,"Teller access required.");
        return Map.of("id",ledger.execute(member,transfer,operation));
    }
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> error(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message",Objects.requireNonNullElse(ex.getReason(),"Invalid request.")));
    }
}
