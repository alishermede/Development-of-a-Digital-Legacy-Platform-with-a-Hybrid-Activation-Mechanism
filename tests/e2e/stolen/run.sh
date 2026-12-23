#!/usr/bin/env bash
# The "stolen database" test, E6: a full cycle on a fresh stand, then the search and the attack on what was taken.
# The stand is stopped before the long part, which needs only the files.
#   bash tests/e2e/stolen/run.sh
set -euo pipefail
E2E=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && (pwd -W 2> /dev/null || pwd))
trap 'bash "$E2E/down.sh"' EXIT
bash "$E2E/down.sh"
bash "$E2E/up.sh"
node "$E2E/stolen/take.mjs"
trap - EXIT
bash "$E2E/down.sh"
node --test --test-reporter=spec "$E2E/stolen/stolen-database.test.mjs"
