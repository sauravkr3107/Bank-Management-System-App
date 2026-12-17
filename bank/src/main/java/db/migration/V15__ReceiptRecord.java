package db.migration;

import org.flywaydb.core.api.migration.*;

public class V15__ReceiptRecord extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table receipt_record (
                    owner uuid not null references customer,
                    digest varchar(64) not null,
                    reference uuid not null,
                    issued_at timestamptz not null default clock_timestamp(),
                    primary key(owner,digest)
                )
                """);
        }
    }
}
