package db.migration;

import org.flywaydb.core.api.migration.*;

public class V10__SecurityHistory extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table security_event (
                    id bigint generated always as identity primary key,
                    owner uuid not null references customer,
                    action varchar(64) not null,
                    created_at timestamptz not null default clock_timestamp()
                );
                create index security_event_history on security_event(owner,id desc);
                create function crest_reset_history() returns trigger language plpgsql as $$
                begin
                    if new.password_hash is distinct from old.password_hash then
                        insert into security_event(owner,action) values(new.account,'Password reset');
                    end if;
                    if new.pin_hash is distinct from old.pin_hash then
                        insert into security_event(owner,action) values(new.account,'Transfer PIN changed');
                    end if;
                    return new;
                end $$;
                create trigger reset_history after update of password_hash,pin_hash on customer
                    for each row execute function crest_reset_history();
                """);
        }
    }
}
