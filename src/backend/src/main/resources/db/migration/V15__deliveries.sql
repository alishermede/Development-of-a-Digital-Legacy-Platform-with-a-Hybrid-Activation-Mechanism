-- DIP-27: delivery attempts and retries (FR-NOT-12, NFR-REL-02; docs/13-notification-reliability.md, 13.3). All times
-- are real-clock times. No column holds an address, a phone number, a name, a text or a token.

-- One message on one channel. The rows of one logical message share message_id.
create table delivery (
    id               uuid        primary key,
    message_id       uuid        not null,
    kind             text        not null,
    -- The receiver: a person when person_id is set, a Telegram user of several owners when contact_id is set, otherwise
    -- the owner.
    owner_id         uuid        references owner (id) on delete cascade,
    person_id        uuid        references person (id) on delete cascade,
    contact_id       uuid        references contact (id) on delete cascade,
    -- What the message is about: the activation episode, the step or state, and a person or capsule.
    activation_id    uuid,
    version          text,
    subject_id       uuid,
    channel          text        not null check (channel in ('EMAIL', 'TELEGRAM', 'SMS')),
    -- The first channel that takes the message ends the others (a person: Telegram, otherwise SMS).
    one_is_enough    boolean     not null,
    -- PENDING: at least one more attempt; DROPPED: not needed any more.
    status           text        not null check (status in ('PENDING', 'ACCEPTED', 'FAILED', 'DROPPED')),
    attempts         integer     not null check (attempts between 0 and 4),
    created_at       timestamptz not null,
    first_attempt_at timestamptz,
    -- The next attempt; while one is running, the time after which it counts as interrupted.
    next_attempt_at  timestamptz,
    sending          boolean     not null default false,
    -- The text of the message, AES-256-GCM under a key that is not in the database; only while PENDING.
    payload          bytea,
    constraint delivery_receiver_check check (num_nonnulls(person_id, contact_id) <= 1
                                              and num_nonnulls(owner_id, contact_id) = 1),
    constraint delivery_pending_check check ((status = 'PENDING') = (payload is not null)
                                             and (status = 'PENDING') = (next_attempt_at is not null)
                                             and (status = 'PENDING' or not sending)),
    constraint delivery_message_channel_key unique (message_id, channel)
);

create index delivery_due_idx on delivery (channel, next_attempt_at) where status = 'PENDING';
create index delivery_owner_idx on delivery (owner_id, kind);
create index delivery_person_idx on delivery (person_id, kind) where person_id is not null;
create index delivery_contact_idx on delivery (contact_id) where contact_id is not null;

-- One row per attempt.
create table delivery_attempt (
    delivery_id          uuid        not null references delivery (id) on delete cascade,
    attempt              integer     not null check (attempt between 1 and 4),
    due_at               timestamptz not null,
    attempted_at         timestamptz not null,
    -- STARTED: no result yet; UNKNOWN: the server stopped before the result, so the message may have been sent.
    status               text        not null check (status in ('STARTED', 'ACCEPTED', 'TRANSIENT', 'PERMANENT',
                                                                'UNKNOWN')),
    category             text,
    provider_message_id  text,
    primary key (delivery_id, attempt)
);

-- The current check-in or waiting-period notice of the process: a result of another message changes nothing.
alter table activation_process add column message_id uuid;
-- The token of a check-in step that no channel took yet: it becomes the token of the process when a retry succeeds. The
-- message may have arrived without a confirmation, so this token answers too.
alter table activation_process add column pending_token_hash bytea check (octet_length(pending_token_hash) = 32);
alter table activation_process add constraint activation_process_pending_token_key unique (pending_token_hash);

-- A trusted person whom no channel has reached with the request to confirm: they are asked again at this business time.
-- The row goes when a channel takes the request, the person confirms or the episode stops waiting for confirmations.
create table confirmation_request (
    person_id      uuid        primary key references person (id) on delete cascade,
    owner_id       uuid        not null references owner (id) on delete cascade,
    activation_id  uuid        not null,
    -- The last request; it is not repeated while a retry of it is still open.
    message_id     uuid        not null,
    again_at       timestamptz not null
);

create index confirmation_request_due_idx on confirmation_request (again_at);
create index confirmation_request_owner_idx on confirmation_request (owner_id);

-- When the owner was last told by email that no check-in reaches them, in business time; null outside such a fault.
alter table activation_process add column fault_warned_at timestamptz;

-- The number of the attempt of CHECK_IN_SENT and NOTICE_SENT; null in lines from before this migration.
alter table audit_event add column attempt integer check (attempt >= 1);
