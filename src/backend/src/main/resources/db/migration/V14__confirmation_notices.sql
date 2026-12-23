-- DIP-43: the owner's messages about confirmations and withdrawals (FR-NOT-05). One row for each trusted person: what
-- the owner was told last in this activation. A difference from table confirmation is a message that is still to be
-- sent, so a full queue or a restart loses nothing and the confirmation itself writes nothing here.
create table confirmation_notice (
    owner_id       uuid        not null references owner (id) on delete cascade,
    person_id      uuid        not null references person (id) on delete cascade,
    activation_id  uuid        not null,
    told           text        not null check (told in ('CONFIRMED', 'NOT_COUNTED', 'WITHDRAWN')),
    -- The last attempt, by the real clock, and whether at least one channel took it.
    sent_at        timestamptz not null,
    accepted       boolean     not null default false,
    -- Messages in this activation that a channel took: after a few of them the next ones are a day apart.
    messages       integer     not null default 0,
    primary key (owner_id, person_id)
);

create index confirmation_notice_person_idx on confirmation_notice (person_id);
