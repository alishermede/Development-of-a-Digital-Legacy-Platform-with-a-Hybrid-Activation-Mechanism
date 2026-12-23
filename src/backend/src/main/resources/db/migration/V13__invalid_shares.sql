-- DIP-43: new shares for a released capsule that does not open (FR-CRY-15, contract v0.10.0). Design:
-- docs/verification/dip43/invalid-shares.md.

-- Every report that asked trusted persons, by the real clock: one in 24 hours and 5 in total for a recipient's capsule.
create table share_report (
    id            bigint      generated always as identity primary key,
    capsule_id    uuid        not null,
    recipient_id  uuid        not null,
    reported_at   timestamptz not null,
    foreign key (capsule_id, recipient_id) references released_recipient (capsule_id, person_id) on delete cascade
);

create index share_report_pair_idx on share_report (capsule_id, recipient_id);

-- A trusted person who was asked for a new share, and the last share they sent. That share takes the place of the one
-- in their confirmation; it stays there while a later report asks for another one.
create table share_request (
    capsule_id    uuid    not null,
    recipient_id  uuid    not null,
    person_id     uuid    not null references person (id) on delete cascade,
    open          boolean not null default true,
    -- The exact string that was signed, and the signature over the whole answer.
    issued_at     text,
    signature     bytea   check (octet_length(signature) = 64),
    sealed_share  bytea   check (octet_length(sealed_share) between 1 and 1024),
    primary key (capsule_id, recipient_id, person_id),
    foreign key (capsule_id, recipient_id) references released_recipient (capsule_id, person_id) on delete cascade,
    check ((sealed_share is null) = (signature is null) and (sealed_share is null) = (issued_at is null)),
    check (open or sealed_share is not null)
);

create index share_request_person_idx on share_request (person_id) where open;
