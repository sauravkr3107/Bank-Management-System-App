package db.migration;

import org.flywaydb.core.api.migration.*;

public class V1__Ledger extends BaseJavaMigration {
    public void migrate(Context context) throws Exception {
        try (var sql = context.getConnection().createStatement()) {
            sql.execute("""
create table customer (
  account uuid primary key,
  email varchar(254) unique not null,
  display_name varchar(64) not null,
  password_hash text,
  google_id text unique,
  pin_hash text,
  revision integer not null default 0,
  created_at timestamptz not null default now(),
  check ((google_id is null) <> (password_hash is null))
);
create table payment (
  id uuid primary key,
  sender uuid not null references customer,
  recipient uuid not null references customer,
  cents bigint not null check (cents > 0),
  memo varchar(100) not null,
  created_at timestamptz not null default clock_timestamp(),
  check (sender <> recipient)
);
create index outgoing on payment(sender,created_at desc);
create index incoming on payment(recipient,created_at desc);
create table challenge (
  email text primary key,
  purpose text not null,
  digest bytea not null,
  expires timestamptz not null
);
create table throttle (
  bucket text primary key,
  attempts integer not null,
  expires timestamptz not null
);
                """);
        }
    }
}
