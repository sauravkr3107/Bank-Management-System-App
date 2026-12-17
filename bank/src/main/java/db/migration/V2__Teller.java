package db.migration;

import org.flywaydb.core.api.migration.*;

public class V2__Teller extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql = context.getConnection().createStatement()) {
            sql.execute("""
                alter table customer add column teller boolean not null default false;
                alter table payment add column operation text not null default 'TRANSFER'
                  check (operation in ('TRANSFER','DEPOSIT','WITHDRAWAL'));
                create unique index cash_receipt on payment(memo) where operation <> 'TRANSFER';
                """);
        }
    }
}
