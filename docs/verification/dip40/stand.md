# DIP-40: verification of the development stand

Checked on 15.12.2026. Environment:
- Windows 10, Docker 29.2.1, Docker Compose 5.1.0;
- Caddy 2.11.9 (`caddy:2.11.9-alpine`), cloudflared 2026.12.0, Node.js 22 in the image;
- Chrome 158 driven by playwright-core 1.66.0.

The stand: [`compose.stand.yaml`](../../../compose.stand.yaml), [`deploy/web/`](../../../deploy/web/), [`scripts/`](../../../scripts/). Guide: [`scripts/README.md`](../../../scripts/README.md).

## What the stand must do

From the plan (DIP-40):
- **One address.** The owner cabinet at `/`, the Mini App at `/mini` and the API at `/api/v1` are on one address with one HTTPS link.
- **What is not served.** `/api/v1/dev/*` and Mailpit are not served through the proxy.
- **Scripts.** They start the system, open it through Tailscale Funnel (Cloudflare quick tunnel as the fallback), print the address and update the menu button of one's own bot.

From NFR-SEC-08: the backend serves no files of the web application, and the pages have a strict Content-Security-Policy.

## Results

| # | Check | How | Result |
|---|---|---|---|
| 1 | Every published port is on `127.0.0.1`, the stand and the quick tunnel included | `tests/docker/check-ports.sh` | Passed: 8080, 8081 (demo), 8025, 8088; the tunnel publishes nothing |
| 2 | The web server serves the cabinet, the Mini App and `/api/v1` | `smoke.sh`, curl | Passed: `/`, `/mini`, `/mini.html` are 200; `/api/v1/health` gives the backend's answer with the same commit; `/api/v1/auth/session` is 401 from the backend; `/api/v1`, `/api/other` and missing files are 404 |
| 3 | The demo clock is not reachable through the web server | `smoke.sh`, with the demo token | Passed: 404 for `/api/v1/dev/clock`, `/api/v1/dev`, `/api/v1/DEV/clock`, `/api/v1//dev/clock`, `/api/v1/%64ev/clock`, `/api/v1/dev%2Fclock`, `/api/v1/x/../dev/clock`, `/api/v1/./dev/clock`, `/api/v1/dev/clock/advance`. `/api/v1/dev;x=1/clock` reaches the backend's main port and gets 422 `INVALID`: the main port has no demo endpoints |
| 4 | The backend serves no files of the web application | `smoke.sh` | Passed: `/`, `/index.html`, `/mini.html` on port 8080 are 401 (15.12; since 21.12 `404`, like every path the contract does not define) |
| 5 | Security headers of the pages | `smoke.sh`, curl | Passed. `Content-Security-Policy` sets `default-src 'none'`, `script-src 'self' 'wasm-unsafe-eval'`, `style-src 'self'`, `connect-src 'self'` and `base-uri 'none'`, with `frame-ancestors 'none'` for the cabinet and `https://web.telegram.org` for the Mini App. Also `X-Content-Type-Options: nosniff` and `Referrer-Policy: no-referrer`. `Cache-Control: no-cache` for pages, one year `immutable` for hashed files |
| 6 | The frontend works under this policy | `tests/docker/csp-check.mjs` in headless Chrome | Passed for the frontend in `main` (`/`, `/mini`). Also run on the cabinet of PR #46 (commit 2c84f07): `/connected` was blocked at first, see below; after the fix `/`, `/mini`, `/connected` passed |
| 7 | The web server runs with least rights | Compose | User `nobody`, read-only file system, all capabilities dropped, `no-new-privileges`; healthy |
| 8 | Cloudflare quick tunnel, live | `dev-stand.sh up --tunnel quick`, `dev-stand.ps1 up -Tunnel quick` | Passed: address in 4–5 s; from the internet, `/api/v1/health` is 200 and `/api/v1/dev/clock` is 404; `csp-check.mjs` over the public HTTPS address passed |
| 9 | Scripts | Both scripts on Windows | Passed. Modes `none` and `quick`, then a switch back from `quick` to `none`, which removes the tunnel. `down` keeps the database. Wrong options give usage, exit code 2. A missing Tailscale gives a clear message. A wrong bot token gives `Telegram does not accept TELEGRAM_BOT_TOKEN … 401 Unauthorized` without the token in the output. The request body for `setChatMenuButton` matches `MenuButtonWebApp` of the Bot API |
| 10 | Scripts are clean | shellcheck, PowerShell parser | Passed; CI runs both |

The full `tests/docker/smoke.sh` (checks 2–6) passed. CI runs it in the `Docker` workflow on every change of the backend, the frontend, the crypto core, the Compose files, the web server, the scripts or the checks.

## Found and fixed

**WebAssembly was blocked.** With `script-src 'self'` alone, Chrome refused to compile the WebAssembly of libsodium on `/connected` of PR #46 ("Compiling or instantiating WebAssembly module violates the following Content Security policy directive"). Registration and login would fail before any request. `'wasm-unsafe-eval'` allows WebAssembly only; JavaScript `eval` stays blocked. Without the browser check, this would have shown up only on a phone.

**The web image needs the crypto core.** The cabinet of PR #46 imports `../../crypto-core/src`, so the image installs the dependencies of both `src/crypto-core` and `src/frontend`.

**The DNS cache of the network.** The local DNS sometimes did not know a new quick tunnel name, while 1.1.1.1 resolved it. The name was looked up right after cloudflared printed it, and the network remembered the miss. When the first lookup came after the tunnel had registered plus 10 seconds, it resolved. The scripts now wait for "Registered tunnel connection" and 5 more seconds.

## Facts for DIP-38

Seen through the quick tunnel with a test echo server:
- `Host` is the public name;
- `X-Forwarded-Proto` is `https`;
- `Origin` arrives unchanged;
- `X-Forwarded-For` and `Cf-Connecting-Ip` carry the client's address.

The web server passes `Host` and `Origin` on unchanged, so the backend can compare `Origin` with its own address. At first it replaced `X-Forwarded-For` with the address of its direct peer (the tunnel container, or the Docker gateway for Funnel), because no proxy was trusted.

DIP-38 needs the client's address for its rate limits. The web server now trusts private addresses (`trusted_proxies static private_ranges`) and keeps their `X-Forwarded-For`. The backend takes the right-most address that is not private. The scripts restart the backend with the public address in `DL_WEB_ORIGINS`, because login accepts only the `Origin` of the web application ([DIP-38 report](../dip38/owner-auth.md)).

## Tailscale Funnel, checked on 15.12.2026

Client 1.106.4 on Windows, run with `scripts/dev-stand.sh up` (the default tunnel):
- The first run printed the link that turns Funnel on for the tailnet and waited until it was approved in the browser. Then it restarted the backend with the public address.
- From the internet side, the script found `/api/v1/health` at 200 and `/api/v1/dev/clock` at 404.
- On the public name, ports 8080 and 8025 do not answer: Funnel serves only port 443, and port 443 points at the web server.
- `scripts/dev-stand.sh down` turned Funnel off (`tailscale funnel status`: no serve config), and the public address stopped answering.
- **Client address.** The proxy of Tailscale replaces `X-Forwarded-For` with the client's address, so a value the client sent never arrives. This was checked through `tailscale serve`, which uses the same proxy, with a header echo server. For a user of the tailnet it also adds headers with that user's Tailscale login and name. The backend does not log request headers.
- **From the laptop itself** the name resolves to the laptop's tailnet address, so these requests went through the tailnet, not through the public entry of Funnel. A phone outside the tailnet is the check of the public path.

## Not checked yet

- **The menu button with a real bot.** The bots of DIP-46 do not exist yet.
- **On phones.** Android, iOS and Telegram Web (the frame) are checked when the bots exist; that is the "done" condition of DIP-40.
