-- 1,000 owners who open the application during the test, and 300 whose waiting-period notice falls due meanwhile.
-- The data is invented. Every owner has the login key of the one registered through the API (:email).
\set ON_ERROR_STOP 1
begin;
create temporary table seed on commit drop as
  select i, gen_random_uuid() as id, i <= 1000 as active from generate_series(1, 1300) i;
insert into owner (id, email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
    recovery_auth_key_hash, public_key, encrypted_account_key, encrypted_account_key_by_recovery_key,
    encrypted_private_key, language, time_zone, created_at, name)
  select s.id, 'load-' || i || '@example.test', kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt,
    auth_key_hash, recovery_auth_key_hash, sha256(s.id::text::bytea), encrypted_account_key,
    encrypted_account_key_by_recovery_key, encrypted_private_key, 'ru', 'Asia/Almaty', now(), 'Load ' || i
  from seed s, pending_registration p where p.email = :'email';
insert into activation_settings select id, 30, '10:00', 'Asia/Almaty', true, true, 2, 7, now() from seed;
insert into owner_phone select id, '+7700' || lpad(i::text, 7, '0'), now() from seed;
-- Three trusted persons, one of them also a recipient.
create temporary table seed_person on commit drop as
  select s.id as owner_id, n, gen_random_uuid() as id, gen_random_uuid() as contact_id, i * 10 + n as number
  from seed s, generate_series(1, 3) n;
insert into contact (id, telegram_user_id, public_key, created_at, language)
  select contact_id, 7000000000 + number, sha256(id::text::bytea), now(), 'ru' from seed_person;
insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation, invitation_expires_at, contact_id,
    verified_public_key, created_at)
  select id, owner_id, 'Person ' || n, '+7701' || lpad(number::text, 7, '0'), true, n = 1, 'ACCEPTED',
    now() + interval '14 days', contact_id, sha256(id::text::bytea), now() from seed_person;
-- Three capsules with 100 kB each, random like ciphertext, so that the size of a backup is realistic.
create temporary table seed_capsule on commit drop as
  select s.id as owner_id, gen_random_uuid() as id from seed s, generate_series(1, 3);
insert into capsule select id, owner_id, sha256(id::text::bytea), sha256(id::text::bytea), 1, 0, now(), now()
  from seed_capsule;
insert into capsule_recipient select c.id, p.id from seed_capsule c join seed_person p using (owner_id) where p.n = 1;
insert into capsule_content (id, capsule_id, key_version, content, size_bytes, committed, created_at)
  select gen_random_uuid(), id, 1, content, octet_length(content), true, now()
  from (select id, (select string_agg(uuid_send(gen_random_uuid()), '') from generate_series(1, 6250) where id is not null) as content
    from seed_capsule) c;
insert into share_set select id, 1, 2, 3, 'shamir', now() from seed_capsule;
insert into sealed_share select c.id, p.id, sha256(p.id::text::bytea), decode(repeat('ab', 81), 'hex')
  from seed_capsule c join seed_person p using (owner_id);
insert into audit_event (owner_id, at, type, channel, result)
  select id, now() - n * interval '1 day', 'NOTICE_SENT', 'EMAIL', 'ACCEPTED' from seed, generate_series(1, 30) n;
-- The link of a check-in is SHA-256 of 'checkin-<i>', so that cabinet.js can compute it.
insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash, due_event, due_at, updated_at)
  select id, 'CHECK_IN_PENDING', 'SCHEDULED', gen_random_uuid(), sha256(sha256(('checkin-' || i)::bytea)),
    'SEND_REPEATED', now() + interval '2 days', now() from seed where active;
insert into activation_process (owner_id, state, activation_id, due_event, due_at, waiting_ends_at, updated_at)
  select id, 'WAITING_PERIOD', gen_random_uuid(), 'WAITING_NOTICE',
    now() + interval '30 seconds' + (i - 1000) * interval '300 milliseconds', now() + interval '3 days', now()
  from seed where not active;
commit;
analyze;
