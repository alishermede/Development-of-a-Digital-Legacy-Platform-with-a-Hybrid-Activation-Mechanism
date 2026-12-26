# Load, crash and restore of the whole server

25.12.2026, commit `f6f70d1` (`main` with the rules for late events) plus the scripts of this change. How to repeat: [`tests/load/`](../../tests/load/README.md).

**Setup.** One laptop (AMD Ryzen 5 5600H, 14 GB of memory, Windows 10, Docker with 6.7 GB). The load generator, the web server, the backend and PostgreSQL ran on this machine together, next to a stand without load and ordinary desktop programs. So the times say what this laptop reaches, not what a server would. No bots and no real email provider took part.

## Load: 1,000 concurrent owners

Each owner opened the check-in link, answered, logged in and worked in the cabinet with a pause of 5 to 15 s between pages. All 1,000 arrived within 40 s. Target: p95 ≤ 1 s.

| Run of 2.5 min | Requests | Errors | p95, all | p95, check-in answer | p95, login |
|---|---|---|---|---|---|
| Final 1, right after the start of the server | 52,283 | 0 | **0.55 s** | 0.65 s | 1.49 s |
| Final 2, warm server | 52,776 | 0 | **0.27 s** | 0.28 s | 0.86 s |
| Earlier 1, after a short trial run | 51,774 | 0 | 0.79 s | 0.83 s | 1.73 s |
| Earlier 2, right after a restore and a start | 47,614 | 0 | **2.95 s** | 3.93 s | 4.39 s |
| Earlier 3, warm server | 53,187 | 0 | 0.09 s | 0.11 s | 0.40 s |
| Earlier 4, warm server | 52,656 | 0 | 0.23 s | 0.27 s | 0.84 s |

- **The target is met in five of six runs.** About 365 requests per second passed without an error, and the 300 notices of the final runs went out on time.
- **It is not met right after a restore.** A freshly started Java server compiles its code while it answers: in a separate run after a restart alone it used 7.6 of 12 processor threads and p95 was 0.70 s. In the bad run the database had also just been restored. `restore` now refreshes the planner statistics at the end; the bad case was not measured again after that.
- **Login is the slowest step**, because the server hashes the login key on purpose. At 25 logins per second its p95 was above 1 s on a cold server.
- The runs differ by several times on the same machine. The limit of the server was not looked for.
- The earlier runs used capsules with equal contents; the final ones used random contents.

## Killed processes

900 events (the end of the final check-in, a waiting-period notice, the end of the waiting period) fell due within 45 s. Meanwhile the backend, PostgreSQL and the backend again were killed with SIGKILL and started at once. Two runs:

| | Run 1 | Run 2 |
|---|---|---|
| Events lost or left open | 0 of 900 | 0 of 900 |
| Owners with a repeated state change | 0 of 600 | 0 of 600 |
| Owners with the same email twice | 0 of 300 | **2 of 300** |
| Time until the server answered again | 9.5 s, 7.0 s, 9.3 s | 9.6 s, 12.3 s, 9.1 s |

A repeated email is the expected price: when the process dies between the sending and the commit, the notice is sent again rather than lost. The containers were started by the script; `compose.yaml` has no restart policy, so today a person has to start a crashed container.

## Backup and restore

The backups are **off by default** ([`deploy/backup`](../../deploy/backup/README.md)).

| | Result |
|---|---|
| Data | 2,200 owners, 3,900 random contents of 100 kB, 45,130 lines of history |
| Encrypted backup | 412 MB in 14 s, while PostgreSQL was running |
| Database volume deleted, restore, start of the server | 26 s until the server answered |
| Rows after the restore | same counts of owners, contents and history lines, same checksum of the contents |

`tests/docker/backup.sh` compares every table and also checks that the file is not readable, that another key, a cut file and a database with tables are refused, and that a failed backup keeps the last one.

**Old deadlines after a restore.** A cancellation made after the backup is lost with the database. The first version of the restore left the old deadlines in place, so a capsule whose owner had cancelled could be released at once; the review found it. Now the restore pauses every waiting period and repeats an open final check-in, in the same transaction as the rows ([`after-restore.sql`](../../deploy/backup/after-restore.sql)). `ConfirmationReleaseTests` lose a cancellation or an answer, restore, and start 5 minutes before the old end, 5 minutes and an hour after it: the owner gets a fresh notice and the full period, and nobody is asked. Without the script all seven cases fail. The times in the table were measured before this change.

**Not shown:**
- a copy on another machine: the backup was on the same disk;
- the loss of a real disk or machine;
- uptime over weeks;
- automatic failover: there is no second host.
