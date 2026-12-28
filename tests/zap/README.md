# OWASP ZAP

ZAP 2.17.1 against a fresh [end-to-end stand](../e2e/README.md) with invented data. The address `https://127.0.0.1:18188` is fixed in `prepare.mjs`, so another host is never scanned. CI runs both scans (`.github/workflows/zap.yml`); the reports are an artifact of the run for 14 days.

| Command | What it does |
|---|---|
| `bash tests/zap/run.sh passive` | Opens the pages and sends every operation of `openapi.yaml` once. ZAP only reads the answers |
| `bash tests/zap/run.sh active` | The same, and then attacks every operation of the API for at most 10 minutes for each view |

Needs Docker on Linux (the container uses the network of the host), Node.js 20.19 or later, OpenSSL and about 4 GB of free memory. First `npm ci --prefix tests/zap`. The stand is deleted at the end.

**Three views:**
- `pages`: the cabinet, `/mini`, `/checkin`, `/clock`, the 404 page and the files they load;
- `api-without-login`: all operations without a session, with the right `Origin`;
- `api-with-session`: with the session of an owner who has two persons and a capsule, and with valid initData of a Telegram user nobody knows. The operations that delete an object or end the session are left out, because the rest of the scan needs both. At the end `check.mjs` asks whether the session still works.

In both API views ZAP itself asks for the capsule and for `/mini/me` before and after the attack: 401 without a login, 200 with the session. With the session it also changes the account, which needs the CSRF token. Another answer fails the run.

**The result.** `check.mjs` prints every alert. One of Low risk or higher fails the run, unless [`accepted.json`](accepted.json) lists its rule with a reason. An entry that ZAP does not report any more fails too.

**Limits.** ZAP does not know whose object an ID names; `ForeignObjectsTests` in the backend checks that. It cannot make valid signatures or ciphertexts, so many attacks end at the validation of the body. The rate limits stay on, so part of the attacks on login get 429. The demo clock on its own port is not scanned.
