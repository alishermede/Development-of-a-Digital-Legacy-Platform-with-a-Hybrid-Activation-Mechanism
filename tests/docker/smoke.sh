#!/usr/bin/env bash
# Starts the backend in Docker with the demo profile and checks it over real HTTP from the host:
# /health with the commit, deny by default on the main port, /dev/clock only on 8081 and only with the token.
# Run from the repository root with a .env that has DL_DB_PASSWORD and DL_DEMO_TOKEN, or with both exported.
# It is a separate Compose project, so the database of your own `docker compose up` is never used or deleted;
# stop that stack first, because the ports are the same. At the end it deletes its own containers and data.
set -euo pipefail
# jq from the PATH, or from its official image when it is not installed (Docker is needed anyway).
command -v jq > /dev/null 2>&1 || jq() { docker run --rm -i ghcr.io/jqlang/jq:1.8.2 "$@"; }
compose=(docker compose -p digital-legacy-smoke -f compose.yaml -f compose.demo.yaml)
if [[ -z "${DL_DEMO_TOKEN:-}" && -f .env ]]; then
  DL_DEMO_TOKEN=$(sed -n 's/^DL_DEMO_TOKEN=//p' .env | tr -d '\r')
fi
: "${DL_DEMO_TOKEN:?set DL_DEMO_TOKEN in .env or in the environment}"
trap '"${compose[@]}" down --volumes > /dev/null 2>&1' EXIT

"${compose[@]}" up --detach --build --wait --wait-timeout 180

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
fail() { echo "FAIL: $*" >&2; "${compose[@]}" logs backend | tail -50 >&2; exit 1; }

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

echo "OK: backend $version in Docker"
