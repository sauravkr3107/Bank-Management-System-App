package db.migration;

import org.flywaydb.core.api.migration.*;

public class V14__ReviewNotes extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table review_note (
                    id bigint generated always as identity primary key,
                    payment_id uuid not null references payment_alert,
                    author uuid not null references customer,
                    note varchar(300) not null check(length(trim(note)) >= 3),
                    created_at timestamptz not null default clock_timestamp()
                );
                create index notes_by_alert on review_note(payment_id,id desc);
                """);
        }
    }
}
