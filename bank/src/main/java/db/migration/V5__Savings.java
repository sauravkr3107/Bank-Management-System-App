package db.migration;

import org.flywaydb.core.api.migration.*;

public class V5__Savings extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table savings_plan (
                    id uuid primary key,
                    owner uuid not null references customer,
                    kind text not null check (kind in ('FD','RD')),
                    amount bigint not null check (amount between 10000 and 100000000),
                    months integer not null check (months in (3,6,12,24,36)),
                    rate_bps integer not null check (rate_bps between 0 and 10000),
                    opened date not null default current_date
                );
                create index plans_by_owner on savings_plan(owner,opened desc);
                create table savings_entry (
                    id uuid primary key,
                    plan uuid not null references savings_plan,
                    installment integer not null check (installment between 0 and 36),
                    paise bigint not null,
                    created_at timestamptz not null default clock_timestamp(),
                    unique(plan,installment),
                    check ((installment=0 and paise>0) or (installment>0 and paise<0))
                );
                create view account_activity as
                    select p.id,p.sender as account,c.display_name as party,-p.cents as paise,
                        case when operation='TRANSFER' then memo else initcap(operation)||' - '||memo end as note,p.created_at
                    from payment p join customer c on c.account=p.recipient
                    union all
                    select p.id,p.recipient,c.display_name,p.cents,
                        case when operation='TRANSFER' then memo else initcap(operation)||' - '||memo end,p.created_at
                    from payment p join customer c on c.account=p.sender
                    union all
                    select e.id,s.owner,case s.kind when 'FD' then 'Fixed deposit' else 'Recurring deposit' end,
                        e.paise,case when e.installment=0 then 'Closure' else 'Contribution '||e.installment end
                        ||' - '||right(s.id::text,8),e.created_at
                    from savings_entry e join savings_plan s on s.id=e.plan;
                """);
        }
    }
}
