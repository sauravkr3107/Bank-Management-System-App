package db.migration;

import org.flywaydb.core.api.migration.*;

public class V8__Wallet extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                alter table payment drop constraint payment_operation_check;
                alter table payment add constraint payment_operation_check
                    check(operation in ('TRANSFER','DEPOSIT','WITHDRAWAL','UPI','CARD'));
                drop index cash_receipt;
                create unique index cash_receipt on payment(memo) where operation in ('DEPOSIT','WITHDRAWAL');
                create table upi_address (
                    owner uuid primary key references customer,
                    address text unique not null check(address ~ '^[a-z][a-z0-9]{2,23}@crest$')
                );
                create table virtual_card (
                    owner uuid primary key references customer,
                    suffix text not null check(suffix ~ '^[0-9]{4}$'),
                    frozen boolean not null default false,
                    daily_limit bigint not null check(daily_limit between 100 and 1000000)
                );
                create table payment_alert (
                    payment_id uuid primary key references payment,
                    reason text not null,
                    reviewer uuid references customer,
                    reviewed timestamptz,
                    resolution varchar(200)
                );
                """);
        }
    }
}
