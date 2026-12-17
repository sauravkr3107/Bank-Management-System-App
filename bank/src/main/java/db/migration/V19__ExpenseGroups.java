package db.migration;

import org.flywaydb.core.api.migration.*;

public class V19__ExpenseGroups extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try(var sql=context.getConnection().createStatement()) {
            sql.execute("""
                create table expense_group (
                    id uuid primary key, owner uuid not null references customer,
                    title varchar(48) not null, revision integer not null default 0,
                    unique(owner,title)
                );
                create table group_person (
                    id uuid primary key, book uuid not null references expense_group on delete cascade,
                    slot integer not null check(slot between 0 and 11), label varchar(32) not null,
                    unique(book,slot),unique(book,label)
                );
                create table group_entry (
                    id uuid primary key, book uuid not null references expense_group on delete cascade,
                    position_no integer not null, created_at timestamptz not null,
                    undone boolean not null, unique(book,position_no)
                );
                create table shared_cost (
                    id uuid primary key references group_entry on delete cascade,
                    label varchar(48) not null,payer integer not null,
                    amount bigint not null check(amount between 1 and 100000000)
                );
                create table cost_share (
                    id uuid primary key,cost_id uuid not null references shared_cost on delete cascade,
                    slot integer not null,weight integer not null check(weight between 0 and 100),
                    amount bigint not null check(amount>=0),unique(cost_id,slot)
                );
                create table group_repayment (
                    id uuid primary key references group_entry on delete cascade,
                    debtor integer not null,creditor integer not null,
                    amount bigint not null check(amount>0),check(debtor<>creditor)
                );
                """);
        }
    }
}
