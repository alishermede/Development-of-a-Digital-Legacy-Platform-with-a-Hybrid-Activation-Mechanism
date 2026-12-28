-- The recipients named inside the sealed shares of a set, each with the verified key it was named with (FR-CRY-19).
-- The Mini App of a trusted person trusts only the list inside the share; this copy shows the server when the shares
-- are out of date and for whom a trusted person can be asked. Sets from before this version name nobody.
create table share_recipient (
    capsule_id  uuid  not null references share_set (capsule_id) on delete cascade,
    person_id   uuid  not null references person (id) on delete cascade,
    public_key  bytea not null check (octet_length(public_key) = 32),
    primary key (capsule_id, person_id)
);

create index share_recipient_person_id_idx on share_recipient (person_id);
