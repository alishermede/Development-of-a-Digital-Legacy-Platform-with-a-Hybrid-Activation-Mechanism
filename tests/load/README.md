# Load, crash and restore tests

`run.sh` starts the whole server in a Compose project of its own, `mura-load`: no published ports, no bots, emails only to Mailpit, invented data. A stand that runs at the same time is not touched. Needs Docker, Bash and OpenSSL, about 2 GB of free memory and 2 GB of disk. Results: [`load-and-recovery.md`](../../docs/verification/load-and-recovery.md).

```sh
bash tests/load/run.sh up load load crash restore down
```

| Step | What it does |
|---|---|
| `up` | Builds and starts the server with 1,300 owners, 3,900 capsules of 100 kB and a month of history |
| `load` | k6 ([`cabinet.js`](cabinet.js)): 1,000 owners arrive in 40 s, answer a check-in by its link, log in and work in the cabinet for 90 s with a pause of 5 to 15 s between pages. Meanwhile 300 waiting-period notices fall due. Fails when p95 of any kind of request is above 1 s or more than 0.1% of requests fail. The first run after a start is slower, because the Java server still compiles its code; run it twice |
| `crash` | 900 events fall due within 45 s while the backend, PostgreSQL and the backend again are killed with SIGKILL. Prints lost and repeated events and repeated emails |
| `restore` | Makes an encrypted backup ([`deploy/backup`](../../deploy/backup/README.md)), deletes the database volume, restores and compares the rows |
| `down` | Removes the containers and the data of the project |

`USERS`, `RAMP` and `HOLD` (seconds) change the load; there are 1,000 owners. `LOAD_BACKEND_IMAGE` and `LOAD_WEB_IMAGE` name the images; missing ones are built from the working copy. Not run in CI: the timing of a shared runner says nothing about the server.
