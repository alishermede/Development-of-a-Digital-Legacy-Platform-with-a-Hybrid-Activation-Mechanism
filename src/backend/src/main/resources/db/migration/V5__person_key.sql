-- DIP-42: the person's key (contract v0.7.0, "The person's key").

-- Real clock. The last successful key check (FR-CRY-10), and the last time owners were told that a check failed:
-- at most once in 24 hours per person (FR-NOT-05).
alter table contact add column key_checked_at timestamptz;
alter table contact add column key_check_notified_at timestamptz;

-- Keys reported lost (POST /mini/key/lost). PUT /mini/key never accepts one of them again.
create table lost_key (
    contact_id  uuid        not null references contact (id) on delete cascade,
    public_key  bytea       not null check (octet_length(public_key) = 32),
    lost_at     timestamptz not null,
    primary key (contact_id, public_key)
);

-- Loss reports and new keys of the last 24 hours: each notifies owners, so at most 5 (contract, rate limits).
create table key_change (
    contact_id  uuid        not null references contact (id) on delete cascade,
    changed_at  timestamptz not null
);

create index key_change_contact_id_idx on key_change (contact_id, changed_at);
