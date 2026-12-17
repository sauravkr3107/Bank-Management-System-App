package crest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@SpringBootApplication
public class Guide {
    public static void main(String[] args) { SpringApplication.run(Guide.class,args); }
    private final byte[] bearer;
    Guide(@Value("${GUIDE_KEY}") String key) {
        if(key.length()<32) throw new IllegalArgumentException("Set a dedicated guide key");
        bearer=("Bearer "+key).getBytes(StandardCharsets.UTF_8);
    }

    private static final Set<String> STOP=Set.of("how","can","the","and","what","for","with","from","you","are","this","that","where","have","does","please","your","want","about","into","get","why","when","which","could","would","should","need","explain","briefly","whether");
    static Set<String> terms(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
            .filter(s->(s.length()>2 || s.equals("fd") || s.equals("rd")) && !STOP.contains(s))
            .map(s->s.length()>3 && s.endsWith("s") && !s.endsWith("ss")?s.substring(0,s.length()-1):s)
            .collect(Collectors.toUnmodifiableSet());
    }
    record Article(String title,String text,Set<String> keywords,Set<String> body) {
        Article(String title,String text) {this(title,text,"");}
        Article(String title,String text,String aliases) {
            this(title,text,terms(title+" "+aliases),terms(text));
        }
        int score(Set<String> query) {
            int score=0;
            for(String word:query) score+=keywords.contains(word)?5:body.contains(word)?1:0;
            return score;
        }
    }
    static final List<Article> GUIDE=List.of(
        new Article("Savings goal","On Overview, select Set a goal. Name your goal, enter a target in rupees and choose Save goal. Progress tracks your available balance. A goal never locks funds, even when you reach the target.","saving save track milestone progress"),
        new Article("Security history","Open Security → Recent security activity to see the last 20 sign-ins and security changes in IST. Choose Refresh for updates.","login logins recent activity view"),
        new Article("EMI repayment schedule","Go to EMI calculator, enter the amount, annual rate and months, then choose View repayment schedule. Each page shows 12 months of principal, interest and remaining balance. For actual payments, open Loans → View payment history.","amortization breakdown"),
        new Article("Forgot PIN","To set or reset a forgotten PIN, choose Reset PIN under Security or on the sign-in page. Verify your email code and enter a new six-digit PIN. Sign in again."),
        new Article("Forgot password","Select Forgot password on the sign-in page. Request an email code, then set a password of at least 12 characters. Google users reset their password through Google."),
        new Article("Transfer limits","To send money, select Send money. Enter a Crest recipient email, amount in Indian rupees (INR) and your six-digit PIN. The limit is ₹10,000 per transfer, subject to available balance. Transfers are internal and immediate."),
        new Article("Receive money","Share your registered email with the sender to receive a payment from another Crest customer. Never share your PIN, password or verification code."),
        new Article("Account balance and history","Overview shows your available balance. Open Activity to view transactions, amounts, dates and payment references. Monthly totals reflect incoming and outgoing transfers."),
        new Article("Email verification code","Only the latest code works. Codes expire in ten minutes. Check spam or request another code. Never tell anyone a code."),
        new Article("Security and fraud","For suspicious activity or an unauthorized transaction, reset your PIN and password, sign out other devices under Security, and contact your bank through a verified channel.","unauthorized suspicious scam"),
        new Article("Sign out other devices","Within five minutes of signing in, go to Security → Sign out other devices. This browser stays signed in. Other sessions lose access on their next banking request.","sessions revoke logout"),
        new Article("Two-step sign-in","Under Security, choose Set up authenticator within five minutes of signing in. Enter the setup key in your app, confirm a fresh six-digit code and store the single-use recovery code privately. Using the recovery code disables two-step sign-in.","mfa 2fa totp authenticator recovery"),
        new Article("UPI payments","Open Wallet → UPI. Register a permanent @crest address if needed. Enter the recipient’s @crest address, amount and transfer PIN in Wallet. Only simulated Crest payments are supported.","handle"),
        new Article("Virtual debit card","Open Wallet to issue a simulated card. Choose Manage card & limit to freeze or unfreeze it or set a daily limit of ₹1–₹10,000. Spending resets at midnight IST.","freeze unfreeze frozen"),
        new Article("Personal loans and EMI","Open Loans to apply for ₹5,000–₹5,00,000 at 9% annual reducing-balance interest for 6, 12, 24 or 36 months. Admin approval credits savings. Pay each EMI under Loans using your transfer PIN. The EMI calculator only estimates payments.","borrow repayment calculator"),
        new Article("Monthly statements","Open Activity, select a month under Monthly statement, then select PDF or Excel. Statements use Indian time and cover up to 2,500 entries.","pdf excel xls download export"),
        new Article("Fixed and recurring deposits","Open Deposits to create a fixed deposit (FD) with one payment or a recurring deposit (RD) with monthly instalments. Return to Deposits to contribute, close early or redeem at maturity.","fd rd maturity"),
        new Article("Demo KYC","Under Security choose Submit demo KYC. An administrator reviews the generated test reference. Check Security or Inbox for the decision. You can resubmit after a decline. No real documents are required.","identity"),
        new Article("Notification inbox","Open Inbox in the dashboard header to see payment and security updates. Choose Refresh to check for new messages, or mark individual messages or all as read.","unread messages"),
        new Article("Saved beneficiaries","In Send money, enter another customer’s registered email and choose Save beneficiary. Select the saved recipient to fill the address. Saving does not send money.","beneficiary payee"),
        new Article("Split expenses","Open Receive → Split expenses. Create a group with 2–12 names, enter who paid and add an expense. For an equal split leave shares at 1; use 0 to exclude someone. Mark repaid only updates the group. It does not transfer money.","split bill group share repayment repaid"),
        new Article("Transaction receipts","Expand a transaction in Overview or Activity with your balance visible and select Download PDF receipt. To verify a saved receipt, open Activity → Verify a PDF receipt and choose the file. Only its fingerprint is sent to Crest.","verify receipt download pdf"),
        new Article("Monthly bill reminders","Open Inbox → Add bill reminder. Enter a name, monthly amount and due day. Download calendar exports 12 upcoming dates. Mark paid only updates your checklist; no money moves.","reminder calendar due ics"),
        new Article("Support cases","Open Support → New case, select a topic, enter a message and submit. View the case to reply, read its history or reopen a resolved case. Replies are announced in Inbox. Never share passwords, PINs or verification codes.","contact ticket helpdesk"),
        new Article("Monthly budget","Go to Overview → Compare 6 months with your balance visible. Choose Set monthly budget to track transfers, UPI and card payments. The spending forecast projects your current pace to month-end. Budgets do not block payments.","spending forecast"),
        new Article("Payment requests","Open Receive → Payment requests to request money from another Crest email address. Only the payer can approve with a PIN or decline. The requester can cancel a pending request. Receiving money never needs a PIN.","decline cancel"),
        new Article("Compare deposit returns","Open Deposits → Compare deposit returns. Choose fixed or recurring, enter the contribution and select Compare terms. View five estimates or save a comparison. No PIN or debit is needed to compare.","comparison estimate payout")
    );
    static List<Article> search(String query) { return rank(terms(query)); }
    static List<Article> rank(Set<String> terms) {
        Map<Article,Integer> scores=new LinkedHashMap<>();
        for (Article a:GUIDE) {
            int score=a.score(terms);
            if (score>0) scores.put(a,score);
        }
        return scores.keySet().stream().sorted(Comparator.comparingInt(scores::get).reversed()).limit(2).toList();
    }

    record Result(String context,String source,boolean direct) {}
    private static final java.util.regex.Pattern COMPARISON=java.util.regex.Pattern.compile(
        "\\b(vs|versus|compare|comparing|difference|differences|differentiate)\\b",java.util.regex.Pattern.CASE_INSENSITIVE);
    @PostMapping(value="/search",consumes=MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<Result> lookup(@RequestHeader(value="Authorization",defaultValue="") String auth,
            @RequestHeader(value="Origin",required=false) String origin,@RequestBody String question) {
        if(origin!=null || !MessageDigest.isEqual(bearer,auth.getBytes(StandardCharsets.UTF_8)))
            return ResponseEntity.status(403).build();
        if(question.isBlank() || question.length()>500) return ResponseEntity.badRequest().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(retrieve(question));
    }

    static Result retrieve(String question) {
        var query=terms(question);
        var sources=rank(query);
        if (sources.isEmpty()) return new Result("","",false);
        String context=sources.stream().map(a->a.title+": "+a.text).collect(Collectors.joining("\n"));
        var first=sources.getFirst();
        if(sources.size()==2 && COMPARISON.matcher(question).find()) {
            var second=sources.getLast();
            boolean firstTopic=query.stream().anyMatch(w->first.keywords.contains(w)&&!second.keywords.contains(w));
            boolean secondTopic=query.stream().anyMatch(w->second.keywords.contains(w)&&!first.keywords.contains(w));
            if(firstTopic && secondTopic) {
                String both=sources.stream().map(a->"Guide · "+a.title+"\n"+a.text).collect(Collectors.joining("\n\n"));
                return new Result(context,both,true);
            }
        }
        boolean direct=first.score(query)>=5 && (sources.size()==1 || first.score(query)>sources.get(1).score(query))
            && query.stream().allMatch(word->first.keywords.contains(word)||first.body.contains(word));
        return new Result(context,"Guide · "+first.title+"\n"+first.text,direct);
    }
}
