#!/usr/bin/env sh
# Fails if Docker Compose would publish any port on an address other than 127.0.0.1 (ADR 0003): from outside,
# the application is reached only through the tunnel. Checks compose.yaml together with compose.demo.yaml and
# compose.stand.yaml, the quick tunnel included.
# Run from the repository root; needs docker and jq. Secrets get placeholder values: nothing is started.
set -eu
# jq from the PATH, or from its official image when it is not installed (Docker is needed anyway).
command -v jq > /dev/null 2>&1 || jq() { docker run --rm -i ghcr.io/jqlang/jq:1.8.2 "$@"; }
export DL_DB_PASSWORD="${DL_DB_PASSWORD:-placeholder}"
export DL_DEMO_TOKEN="${DL_DEMO_TOKEN:-placeholder-placeholder-placeholder}"
export DL_SERVER_SECRET="${DL_SERVER_SECRET:-placeholder-placeholder-placeholder}"
export DL_TELEGRAM_BOT_USERNAME="${DL_TELEGRAM_BOT_USERNAME:-placeholder_bot}"

ports=$(docker compose -f compose.yaml -f compose.demo.yaml -f compose.stand.yaml --profile quick-tunnel \
  config --format json \
  | jq -c '[.services | to_entries[] | .key as $service | (.value.ports // [])[]
            | {service: $service, host_ip: (.host_ip // "0.0.0.0"), published}]')
echo "Published ports: $ports"
echo "$ports" | jq -e 'length > 0 and all(.[]; .host_ip == "127.0.0.1")' > /dev/null \
  || { echo "A port is published on another address than 127.0.0.1" >&2; exit 1; }
