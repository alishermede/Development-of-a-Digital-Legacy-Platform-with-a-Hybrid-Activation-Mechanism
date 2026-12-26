#!/usr/bin/env bash
# OWASP ZAP against a fresh end-to-end stand on this machine (README.md). It never scans another address.
#   bash tests/zap/run.sh passive   looks at the answers
#   bash tests/zap/run.sh active    also attacks the API
set -euo pipefail
export MSYS_NO_PATHCONV=1
ZAP=ghcr.io/zaproxy/zaproxy:2.17.1
mode=${1:-passive}
[[ $mode == passive || $mode == active ]] || { echo "run.sh passive|active" >&2; exit 2; }
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && (pwd -W 2> /dev/null || pwd))
E2E=${HERE%/zap}/e2e

trap 'bash "$E2E/down.sh"' EXIT
bash "$E2E/down.sh"
bash "$E2E/up.sh"
rm -rf "$HERE/out"
mkdir -p "$HERE/out"
export NODE_EXTRA_CA_CERTS=$E2E/state/certs/ca.pem
node "$HERE/prepare.mjs" "$mode"
chmod -R a+rwX "$HERE/out" # ZAP runs as another user in its container
for name in pages api-without-login api-with-session; do
  echo "== $name"
  code=0
  # The network of this machine, because the stand listens on 127.0.0.1 only.
  docker run --rm --network host -v "$HERE/out:/zap/wrk" "$ZAP" \
    zap.sh -cmd -autorun "/zap/wrk/$name.plan.yaml" > "$HERE/out/$name.log" 2>&1 || code=$?
  # 2 means warnings, for example about an operation that needs a value ZAP cannot make up.
  if ((code != 0 && code != 2)); then
    tail -40 "$HERE/out/$name.log" >&2
    exit 1
  fi
  grep -E "^Job (openapi|activeScan|spider) (added|found|test|finished)|[Ww]arning" "$HERE/out/$name.log" || true
done
node "$HERE/check.mjs" "$mode"
