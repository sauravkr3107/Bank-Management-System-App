package db.migration;

import org.flywaydb.core.api.migration.*;

public class V6__Loans extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table loan (
                    id uuid primary key,
                    borrower uuid not null references customer,
                    principal bigint not null check (principal between 500000 and 50000000),
                    months integer not null check (months in (6,12,24,36)),
                    emi bigint not null check (emi>0),
                    purpose varchar(100) not null,
                    status text not null default 'PENDING' check(status in ('PENDING','ACTIVE','DECLINED','PAID')),
                    submitted timestamptz not null default clock_timestamp(),
                    reviewer uuid references customer,
                    reviewed timestamptz,
                    reason varchar(200),
                    paid integer not null default 0 check(paid between 0 and months),
                    check (reviewer<>borrower),
                    check ((status='PENDING')=(reviewer is null)),
                    check ((status='PAID')=(paid=months))
                );
                create unique index one_open_loan on loan(borrower) where status in ('PENDING','ACTIVE');
                create index loan_history on loan(borrower,submitted desc);
                create table loan_entry (
                    id uuid primary key,
                    loan_id uuid not null references loan,
                    installment integer not null check (installment between 0 and 36),
                    paise bigint not null,
                    created_at timestamptz not null default clock_timestamp(),
                    unique(loan_id,installment),
                    check ((installment=0 and paise>0) or (installment>0 and paise<0))
                );
                alter view account_activity rename to transfer_and_savings_activity;
                create view account_activity as
                    select * from transfer_and_savings_activity
                    union all
                    select e.id,l.borrower,'Personal loan',e.paise,
                        case when e.installment=0 then 'Disbursement' else 'EMI '||e.installment end
                        ||' - '||right(l.id::text,8),e.created_at
                    from loan_entry e join loan l on l.id=e.loan_id;
                """);
        }
    }
}
