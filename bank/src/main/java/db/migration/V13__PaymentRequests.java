package db.migration;

import org.flywaydb.core.api.migration.*;

public class V13__PaymentRequests extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table payment_request (
                    id uuid primary key,
                    requester uuid not null references customer,
                    payer uuid not null references customer,
                    paise bigint not null check(paise between 1 and 1000000),
                    note varchar(100) not null,
                    created_at timestamptz not null default clock_timestamp(),
                    status varchar(12) not null default 'PENDING'
                        check(status in ('PENDING','PAID','DECLINED','CANCELLED')),
                    payment_id uuid unique references payment,
                    check(requester<>payer),
                    check((status='PAID')=(payment_id is not null))
                );
                create index requests_in on payment_request(payer,created_at desc);
                create index requests_out on payment_request(requester,created_at desc);
                """);
        }
    }
}
