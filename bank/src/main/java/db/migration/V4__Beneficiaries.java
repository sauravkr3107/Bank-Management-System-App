package db.migration;

import org.flywaydb.core.api.migration.*;

public class V4__Beneficiaries extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table beneficiary (
                    owner uuid not null references customer,
                    payee uuid not null references customer,
                    primary key (owner,payee),
                    check (owner<>payee)
                )
                """);
        }
    }
}
