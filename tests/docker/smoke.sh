#!/usr/bin/env bash
# Starts the development stand in Docker with the demo profile and checks it over real HTTP from the host.
# Backend: /health with the commit, deny by default on the main port, /dev/clock only on 8081 and only with the
# token, and no files of the web application. Web server on 8088, the address a tunnel points at: the pages with
# their security headers, /api/v1 passed to the backend, /dev/clock never passed in any spelling, the page of the
# owner's clock, the icon and the 404 page. Then headless Chrome opens the pages and fails on a CSP violation or a
# script error (csp-check.mjs).
# Run from the repository root with a .env that has DL_DB_PASSWORD, DL_SERVER_SECRET, DL_DEMO_TOKEN and
# DL_TELEGRAM_BOT_USERNAME, or with
# them exported, after `npm ci --prefix tests/docker`; needs Chrome. It is a separate Compose project, so the
# database of your own stand is never used or deleted; stop that stand first, because the ports are the same. At the
# end it deletes its own containers and data.
set -euo pipefail
# jq from the PATH, or from its official image when it is not installed (Docker is needed anyway).
command -v jq > /dev/null 2>&1 || jq() { docker run --rm -i ghcr.io/jqlang/jq:1.8.2 "$@"; }
compose=(docker compose -p digital-legacy-smoke -f compose.yaml -f compose.demo.yaml -f compose.stand.yaml)
# No bots: the smoke backend must not take the updates of the stand's bots, and the Mini App answers 401.
export TELEGRAM_BOT_TOKEN="" SMS_EMULATOR_BOT_TOKEN=""
# The checks read the emails in Mailpit; a real SMTP server from .env must never get the test addresses.
export DL_SMTP_HOST=mailpit DL_SMTP_PORT=1025 DL_SMTP_USERNAME="" DL_SMTP_PASSWORD="" DL_DEMO_CLOCK_SPEED=8640
if [[ -z "${DL_DEMO_TOKEN:-}" && -f .env ]]; then
  DL_DEMO_TOKEN=$(sed -n 's/^DL_DEMO_TOKEN=//p' .env | tr -d '\r')
fi
: "${DL_DEMO_TOKEN:?set DL_DEMO_TOKEN in .env or in the environment}"
[[ -d tests/docker/node_modules/playwright-core ]] || { echo "Run npm ci --prefix tests/docker first" >&2; exit 1; }
trap '"${compose[@]}" down --volumes > /dev/null 2>&1' EXIT

"${compose[@]}" up --detach --build --wait --wait-timeout 300

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
header() { local name=$1; shift; curl -s -o /dev/null -D - "$@" | tr -d '\r' | sed -n "s/^$name: //Ip"; }
fail() { echo "FAIL: $*" >&2; "${compose[@]}" logs backend web | tail -50 >&2; exit 1; }

# Backend
health=$(curl -fsS http://127.0.0.1:8080/api/v1/health)
echo "health: $health"
version=$(jq -r .version <<< "$health")
[[ $(jq -r .status <<< "$health") == UP ]] || fail "status is not UP"
[[ $(jq -r .clock.demo <<< "$health") == true ]] || fail "demo clock is off"
[[ $(git rev-parse HEAD) == "$version"* && ${#version} -ge 7 ]] || fail "version $version is not the commit"

[[ $(status http://127.0.0.1:8080/api/v1/auth/session) == 401 ]] || fail "closed path is not 401"
[[ $(status -H "X-DL-Demo-Token: $DL_DEMO_TOKEN" http://127.0.0.1:8080/api/v1/dev/clock) == 401 ]] \
  || fail "/dev/clock answers on the main port"
[[ $(status http://127.0.0.1:8081/api/v1/dev/clock) == 401 ]] || fail "/dev/clock answers without the token"
[[ $(status -H "X-DL-Demo-Token: $DL_DEMO_TOKEN" http://127.0.0.1:8081/api/v1/dev/clock) == 200 ]] \
  || fail "/dev/clock does not answer with the token"
# A static file is a path outside the contract like any other: 404, not 401.
for path in / /index.html /mini.html; do
  [[ $(status "http://127.0.0.1:8080$path") == 404 ]] || fail "the backend serves $path (NFR-SEC-08)"
done

# Web server: the only address a tunnel points at
web=http://127.0.0.1:8088
[[ $(curl -fsS $web/api/v1/health | jq -r .version) == "$version" ]] || fail "/api/v1/health is not passed to the backend"
[[ $(status $web/api/v1/auth/session) == 401 ]] || fail "/api/v1 paths are not passed to the backend"
for path in /api/v1/dev/clock /api/v1/dev /api/v1/DEV/clock /api/v1//dev/clock /api/v1/%64ev/clock \
  /api/v1/dev%2Fclock /api/v1/x/../dev/clock /api/v1/./dev/clock /api/v1/dev/clock/advance; do
  [[ $(status --path-as-is -H "X-DL-Demo-Token: $DL_DEMO_TOKEN" "$web$path") == 404 ]] \
    || fail "$path is not 404 on the web server"
done
[[ $(status --path-as-is -H "X-DL-Demo-Token: $DL_DEMO_TOKEN" "$web/api/v1/dev;x=1/clock") != 200 ]] \
  || fail "/api/v1/dev;x=1/clock reaches the demo clock"
# The owner's clock (contract v0.9.0) is passed to the backend, which wants a session; no spelling of it reaches
# the shared clock.
[[ $(status $web/api/v1/dev/owner-clock) == 401 ]] || fail "/api/v1/dev/owner-clock is not passed to the backend"
[[ $(status -X POST $web/api/v1/dev/owner-clock/next-event) == 401 ]] \
  || fail "/api/v1/dev/owner-clock/next-event is not passed to the backend"
for path in /api/v1/dev/owner-clock/../clock /api/v1/dev/owner-clock/..%2Fclock /api/v1/dev/owner-clock/x \
  /api/v1/dev/owner-clock%2F..%2Fclock; do
  [[ $(status --path-as-is -H "X-DL-Demo-Token: $DL_DEMO_TOKEN" "$web$path") == 404 ]] \
    || fail "$path is not 404 on the web server"
done
[[ $(status $web/clock) == 200 ]] || fail "the page of the owner's clock is not served"
for file in /clock.js /clock.css /stand.css; do
  [[ $(status "$web$file") == 200 ]] || fail "$file of the owner's clock is not served"
done
grep -q 'Нет запланированных событий' <(curl -s $web/clock.js) || fail "/clock has no line for nothing scheduled"
[[ $(header Content-Security-Policy $web/clock) == *"script-src 'self' 'wasm-unsafe-eval';"* ]] \
  || fail "/clock has no strict Content-Security-Policy"
[[ $(status $web/api/other) == 404 && $(status $web/no-such-file) == 404 ]] || fail "unknown paths are not 404"
# Browsers ask for /favicon.ico on every page; it is a file of this origin, not a 404.
[[ $(status $web/favicon.ico) == 200 ]] || fail "/favicon.ico is not served"
[[ $(header Content-Type $web/favicon.ico) == image/* ]] || fail "/favicon.ico is not an image"
# A page that does not exist gets the 404 page of this origin under the same CSP; /api/v1 keeps its problem details.
[[ $(header Content-Type $web/no/such/page) == text/html* ]] || fail "an unknown page has no 404 page"
grep -q 'Страница не найдена' <(curl -s $web/no/such/page) || fail "the 404 page does not say what happened"
[[ $(header Content-Security-Policy $web/no/such/page) == *"frame-ancestors 'none'"* ]] \
  || fail "the 404 page has no strict Content-Security-Policy"
# A path outside the contract is the backend's 404 with problem details, also without a session (not 401 or 403).
[[ $(curl -s -o /dev/null -w '%{http_code} %{content_type}' $web/api/v1/not-in-contract) \
  == "404 application/problem+json"* ]] || fail "/api/v1/not-in-contract without a session is not a problem 404"
for path in / /mini; do
  [[ $(status "$web$path") == 200 ]] || fail "$path is not served"
  [[ $(header Content-Security-Policy "$web$path") == *"script-src 'self' 'wasm-unsafe-eval';"* ]] \
    || fail "$path has no strict Content-Security-Policy"
  [[ $(header X-Content-Type-Options "$web$path") == nosniff ]] || fail "$path has no X-Content-Type-Options"
done
[[ $(header Content-Security-Policy $web/) == *"frame-ancestors 'none'"* ]] || fail "the cabinet may be framed"
[[ $(header Content-Security-Policy $web/mini) == *"frame-ancestors https://web.telegram.org"* ]] \
  || fail "the Mini App may not be framed by Telegram Web"

# Subresource Integrity (NFR-SEC-08): the hash in the page is the hash of the served file.
node "$(dirname "${BASH_SOURCE[0]}")/integrity-check.mjs" $web || fail "a script or a style has no right hash"

# HSTS (NFR-SEC-04) on every kind of answer behind the tunnel, which ends TLS, and never over plain HTTP.
for path in / /mini /no/such/page /api/v1/health /api/v1/not-in-contract /api/v1/dev/clock; do
  [[ $(header Strict-Transport-Security -H "X-Forwarded-Proto: https" "$web$path") == "max-age=31536000" ]] \
    || fail "$path has no HSTS behind the tunnel"
  [[ -z $(header Strict-Transport-Security "$web$path") ]] || fail "$path has HSTS over plain HTTP"
done

# Owner login through the web server (DIP-38): the confirmation link of a registration arrives in Mailpit, the link
# creates the account, and login sets the session cookies. Requests without a session need the web origin.
random64() { openssl rand "$1" | base64 | tr -d '\n'; }
uuid4() {
  local hex
  hex=$(openssl rand -hex 16)
  echo "${hex:0:8}-${hex:8:4}-4${hex:13:3}-$(printf '%x' $(( (16#${hex:16:1} & 3) | 8 )))${hex:17:3}-${hex:20:12}"
}
owner_id=$(uuid4)
email="smoke-$(openssl rand -hex 4)@example.kz"
auth_key=$(random64 32)
registration=$(jq -n -c --arg id "$owner_id" --arg email "$email" --arg auth "$auth_key" --arg recovery "$(random64 32)" \
  --arg public "$(random64 32)" --arg salt "$(random64 16)" --arg wrapped "$(random64 61)" --arg private "$(random64 93)" \
  '{ownerId: $id, email: $email, kdf: {algorithm: "argon2id13", opsLimit: 3, memLimitBytes: 67108864, salt: $salt},
    authKey: $auth, recoveryAuthKey: $recovery, publicKey: $public, encryptedAccountKey: $wrapped,
    encryptedAccountKeyByRecoveryKey: $wrapped, encryptedPrivateKey: $private, language: "kk"}')
# Accept: application/json like the cabinet: an operation without a body must not answer 406.
post() { curl -s -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' -H 'Accept: application/json' "$@"; }
[[ $(post -d "$registration" $web/api/v1/auth/register) == 403 ]] || fail "register without Origin is not 403"
[[ $(post -H "Origin: $web" -d "$registration" $web/api/v1/auth/register) == 201 ]] || fail "register is not 201"
message=""
for _ in $(seq 20); do
  message=$(curl -s "http://127.0.0.1:8025/api/v1/search?query=to:$email" | jq -r '.messages[0].ID // empty')
  [[ -n $message ]] && break
  sleep 0.5
done
[[ -n $message ]] || fail "no confirmation email in Mailpit"
mail=$(curl -s "http://127.0.0.1:8025/api/v1/message/$message")
[[ $(jq -r .Subject <<< "$mail") == *"растаңыз"* ]] || fail "the subject of the email is not the Kazakh text"
token=$(jq -r .Text <<< "$mail" | grep -oE "$web/#confirm-email=[A-Za-z0-9_-]{43}" | sed 's/.*=//')
[[ -n $token ]] || fail "the email has no confirmation link to $web"
[[ $(post -H "Origin: $web" -d "{\"token\":\"$token\"}" $web/api/v1/auth/confirm-email) == 204 ]] \
  || fail "the link does not create the account"
cookies=$(curl -s -o /dev/null -D - -H 'Content-Type: application/json' -H "Origin: $web" \
  -d "{\"email\":\"$email\",\"authKey\":\"$auth_key\"}" $web/api/v1/auth/login | tr -d '\r')
grep -q '^HTTP/[0-9.]* 200' <<< "$cookies" || fail "login is not 200"
grep -qi '^set-cookie: DL_SESSION=.*; Path=/api/v1; Secure; HttpOnly; SameSite=Strict$' <<< "$cookies" \
  || fail "login sets no session cookie"
grep -qi '^set-cookie: DL_CSRF=.*; Path=/; Secure; SameSite=Strict$' <<< "$cookies" || fail "login sets no CSRF cookie"

# Persons and capsules through the web server (DIP-39): an invitation opens the stand's bot, and 5 MB of encrypted
# content pass the web server to the backend.
bot=${DL_TELEGRAM_BOT_USERNAME:-$(sed -n 's/^DL_TELEGRAM_BOT_USERNAME=//p' .env 2> /dev/null | tr -d '\r')}
session=$(sed -n 's/^set-cookie: DL_SESSION=\([^;]*\);.*/\1/Ip' <<< "$cookies")
csrf=$(sed -n 's/^set-cookie: DL_CSRF=\([^;]*\);.*/\1/Ip' <<< "$cookies")
owner_curl() { curl -s -H "Cookie: DL_SESSION=$session; DL_CSRF=$csrf" -H "X-DL-CSRF: $csrf" "$@"; }
# Invited persons see the owner's name (DIP-41); without it there is no invitation.
[[ $(owner_curl -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/json' -d '{"name":"Smoke"}' \
  $web/api/v1/account) == 200 ]] || fail "the owner's name is not set"
invitation=$(owner_curl -H 'Content-Type: application/json' \
  -d '{"roles":["RECIPIENT"],"name":"Smoke","phone":"+77010000000"}' $web/api/v1/persons)
[[ $(jq -r .botLink <<< "$invitation") == "https://t.me/$bot?start=inv_"* ]] \
  || fail "the invitation does not open the stand's bot: $(jq -r .code <<< "$invitation")"
capsule=$(uuid4)
created=$(owner_curl -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' \
  -d "{\"id\":\"$capsule\",\"encryptedTitle\":\"$(random64 45)\",\"ownerWrappedKey\":\"$(random64 61)\",\"recipientIds\":[$(jq .personId <<< "$invitation")]}" \
  $web/api/v1/capsules)
[[ $created == 201 ]] || fail "creating a capsule is $created"
[[ $(status $web/api/v1/mini/me) == 401 ]] || fail "the Mini App is open without initData"
# With a session an API path outside the contract is still the backend's 404 with problem details, not the 404 page.
[[ $(owner_curl -o /dev/null -w '%{http_code} %{content_type}' $web/api/v1/not-in-contract) \
  == "404 application/problem+json"* ]] || fail "/api/v1/not-in-contract with a session is not a problem 404"
# The owner's clock does not move a process that waits for nothing (contract v0.9.0): 409, and no move recorded.
[[ $(owner_curl -X POST -H 'Content-Type: application/json' -d '{"days":7}' $web/api/v1/dev/owner-clock/advance \
  | jq -r .code) == NOTHING_SCHEDULED ]] || fail "the owner's clock moves a process with nothing scheduled"
[[ $(owner_curl $web/api/v1/dev/owner-clock | jq -r .movedBy) == P0D ]] || fail "a refused move was recorded"
upload=$(openssl rand 5000000 | owner_curl -X PUT -H 'Content-Type: application/octet-stream' -H 'X-DL-Key-Version: 1' \
  --data-binary @- "$web/api/v1/capsules/$capsule/content")
[[ $(jq -r .sizeBytes <<< "$upload") == 5000000 ]] || fail "5 MB of content do not pass the web server: $upload"

# Git Bash would turn the paths into Windows paths; elsewhere the variable means nothing.
MSYS_NO_PATHCONV=1 node tests/docker/csp-check.mjs "$web" / /mini /clock \
  || fail "the pages do not work under their Content-Security-Policy"

# Last, because it stops the backend: the 502 of the web server has HSTS too.
"${compose[@]}" stop backend > /dev/null 2>&1
[[ $(status $web/api/v1/health) == 502 ]] || fail "without the backend /api/v1 is not 502"
[[ $(header Strict-Transport-Security -H "X-Forwarded-Proto: https" $web/api/v1/health) == "max-age=31536000" ]] \
  || fail "the 502 has no HSTS behind the tunnel"

echo "OK: backend $version, owner login, persons, capsules, the closed Mini App and the web server in Docker"
