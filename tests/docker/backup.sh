#!/usr/bin/env bash
# A backup restores every row, and nobody reads it without the private key (deploy/backup). Run:
# bash tests/docker/backup.sh. Needs Docker only: PostgreSQL with the real migrations, without the backend.
set -euo pipefail
export MSYS_NO_PATHCONV=1
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && (pwd -W 2> /dev/null || pwd))
name=mura-backup-test
image=$name-image
secret=canary-owner@example.test
fail() { echo "FAIL: $*" >&2; exit 1; }
cleanup() {
  docker rm --force --volumes "$name-old" "$name-new" > /dev/null 2>&1 || true
  docker volume rm "$name-files" > /dev/null 2>&1 || true
  docker network rm "$name" > /dev/null 2>&1 || true
}
trap cleanup EXIT
cleanup

docker build --quiet --tag "$image" "$root/deploy/backup" > /dev/null
docker network create "$name" > /dev/null
docker volume create "$name-files" > /dev/null
keys=$(docker run --rm "$image" age-keygen 2> /dev/null)
other=$(docker run --rm "$image" age-keygen 2> /dev/null)
public=$(sed -n 's/^# public key: //p' <<< "$keys")

database() {
  docker run --detach --name "$1" --network "$name" --env POSTGRES_USER=dl --env POSTGRES_DB=dl \
    --env POSTGRES_PASSWORD=test "$image" docker-entrypoint.sh postgres > /dev/null
  for _ in $(seq 60); do
    # Over TCP: during the first start PostgreSQL listens only on its socket.
    if docker exec "$1" pg_isready --quiet --host 127.0.0.1 --username dl; then return 0; fi
    sleep 0.5
  done
  fail "$1 did not start"
}
sql() { docker exec --interactive "$1" psql --username dl --dbname dl -AtqX --set ON_ERROR_STOP=1; }
tool() {
  local host=$1
  shift
  docker run --rm --interactive --network "$name" --volume "$name-files:/backups" --env PGHOST="$host" --env PGUSER=dl \
    --env PGDATABASE=dl --env PGPASSWORD=test --env DL_BACKUP_RECIPIENT="$public" "$image" "$@"
}
files() { tool "$name-old" sh -c 'ls -A /backups'; }
tables() { sql "$1" <<< "select count(*) from information_schema.tables where table_schema = 'public'"; }
# Rows and a checksum of every table.
contents() {
  sql "$1" <<< "select format('select %L, count(*), md5(coalesce(string_agg(t::text, chr(10) order by t::text), '''')) from %I t;',
    table_name, table_name) from information_schema.tables where table_schema = 'public' order by 1" | sql "$1"
}

database "$name-old"
migrations=0
while read -r file; do
  sql "$name-old" < "$file"
  migrations=$((migrations + 1))
done < <(printf '%s\n' "$root"/src/backend/src/main/resources/db/migration/V*.sql | sort -V)
sql "$name-old" <<< "
  insert into owner (id, email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
      recovery_auth_key_hash, public_key, encrypted_account_key, encrypted_account_key_by_recovery_key,
      encrypted_private_key, language, created_at, name)
    select gen_random_uuid(), case i when 1 then '$secret' else 'owner-' || i || '@example.test' end, 'argon2id13', 3,
      67108864, decode(md5(i::text), 'hex'), 'x', 'x', sha256(i::text::bytea), 'k', 'k', 'k', 'ru', now(), 'Айгерим'
    from generate_series(1, 200) i;
  insert into capsule select gen_random_uuid(), id, sha256(id::text::bytea), sha256(id::text::bytea), 1, 0, now(), now()
    from owner;
  insert into capsule_content (id, capsule_id, key_version, content, size_bytes, committed, created_at)
    select gen_random_uuid(), id, 1, content, octet_length(content), true, now()
    from (select id, decode(string_agg(md5(id::text || n), ''), 'hex') as content
      from capsule, generate_series(1, 2000) n group by id) c;
  insert into audit_event (owner_id, at, type) select id, now(), 'TEST' from owner;
  insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash, due_event, due_at, waiting_ends_at, updated_at)
    select id, (array['ACTIVE', 'CHECK_IN_PENDING', 'WAITING_PERIOD', 'WAITING_PERIOD'])[i], case i when 2 then 'FINAL' end,
      gen_random_uuid(), case i when 2 then sha256('t') end, (array['SEND_SCHEDULED', 'FINAL_EXPIRED', 'WAITING_NOTICE', 'WAITING_END'])[i],
      now() + interval '10 minutes', case when i > 2 then now() + interval '10 minutes' end, now()
    from (select id, row_number() over (order by id) as i from owner) o where i <= 4;
  insert into delivery (id, message_id, kind, owner_id, channel, one_is_enough, status, attempts, created_at,
      first_attempt_at, next_attempt_at, sending, payload)
    select gen_random_uuid(), gen_random_uuid(), kind, (select min(id::text)::uuid from owner), 'EMAIL', false, 'PENDING',
      1, now(), now(), now() + interval '1 minute', kind = 'CHECK_IN', 'text'
    from unnest(array['CHECK_IN', 'WAITING_NOTICE', 'CONFIRMATION_REQUEST']) kind;
  insert into delivery_attempt (delivery_id, attempt, due_at, attempted_at, status)
    select id, 1, now(), now(), case when sending then 'STARTED' else 'TRANSIENT' end from delivery;"
before=$(contents "$name-old")
[[ $(grep -c '|200|' <<< "$before") == 4 ]] || fail "the test data is not complete: $before"

tool "$name-old" backup once
backup=$(files)
[[ $backup == mura-*.dump.age ]] || fail "one complete file was expected, found: $backup"
! tool "$name-old" grep -q -e "$secret" -e PGDMP -e 'CREATE TABLE' "/backups/$backup" || fail "the backup is readable"
echo "OK: the backup is encrypted ($migrations migrations)"

database "$name-new"
if tool "$name-new" restore "$backup" <<< "$other" 2> /dev/null; then fail "another key opened the backup"; fi
[[ $(tables "$name-new") == 0 ]] || fail "another key left tables behind"
tool "$name-old" sh -c "head -c 3000000 /backups/$backup > /backups/damaged.dump.age"
if tool "$name-new" restore damaged.dump.age <<< "$keys" 2> /dev/null; then fail "a cut file was restored"; fi
[[ $(tables "$name-new") == 0 ]] || fail "a cut file left tables behind"
echo "OK: another key and a damaged file leave the database empty"

tool "$name-new" restore "$backup" <<< "$keys"
after=$(contents "$name-new")
changed='^(activation_process|delivery|delivery_attempt)[|]'
[[ $(grep -Ev "$changed" <<< "$after") == "$(grep -Ev "$changed" <<< "$before")" ]] || fail "the restored rows differ"
[[ $(grep -Ec "$changed" <<< "$after") == 3 ]] || fail "a table is missing after the restore"
[[ $(sql "$name-new" <<< "select string_agg(due_event || ' ' || waiting_paused || ' ' || (due_at < now() - interval '1 year'), ', ' order by due_event)
  from activation_process") == "FINAL_EXPIRED false true, SEND_SCHEDULED false false, WAITING_NOTICE true true, WAITING_NOTICE true true" ]] \
  || fail "an old deadline survived the restore"
[[ $(sql "$name-new" <<< "select string_agg(concat_ws(' ', kind, d.status, a.status, payload is null), ', ' order by kind)
  from delivery d join delivery_attempt a on a.delivery_id = d.id") \
  == "CHECK_IN DROPPED UNKNOWN t, CONFIRMATION_REQUEST PENDING TRANSIENT f, WAITING_NOTICE DROPPED TRANSIENT t" ]] \
  || fail "an old check-in or waiting notice would still be sent"
# A backup from before V15 has no table for messages.
sql "$name-new" <<< "begin; drop table delivery cascade; drop table delivery_attempt;
  $(cat "$root/deploy/backup/after-restore.sql") rollback;" || fail "the script needs the tables of V15"
sql "$name-new" <<< "insert into audit_event (owner_id, at, type) select id, now(), 'NEXT' from owner limit 1"
echo "OK: every table has the same rows, old deadlines and messages are stopped, and new rows can be added"
if tool "$name-new" restore "$backup" <<< "$keys" 2> /dev/null; then fail "a used database was overwritten"; fi
echo "OK: a database with tables is refused"

tool "$name-old" sh -c "rm /backups/damaged.dump.age; touch -d '2020-01-01 00:00' /backups/$backup"
if tool "$name-old" backup healthy; then fail "an old backup counts as healthy"; fi
if tool no-such-host backup once 2> /dev/null; then fail "a backup without a database succeeded"; fi
[[ $(files) == "$backup" ]] || fail "a failed backup changed the files: $(files)"
tool "$name-old" backup once
[[ $(files) == mura-*.dump.age && $(files) != "$backup" ]] || fail "the expired backup is still there: $(files)"
tool "$name-old" backup healthy || fail "a new backup does not count as healthy"
echo "OK: a failed backup keeps the last one, a new backup removes the expired one"
