#!/usr/bin/env bash
# Load, crash and restore tests of the whole server in a Compose project of their own, `mura-load`, without published
# ports, bots or real emails. Guide: tests/load/README.md.
#   bash tests/load/run.sh up load crash restore down
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
work=${LOAD_WORK:-tests/load/.work}
mkdir -p "$work"
[[ -f $work/env ]] || printf 'DL_DB_PASSWORD=%s\nDL_SERVER_SECRET=%s\nAUTH_KEY=%s\n' "$(openssl rand -hex 16)" \
  "$(openssl rand -hex 32)" "$(openssl rand -base64 32)" > "$work/env"
# shellcheck source=/dev/null
source "$work/env"
export DL_DB_PASSWORD DL_SERVER_SECRET DL_TELEGRAM_BOT_USERNAME=load_test_bot TELEGRAM_BOT_TOKEN='' SMS_EMULATOR_BOT_TOKEN=''
export DL_BACKUP_DIR=${DL_BACKUP_DIR:-mura-load-backups} DL_BACKUP_RECIPIENT=${DL_BACKUP_RECIPIENT:-unset}
email=first@example.test
compose() {
  docker compose --project-name mura-load --file compose.yaml --file compose.stand.yaml --file compose.backup.yaml \
    --file tests/load/compose.load.yaml "$@"
}
sql() { compose exec -T postgres psql --username dl --dbname dl -AtqX --set ON_ERROR_STOP=1 "$@"; }
healthy() { compose exec -T web wget -q -T 2 -O /dev/null http://backend:8080/api/v1/health 2> /dev/null; }
seconds() { date +%s.%N; }
since() { awk -v a="$1" -v b="$(seconds)" 'BEGIN { printf "%.1f s", b - a }'; }
wait_healthy() {
  local start
  start=$(seconds)
  until healthy; do
    [[ $(awk -v a="$start" -v b="$(seconds)" 'BEGIN { print (b - a > 180) }') == 0 ]] || { echo "FAIL: not healthy" >&2; exit 1; }
    sleep 0.3
  done
}

up() {
  compose up --detach --wait postgres mailpit backend web
  local wrapped private body
  wrapped=$(openssl rand 61 | base64 -w0)
  private=$(openssl rand 93 | base64 -w0)
  body=$(printf '{"ownerId":"00000000-0000-4000-8000-000000000001","email":"%s","kdf":{"algorithm":"argon2id13","opsLimit":3,"memLimitBytes":67108864,"salt":"%s"},"authKey":"%s","recoveryAuthKey":"%s","publicKey":"%s","encryptedAccountKey":"%s","encryptedAccountKeyByRecoveryKey":"%s","encryptedPrivateKey":"%s","language":"ru"}' \
    "$email" "$(openssl rand -base64 16)" "$AUTH_KEY" "$(openssl rand -base64 32)" "$(openssl rand -base64 32)" \
    "$wrapped" "$wrapped" "$private")
  compose exec -T backend curl -fsS -o /dev/null -H 'Content-Type: application/json' -H 'Origin: http://web:8088' \
    -d "$body" http://backend:8080/api/v1/auth/register
  sql --set email="$email" < tests/load/seed.sql
  sql <<< "select count(*) || ' owners, database ' || pg_size_pretty(pg_database_size('dl')) from owner"
}

load() {
  # Every run starts the same: unanswered check-ins, and waiting-period notices that fall due during the test.
  sql <<< "update activation_process p set state = 'CHECK_IN_PENDING', stage = 'SCHEDULED', due_event = 'SEND_REPEATED',
      due_at = now() + interval '2 days', check_in_token_hash = sha256(sha256(('checkin-' || substring(o.email from '[0-9]+'))::bytea))
    from owner o where o.id = p.owner_id and o.email like 'load-%' and p.waiting_ends_at is null"
  sql <<< "with n as (select owner_id, row_number() over (order by owner_id) as i from activation_process where due_event = 'WAITING_NOTICE')
    update activation_process p set due_at = now() + interval '10 seconds' + n.i * interval '300 milliseconds' from n where n.owner_id = p.owner_id"
  (sleep "${STATS_AT:-75}"; docker stats --no-stream --format '{{.Name}} {{.CPUPerc}} {{.MemUsage}}' | grep mura-load > "$work/stats.txt") &
  local result=0
  compose run --rm --no-deps -T -e WEB=http://web:8088 -e AUTH_KEY="$AUTH_KEY" -e USERS="${USERS:-1000}" \
    -e RAMP="${RAMP:-40}" -e HOLD="${HOLD:-90}" k6 run --quiet --no-color /load/cabinet.js | tee "$work/k6.txt" || result=$?
  wait
  cat "$work/stats.txt"
  sql <<< "select 'Waiting-period notices: ' || count(*) filter (where at > now() - interval '3 minutes') || ' sent, still due ' ||
    (select count(*) from activation_process where due_event = 'WAITING_NOTICE' and due_at <= now()) from audit_event where type = 'NOTICE_SENT' and channel = 'EMAIL'"
  return "$result"
}

crash() {
  local start kill
  sql <<< "delete from owner where email like 'crash-%'"
  sql --set email="$email" < tests/load/crash.sql
  start=$(seconds)
  sleep 12
  for victim in backend postgres backend; do
    kill=$(seconds)
    compose kill --signal KILL "$victim"
    compose up --detach --no-deps "$victim" 2> /dev/null
    until healthy && sql <<< 'select 1' > /dev/null 2>&1; do sleep 0.3; done
    echo "$victim killed after $(awk -v a="$start" -v b="$kill" 'BEGIN { printf "%.0f", b - a }') s, the server answered again after $(since "$kill")"
    sleep 1
  done
  until [[ $(sql <<< "select count(*) from activation_process where due_at <= now() + interval '1 minute'") == 0 ]]; do sleep 1; done
  sleep 3
  sql <<< "
    select 'events 900, still open ' || count(*) filter (where p.due_at <= now() + interval '1 day' and p.due_event = e.due) ||
      ', wrong final state ' || count(*) filter (where p.state <> e.state) from (select id, substr(email, 7, position('@' in email) - 7)::int % 3 as kind from owner where email like 'crash-%') o
      join (values (0, 'AWAITING_CONFIRMATION', 'FINAL_EXPIRED'), (1, 'WAITING_PERIOD', ''), (2, 'RELEASED', 'WAITING_END')) e(kind, state, due) using (kind) join activation_process p on p.owner_id = o.id;
    select 'state changes per owner (must be 1): ' || string_agg(changes || ' x ' || owners, ', ') from (select changes, count(*) as owners from
      (select count(*) as changes from owner o left join audit_event a on a.owner_id = o.id and a.type = 'STATE_CHANGED'
        where email like 'crash-%' and substr(email, 7, position('@' in email) - 7)::int % 3 <> 1 group by o.id) c group by changes) x;
    select 'notices in the history per owner (must be 1): ' || string_agg(notices || ' x ' || owners, ', ') from (select notices, count(*) as owners from
      (select count(a.id) as notices from owner o left join audit_event a on a.owner_id = o.id and a.type = 'NOTICE_SENT' and a.channel = 'EMAIL'
        where email like 'crash-%' and substr(email, 7, position('@' in email) - 7)::int % 3 = 1 group by o.id) c group by notices) x"
  compose exec -T backend curl -fsS 'http://mailpit:8025/api/v1/messages?limit=5000' | grep -o '"Address":"crash-[0-9]*@' | sort | uniq -c \
    | awk '{ n++; if ($1 > 1) twice++ } END { printf "emails: %d owners got one, %d of them more than once\n", n, twice }'
}

restore() {
  local keys start before file
  compose build --quiet backup
  keys=$(compose run --rm --no-deps -T backup age-keygen 2> /dev/null)
  DL_BACKUP_RECIPIENT=$(sed -n 's/^# public key: //p' <<< "$keys")
  export DL_BACKUP_RECIPIENT
  count="select (select count(*) from owner) || ' owners, ' || (select count(*) from capsule_content) || ' contents, checksum ' ||
    (select md5(string_agg(md5(content), '' order by id)) from capsule_content) || ', history ' || (select count(*) from audit_event)"
  compose stop backend 2> /dev/null
  before=$(sql <<< "$count")
  start=$(seconds)
  compose run --rm --no-deps -T backup backup once
  echo "Backup took $(since "$start")"
  file=$(compose run --rm --no-deps -T backup sh -c 'ls /backups' | tr -d '\r' | tail -n 1)
  # The server and its disk are lost: only the backup file, .env and the images remain.
  start=$(seconds)
  compose rm --stop --force postgres backend 2> /dev/null
  docker volume rm mura-load_postgres-data > /dev/null
  compose up --detach --wait postgres 2> /dev/null
  compose run --rm --no-deps -T backup restore "$file" <<< "$keys"
  compose up --detach --no-deps backend 2> /dev/null
  wait_healthy
  echo "Restored from an empty disk to a server that answers in $(since "$start")"
  [[ $(sql <<< "$count") == "$before" ]] || { echo "FAIL: the restored rows differ from $before" >&2; exit 1; }
  echo "Same rows: $before"
}

down() { compose --profile load down --volumes --remove-orphans; }

for step in "$@"; do
  case $step in up | load | crash | restore | down) "$step" ;; *) echo "Unknown step $step" >&2; exit 2 ;; esac
done
