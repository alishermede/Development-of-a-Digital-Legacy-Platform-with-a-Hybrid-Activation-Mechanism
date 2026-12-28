# Development stand

The stand gives the system one HTTPS address that phones and Telegram can open. The owner cabinet is at `/`, the Mini App at `/mini`, and the API at `/api/v1` (DIP-40). Each of us runs the stand on their own laptop with their own test bots, because a bot has one menu button and two stands would keep overwriting it.

## What is open

| Reachable | What | How |
|---|---|---|
| From the internet, through the tunnel | Owner cabinet, Mini App, `/clock`, `/api/v1` except `/api/v1/dev/**` (only the three paths of the owner's clock pass) | Web server (Caddy) on `127.0.0.1:8088`, the only port the tunnel points at ([`deploy/web/Caddyfile`](../deploy/web/Caddyfile)) |
| Only on this machine | Backend `127.0.0.1:8080`, demo clock `127.0.0.1:8081` (with `-Demo`), Mailpit `127.0.0.1:8025` | Published on `127.0.0.1` only |
| Nowhere outside Docker | PostgreSQL | Not published |

Requests to `/api/v1/dev/**` through the web server get 404 in every spelling: upper case, double slashes, dots and `%`-escapes. The backend serves no files of the web application, so it cannot replace the code that runs in the browser (NFR-SEC-08). The pages are sent with a strict Content-Security-Policy:
- scripts, styles and fonts come only from the same address;
- no inline scripts and no `eval`;
- WebAssembly is allowed, because the crypto core (libsodium) needs it;
- only Telegram Web may show the Mini App in a frame.

## Setup, once

1. **Docker.** Docker Desktop on Windows or macOS; on Linux, Docker Engine 28.3.3 or later (see the [backend README](../src/backend/README.md#run-with-docker)). Git Bash comes with Git for Windows; it is only needed for the `.sh` scripts.
2. **`.env`.** Copy the example in the repository root (`cp config/.env.example .env`, or `Copy-Item config\.env.example .env` in PowerShell) and set:
   - `DL_DB_PASSWORD`: any password for the local database.
   - `DL_SERVER_SECRET`: at least 32 random characters (`openssl rand -hex 32`). The backend does not start without it.
   - `DL_TELEGRAM_BOT_USERNAME`: the username of **your own** test bot, without `@`. Invitation links open it; the backend does not start without it.
   - `DL_DEMO_TOKEN`: at least 32 random characters, needed only with the demo clock.
   - `TELEGRAM_BOT_TOKEN`: the token of **your own** test bot from BotFather (DIP-46), the bot of `DL_TELEGRAM_BOT_USERNAME`. The backend polls it for invitations (DIP-41) and the script sets its menu button. Without it the stand runs, but invitations cannot be accepted. Only one process may poll a bot, so two stands never share a bot.
   - `SMS_EMULATOR_BOT_TOKEN`, optional: the token of your **second** test bot, the SMS emulator (DIP-42). Each test phone starts it once and shares its own number; invitation SMS for that number then arrive there. Without it no SMS is sent and the owner shares the bot link from their own Telegram. `SMS_EMULATOR_DROP_RATE` (0 to 1) drops that share of messages on purpose.

   Never commit `.env`. Tokens are passed in person, never through the repository.
3. **Tailscale**, for the permanent address:
   - Install the [Tailscale client](https://tailscale.com/download) and sign in; the Personal plan is free.
   - The first `up` asks you to approve Funnel in the browser. Approving turns on HTTPS certificates and Funnel for your tailnet.
   - On Linux, if the command needs root, run once `sudo tailscale set --operator=$USER`.

   Funnel on port 443 serves one thing at a time: if you already publish something there, the stand replaces it.

Without Tailscale, use the Cloudflare quick tunnel (`-Tunnel quick`). It needs no account, but the address is new at every start, and the script updates the bot's menu button each time.

## Start and stop

Windows (PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 up                # Tailscale Funnel
powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 up -Demo          # with the demo clock
powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 up -Tunnel quick  # Cloudflare quick tunnel
powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 up -Tunnel none   # only on this machine
powershell -ExecutionPolicy Bypass -File scripts\dev-stand.ps1 down
```

Linux, macOS or Git Bash:

```sh
scripts/dev-stand.sh up [--demo] [--tunnel funnel|quick|none]
scripts/dev-stand.sh down
```

`up` does the following:
1. Builds the backend and the web server from your working copy and starts them in Docker.
2. Opens the chosen tunnel and closes the other one, so there is one way in at a time.
3. Restarts the backend with the public address: login and registration accept requests only from the address of the web application, and confirmation emails link to it.
4. Checks from the internet side that `/api/v1/health` answers and `/api/v1/dev/clock` is 404.
5. Sets the menu button **MURA** of your bot to `<address>/mini`.
5. Prints the addresses.

Run `up` again after you change the frontend or the backend, because the stand serves what was built at `up`. For quick frontend work, `npm run dev` in `src/frontend` is faster: Vite passes `/api` to `127.0.0.1:8080`.

`down` closes Funnel (only if it points at the stand) and the quick tunnel, then stops the containers. The database stays. To delete it as well, run `docker compose -f compose.yaml -f compose.stand.yaml down --volumes`.

While the stand runs, its address is public. Stop the stand when you do not need it.

For a stand that must stay reachable for days, switch on the [outside check](monitor/README.md): it writes to you in Telegram when the address stops answering.

## Check from the phone

1. Open the printed cabinet address in the phone's browser.
2. In Telegram, open your bot and press the menu button **MURA**: the Mini App opens with `initData` from Telegram.
3. Emails, such as the registration confirmation, arrive in Mailpit on the laptop (`http://127.0.0.1:8025`), or in the real mailbox when `.env` has `DL_SMTP_*` (see below).

## A stand for testers

Testers go through the whole cycle by themselves; the laptop only has to stay on, awake and online.

1. In `.env`:
   - `DL_DEMO_CLOCK_SPEED=1`: nothing moves by itself; without it 1 day passes in 10 seconds;
   - `DL_SMTP_HOST=smtp.gmail.com`, `DL_SMTP_PORT=587`, `DL_SMTP_USERNAME`, `DL_SMTP_PASSWORD`: a separate Gmail account of the stand, never a personal one, with 2-Step Verification and an app password (16 letters without spaces). The backend logs in only over STARTTLS; the account is the sender, so ask testers to look in spam as well.
2. Start: `scripts/dev-stand.sh up --demo` (or `dev-stand.ps1 up -Demo`).
3. Give testers the public address and the names of the two bots, never their tokens. Each tester:
   - subscribes their own number in the SMS emulator bot;
   - registers in the cabinet and confirms the email from their mailbox;
   - invites people, creates a capsule, arms the process;
   - opens `/clock` on the same address and moves their own process: `+1 day`, `+7 days`, `+30 days` or `to the next event`. Other testers' processes do not move. The buttons work only while something is scheduled. Before the process is armed and while it waits for the trusted persons' confirmations, the page says that nothing is scheduled and the buttons are off.

Smoke checks always use Mailpit, whatever `.env` says, so test addresses never reach the real server.

## When something does not work

| What you see | What to do |
|---|---|
| The port is already in use | Another stack uses 8080, 8081, 8025 or 8088: stop it (`docker compose down`, or wait for `tests/docker/smoke.sh` to finish) |
| Quick tunnel: `health answers 000` | The tunnel can be fine while the DNS of your network still remembers that the new name did not exist. Wait a minute, or open the address on a phone with mobile data. Quick tunnels have no uptime guarantee, carry at most 200 requests at once and do not support server-sent events |
| Telegram shows an old version of the Mini App | Pages are sent with `Cache-Control: no-cache`. Close the Mini App completely and open it again |
| A blank page | Open the browser console. If a Content-Security-Policy blocks something, `npm ci --prefix tests/docker`, then `node tests/docker/csp-check.mjs` shows what it blocks |
| Funnel stays open after a crash | `tailscale funnel status` shows what is open; `tailscale funnel --https=443 off` closes it |

How the stand was checked: [`docs/verification/dip40/stand.md`](../docs/verification/dip40/stand.md).
