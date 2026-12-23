#!/usr/bin/env bash
# Stops the stand and deletes its containers, networks and data: only the Compose project mura-e2e-repo.
# shellcheck source=tests/e2e/common.sh
. "$(dirname "${BASH_SOURCE[0]}")/common.sh"
[[ -f $STATE/stand.env ]] || { echo "OK: there is no stand"; exit 0; }
"${compose[@]}" down --volumes > "$STATE/down.log" 2>&1 || die "see $STATE/down.log"
rm -rf "$STATE/secure"
echo "OK: stopped, data deleted"
