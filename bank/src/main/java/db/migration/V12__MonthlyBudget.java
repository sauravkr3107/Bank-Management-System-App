package db.migration;

import org.flywaydb.core.api.migration.*;

public class V12__MonthlyBudget extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table monthly_budget (
                    owner uuid primary key references customer,
                    paise bigint not null check(paise between 100 and 10000000000)
                )
                """);
        }
    }
}
