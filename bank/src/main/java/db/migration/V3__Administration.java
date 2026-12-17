package db.migration;

import org.flywaydb.core.api.migration.*;

public class V3__Administration extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                alter table customer add column administrator boolean not null default false,
                    add column suspended boolean not null default false,
                    add constraint separate_staff_roles check (not (administrator and teller));
                create table account_event (
                    id bigint generated always as identity primary key,
                    actor uuid not null references customer,
                    subject uuid not null references customer,
                    suspended boolean not null,
                    reason varchar(250) not null check (length(trim(reason)) >= 5),
                    created_at timestamptz not null default clock_timestamp(),
                    check (actor <> subject)
                );
                create index account_event_history on account_event(subject,id desc);
                """);
        }
    }
}
