package db.migration;

import org.flywaydb.core.api.migration.*;

public class V17__Bills extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table bill (
                    id uuid primary key,
                    owner uuid not null references customer,
                    label varchar(48) not null,
                    amount bigint not null check(amount between 1 and 1000000000),
                    due_day integer not null check(due_day between 1 and 31),
                    unique(owner,label,due_day)
                );
                create table bill_mark (
                    id uuid primary key,
                    bill_id uuid not null references bill on delete cascade,
                    due date not null,
                    marked_at timestamptz not null default clock_timestamp(),
                    unique(bill_id,due)
                );
                """);
        }
    }
}
