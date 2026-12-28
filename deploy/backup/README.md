# Backups of the database

**Off by default.** `compose.yaml` and the stand scripts do not start them, so they use no memory and no disk until somebody adds the file `compose.backup.yaml` to the command.

When on, one small container makes an encrypted copy of the whole database at start and then every 6 hours, and keeps the copies of the last 7 days. The database keeps working meanwhile.

## Turn on

1. **Make a key pair, not on the server.** Keep `mura-backup-key.txt` offline, in two places: without it no backup can be opened.

   ```sh
   docker build --tag mura-backup deploy/backup
   docker run --rm mura-backup age-keygen > mura-backup-key.txt
   ```
2. **Set in `.env`:**
   - `DL_BACKUP_RECIPIENT`: the public key from that file (`age1...`).
   - `DL_BACKUP_DIR`: a directory on **another disk or machine** in Kazakhstan (NFR-LAW-01). On Linux the user 70 (`postgres` in the image) must be able to write there.
   - Optional: `DL_BACKUP_INTERVAL` in seconds (21600) and `DL_BACKUP_KEEP_DAYS` (7).
3. **Start** with the same files as always, and `compose.backup.yaml` last:

   ```sh
   docker compose -f compose.yaml -f compose.backup.yaml up --detach --build
   ```

`docker compose ps` shows the container as unhealthy when the last copy is older than two intervals.

## Turn off

```sh
docker compose -f compose.yaml -f compose.backup.yaml rm --stop --force backup
```

The copies stay in `DL_BACKUP_DIR` until somebody deletes them: nothing removes old ones while the backups are off.

## Restore

The target must be an empty database. The whole restore is one transaction: a wrong key or a damaged file leaves it empty.

```sh
files="-f compose.yaml -f compose.backup.yaml"
docker compose $files stop backend backup
docker compose $files up --detach postgres      # a new, empty volume
docker compose $files run --rm -T backup restore mura-<time>.dump.age < mura-backup-key.txt
docker compose $files up --detach
```

## What to know

- **Up to one interval is lost.** Answers, cancellations, new capsules and new shares made after the last copy are gone. Owners must be told, and must check their capsules.
- **A restore stops the old deadlines** ([`after-restore.sql`](after-restore.sql)), because a cancellation or an answer after the last copy is lost. Every waiting period starts again in full with a new notice, however short the outage was, and nothing is released before a channel took that notice. An unanswered final check-in is sent again at the next check-in time before anybody is asked. Check-ins and waiting notices that were still waiting to be sent are dropped, so no old message goes out beside the new one. Restore only with `restore`: a plain `pg_restore` skips this step, and a capsule could be released although its owner had cancelled.
- **Deletions after the last copy are undone too.** An account that its owner deleted comes back and has to be deleted again.
- **Deleted data stay in the copies** until the last copy with them expires, 7 days by default.
- **The server cannot read its own backups.** It has only the public key. The contents of capsules are encrypted a second time by their owners.
- `DL_SERVER_SECRET` and the bot tokens are in `.env`, not in the backup. Keep a copy of `.env` with the private key.

The check is `bash tests/docker/backup.sh`; it needs Docker only and removes everything it created.
