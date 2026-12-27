# Docker checks

Checks of the development stand:
- the Compose files [`compose.yaml`](../../compose.yaml), [`compose.demo.yaml`](../../compose.demo.yaml) and [`compose.stand.yaml`](../../compose.stand.yaml);
- the backend image ([`src/backend/Dockerfile`](../../src/backend/Dockerfile));
- the web server ([`deploy/web/`](../../deploy/web/));
- the encrypted backups ([`deploy/backup/`](../../deploy/backup/)), which are off by default.

CI runs them in `.github/workflows/docker.yml`. They can be run from the repository root with Docker and Bash (Git Bash on Windows). Without a local `jq` the scripts use its official image.

| Script | What it checks |
|---|---|
| `check-ports.sh` | Every port that Compose publishes, with the demo file, the stand and the quick tunnel included, is bound to `127.0.0.1` of the host (ADR 0003). Nothing is started |
| `smoke.sh` | Builds both images and starts the stand with the demo profile, then checks it over HTTP from the host. **Backend:** `/health` is `UP` and shows the demo clock and the commit; a closed path gets 401; `/dev/clock` gets 401 on port 8080 even with the token, 401 on port 8081 without it and 200 with it; the backend serves no page of the web application. **Web server on port 8088, where the tunnel points:** the cabinet and the Mini App are served with their Content-Security-Policy; `/api/v1` is passed to the backend; `/api/v1/dev/**` is 404 in every spelling tried; unknown paths are 404. At the end it runs `csp-check.mjs`. Runs as a separate Compose project, `digital-legacy-smoke`, so the database of your own stand stays untouched; stop that stand first, because the ports are the same. At the end deletes only its own containers and data |
| `backup.sh` | PostgreSQL with the real migrations and test rows: the backup is not readable; restored into an empty database it gives the same rows in every table, with the waiting periods paused, the final check-ins to be sent again, and old check-ins and waiting notices dropped; another key, a cut file and a database with tables are refused; a failed backup keeps the last one. Needs no backend and no `.env`; removes its own containers and data |
| `clock-page.test.mjs` | The page `/clock` in headless Chrome with stubbed answers of the backend: what it says when nothing is scheduled, and when its buttons are off. Needs no stand: `node --test tests/docker/clock-page.test.mjs` |
| `csp-check.mjs` | Opens `/` and `/mini` in headless Chrome and fails on a Content-Security-Policy violation, a script error, or a file of the application that does not load. Answers of the API are not checked. Uses the installed Chrome through `playwright-core` and downloads no browser |
| `web-log.sh` | A request whose answer breaks off, or that finds no backend, leaves a line in the log of the web server without its headers, cookies, address and tokens (NFR-SEC-07). Needs Docker only: it runs the Caddyfile with a stand-in for the backend. |

```sh
npm ci --prefix tests/docker    # once, for csp-check.mjs
sh tests/docker/check-ports.sh
bash tests/docker/smoke.sh      # needs DL_DB_PASSWORD and DL_DEMO_TOKEN in .env, and Chrome
bash tests/docker/backup.sh
bash tests/docker/web-log.sh
node tests/docker/csp-check.mjs https://<your stand> /connected   # any running stand and pages
```

In Git Bash, prefix the last command with `MSYS_NO_PATHCONV=1`, otherwise Git Bash turns `/connected` into a Windows path.
