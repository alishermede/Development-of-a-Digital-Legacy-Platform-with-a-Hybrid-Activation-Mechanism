# End-to-end tests

The whole product on one machine without real Telegram, phones or email: the backend (demo profile, clock speed 1), PostgreSQL, the web server, Mailpit and a fake Telegram Bot API. The tests drive the real pages of the cabinet and of the Mini App in Chrome. The product itself runs unchanged.

| Test | What it checks |
|---|---|
| `full-cycle.test.mjs` | From the registration to a capsule that the recipient reads, twice: with one answered check-in before the silence, and with a cancellation in the waiting period, new capsule keys and a second release |
| `stolen/` | "Stolen database" (scenario E6, metrics M2 and M5): the database, its files and all logs are taken at three moments of a full cycle, searched for secrets, and attacked. On the way, requests are refused and the database and the backend are stopped for a moment, so that the logs have lines to search. See the [report](../../docs/verification/dip34/stolen-database.md) |

## Run

Needs Docker, Chrome, Node.js 20.19 or later, and Bash with OpenSSL (Git Bash on Windows).

```sh
npm ci --prefix tests/docker        # playwright-core
npm ci --prefix src/crypto-core     # the attack uses the crypto core

bash tests/e2e/up.sh                # builds and starts the stand, checks its isolation
node --test tests/e2e/full-cycle.test.mjs
bash tests/e2e/down.sh              # deletes the containers and the data

bash tests/e2e/stolen/run.sh        # a fresh stand, the thefts, down, then the search and the attack
```

`E2E_HEADED=1` shows the browser. Each run writes `runs/<name>-<time>/run.log`, and after a failure a screenshot of every open page. The stolen files, the secrets for the checks and `report.json` are in `state/stolen/`. The tests need no stand once the files are taken: `node --test tests/e2e/stolen/stolen-database.test.mjs` repeats the search and the attack on the last files. CI does not run these tests.

## The stand

- It is the Compose project `mura-e2e-repo` with its own data, built from the checkout it lies in. It can run next to a development stand.
- Ports, on `127.0.0.1` only: 18188 the web server (HTTPS, self-signed), 18125 Mailpit, 18190 the control API of the fake Telegram.
- `state/` holds the invented secrets, bot tokens and certificates (made by `up.sh`) and the simulated SecureStorage of the phones. Git ignores it.
- In a Git worktree the backend image is built without `.git`, because there `.git` is only a reference; `/health` then shows the project version instead of the commit.

**Isolation.** The default network has no way out. `api.telegram.org` is a name of the fake server in this network. The backend trusts only a throwaway certificate authority, so it could not finish TLS with the real one. SMTP is fixed to Mailpit. Variables of your shell are cleared, and `.env` is not read. `up.sh` stops with an error if the backend resolves the name to another address or reaches the internet.

## Limits

- The Mini App runs in desktop Chrome with the screen size of a phone, not in the WebView of Telegram. SecureStorage is a file.
- The fake Telegram knows only what the backend uses. It has no flood limits and no delays.
- The clock of Docker Desktop may step back by a second or two. A capsule released just now is then not available yet, and the test tries again at most twice.
