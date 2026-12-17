package crest;

import java.util.UUID;
import org.springframework.boot.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("local")
class Sample implements ApplicationRunner {
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder;
    Sample(org.springframework.jdbc.core.JdbcTemplate db,org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder encoder) {
        this.db=db; this.encoder=encoder;
    }

    @Transactional
    public void run(ApplicationArguments args) {
        if (!db.queryForObject("select exists(select 1 from customer where email='teller@crest.test')",Boolean.class)) {
            UUID drawer=create("Branch Teller","teller",encoder.encode("CrestBranch!2026"),encoder.encode("615842"));
            db.update("update customer set teller=true where account=?",drawer);
        }
        if (!db.queryForObject("select exists(select 1 from customer where email='admin@crest.test')",Boolean.class)) {
            UUID admin=create("Crest Admin","admin",encoder.encode("CrestAdmin!2026"),null);
            db.update("update customer set administrator=true where account=?",admin);
        }
        if (db.queryForObject("select count(*) from customer where not teller and not administrator",Long.class)>0) {
            demoAddresses();
            return;
        }
        String hash=encoder.encode("CrestDemo!2026");
        String pin=encoder.encode("483920");
        UUID saurav=create("Saurav Kumar","saurav",hash,pin);
        UUID maya=create("Maya Patel","maya",hash,pin);
        UUID studio=create("Studio North","studio",hash,pin);
        UUID market=create("Green Market","market",hash,pin);
        UUID transit=create("Metro Transit","metro",hash,pin);
        move(studio,saurav,832500,"Opening deposit",40);
        move(studio,saurav,420000,"Salary",6);
        move(saurav,transit,3250,"Travel pass",4);
        move(maya,saurav,12500,"Weekend trip",2);
        move(saurav,market,8640,"Groceries",1);
        move(saurav,maya,4800,"Dinner",0);
        demoAddresses();
    }
    private void demoAddresses() {
        db.update("""
            insert into upi_address(owner,address)
            select account,case email when 'saurav@crest.test' then 'saurav@crest' else 'maya@crest' end
            from customer where email in ('saurav@crest.test','maya@crest.test') and not administrator and not teller
            on conflict do nothing
            """);
    }
    UUID create(String name,String alias,String hash,String pin) {
        UUID account=UUID.randomUUID();
        db.update("insert into customer(account,email,display_name,password_hash,pin_hash) values(?,?,?,?,?)",
            account,alias+"@crest.test",name,hash,pin);
        return account;
    }
    void move(UUID from,UUID to,long cents,String memo,int days) {
        db.update("insert into payment(id,sender,recipient,cents,memo,created_at) values(?,?,?,?,?,now()-? * interval '1 day')",
            UUID.randomUUID(),from,to,cents,memo,days);
    }
}
