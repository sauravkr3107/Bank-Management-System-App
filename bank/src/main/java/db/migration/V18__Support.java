package db.migration;

import org.flywaydb.core.api.migration.*;

public class V18__Support extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table support_case (
                    id uuid primary key,
                    owner uuid not null references customer,
                    topic varchar(16) not null,
                    team varchar(48) not null,
                    due date,
                    opened timestamptz not null,
                    closed boolean not null default false,
                    revision integer not null default 0
                );
                create index support_owner on support_case(owner,closed,opened desc);
                create index support_queue on support_case(closed,due,opened);
                create table case_message (
                    id bigint generated always as identity primary key,
                    ticket uuid not null references support_case,
                    author uuid not null references customer,
                    body varchar(600) not null,
                    sent timestamptz not null default clock_timestamp()
                );
                create index message_thread on case_message(ticket,id);
                create table case_event (
                    id bigint generated always as identity primary key,
                    ticket uuid not null references support_case,
                    actor uuid not null references customer,
                    action varchar(16) not null,
                    occurred timestamptz not null default clock_timestamp()
                );
                create index case_timeline on case_event(ticket,id);
                """);
        }
    }
}
