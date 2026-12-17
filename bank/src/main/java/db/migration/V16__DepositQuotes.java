package db.migration;

import org.flywaydb.core.api.migration.*;

public class V16__DepositQuotes extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table deposit_quote (
                    id uuid primary key,
                    owner uuid not null references customer,
                    opened date not null,
                    kind varchar(2) not null check(kind in ('FD','RD')),
                    amount bigint not null check(amount between 10000 and 100000000),
                    rate_bps integer not null,
                    unique(owner,opened,kind,amount,rate_bps)
                );
                create table quote_term (
                    id uuid primary key,
                    quote_id uuid not null references deposit_quote on delete cascade,
                    months integer not null check(months in (3,6,12,24,36)),
                    maturity date not null,
                    principal bigint not null check(principal>0),
                    interest bigint not null check(interest>=0),
                    unique(quote_id,months)
                );
                """);
        }
    }
}
