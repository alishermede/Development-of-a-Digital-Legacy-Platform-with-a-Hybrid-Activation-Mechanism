# Docker checks

Checks of [`compose.yaml`](../../compose.yaml), [`compose.demo.yaml`](../../compose.demo.yaml) and the backend image ([`src/backend/Dockerfile`](../../src/backend/Dockerfile)). Both run in CI (`.github/workflows/backend.yml`) and can be run from the repository root with Docker and Bash (Git Bash on Windows). Without a local `jq` the scripts use its official image.

| Script | What it checks |
|---|---|
| `check-ports.sh` | Every port that Compose publishes, with the demo file included, is bound to `127.0.0.1` of the host (ADR 0003). Nothing is started |
| `smoke.sh` | Builds the image and starts the backend with the demo profile. Over HTTP from the host: `/health` is `UP`, shows the demo clock and the commit; a closed path gets 401; `/dev/clock` gets 401 on port 8080 even with the token, 401 on port 8081 without it and 200 with it. Runs as a separate Compose project, `digital-legacy-smoke`, so the database of your own `docker compose up` stays untouched; stop that stack first, because the ports are the same. At the end deletes only its own containers and data |

```sh
sh tests/docker/check-ports.sh
bash tests/docker/smoke.sh      # needs DL_DB_PASSWORD and DL_DEMO_TOKEN in .env
```
