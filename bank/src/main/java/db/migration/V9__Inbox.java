package db.migration;

import org.flywaydb.core.api.migration.*;

public class V9__Inbox extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table notification (
                    id bigint generated always as identity primary key,
                    owner uuid not null references customer,
                    title varchar(100) not null,
                    message text not null,
                    paise bigint,
                    created_at timestamptz not null default clock_timestamp(),
                    seen boolean not null default false
                );
                create index inbox_by_owner on notification(owner,id desc);
                create index inbox_unread on notification(owner) where not seen;
                insert into notification(owner,title,message,paise,created_at,seen)
                  select account,case when paise>0 then 'Money received' else 'Money sent' end,
                      party||' · '||note,paise,created_at,true
                  from account_activity order by created_at,id;

                create function crest_activity_notice() returns trigger language plpgsql as $$
                begin
                    if tg_table_name='payment' then
                        insert into notification(owner,title,message,paise,created_at)
                          select new.sender,'Money sent',display_name||' · '||new.operation,-new.cents,new.created_at
                          from customer where account=new.recipient
                          union all
                          select new.recipient,'Money received',display_name||' · '||new.operation,new.cents,new.created_at
                          from customer where account=new.sender;
                    elsif tg_table_name='savings_entry' then
                        insert into notification(owner,title,message,paise)
                          select owner,case when new.installment=0 then 'Deposit closed' else 'Contribution recorded' end,
                            kind||' · '||right(id::text,8),new.paise from savings_plan where id=new.plan;
                    elsif tg_table_name='loan_entry' then
                        insert into notification(owner,title,message,paise)
                          select borrower,case when new.installment=0 then 'Loan approved' else 'EMI paid' end,
                            'Loan · '||right(id::text,8),new.paise from loan where id=new.loan_id;
                    elsif tg_table_name='loan' then
                        insert into notification(owner,title,message) values(new.borrower,'Loan declined',new.reason);
                    elsif tg_table_name='kyc_request' then
                        insert into notification(owner,title,message) values(new.subject,
                            case when new.approved then 'Demo KYC approved' else 'Demo KYC declined' end,new.reason);
                    elsif tg_table_name='customer' then
                        insert into notification(owner,title,message) values(new.account,'Security update',
                            case when new.password_hash is distinct from old.password_hash
                              then 'Your password was reset.' else 'Your transfer PIN was changed.' end);
                    elsif tg_table_name='virtual_card' then
                        insert into notification(owner,title,message) values(new.owner,'Virtual card updated',
                            case when new.frozen then 'Your card is frozen.' else 'Your card is active. Review the daily limit in Wallet.' end);
                    elsif tg_table_name='authenticator' then
                        if tg_op='DELETE' then
                            insert into notification(owner,title,message) values(old.account,'Security update','Two-step sign-in disabled.');
                        else
                            insert into notification(owner,title,message) values(new.account,'Security update','Two-step sign-in enabled.');
                        end if;
                    end if;
                    return null;
                end $$;
                create trigger declined_notice after update of status on loan for each row
                    when (new.status='DECLINED') execute function crest_activity_notice();
                create trigger kyc_notice after update of approved on kyc_request for each row
                    execute function crest_activity_notice();
                create trigger credential_notice after update of password_hash,pin_hash on customer for each row
                    execute function crest_activity_notice();
                create trigger factor_notice after insert or delete on authenticator for each row
                    execute function crest_activity_notice();
                create trigger card_notice after insert or update on virtual_card for each row
                    execute function crest_activity_notice();
                """);
            for (String table:new String[]{"payment","savings_entry","loan_entry"}) {
                sql.execute("create trigger activity_notice after insert on "+table+
                    " for each row execute function crest_activity_notice()");
            }
        }
    }
}
