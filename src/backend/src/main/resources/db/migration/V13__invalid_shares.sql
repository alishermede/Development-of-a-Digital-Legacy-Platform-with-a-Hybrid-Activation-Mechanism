-- DIP-43: new shares for a released capsule that does not open (FR-CRY-15, contract v0.10.0). Design:
-- docs/verification/dip43/invalid-shares.md.

-- Every report that asked trusted persons, by the real clock: one in 24 hours and 5 in 30 days for a
-- recipient's capsule.
create table share_report (
    id            bigint      generated always as identity primary key,
    capsule_id    uuid        not null,
    recipient_id  uuid        not null,
    reported_at   timestamptz not null,
    foreign key (capsule_id, recipient_id) references released_recipient (capsule_id, person_id) on delete cascade
);

create index share_report_pair_idx on share_report (capsule_id, recipient_id);

-- A trusted person who was asked for a new share. It is open until they answer, and opens again with a later report.
create table share_request (
    capsule_id    uuid        not null,
    recipient_id  uuid        not null,
    person_id     uuid        not null references person (id) on delete cascade,
    open          boolean     not null default true,
    -- The last report that asked, by the real clock.
    requested_at  timestamptz not null,
    primary key (capsule_id, recipient_id, person_id),
    foreign key (capsule_id, recipient_id) references released_recipient (capsule_id, person_id) on delete cascade
);

create index share_request_person_idx on share_request (person_id) where open;

-- An answer, kept whole: one signature covers all its shares (T-19). The newest share of a person takes the place of
-- the one in their confirmation.
create table share_answer (
    id             bigint generated always as identity primary key,
    owner_id       uuid   not null references owner (id) on delete cascade,
    activation_id  uuid   not null,
    person_id      uuid   not null references person (id) on delete cascade,
    -- The exact string that was signed.
    issued_at      text   not null,
    signature      bytea  not null check (octet_length(signature) = 64)
);

create index share_answer_person_idx on share_answer (person_id);
create index share_answer_owner_idx on share_answer (owner_id);

create table share_answer_item (
    answer_id     bigint  not null references share_answer (id) on delete cascade,
    -- The order in which the shares were signed.
    position      integer not null,
    capsule_id    uuid    not null,
    key_version   integer not null check (key_version >= 1),
    recipient_id  uuid    not null,
    sealed_share  bytea   not null check (octet_length(sealed_share) between 1 and 1024),
    primary key (answer_id, position),
    foreign key (capsule_id, recipient_id) references released_recipient (capsule_id, person_id) on delete cascade
);

create index share_answer_item_pair_idx on share_answer_item (capsule_id, recipient_id);

-- The last message about reports to each trusted person, and to the owner (person_id is null), by the real clock: one
-- in 24 hours, whatever the number of capsules.
create table share_notice (
    owner_id   uuid        not null references owner (id) on delete cascade,
    person_id  uuid        references person (id) on delete cascade,
    sent_at    timestamptz not null,
    -- False when no channel took the message: it does not use up the 24 hours and is tried again after an hour.
    accepted   boolean     not null default true,
    unique nulls not distinct (owner_id, person_id)
);

create index share_notice_person_idx on share_notice (person_id);

-- The order in which the shares of a confirmation were signed, so that its signature can be checked later too. Null
-- in confirmations from before this migration.
alter table confirmation_share add column position integer;
