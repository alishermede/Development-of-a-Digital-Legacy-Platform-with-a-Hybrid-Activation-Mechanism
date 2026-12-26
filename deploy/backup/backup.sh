#!/bin/sh
# Backups of the whole database, encrypted for a public key.
#   backup once     one backup now
#   backup loop     one now, then every DL_BACKUP_INTERVAL seconds; a failed one is tried again after 5 minutes
#   backup healthy  succeeds when the last backup is not older than two intervals
# The private key is never on the server: whoever copies the backups or this container cannot read them. The dump goes
# through a pipe, so no unencrypted file is ever written.
set -eu
# The sh of this image (BusyBox) has pipefail; older versions of ShellCheck do not know that.
# shellcheck disable=SC3040
set -o pipefail

dir=${DL_BACKUP_TARGET:-/backups}
interval=${DL_BACKUP_INTERVAL:-21600}
keep_days=${DL_BACKUP_KEEP_DAYS:-7}

once() {
  case ${DL_BACKUP_RECIPIENT:-} in
    age1*) ;;
    *) echo "ERROR: DL_BACKUP_RECIPIENT must be the public key of age-keygen (age1...)" >&2; return 1 ;;
  esac
  name="mura-$(date -u +%Y%m%dT%H%M%SZ).dump.age"
  part="$dir/.$name.part"
  if ! pg_dump --format=custom --compress=zstd:3 --no-owner | age --encrypt --recipient "$DL_BACKUP_RECIPIENT" > "$part"; then
    rm -f "$part"
    echo "ERROR: no backup was made" >&2
    return 1
  fi
  # The name appears only when the file is complete.
  sync "$part"
  mv "$part" "$dir/$name"
  echo "Backup $name, $(wc -c < "$dir/$name") bytes"
  # Old backups go only after a new one succeeded, so a long failure never deletes the last good one.
  find "$dir" -maxdepth 1 -name 'mura-*.dump.age' ! -name "$name" -mmin "+$((keep_days * 1440))" -exec rm -f {} +
  find "$dir" -maxdepth 1 -name '.mura-*.part' -mmin +1440 -exec rm -f {} +
}

case ${1:-} in
  once) once ;;
  loop)
    trap 'exit 0' TERM INT
    while :; do
      if once; then pause=$interval; else pause=300; fi
      sleep "$pause" &
      wait $!
    done
    ;;
  healthy) [ -n "$(find "$dir" -maxdepth 1 -name 'mura-*.dump.age' -mmin "-$((interval / 30))" | head -n 1)" ] ;;
  *) echo "Usage: backup once | loop | healthy" >&2; exit 2 ;;
esac
