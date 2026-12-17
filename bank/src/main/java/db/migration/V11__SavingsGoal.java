package db.migration;

import org.flywaydb.core.api.migration.*;

public class V11__SavingsGoal extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table savings_goal (
                    owner uuid primary key references customer,
                    label varchar(48) not null check(length(trim(label))>0),
                    target bigint not null check(target between 100 and 10000000000)
                )
                """);
        }
    }
}
