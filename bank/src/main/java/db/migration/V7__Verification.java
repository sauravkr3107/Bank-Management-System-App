package db.migration;

import org.flywaydb.core.api.migration.*;

public class V7__Verification extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table authenticator (
                    account uuid primary key references customer,
                    encrypted bytea not null,
                    last_step bigint not null,
                    recovery bytea not null
                );
                create table kyc_request (
                    id uuid primary key,
                    subject uuid not null references customer,
                    reference text not null check(reference ~ '^DEMO-[A-F0-9]{8}$'),
                    submitted timestamptz not null default clock_timestamp(),
                    reviewer uuid references customer,
                    reviewed timestamptz,
                    approved boolean,
                    reason varchar(200),
                    check (subject<>reviewer),
                    check ((reviewer is null)=(approved is null))
                );
                create unique index kyc_open on kyc_request(subject) where approved is not false;
                create index kyc_history on kyc_request(subject,submitted desc);
                """);
        }
    }
}
