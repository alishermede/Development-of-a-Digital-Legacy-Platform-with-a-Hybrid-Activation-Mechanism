-- Registrations that wait for the click on the confirmation link (module auth, DIP-38; contract: register,
-- confirm-email, resend). An owner row exists only for a confirmed email (FR-OWN-01): confirm-email moves a row
-- from here into owner in one transaction and deletes it. Conventions as in V1.

create table pending_registration (
    -- The address as owner.email stores it: one pending registration per address; a new registration replaces it.
    email                                 text        primary key,
    -- Not unique here: two addresses may send the same ownerId, and only the first to confirm gets it.
    owner_id                              uuid        not null,
    kdf_algorithm                         text        not null check (kdf_algorithm = 'argon2id13'),
    kdf_ops_limit                         integer     not null check (kdf_ops_limit >= 2),
    kdf_mem_limit_bytes                   bigint      not null check (kdf_mem_limit_bytes >= 19922944),
    kdf_salt                              bytea       not null check (octet_length(kdf_salt) = 16),
    auth_key_hash                         text        not null,
    recovery_auth_key_hash                text        not null,
    public_key                            bytea       not null check (octet_length(public_key) = 32),
    encrypted_account_key                 bytea       not null,
    encrypted_account_key_by_recovery_key bytea       not null,
    encrypted_private_key                 bytea       not null,
    language                              text        not null check (language in ('kk', 'ru')),
    time_zone                             text,
    -- SHA-256 of the token in the current confirmation link; a resend replaces it, so the old link stops working.
    token_hash                            bytea       not null check (octet_length(token_hash) = 32),
    -- Registration time; the 24 hours count from here and a resend does not extend them.
    created_at                            timestamptz not null,
    expires_at                            timestamptz not null,
    constraint pending_registration_token_hash_key unique (token_hash),
    constraint pending_registration_expiry_check check (expires_at > created_at),
    constraint pending_registration_email_check check (
        email ~ '^[!-?A-~]+@[!-?A-~]+$'
        and email = split_part(email, '@', 1) || '@' || lower(split_part(email, '@', 2))
    )
);

-- Expired registrations are deleted by the application, by this time.
create index pending_registration_expires_at_idx on pending_registration (expires_at);
