# Crest Bank · Banking management system

A full-stack banking simulation built around one rule: **a payment retry must never debit the customer twice.** Customers, tellers and administrators use a React dashboard backed by a shared PostgreSQL ledger.

**Java 21 · Spring Boot 3.5 · Spring Security · React 18 · PostgreSQL 17 · Maven**

**[Watch the 20-second tour](docs/crest-tour.webm)** · [Screenshots](#screenshots) · [Run locally](#run-locally) · [Architecture](#architecture) · [REST API](docs/technical-guide.md#rest) · [Tests](#tests) · [Technical guide](docs/technical-guide.md)

## Engineering highlights

> **Two simultaneous ₹9,000 transfers. One debit.** In a PostgreSQL integration test, the account can cover only one transfer. The bank rejects the second and returns the original payment ID when the first is retried. [See the test](bank/src/test/java/crest/BankTest.java#L914-L938) · [Inspect the transaction](bank/src/main/java/crest/Ledger.java#L139-L177)

| Focus | What the project demonstrates |
| --- | --- |
| **Performance** | **47% lower median dashboard API latency** in a local comparison, from **211 ms to 112 ms**, after combining account and savings-goal retrieval. [Measurements](#performance) |
| **Backend architecture** | **14 Spring Boot microservices · 33 JPA entities.** One service owns ledger writes. Reporting, planning and AI services operate without permission to move funds. [Architecture](#architecture) · [ER diagram](#database) |
| **Security** | Spring Security enforces **role-based access and MFA** on the server. Tests verify that pending MFA sessions cannot read account data and that used authenticator codes are rejected. [Security test](bank/src/test/java/crest/BankTest.java#L626-L662) |
| **Applied AI** | **MCP, RAG and local Ollama** power a guide-based assistant. Clear questions skip model inference, reducing one savings-goal response from **30.9 s to 56 ms** locally. [How it works](#engineering-decisions) |
| **End-to-end testing** | **Five desktop smoke tests passed** against the running services, covering sign-in, permissions, repayment schedules, assistant responses and statement downloads. [Test results](#tests) |

![Customer dashboard showing the available balance, monthly cash flow, savings goal and recent transactions](docs/overview.jpg)

The video and screenshots show the running application with demo data. The project runs locally and uses simulated funds, UPI payments, cards and KYC decisions.

## Why this project

A customer submits a transfer, loses the connection and presses **Send** again. Did the first payment succeed? A teller needs a matching ledger entry, the customer needs a receipt, and an administrator may need to investigate the payment. Crest Bank connects those workflows through a shared payment reference while limiting what each role can see and do.

The design keeps financial writes in one service. Calculators, statement generation and the assistant can evolve separately without needing permission to debit an account.

## What you can do

| Area | Features |
| --- | --- |
| Everyday banking | Send money, save beneficiaries, request payments, search transactions by date and direction, and compare six months of cash flow. |
| Wallet | Create a simulated UPI address, issue a virtual debit card, freeze it and set a daily spending limit. |
| Deposits and loans | Compare fixed and recurring deposits, pay instalments, redeem deposits, apply for loans and inspect monthly principal and interest. |
| Planning | Set savings goals and monthly budgets, view spending forecasts, track recurring bills and export calendar reminders. |
| Shared expenses | Split costs by weight, track group balances, review suggested repayments and undo entries. |
| Documents | Export monthly PDF or Excel statements, download individual PDF receipts and verify a receipt by its SHA-256 digest. |
| Security | Register, recover a password or PIN, enable authenticator MFA, review security events and revoke other sessions. Google OpenID Connect is optional. |
| Branch and administration | Post teller deposits and withdrawals, review loans and KYC requests, investigate payment alerts, add private notes and audit account suspensions. |
| Help and support | Read notifications, open and reopen private support cases, and ask questions about the banking guide. |

## Screenshots

| Local sign-in and demo roles | EMI calculator | Assistant answering from the guide |
| :---: | :---: | :---: |
| [![Sign-in screen](docs/login.jpg)](docs/login.jpg) | [![Repayment estimate for a ₹5,00,000 loan](docs/emi.jpg)](docs/emi.jpg) | [![Explanation of savings goal tracking](docs/assistant.jpg)](docs/assistant.jpg) |

## Payment correctness

The [PostgreSQL integration test](bank/src/test/java/crest/BankTest.java#L914-L938) starts two ₹9,000 transfers together using different request IDs. The account can cover either transfer, but not both. The test checks that exactly one succeeds, then retries the winner and verifies that the final balance fell by **₹9,000 only once**.

| Failure scenario | How the bank handles it | Evidence |
| --- | --- | --- |
| Two requests spend the same available funds | Lock both account rows in UUID order, then check available funds and post within one transaction. | [Transaction and locking](bank/src/main/java/crest/Ledger.java#L139-L177) |
| A client retries after losing the response | Return the original ID for a matching request. Reject a reused ID if the participants, amount, memo or operation differ. | [Reference check](bank/src/main/java/crest/Ledger.java#L154-L160) |
| Two card purchases compete for the remaining daily limit | Check the combined daily spend while holding the account lock. | [Concurrent card test](bank/src/test/java/crest/BankTest.java#L220-L257) |
| A customer submits a staff-only operation directly to the API | Enforce the role on the server, independently of which controls React displays. | [Role boundary test](bank/src/test/java/crest/BankTest.java#L290-L329) |

## Performance

| Local measurement | Before | After | Change |
| --- | ---: | ---: | --- |
| Dashboard API, median response time | 211 ms | 112 ms | Combined account and savings-goal retrieval in `GET /api/overview`. |
| Assistant: setting a savings goal | 30.9 s | 56 ms | Return the matching guide passage directly. |
| Assistant: comparing a balance with a savings goal | 11.9 s | 68 ms | Retrieve both topics without waiting for model selection. |

These are development measurements from a local Windows installation. The assistant rows are individual examples, not averages. They illustrate the benefit of skipping model inference for clear questions. They do not measure concurrent traffic or predict hosted performance.

## Run locally

On Windows, install **JDK 21 or newer** and **PostgreSQL 17**. Put `java`, `javac`, `initdb` and `pg_ctl` on `PATH`. The Maven wrapper downloads dependencies on the first build. React ships with the application through WebJars, so you don't need Node.js, npm or Docker.

If you already have the source, double-click **`Start Crest Bank.cmd`** in the project root. For a fresh checkout, run these commands in PowerShell with Git installed:

```powershell
git clone https://github.com/sauravkr3107/Bank-Management-System-App.git
cd Bank-Management-System-App
.\mvnw.cmd package
java "@crest.args"
```

The launcher starts a private PostgreSQL cluster and all 14 services. Wait for `Open Crest Bank`, then visit **[http://127.0.0.1:8097](http://127.0.0.1:8097/)** and choose **Explore demo account**. Use **Ctrl+C** in the launch window to stop the Java services.

### A two-minute walkthrough

1. **Overview:** Select **Compare 6 months** to inspect money in and out.
2. **EMI calculator:** Enter ₹5,00,000 at 9% for 60 months. Open **View repayment schedule** to see how each instalment splits between interest and principal. This does not create a loan.
3. **Assistant:** Ask “How do I set a savings goal?” The answer explains why tracking a target doesn't lock funds.
4. **Activity:** Select a month and download a PDF or Excel statement.
5. **Sign out** and choose **Admin dashboard** or **Teller desk** to explore role-specific tools.

For a simulated transfer, use `maya@crest.test` as the recipient and the default customer PIN `483920`. Demo changes persist across restarts. Keep `.local/` private: it holds the database, mailbox and generated keys.

[Demo accounts and setup](docs/technical-guide.md#run-locally-windows) · [Google and SMTP setup](docs/technical-guide.md#optional-windows-provider-checks) · [Troubleshooting](docs/technical-guide.md#troubleshooting) · [Backup and restore](docs/technical-guide.md#preserve-a-local-installation)

## Architecture

The [bank service](bank/src/main/java/crest/Bank.java) serves React, authenticates requests and owns the ledger. The browser uses one origin. The bank calls supporting services over loopback; there is no separate API gateway. Each box below groups related services by responsibility.

```mermaid
flowchart TB
    UI["React 18 · HTM · WebJars"] --> Bank["Bank :8097 · REST · Spring Security"]
    Bank --> DB[("PostgreSQL :55439")]
    Bank --> Docs["Reports :8087 · Receipts :8093"]
    Bank --> Finance["Planning :8088 · Insights :8091 · Quotes :8094"]
    Bank --> Ops["Triage :8092 · Support :8096 · Calendar :8095"]
    Bank --> Groups["Split :8098 · Netting :8099"]
    Bank --> Delivery["Delivery :8089"]
    Delivery --> Mail["Local mailbox or SMTP"]
    Bank -->|MCP| Assistant["Assistant :8086"]
    Assistant --> Guide["Guide :8090"]
    Assistant -.-> Model["Optional Ollama :11434"]
```

### Engineering decisions

- **Money and dates:** The [ledger](bank/src/main/java/crest/Ledger.java) converts decimal rupees to integer paise without rounding away extra precision. The UI uses Indian digit grouping. [Statement tests](bank/src/test/java/crest/BankTest.java#L847-L862) check which month a transaction belongs to at midnight in IST.
- **Access control:** Spring Security handles sessions, CSRF protection and role checks. Passwords use BCrypt. Optional Google OAuth 2.0 / OpenID Connect requires a verified email and does not silently link an existing password account.
- **Local AI:** The [assistant](assistant/) uses the Model Context Protocol (MCP) and retrieval-augmented generation (RAG) over a [curated guide](guide/). Clear matches return directly. For ambiguous questions, Ollama can select retrieved passages. The assistant has no ledger access or payment tools. To enable model selection, install Ollama and run `ollama pull qwen2.5:0.5b`.
- **Desktop memory:** The [launcher](bank/src/main/java/local/Desktop.java) uses a 256 MiB heap limit for the bank and 128 MiB per supporting JVM. These limits exclude native JVM memory, PostgreSQL and the optional model.

## Database

Spring Data JPA maps **33 entities**. The bank also uses JDBC for ledger queries and locking. [Flyway migrations](bank/src/main/java/db/migration/) define the schema. This ER diagram shows selected relationships; each payment references a customer twice, once per role.

```mermaid
erDiagram
    customer ||--o{ payment : sends
    customer ||--o{ payment : receives
    payment ||--o| payment_alert : triggers
    payment_alert ||--o{ review_note : collects
    customer ||--o| virtual_card : owns
    customer ||--o| upi_address : registers
    customer ||--o{ savings_plan : opens
    savings_plan ||--o{ savings_entry : records
    customer ||--o{ loan : borrows
    loan ||--o{ loan_entry : records
    customer ||--o{ support_case : opens
    support_case ||--o{ case_message : contains
```

## API documentation

Browse the [REST reference](docs/technical-guide.md#rest) without running the project. For interactive documentation, sign in locally and open [Swagger UI](http://127.0.0.1:8097/swagger-ui/index.html) or [OpenAPI JSON](http://127.0.0.1:8097/v3/api-docs). Swagger's local interface allows trying GET requests.

| Endpoint | Purpose |
| --- | --- |
| `GET /api/overview` | Load the customer's balance, cash flow and savings goal. |
| `POST /api/transfers` | Submit a PIN-authorized transfer with a unique request ID. |
| `POST /api/planning/schedule` | Calculate an amortization schedule without opening a loan. |
| `GET /api/statements/pdf?month=2026-12` | Download a monthly statement for the signed-in customer. |
| `POST /api/chat` | Retrieve an answer from the banking guide. |

## Tests

The following results come from separate local Maven runs. The banking tests use a temporary PostgreSQL schema. The desktop suite exercises the packaged services over HTTP.

| Suite | Result | Coverage |
| --- | ---: | --- |
| [BankTest](bank/src/test/java/crest/BankTest.java) | 35 passed | PostgreSQL integration, permissions, payment concurrency and banking workflows |
| [Delivery tests](delivery/src/test/) | 4 passed | Encrypted verification-code delivery and simulated SMTP |
| [DesktopIT](bank/src/test/java/crest/DesktopIT.java) | 5 passed | Running services, sign-in, role isolation, planning, assistant and statement downloads |
| [OIDC callback fixture](bank/src/test/java/crest/GoogleStub.java) | 1 passed | Separate follow-up test with a simulated provider, including rejected credentials and signed identity claims |

These results do not verify live Google sign-in or external email delivery.

```powershell
# Run against the default desktop demo while it is running
.\mvnw.cmd -pl bank test "-Dtest=DesktopIT"

# Stop the Java services first; keep the private PostgreSQL cluster running
.\mvnw.cmd verify "-Dbank.integration=true"
```

See the [technical guide](docs/technical-guide.md#development-and-tests) for isolated test schemas, delivery checks and service-by-service startup.

## Roadmap

These items are planned, not part of the current build.

- **Repeatable benchmarks:** Record hardware, warm-up runs, sample sizes and median and p95 latency for dashboard and assistant requests.
- **Hosted demo:** Deploy an isolated environment with synthetic accounts, HTTPS and scheduled data resets. Keep the local recovery mailbox and staff shortcuts disabled.
- **Gateway and service discovery:** Evaluate Spring Cloud Gateway for public routing and rate limits. Introduce service discovery if replicas move beyond the current fixed loopback ports.

## Author

**Saurav Kumar** · [GitHub profile](https://github.com/sauravkr3107) · [Project repository](https://github.com/sauravkr3107/Bank-Management-System-App)

[Back to top](#crest-bank--banking-management-system)
