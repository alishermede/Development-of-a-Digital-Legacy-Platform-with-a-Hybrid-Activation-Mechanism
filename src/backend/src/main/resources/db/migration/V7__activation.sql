-- DIP-43: the owner's channels and the activation process (contract v0.8.0, "The owner's channels", "Activation").

-- The owner's Telegram account for check-ins and notices. A Telegram account belongs to at most one owner.
create table owner_telegram (
    owner_id          uuid        primary key references owner (id) on delete cascade,
    telegram_user_id  bigint      not null,
    linked_at         timestamptz not null,
    constraint owner_telegram_telegram_user_id_key unique (telegram_user_id)
);

-- The owner's current bot link: only the SHA-256 of its token; 15 minutes of the real clock.
create table owner_telegram_link (
    owner_id    uuid        primary key references owner (id) on delete cascade,
    token_hash  bytea       not null check (octet_length(token_hash) = 32),
    expires_at  timestamptz not null,
    constraint owner_telegram_link_token_hash_key unique (token_hash)
);

-- The owner's verified SMS number.
create table owner_phone (
    owner_id     uuid        primary key references owner (id) on delete cascade,
    phone        text        not null check (phone ~ '^\+7[0-9]{10}$'),
    verified_at  timestamptz not null
);

-- A code sent to a number that is not verified yet: its SHA-256 with the owner ID; 10 minutes, 5 attempts.
create table owner_phone_code (
    owner_id    uuid        primary key references owner (id) on delete cascade,
    phone       text        not null check (phone ~ '^\+7[0-9]{10}$'),
    code_hash   bytea       not null check (octet_length(code_hash) = 32),
    expires_at  timestamptz not null,
    attempts    integer     not null default 0 check (attempts between 0 and 5)
);

-- Telegram links and phone codes of the last 24 hours, for the limits of one a minute and 10 in 24 hours each.
create table owner_channel_request (
    owner_id      uuid        not null references owner (id) on delete cascade,
    kind          text        not null check (kind in ('TELEGRAM', 'PHONE')),
    requested_at  timestamptz not null
);

create index owner_channel_request_owner_idx on owner_channel_request (owner_id, kind, requested_at);

-- One activation process per owner (FR-ACT-14); an owner without a row is NOT_ARMED. Times are business times.
-- The process has one timer at a time (due_event, due_at), changed in the same transaction as the state (5.4b).
create table activation_process (
    owner_id             uuid        primary key references owner (id) on delete cascade,
    state                text        not null check (state in ('NOT_ARMED', 'ACTIVE', 'CHECK_IN_PENDING',
                                                               'AWAITING_CONFIRMATION', 'WAITING_PERIOD', 'RELEASED')),
    -- Only in CHECK_IN_PENDING: the last check-in step whose sending was confirmed.
    stage                text        check (stage in ('SCHEDULED', 'REPEATED', 'FINAL')),
    activation_id        uuid        not null,
    last_answer_at       timestamptz,
    -- SHA-256 of the token of the current check-in step, for the SMS link and the Telegram button.
    check_in_token_hash  bytea       check (octet_length(check_in_token_hash) = 32),
    -- A check-in step could not be sent on any chosen channel (FR-NOT-13).
    delivery_fault       boolean     not null default false,
    rekey_required       boolean     not null default false,
    due_event            text        check (due_event in ('SEND_SCHEDULED', 'SEND_REPEATED', 'SEND_FINAL',
                                                          'FINAL_EXPIRED')),
    due_at               timestamptz,
    updated_at           timestamptz not null,
    constraint activation_process_stage_state_check check ((state = 'CHECK_IN_PENDING') = (stage is not null)),
    constraint activation_process_due_check check ((due_event is null) = (due_at is null)),
    constraint activation_process_token_key unique (check_in_token_hash)
);

create index activation_process_due_idx on activation_process (due_at, owner_id) where due_at is not null;

-- The owner's history (FR-ACT-13): transitions, check-ins, answers and notices. Business times.
create table audit_event (
    id          bigint      generated always as identity primary key,
    owner_id    uuid        not null references owner (id) on delete cascade,
    at          timestamptz not null,
    type        text        not null,
    from_state  text,
    to_state    text,
    channel     text        check (channel in ('SMS', 'TELEGRAM', 'EMAIL', 'WEB')),
    result      text        check (result in ('ACCEPTED', 'FAILED')),
    person_id   uuid,
    capsule_id  uuid
);

create index audit_event_owner_idx on audit_event (owner_id, at desc, id desc);
