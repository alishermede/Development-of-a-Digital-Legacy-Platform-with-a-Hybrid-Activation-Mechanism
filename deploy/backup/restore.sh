#!/bin/sh
# Restores one backup into an empty database. The private key comes from stdin and is never written to a disk.
#   restore mura-20270101T000000Z.dump.age < private-key.txt
# Everything is one transaction: a wrong key or a damaged file leaves the database empty.
set -eu
# The sh of this image (BusyBox) has pipefail; older versions of ShellCheck do not know that.
# shellcheck disable=SC3040
set -o pipefail

[ $# -eq 1 ] || { echo "Usage: restore <file in the backup directory>" >&2; exit 2; }
file="${DL_BACKUP_TARGET:-/backups}/$(basename "$1")"
[ -f "$file" ] || { echo "ERROR: there is no $file" >&2; exit 1; }
tables=$(psql -AtX -c "select count(*) from information_schema.tables where table_schema = 'public'")
[ "$tables" = 0 ] || { echo "ERROR: the database has $tables tables. Restore only into an empty one." >&2; exit 1; }

# /dev/shm is memory. age reads the key from a file, because its stdin is the backup.
umask 077
key=$(mktemp /dev/shm/key.XXXXXX)
trap 'rm -f "$key"' EXIT
cat > "$key"
age --decrypt --identity "$key" < "$file" | pg_restore --no-owner --exit-on-error --single-transaction --dbname "$PGDATABASE"
# A restored database has no statistics for the query planner.
psql -qX -c analyze
psql -AtX -c "select 'Restored ' || count(*) || ' tables' from information_schema.tables where table_schema = 'public'"
