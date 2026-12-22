-- DIP-43, part 2: confirmations, the waiting period and the release (contract v0.8.0, "Activation").

-- A trusted person's confirmation of one activation episode (FR-ACT-08, FR-CRY-16); one per person and episode.
create table confirmation (
    owner_id       uuid        not null references owner (id) on delete cascade,
    activation_id  uuid        not null,
    person_id      uuid        not null references person (id) on delete cascade,
    -- The exact string that was signed.
    issued_at      text        not null,
    signature      bytea       not null check (octet_length(signature) = 64),
    received_at    timestamptz not null,
    -- Whether the person could confirm every capsule at that moment; only these start the waiting period.
    counted        boolean     not null,
    primary key (owner_id, activation_id, person_id)
);

-- The trusted person's share re-sealed to one recipient of one capsule (FR-CRY-06).
create table confirmation_share (
    owner_id       uuid    not null,
    activation_id  uuid    not null,
    person_id      uuid    not null,
    capsule_id     uuid    not null references capsule (id) on delete cascade,
    key_version    integer not null check (key_version >= 1),
    recipient_id   uuid    not null references person (id) on delete cascade,
    sealed_share   bytea   not null check (octet_length(sealed_share) between 1 and 1024),
    primary key (owner_id, activation_id, person_id, capsule_id, recipient_id),
    foreign key (owner_id, activation_id, person_id)
        references confirmation (owner_id, activation_id, person_id) on delete cascade
);

create index confirmation_share_recipient_idx on confirmation_share (capsule_id, recipient_id);

-- After the release: when each capsule becomes AVAILABLE (FR-ACT-15), and whether its recipients were told.
create table released_capsule (
    capsule_id     uuid        primary key references capsule (id) on delete cascade,
    owner_id       uuid        not null references owner (id) on delete cascade,
    activation_id  uuid        not null,
    available_at   timestamptz not null,
    notified       boolean     not null default false
);

create index released_capsule_due_idx on released_capsule (available_at, owner_id) where not notified;

-- The key versions of the capsules when an activation was cancelled: rekeyRequired stays until each is newer
-- (FR-CRY-18).
create table rekey_baseline (
    owner_id     uuid    not null references owner (id) on delete cascade,
    capsule_id   uuid    not null references capsule (id) on delete cascade,
    key_version  integer not null,
    primary key (owner_id, capsule_id)
);

-- The waiting period (FR-ACT-09, FR-NOT-14): its end, and whether it waits for a confirmed notice to the owner.
alter table activation_process add column waiting_ends_at timestamptz;
alter table activation_process add column waiting_paused boolean not null default false;
alter table activation_process drop constraint activation_process_due_event_check;
alter table activation_process add constraint activation_process_due_event_check
    check (due_event in ('SEND_SCHEDULED', 'SEND_REPEATED', 'SEND_FINAL', 'FINAL_EXPIRED', 'WAITING_NOTICE',
                         'WAITING_END'));
