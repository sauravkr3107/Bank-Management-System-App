# Crest Bank technical guide

[Project overview and screenshots](../README.md) · [Setup](#run-locally-windows) · [Troubleshooting](#troubleshooting) · [Tests](#development-and-tests) · [API reference](#rest)

Java 21+ / Spring Boot 3.5, PostgreSQL 17, React 18. Maven builds fourteen services and bundles all frontend dependencies as WebJars. No Node installation or external CDN is needed.

**Windows quick start:** Double-click **`Start Crest Bank.cmd`** in the project root. It builds missing service JARs with Maven, starts the database and all services, and opens [Crest Bank](http://127.0.0.1:8097/) when the bank is ready. Keep the terminal open. If already running, just open the link. After source changes, rebuild as described below.

## Run locally (Windows)

Use Windows PowerShell in the project root. Install a JDK and PostgreSQL with `initdb` and `pg_ctl` on the PATH. The Maven wrapper downloads Maven and dependencies on first use. For AI answers, run Ollama on localhost:11434 with `qwen2.5:0.5b` available. Without Ollama the assistant uses local guide text. Set `OLLAMA_MODEL` to use another installed model.

1. **First build or after editing the code** (stop the running app first):

   ```text
   .\mvnw.cmd package
   ```

2. **Everyday startup on an 8 GB PC** — run this one command and keep the terminal open:

   ```text
   java "@crest.args"
   ```

   Wait for `Open Crest Bank: http://127.0.0.1:8097` before opening the dashboard. Startup can take a minute on a busy PC. The assistant may finish starting first.

   For startup comparisons, use the `Started Bank` log line and compare runs with PostgreSQL in the same state. Starting a stopped database adds time to the desktop launch.

   The desktop launcher creates or reuses the private PostgreSQL database on 127.0.0.1:55439 and starts the packaged services. No Maven process stays open. The bank has a 256 MiB heap limit; each other service has a 128 MiB heap limit. Actual RAM also includes native JVM memory, PostgreSQL, browser and any loaded Ollama model. The assistant generates one answer at a time and requests a 30-second model idle timeout.

3. Open [Crest Bank](http://127.0.0.1:8097) once the terminal prints the URL. Choose **Explore demo account** or use the local-only identities below. In narrow windows, use **Menu** to switch sections. Press **Escape** to close the menu. The sign-out button stays in the header.

   | Role | Email | Password | PIN |
   |---|---|---|---|
   | Customer | saurav@crest.test | CrestDemo!2026 | 483920 |
   | Recipient | maya@crest.test | CrestDemo!2026 | 483920 |
   | Teller | teller@crest.test | CrestBranch!2026 | 615842 |
   | Administrator | admin@crest.test | CrestAdmin!2026 | — |

   Select **Admin dashboard** on the local sign-in screen to search customers and view audit history. Suspensions block sign-in and incoming and outgoing payments, including teller transactions. Reactivation requires a new sign-in. Staff identities are excluded from the customer list. Both changes require a reason and are logged with the administrator identity and timestamp.

   For new accounts, forgotten passwords and PIN resets, the local mail sink appends verification codes to `.local/mailbox.txt`. Use the latest code within ten minutes. The form shows the remaining time and offers **Resend code** after 30 seconds. A new code invalidates the previous one. The server limits requests to four per address in 15 minutes. Keep `.local` private: it also contains local data and generated credentials. Demo data persists. Resetting demo credentials changes the details required for demo sign-in.

   **Customer tools:** In **Send money**, enter another customer's email and choose **Save beneficiary**. Select a saved recipient to fill the address or remove them from your list. Saving never sends funds. **Activity** exports a selected IST month as PDF or Excel (`.xls`), including opening and closing balances, references and signed amounts. The current month is month-to-date. The compact PDF shortens long names and notes and uses `?` for unsupported characters; Excel preserves full text. Exports are capped at 2,500 transactions and one concurrent download to keep memory use bounded. **EMI calculator** estimates payments on a reducing balance, including zero-interest loans.

   **Deposits:** Customers can open a simulated fixed deposit (6.5% p.a.) or recurring deposit (6% p.a.) for 3, 6, 12, 24 or 36 months. The first ₹100–₹10,00,000 contribution is deducted immediately. RD instalments are manual and can be caught up until maturity. Each paid contribution earns simple interest for actual days until maturity divided by 365, rounded together to paise. Redeem manually at maturity. Early closure returns principal only. Each operation requires the transfer PIN and appears in account activity and statements.

   **Loans:** In the customer dashboard choose **Loans**, review the monthly EMI and total, and submit with a PIN. The demo offers ₹5,000–₹5,00,000 at 9% per year for 6, 12, 24 or 36 months. Only one pending or active loan is permitted. Sign in as an administrator and choose **Loans** to review and give a decision reason. Approval immediately credits savings. Sign back in as the customer to pay the next EMI manually. Instalments are rounded to paise and can be paid early without changing the scheduled total. Disbursements and repayments appear in statements.

   **Two-step sign-in:** Within five minutes of signing in, go to **Security → Set up authenticator**. Enter the key manually in a TOTP app (SHA-1, six digits, 30 seconds), confirm a code and store the one-time recovery code separately. Each authenticator code is accepted once. Both password and Google sign-ins require the second step when enabled. A recovery code signs you in and removes the old authenticator; enrol a new one afterwards. Password and PIN resets do not remove MFA. The local encryption key is `.local/mfa.key`; keep it private and back it up separately from the database.

   **Demo KYC:** Choose **Security → Submit demo KYC** as a customer. Sign in as an administrator and open **KYC review** to approve or decline with a reason. A declined customer can submit again. This exercises the review workflow with generated test references only; it does not establish a real identity or restrict product access.

   **Wallet:** Use **Wallet → UPI** with the simulated `saurav@crest` and `maya@crest` addresses. New customers can choose one permanent `@crest` address. Under **Wallet**, issue a simulated virtual debit card and choose its spending limit (₹1–₹10,000 per IST day). **Manage card & limit** freezes or unfreezes it. Try a card payment to `market@crest.test`. Only a display suffix is generated; the simulated card cannot be used externally. Both channels move demo balances inside Crest and require your transfer PIN.

   **Fraud alerts:** Admins can review payments of ₹5,000 or more and the third and subsequent payments from one customer within five minutes. These rules cover internal transfers, UPI and card payments. They flag posted payments for review, not automatic cancellation. Each resolution records the administrator, timestamp and note.

   **Reviewer notes:** Open **Admin dashboard → Fraud alerts → Reviewer notes** to add private notes before resolving a case. Each note records its author and time. Notes remain readable after review. Priority labels help administrators decide which open cases to review first. High priority means at least 24 hours outstanding, five or more payments in five minutes, or a high-value payment in a cluster of three or more. Labels do not determine whether a payment is fraudulent.

   **Cash flow:** In **Overview → Compare 6 months**, compare credits, debits and net movement for the current IST month and five previous months. These totals include loan and savings movements, not just purchases. Hiding your balance also hides the comparison.

   **Monthly spending:** Under **Compare 6 months**, choose **Set monthly budget** to track transfers, UPI and card payments. The budget repeats monthly and does not block payments. The forecast multiplies spending so far by the month's length divided by the current IST day number. The comparison uses the same dates last month, capped at its last day. The daily allowance divides the remaining budget across days left including today.

   **Overview → Set a goal** previews your progress against a savings target. Save one goal per customer, edit it or remove it at any time. The tracker uses the available savings balance, so spending reduces progress. It never transfers or reserves money. Hiding the balance also hides the progress and remaining amount.

   **Transaction search:** In **Activity**, enter part of a name, note or reference, select Money in or Money out and optionally choose an inclusive IST date range. Select **Search** or **Clear filters**. Search is scoped to your own activity. PDF and Excel exports always cover the selected month independently of these filters.

   **Session security:** Within five minutes of signing in, choose **Security → Sign out other devices**. Other sessions lose access on their next banking request. The current browser receives a new session ID and stays signed in. Tabs sharing that browser session stay signed in together. Complete any authenticator setup first; revoking other sessions cancels pending setup.

   **Security → Recent security activity** shows your 20 latest events in IST, starting with the V10 upgrade. It records completed password and Google sign-ins, the second step used when required, authenticator changes, password and PIN changes, and requests to sign out other devices. Choose **Refresh** to see updates. This is a history, not a list of currently connected devices.

   **Idle timeout:** After 14 minutes without a successful banking request, the dashboard warns you that one minute remains. Choose **Stay signed in** to validate your session and restart the 15-minute timer, or **Sign out**. Typing alone does not extend the session. Dashboard tabs sharing the same sign-in synchronize the countdown and sign-out through `BroadcastChannel` where supported.

   **Inbox:** Select **Inbox** in the customer dashboard header for payment, deposit, loan, KYC, card and security notifications. Use **Refresh** for new events. Mark individual messages or all messages through the newest displayed ID as read. Existing activity is imported as read during the V9 migration. PostgreSQL triggers create notifications in the same transaction as each event. Spring Data JPA reads the inbox; Spring JDBC updates read status.

   **Local API documentation:** After signing in, open **Security → Local API documentation** or [Swagger UI](http://127.0.0.1:8097/swagger-ui/index.html). The [OpenAPI JSON](http://127.0.0.1:8097/v3/api-docs) and UI are enabled only in the local profile. The UI allows trying GET requests with your current session.

   **View payment history** under a deposit or a funded loan shows the actual amounts credited to or debited from savings. Expand a payment to see its reference and IST timestamp. Customers can access only their own products.

   **Send money → Saved beneficiaries** lets you check the last five internal transfers to the selected recipient before sending. In **Admin dashboard**, choose **View account changes** under a customer to see only their suspension and reactivation records. **Show all customers** returns to the full audit log.

   **Receive → Request money:** Enter another customer's Crest email, ₹0.01–₹10,000 and an optional note. Only the payer can review and approve with their own transfer PIN or decline. The requester can cancel a pending request. Creating a request never debits either account. The completed transfer appears in Activity with the same reference shown on the paid request. Only the two participants can see it.

   **EMI calculator → View repayment schedule** shows principal, interest and remaining balance in 12-month pages. The schedule is illustrative and does not change a loan or account.

4. Press **Ctrl+C** to stop the Java services. To also stop the private database, run `pg_ctl stop -D .local/data -m fast` from the root. The next desktop startup restarts it.

## Troubleshooting

Run these commands in PowerShell from the project root. They inspect the local installation without changing the database.

| Symptom | Check and fix |
|---|---|
| `java`, `initdb` or `pg_ctl` not found | Run `Get-Command java, javac, initdb, pg_ctl`. Add the JDK and PostgreSQL `bin` directories to PATH, then reopen PowerShell. |
| Missing JAR or `Unable to access jarfile` | Confirm `Get-Location` is the folder containing `crest.args` and `pom.xml`. Stop the app and run `.\mvnw.cmd package` from that folder. |
| Port already in use | Run `netstat -ano` and `jps -l`. Check ports 8086–8099. If Crest is already running, open it rather than launching a second copy. Stop a previous Crest instance from its original terminal using Ctrl+C. |
| Code delivery failed | Check that `delivery-1.0.0.jar` is running and `.local/delivery.properties` exists. Restart the desktop launcher, then request a fresh code. |
| Browser reports connection refused | Wait for the bank startup message, then try `(Invoke-WebRequest -UseBasicParsing http://127.0.0.1:8097/api/csrf).StatusCode`. Expect `200`. Port 8080 is not used by Crest. |
| Database unavailable | Run `pg_ctl status -D .local/data` and check `Get-Content .local/postgres.log -Tail 20`. The desktop launcher starts the private cluster automatically. Keep the existing `.local` folder and use the same PostgreSQL major version. |
| Assistant returns guide text | Answers intentionally use verified guide text. For ambiguous questions, check `ollama list` for `qwen2.5:0.5b` and verify the local Ollama server is running if you want model-assisted passage selection. |
| Statement downloads fail | Check that `reports-1.0.0.jar` is running with `jps -l` and that `.local/reports.properties` exists. Only one export can run at a time. |

### Preserve a local installation

Stop the Java services with Ctrl+C, then stop the database with `pg_ctl stop -D .local/data -m fast -w`. Once stopped, make a private backup of `.local` including its hidden files. Keep an independent protected copy of `.local/mfa.key`. To restore on the same PC with the same PostgreSQL major version, stop the services and database, move the current `.local` aside, restore the complete backup at `.local`, then run `java "@crest.args"`. Never merge two database data directories.

## Development and tests

**Check encrypted delivery:** With the desktop stopped and the delivery JAR packaged, run `.\mvnw.cmd -pl bank test "-Dtest=DeliveryIT"`. It starts the delivery service on port 8089 with a temporary key and mailbox, sends a synthetic PIN reset code using the bank client, checks receipt, then stops the test service.

**Check a running desktop installation:** In a second PowerShell window, run:

```powershell
.\mvnw.cmd -pl bank test "-Dtest=DesktopIT"
```

This opt-in test uses its own cookie session and the default `saurav@crest.test` demo credentials. It checks the local profile, sign-in, account summary, customer/admin separation, repayment schedule, MCP guide answer, PDF and Excel responses, and logout. It keeps files in memory and makes no payments. If the demo password changed or MFA is enabled, use the isolated tests below instead. It does not require Ollama generation.

The bank compresses JavaScript, CSS and SVG responses of at least 1 KiB for gzip-capable clients. The three versioned React, React DOM and HTM scripts can be cached for one year. Keep `FrontendAssets.SCRIPTS` and `static/index.html` in sync when upgrading WebJars. Account data, CSRF tokens and the unversioned app script retain `no-store`.

The isolated banking integration tests use a test-only BCrypt encoder with cost 4 for temporary accounts. The packaged application uses cost 12. Test timings do not represent live authentication latency.

Run `.\mvnw.cmd verify "-Dbank.integration=true"` with the Java services stopped and the local database running. PostgreSQL tests create and drop their own random schema. Without that flag, Maven skips database tests. Bank tests use an in-memory mailbox; delivery tests use a temporary directory and a simulated SMTP sender. They do not contact Google or an SMTP provider. For separate development terminals, after the initial desktop setup run `.\mvnw.cmd -pl reports spring-boot:run "-Dspring-boot.run.profiles=local"` and repeat in separate terminals with `guide`, `assistant`, `planning`, `delivery`, `insights`, `triage`, `receipts`, `quotes`, `calendar`, `support`, `split`, `netting` and `bank` in place of `reports`.

## Architecture and contracts

```text
React browser → bank :8097 ┬→ PostgreSQL :55439 (ledger, sessions' account revisions, inbox)
                           ├→ assistant :8086 → guide :8090 and optional Ollama :11434
                           ├→ reports :8087 → PDF / XLS bytes
                           ├→ planning :8088 → monthly repayment breakdown
                           ├→ insights :8091 → spending forecast
                           ├→ triage :8092 → admin alert priority
                           ├→ receipts :8093 → individual PDF receipts
                           ├→ quotes :8094 → deposit term comparisons
                           ├→ calendar :8095 → bill reminders (.ics)
                           ├→ support :8096 → case routing and response targets
                           ├→ split :8098 → weighted expense allocation
                           ├→ netting :8099 → suggested group repayments
                           └→ delivery :8089 → local mailbox or SMTP
```

The browser only calls the bank. HTTP sessions live in the bank process, so restarting it requires signing in again. Balances and history persist in PostgreSQL.

- **Receive → Split expenses:** Create a private group of 2–12 names. Choose who paid and assign shares from 0 to 100. Equal shares split ₹100 among three as ₹33.34, ₹33.33 and ₹33.33. Spare paise go to the largest fractional shares, with ties broken by member order. Group balances combine all expenses and recorded repayments. Mark repaid only records a checklist entry; it never sends a payment or a request. Undo reverses the last active entry. Removing a group deletes its history.
- The bank sends only the amount and weights to `split` at `POST /allocate`, and only signed balances to `netting` at `POST /settle`. Names stay in the bank. The launcher generates `.local/split.properties` and `.local/netting.properties`. For manual setups, configure distinct random keys of 32+ characters (`SPLIT_KEY`, `NETTING_KEY`) shared between the bank and the corresponding service.

- **Support → New case:** Customers can send private messages to administrators and reopen resolved cases. In the admin Support queue, reply or reply and resolve. Customers receive an Inbox notice. The local routing service receives only the topic and opening time at `POST /route`. Security cases target the same IST day; payments target the next weekday, loans and deposits two weekdays, other topics three. Public holidays are not excluded. If routing fails, cases enter the general queue. The launcher generates `.local/support.properties`; manual configurations need a shared dedicated random `SUPPORT_KEY` (32+ characters) for bank and support.

- **Inbox → Monthly bills:** Track up to 30 recurring bills. Marking a bill paid applies only to the current IST month and never transfers funds. A day beyond month-end becomes the last day. Import a downloaded `.ics` into your calendar for 12 upcoming dates with reminder alarms. Imported events are independent copies. `POST /events` receives the reminder ID, name, day and start date, without balances or account details. The launcher generates `.local/calendar.properties`; manual deployments need a dedicated random `CALENDAR_KEY` (32+ characters) for bank and calendar.

- **Deposits → Compare deposit returns:** Compare five terms for an FD or RD without a PIN or debit. Interest uses actual days divided by 365, assuming on-time payments. Save up to ten private comparisons; saving refreshes the estimate for today's IST date. The quotes service receives only the opening date, type, rate and amount at `POST /compare`. The launcher creates `.local/quotes.properties`; for manual configuration set the same dedicated random `QUOTES_KEY` (32+ characters) for bank and quotes.

- **Receipts:** Expand a transaction in Overview or Activity with balances visible and choose **Download PDF receipt**. In **Activity → Verify a PDF receipt**, select the saved file while signed into the same account. The browser sends its SHA-256 fingerprint, not the file. A match confirms the exact bytes were issued to that account. The bank stores the fingerprint, owner, transaction reference and issue time. The renderer receives the account suffix, reference, party, signed amount and timestamp at `POST /receipt`. The launcher generates `.local/receipts.properties`; otherwise set the same dedicated random `RECEIPTS_KEY` (32+ characters) for bank and receipts.

- `triage/` receives up to 20 pending alert summaries at `POST /priorities`: amount in paise, recent outgoing payment count capped at five and an overdue flag. It receives no account IDs, emails or notes. The launcher creates `.local/triage.properties`; set a dedicated random `TRIAGE_KEY` (32+ characters) on bank and triage for non-local runs. If unavailable, reviews remain accessible without labels. Payment posting never calls this service.

- `insights/` receives only the IST date, current and prior spending totals and optional budget at `POST /forecast`. It has no account identifiers or database access. The launcher creates `.local/insights.properties`; for non-local use, set a dedicated random `INSIGHTS_KEY` (32+ characters) on insights and bank. If insights is down, the bank still returns actual spending and the budget.

- `guide/` ranks the curated help articles for the assistant at `POST /search`. It runs without a database or AI model. The desktop launcher creates `.local/guide.properties`. For non-local launches supply the same dedicated random `GUIDE_KEY` (32+ characters) to guide and assistant. The bank initializes the stateless MCP client once and reinitializes after errors. Clear matches, including savings goals, security history and EMI schedules, skip generation.

- `delivery/` receives encrypted verification messages at `POST /codes`. Only the bank generates and verifies codes. The delivery service has no database connection. It authenticates requests with AES-GCM, rejects stale messages and remembers recent nonces in memory to reject repeats. Both services must agree on local versus external mode. The launcher creates `.local/delivery.properties`; outside local mode supply a dedicated random `DELIVERY_KEY` (32 bytes encoded as 64 hexadecimal characters) to bank and delivery, and configure SMTP only on delivery.

- `planning/` runs a database-free reducing-balance calculator. The bank sends only principal, annual rate and term to `POST /schedule`. The desktop launcher creates `.local/planning.properties`. For manual launches, start `planning` like `reports`; outside the local profile set the same dedicated random `PLANNING_KEY` (32+ characters) on bank and planning. Basic EMI estimates remain available in the browser if planning stops.

- `bank/` serves React, REST, Spring Security, recovery and the ledger. Transactions are INR only. Requests take decimal rupees from ₹0.01 through ₹10,000. Responses use signed integer **paise**; the original internal `payment.cents` column is the minor-unit count. Statement months use Asia/Kolkata. No exchange-rate conversion occurs.
- `reports/` renders monthly PDF and Excel files on `127.0.0.1:8087`. The bank authorizes the customer, selects the month and sends only the account suffix, month, opening balance and transaction rows to `POST /statements/{pdf|xls}`. The renderer uses a dedicated bearer key from `.local/reports.properties`, rejects browser-origin requests, has no database connection and handles one export at a time. If it stops, only statement downloads are unavailable.
- A payment is one record with equal debit and credit. Balances are computed from the ledger. The debited customer row is locked during funds checks. Reuse the same UUID and payload when retrying an uncertain request. The server rejects changed details under an existing reference. Teller cash entries use the branch drawer as counterparty and require a unique receipt. Drawer signs on the UI represent physical cash movement.
- `assistant/` exposes stateless MCP Streamable HTTP at `http://127.0.0.1:8086/mcp` with a bearer service key. `search_guide` ranks curated passages using whole words and topic aliases. `ask_guide` answers clear matches and comparisons of two distinct topics directly from the guide. For ambiguous matches, local Ollama selects one or both retrieved passages. The assistant displays only the original text. It returns both passages if the model is busy, fails or takes more than two seconds after retrieval. Only one inference runs at a time, even after a timeout. The service has no database connection or payment tools.

### REST

Keep the HttpOnly `CRESTSESSION` cookie. Session tracking is cookie-only. Get `token` from `GET /api/csrf`, then send `X-CSRF-TOKEN` for each POST. Use `Accept: application/json` on password login to get the updated session state and fresh token directly. After MFA verification, request `/api/csrf` again. Send credentials and verification codes in the body, never in the URL. Parameters are form-encoded unless noted.

| Endpoint | Request |
|---|---|
| `POST /login` | `username` (email), `password`. With `Accept: application/json`, returns 200 and the same fields as `/api/csrf`. Otherwise 204; fetch a fresh token. |
| `POST /logout` | Ends the session and expires the cookie. With `Accept: application/json`, returns 204 instead of redirecting to `/`. |
| `GET /api/groups`, `POST /api/groups` | List private groups or create one with JSON `title` and `people` (array of names). |
| `GET /api/groups/{id}` | Group history, balances, revision and suggested repayments. |
| `POST /api/groups/{id}/expense` | JSON `revision`, `label`, zero-based `payer`, `amount` in paise (1–100000000), `weights` in member order. |
| `POST /api/groups/{id}/repay?revision=N` | JSON `debtor`, `creditor` (member indexes) and `amount` in paise. |
| `POST /api/groups/{id}/undo`, `POST /api/groups/{id}/remove` | Supply current `revision` to undo the latest active entry or delete the whole group. |
| `GET /api/support?page=0` | Customer cases or administrator queue, open first, 20 per page. |
| `POST /api/support` | Form `id` (retry UUID), `topic` (SECURITY, PAYMENT, LOAN, DEPOSIT, OTHER), `body` (3–600 characters). |
| `GET /api/support/{id}` | Case messages, history, revision and closure state. |
| `POST /api/support/{id}` | Form `revision`, `action` (REPLY, RESOLVE, REOPEN) and `body` except on reopen. |
| `GET /api/bills` | Current IST date and customer bill checklist. |
| `POST /api/bills` | Form `label`, `day` (1–31), `amount` in paise (1–1000000000). |
| `POST /api/bills/{id}/mark` | Current `due` date (YYYY-MM-DD) and `paid` (true/false). |
| `POST /api/bills/{id}/remove` | Remove a reminder and its paid marks. |
| `GET /api/bills/{id}/calendar` | Download 12 upcoming all-day events as an iCalendar file. |
| `POST /api/quotes` | Form `kind` (FD/RD), `amount` in paise (10000–100000000), optional `save=true`. |
| `GET /api/quotes` | Customer's saved comparisons with terms and maturity dates. |
| `POST /api/quotes/{id}/remove` | Remove a comparison and its five term estimates. |
| `GET /api/admin/alerts/{id}/notes?page=0` | Administrator only. Latest 20 private notes per page. |
| `POST /api/admin/alerts/{id}/notes` | Administrator only. Append a `note` of 3–300 characters to an open alert. |
| `GET /api/requests?page=0` | Incoming and outgoing requests, pending first, 20 per page. |
| `POST /api/requests` | JSON `{"id":"<UUID>","email":"maya@crest.test","amount":"50.00","note":"Lunch"}`. Retry with the same reference and payload. |
| `POST /api/requests/{id}` | Form field `action`: `PAY` (also requires `pin`), `DECLINE` or `CANCEL`. Repeating a completed action does not post another transfer. |
| `GET /api/budget` | Customer spending in paise; `forecast` is null when insights is unavailable. |
| `POST /api/budget` | `paise` from 100 through 10000000000. Sets a recurring monthly budget. |
| `POST /api/budget/remove` | Remove the current customer's monthly budget. |
| `GET /api/goal` | Customer's goal label and target in paise. A zero target means no goal is set. |
| `POST /api/goal` | Set or replace the goal with JSON `{"label":"Emergency fund","target":2500000}`. Range ₹1–₹10 crore. |
| `POST /api/goal/remove` | Remove only the signed-in customer's goal. |
| `GET /api/sessions/history` | Latest 20 security events for the signed-in account, newest first. Returns action and timestamp only. |
| `GET /api/loans/{id}/history` | Owner only. Disbursement and posted EMI payments, including signed paise, timestamp and reference. |
| `GET /api/deposits/{id}/history` | Owner only. Contributions and closure payout, including signed paise, timestamp and reference. |
| `POST /api/planning/schedule` | `paise` (100–10000000000), `basisPoints` (0–12000; 900 = 9%), `months` (1–480). Monthly principal, interest and remaining balance in paise. |
| `GET /api/mfa` | Authenticator enrolment status |
| `POST /api/mfa/setup` | Start setup after recent primary sign-in |
| `POST /api/mfa/enable` | `code` from authenticator, returns one-time recovery code |
| `POST /api/mfa/verify` | `code` for a pending sign-in (`pending` from `/api/csrf`) |
| `POST /api/mfa/disable` | `code` from authenticator or recovery |
| `GET /api/kyc?page=0` | Customer history or administrator queue |
| `POST /api/kyc` | Create a demo request |
| `POST /api/admin/kyc/{id}` | `approved` (boolean), `reason` |
| `POST /api/code` | `email`, `purpose` (`REGISTER`, `PASSWORD`, `PIN`); returns `sent` and `validForMs` for the expiry countdown |
| `POST /api/reset` | `email`, `purpose`, `code`; registration adds `name`, `password`, `pin`; recovery adds the new `password` or `pin` |
| `GET /api/overview` | Dashboard snapshot: account, monthly totals, six months of cash flow, unread count, customer savings goal and five latest entries. Administrators skip ledger queries. |
| `GET /api/account?page=0` | Current account, monthly totals, six `cashFlow` months oldest first (including empty months), unread count, customer savings goal and 20 activity entries per page |
| `GET /api/activity?page=0` | Up to 20 entries without recalculating totals |
| `POST /api/activity/search` | JSON: `{"query":"Dinner","direction":"OUT","from":"2026-12-01","to":"2026-12-31","page":0}`. Optional filters; direction `ALL`, `IN` or `OUT`. Returns `items` and `more`. |
| `POST /api/sessions/revoke-others` | Revoke other sessions after recent sign-in and rotate the current session ID |
| `POST /api/sessions/extend` | CSRF-protected renewal of a fully authenticated, active session. Returns `idleSeconds`; revoked sessions must sign in again. |
| `GET /api/notifications?page=0` | Newest first, 20 per page, unread count and `more` flag |
| `GET /api/notifications/count` | Current account’s unread count |
| `POST /api/notifications/{id}/read` | Mark one read; form field `through=true` includes older messages |
| `GET /api/wallet` | Customer's UPI address, card suffix and limits in paise |
| `POST /api/wallet/upi` | `handle` (without `@crest`), `pin` |
| `POST /api/wallet/card` | JSON: `{"limit":"2000.00","frozen":false,"pin":"<six digits>"}` |
| `POST /api/wallet/pay/{channel}` | `UPI` or `CARD`; same JSON as `/api/transfers`, with the recipient's UPI address or merchant email |
| `GET /api/admin/alerts?page=0&status=ALL` | Administrator review queue. `ALL` lists unresolved alerts first; `OPEN` and `REVIEWED` filter by status. Resolved alerts include the reviewer and review timestamp. |
| `POST /api/admin/alerts/{paymentId}` | `resolution` (5–200 characters); records one decision per alert |
| `GET /api/loans?page=0` | Customer's own loans or administrator review list, 20 per page |
| `POST /api/loans` | JSON: `{"id":"<UUID>","amount":"50000","months":12,"purpose":"Repairs","pin":"<six digits>"}` |
| `POST /api/admin/loans/{id}` | Administrator decision: `{"approve":true,"reason":"Review passed"}` |
| `POST /api/loans/{id}/repay` | JSON: `{"installment":1,"pin":"<six digits>"}` using the next scheduled number |
| `GET /api/deposits` | Signed-in customer's FD and RD plans, instalments, maturity and payouts |
| `POST /api/deposits` | JSON: `{"id":"<UUID>","kind":"FD","amount":"1000.00","months":12,"pin":"<six digits>"}`. Use `RD` for monthly contributions. Reuse the same ID to retry. |
| `POST /api/deposits/{id}` | JSON: `{"action":"PAY","paid":1,"pin":"<six digits>"}`. Use the current paid count and `PAY` or `CLOSE`. |
| `GET /api/beneficiaries` | Current customer's saved recipients |
| `POST /api/beneficiaries` | `email` of another active customer |
| `POST /api/beneficiaries/{id}/remove` | Remove from the signed-in customer's list only |
| `GET /api/beneficiaries/{id}/history` | The five latest outgoing internal transfers to a saved recipient. Excludes UPI and card payments. |
| `GET /api/statements/{format}?month=2026-12` | Customer-only attachment; `pdf` or `xls`, month in `YYYY-MM` format |
| `POST /api/receipts/{id}` | PDF for one entry from the customer's own ledger. |
| `POST /api/receipts/verify` | Form field `digest`: 64 lowercase hexadecimal characters. Returns `matched`, plus reference and issue time on a match. |
| `POST /api/transfers` | JSON: `{"id":"<UUID>","recipient":"maya@crest.test","amount":"125.50","memo":"Lunch","pin":"<six digits>"}` |
| `POST /api/teller/DEPOSIT` or `/WITHDRAWAL` | Same JSON shape, `recipient` identifies the customer, `memo` is an uppercase receipt reference, `pin` is the teller PIN |
| `POST /api/chat` | `question` (up to 500 characters) |
| `GET /api/admin/customers?search=&page=0` | Administrator only: search names and emails; returns 20 customers and overall counts |
| `POST /api/admin/customers/{account}/status` | Administrator only: JSON `{"suspended":true,"revision":0,"reason":"Identity review"}` using the current customer revision |
| `GET /api/admin/history?page=0` | Administrator only: newest 20 account status events per page. Optional `account` UUID filters by customer. |

## Optional Windows provider checks

Stop the regular desktop instance first. After packaging, double-click **`Start Crest Providers.cmd`**. Choose **1** (Google), **2** (SMTP) or **3** (both). Enter credentials only in the Windows console. Secret prompts hide input. The launcher does not save credentials to project files.

- **Google:** Use a Web application OAuth client with the exact redirect URI `http://127.0.0.1:8097/login/oauth2/code/google`. Enter its client ID and secret. In the browser select **Continue with Google** and sign in with an allowed test user. Use a verified address not already registered by password. A successful login opens a new local demo account or returns to the existing Google-linked account.
  - If the client is rejected, use the full secret for that same Web client, not its masked preview or an API key. If the secret is no longer available, create a replacement in Google Cloud and restart the launcher.
  - If the session is lost, begin at `http://127.0.0.1:8097/` in one browser tab with cookies enabled. Avoid switching to `localhost` or refreshing the callback. If access is denied, check the OAuth app's Audience and test users.
  - The sign-in page reports only a failure category. Do not share authorization URLs, codes, client secrets or tokens. Crest validates the signed ID token and uses its verified email and subject. When required email claims are missing, it requests Google UserInfo.
- **SMTP:** Use an authenticated STARTTLS server, typically port 587. Enter its host, port, username, verified sender, one recipient address you control and the provider's SMTP password. Select **Open an account** with that recipient to request a code. Check the actual email inbox. You can stop before completing registration. This mode rejects other recipients and never falls back to `.local/mailbox.txt`.

Press **Ctrl+C** and use **`Start Crest Bank.cmd`** to return to normal local mode. Both launchers use the same local simulation database.

## Non-demo configuration

Set `MFA_KEY` on the bank to a dedicated secret of 32 random bytes encoded as 64 hexadecimal characters. Keep it stable across restarts. The demo KYC endpoints are a simulation, not an external verification provider.

Use a fresh PostgreSQL database. Never enable `local` outside development. Supply `DB_URL`, `DB_USER`, `DB_PASSWORD` to the bank. Share a random `ASSISTANT_KEY` between bank and assistant, and a different random `REPORTS_KEY` between bank and reports (32+ characters each). Set `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` for authenticated STARTTLS delivery. Use HTTPS with the secure session cookie. All services bind to loopback by default. Flyway runs Java migrations at startup.

For Google OAuth 2.0 / OpenID Connect, enable Spring profile `google` on the bank (`local,google` for development), set `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`, and register the exact callback `{baseUrl}/login/oauth2/code/google`. Google accounts use verified email and issuer-specific subject; existing password accounts are not automatically linked. Set an initial transfer PIN in Security. Google passwords must be changed through Google.

There is no public role-grant endpoint. A database administrator provisions a **dedicated** verified staff identity with no prior customer transactions by setting either `customer.teller` or `customer.administrator` and incrementing `revision` to revoke existing sessions. The two roles are mutually exclusive. Do not repurpose customer accounts. Only tellers can record physical cash receipts; customer identity verification and cash handling occur outside the software. Administrators can review and suspend customer accounts but cannot transfer money. Each status change and its `account_event` record commit in one database transaction.

This is a local banking application with simulated funds, not a certified core banking platform. Real-money use requires independent security review, staff MFA and approval controls, reconciliation, audit retention and regulatory validation. No external payment rail is connected.
