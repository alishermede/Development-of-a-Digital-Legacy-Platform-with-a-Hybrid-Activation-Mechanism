-- 900 more owners with one event each, due in the 45 seconds of the crash test: the end of the final check-in, the
-- notice of the waiting period, and the end of the waiting period.
\set ON_ERROR_STOP 1
begin;
create temporary table seed on commit drop as
  select i, gen_random_uuid() as id, (i % 3) as kind, now() + interval '5 seconds' + i * interval '50 milliseconds' as due
  from generate_series(1, 900) i;
insert into owner (id, email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
    recovery_auth_key_hash, public_key, encrypted_account_key, encrypted_account_key_by_recovery_key,
    encrypted_private_key, language, time_zone, created_at, name)
  select s.id, 'crash-' || i || '@example.test', kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt,
    auth_key_hash, recovery_auth_key_hash, sha256(s.id::text::bytea), encrypted_account_key,
    encrypted_account_key_by_recovery_key, encrypted_private_key, 'ru', 'Asia/Almaty', now(), 'Crash ' || i
  from seed s, pending_registration p where p.email = :'email';
insert into activation_settings select id, 30, '10:00', 'Asia/Almaty', true, true, 2, 7, now() from seed;
insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash, due_event, due_at,
    waiting_ends_at, updated_at)
  select id, case kind when 0 then 'CHECK_IN_PENDING' else 'WAITING_PERIOD' end, case kind when 0 then 'FINAL' end,
    gen_random_uuid(), case kind when 0 then sha256(id::text::bytea) end,
    (array['FINAL_EXPIRED', 'WAITING_NOTICE', 'WAITING_END'])[kind + 1], due,
    case kind when 1 then now() + interval '3 days' when 2 then due end, now()
  from seed;
commit;
