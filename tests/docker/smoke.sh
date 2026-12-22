#!/usr/bin/env bash
# Starts the development stand in Docker with the demo profile and checks it over real HTTP from the host.
# Backend: /health with the commit, deny by default on the main port, /dev/clock only on 8081 and only with the
# token, and no files of the web application. Web server on 8088, the address a tunnel points at: the pages with
# their security headers, /api/v1 passed to the backend, /dev/clock never passed in any spelling. Then headless
# Chrome opens the pages and fails on a CSP violation or a script error (csp-check.mjs).
# Run from the repository root with a .env that has DL_DB_PASSWORD and DL_DEMO_TOKEN, or with both exported,
# after `npm ci --prefix tests/docker`; needs Chrome. It is a separate Compose project, so the database of your
# own stand is never used or deleted; stop that stand first, because the ports are the same. At the end it
# deletes its own containers and data.
set -euo pipefail
# jq from the PATH, or from its official image when it is not installed (Docker is needed anyway).
command -v jq > /dev/null 2>&1 || jq() { docker run --rm -i ghcr.io/jqlang/jq:1.8.2 "$@"; }
compose=(docker compose -p digital-legacy-smoke -f compose.yaml -f compose.demo.yaml -f compose.stand.yaml)
if [[ -z "${DL_DEMO_TOKEN:-}" && -f .env ]]; then
  DL_DEMO_TOKEN=$(sed -n 's/^DL_DEMO_TOKEN=//p' .env | tr -d '\r')
fi
: "${DL_DEMO_TOKEN:?set DL_DEMO_TOKEN in .env or in the environment}"
[[ -d tests/docker/node_modules/playwright-core ]] || { echo "Run npm ci --prefix tests/docker first" >&2; exit 1; }
trap '"${compose[@]}" down --volumes > /dev/null 2>&1' EXIT

"${compose[@]}" up --detach --build --wait --wait-timeout 300

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
header() { curl -s -o /dev/null -D - "$2" | tr -d '\r' | sed -n "s/^$1: //Ip"; }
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
for path in / /index.html /mini.html; do
  [[ $(status "http://127.0.0.1:8080$path") == 401 ]] || fail "the backend serves $path (NFR-SEC-08)"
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
[[ $(status $web/api/other) == 404 && $(status $web/no-such-file) == 404 ]] || fail "unknown paths are not 404"
for path in / /mini; do
  [[ $(status "$web$path") == 200 ]] || fail "$path is not served"
  [[ $(header Content-Security-Policy "$web$path") == *"script-src 'self' 'wasm-unsafe-eval';"* ]] \
    || fail "$path has no strict Content-Security-Policy"
  [[ $(header X-Content-Type-Options "$web$path") == nosniff ]] || fail "$path has no X-Content-Type-Options"
done
[[ $(header Content-Security-Policy $web/) == *"frame-ancestors 'none'"* ]] || fail "the cabinet may be framed"
[[ $(header Content-Security-Policy $web/mini) == *"frame-ancestors https://web.telegram.org"* ]] \
  || fail "the Mini App may not be framed by Telegram Web"

node tests/docker/csp-check.mjs "$web" || fail "the pages do not work under their Content-Security-Policy"

echo "OK: backend $version and the web server in Docker"
