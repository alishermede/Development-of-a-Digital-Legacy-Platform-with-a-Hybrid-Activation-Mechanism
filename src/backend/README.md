# Backend

Spring Boot 4.2 modular monolith (Java 21): REST API, Identity & Auth, Capsule Service, Trust Network Service, Share Vault, Activation Engine (state machine + Quartz), Notification Service, Telegram Bot Adapter, Audit Log.

Requirements: FR-ACT, FR-INV, FR-NOT, NFR-SEC, NFR-REL. Responsible: Alisher Medebaev.

Decisions: [`docs/adr/`](../../docs/adr/).

## Build

Requires JDK 21 or later and Docker (tests start PostgreSQL 18 with Testcontainers). Maven comes with the wrapper.

```sh
./mvnw verify        # Windows: mvnw.cmd verify
```

The build generates the Spring interfaces and models from [`prototype/api/openapi.yaml`](../../prototype/api/openapi.yaml) into `target/generated-sources/openapi` (ADR 0002). Controllers implement these interfaces; the generated code is never edited or committed.

The Java extension of VS Code compiles into the same `target/classes`. If a test fails with `NoClassDefFoundError` or a class looks out of date, run `./mvnw clean verify`.

What the 591 tests check: [`docs/verification/dip36/backend-skeleton.md`](../../docs/verification/dip36/backend-skeleton.md); for the crypto formats and the hash of the authentication key [`docs/verification/dip37/hashing.md`](../../docs/verification/dip37/hashing.md); for registration, login and sessions [`docs/verification/dip38/owner-auth.md`](../../docs/verification/dip38/owner-auth.md); for capsules, persons and shares [`docs/verification/dip39/capsules.md`](../../docs/verification/dip39/capsules.md); for invitations through the bot and the Mini App [`docs/verification/dip41/invitations.md`](../../docs/verification/dip41/invitations.md); for key checks, a lost key and giving up a role [`docs/verification/dip42/person-key.md`](../../docs/verification/dip42/person-key.md); for the SMS emulator [`docs/verification/dip42/sms-emulator.md`](../../docs/verification/dip42/sms-emulator.md); for the activation engine [`docs/verification/dip43/activation.md`](../../docs/verification/dip43/activation.md); for stored messages and their retries [`docs/verification/dip27/delivery-attempts.md`](../../docs/verification/dip27/delivery-attempts.md); for the comparison with a timer alone [`docs/verification/dip43/evaluation-scenarios.md`](../../docs/verification/dip43/evaluation-scenarios.md). The compatibility check of TelegramBots is a separate project: [`tests/telegram-compat`](../../tests/telegram-compat/).

## Run with Docker

[`compose.yaml`](../../compose.yaml) in the repository root starts PostgreSQL 18, Mailpit and the backend, built by [`Dockerfile`](Dockerfile) in two stages (JDK for the build, JRE to run, as a user without root rights). It needs Docker with Compose, not a local JDK.

```sh
cp config/.env.example .env      # then set DL_DB_PASSWORD, DL_SERVER_SECRET, DL_TELEGRAM_BOT_USERNAME (and DL_DEMO_TOKEN for the demo)
docker compose up --build                                       # http://127.0.0.1:8080/api/v1/health
docker compose -f compose.yaml -f compose.demo.yaml up --build  # demo profile, /dev/clock on 8081
docker compose down              # add --volumes to delete the database
```

| Port on the host | Service |
|---|---|
| `127.0.0.1:8080` | Backend. The tunnel does not point here but at the web server of the stand, port 8088, which passes `/api/v1` on ([`scripts/README.md`](../../scripts/README.md)) |
| `127.0.0.1:8081` | `/api/v1/dev/**`, only with `compose.demo.yaml` |
| `127.0.0.1:8025` | Mailpit web interface: every email the backend sends stays here, including the registration links |

- Every port is published on `127.0.0.1` only, so another machine on the network cannot reach it; `tests/docker/check-ports.sh` checks this in CI. PostgreSQL is not published at all: use `docker compose exec postgres psql -U dl dl`.
- On Linux use Docker Engine 28.3.3 or later. Before 28.0, ports published on `127.0.0.1` could be reached from other hosts on the same network segment, and 28.2.0–28.3.2 could open published ports to the network after a firewalld reload (CVE-2025-54388).
- If port 8081 cannot be published on some machine, the dev endpoints are still reachable from inside the container: `docker compose exec backend curl -H "X-DL-Demo-Token: ..." http://127.0.0.1:8081/api/v1/dev/clock`.
- `/api/v1/health` shows the short ID of the commit the image was built from. Built from a source archive without `.git`, it shows the project version.
- [`tests/docker/smoke.sh`](../../tests/docker/smoke.sh) builds the image and the web server of the stand, starts the demo profile and checks both over HTTP and in Chrome; CI runs it too. It runs as a separate Compose project and does not touch the database of `docker compose up`; stop that stack first, because the ports are the same.

## Modules

Each direct sub-package of `kz.dlp` is a Spring Modulith module; the names follow the components in [section 7.3](../../docs/07-architecture.md#73-components). A module may use only the top-level package of another module, and cycles are not allowed. `ModularityTests` checks this in every build.

| Package | Component (section 7.3) |
|---|---|
| `kz.dlp.contract` | Interfaces and models generated from the contract (open module, ADR 0002) |
| `kz.dlp.shared` | Shared kernel: clocks, errors, crypto formats, security, `/api/v1/health` |
| `kz.dlp.auth` | Identity & Auth |
| `kz.dlp.capsules` | Capsule Service |
| `kz.dlp.trust` | Trust Network Service |
| `kz.dlp.shares` | Share Vault |
| `kz.dlp.activation` | Activation Engine |
| `kz.dlp.notifications` | Notification Service |
| `kz.dlp.telegram` | Telegram Bot Adapter |
| `kz.dlp.audit` | Audit Log |

Inside `shared`, other modules may use only the packages `kz.dlp.shared.clock`, `kz.dlp.shared.crypto`, `kz.dlp.shared.data`, `kz.dlp.shared.error`, `kz.dlp.shared.security` and `kz.dlp.shared.text` (named interfaces). The demo clock is internal to `shared`.

## How to work

### Add an endpoint

1. The operation must already be in [`openapi.yaml`](../../prototype/api/openapi.yaml). An API change starts with a pull request to the contract, then the code follows.
2. `./mvnw compile` generates the interface of the operation's tag, for example `kz.dlp.contract.api.AuthApi`.
3. A package-private `@RestController` in the module that owns the component implements that interface. It must implement every operation of the tag, or the build fails; it adds no paths of its own.
4. Open the path in `SecurityConfiguration` (`kz.dlp.shared.security`) with the security scheme the contract gives it. A path that is not listed there gets 401. For `ownerSession` use `hasRole(OwnerAuthentication.ROLE)`, and read the owner with `CurrentOwner.id()`; the session, its 30 minutes and its CSRF token are checked before the controller is called.
5. Add at least one test that checks a real response against the contract: over HTTP with `TestHttp.assertMatchesContract` (see `DemoAccessTests`) or with MockMvc and `openApi().isValid(TestHttp.contract())` (see `ContractValidationTests`).

### Time

Never read the system clock: `ClockRuleTests` fails the build on `Instant.now()`, `LocalDate.now()`, `System.currentTimeMillis()`, `new Date()` and the like. Inject one of the two clocks (ADR 0003):

- `BusinessClock` for the activation process: check-ins, answer windows, waiting period, release delay. The `demo` profile runs it faster.
- `SecurityClock` for everything about security: sessions, CSRF, tokens, `initData`, signatures, uploads, rate limits. It is never accelerated.

### Errors

Every error is `application/problem+json` with a `code` (contract, "Conventions"). Throw `ApiException` from `kz.dlp.shared.error`: `ApiException.notFound()`, `ApiException.invalid(detail)`, or `new ApiException(status, code, detail)` with a code that the operation's description in the contract names. The `detail` never contains submitted values or data of another owner (NFR-SEC-07). Validation errors, security errors and container errors are turned into the same format by the shared handler, so a controller does not catch them; a 400 is always sent as 422 `INVALID`.

### Database

- Data access with `JdbcClient` and explicit SQL, no JPA (ADR 0005, proposed). Every query on owner data has `owner_id = ?` in its `WHERE` (NFR-SEC-10).
- The schema changes only through Flyway migrations in `src/main/resources/db/migration`, named `V<n>__<what>.sql`. A migration that is in `main` is never edited; a change is a new migration. Each table arrives with the code that uses it.
- Tokens are stored only as SHA-256 hashes. Times are `timestamptz` written by the application from one of the two clocks; columns have no `now()` defaults.
- Email (V1): stored as typed without spaces at the ends; the part before `@` keeps its case, the domain is lower case, only printable ASCII. An `owner` row exists only for a confirmed email; a registration waits in `pending_registration` (V2) for 24 hours.
- Errors of the database name the constraint but not the values of the row (driver option `logServerErrorDetail=false`), so an unexpected error writes no personal data into the log.
- Every change of an owner's configuration first takes `OwnerLock.lock(ownerId)` (`kz.dlp.shared.data`), a row lock on the owner inside the transaction. Limits and comparisons after it see a stable state (ADR 0005, point 4).
- The tests that need a database import `TestcontainersConfiguration`: one PostgreSQL 18 container for the whole test run.

### Owner login (DIP-38)

- Settings, from `.env` through `compose.yaml`:
  - `DL_SERVER_SECRET`: at least 32 random characters; the application does not start without it. It is the key of the answers for addresses without an account (`prelogin`, `recovery/start`) and of the texts of messages that wait for a retry (`delivery.payload`), so it is kept as long as the database is. After a change the waiting messages end as `FAILED`.
  - `DL_WEB_ORIGINS`: the origins of the web application, separated by commas, default `http://127.0.0.1:8088`. Requests without a session accept only these `Origin` values, and emails link to the first one. The stand scripts set the public address first.
  - `DL_SMTP_HOST`, `DL_SMTP_PORT`: Mailpit in Compose.
- The registration link is `<first origin>/#confirm-email=<token>`. On a local stand, open it from Mailpit at `http://127.0.0.1:8025`.
- Rate limits are counted in memory per client address and per account (`AuthLimits`); a restart resets them. The client address is the right-most address in `X-Forwarded-For` that is not private (`server.forward-headers-strategy: native`).

### Capsules, persons and shares (DIP-39)

- `DL_TELEGRAM_BOT_USERNAME`: the username of the stand's test bot, without `@`; the application does not start without it. Invitation links are `https://t.me/<bot>?start=inv_<token>`. The stand scripts warn when it is not the bot of `TELEGRAM_BOT_TOKEN`.
- Content is stored by `FileStorage` (`DatabaseFileStorage`, table `capsule_content`). An upload is counted into a temporary file and written from a stream; a download reads slices of 1 MiB. The body of `PUT /capsules/{id}/content` goes to `StreamingUploads`, never into a byte array: the default reader of `Resource` would read up to 50 MB into memory.
- Limits: 20 capsules, 20 persons of whom 5 trusted persons, 20 invitations in 24 hours per owner; the sizes of the encrypted values are in the contract, "Conventions".
- Until the bot and the Mini App can accept invitations (DIP-41, DIP-42), tests write an accepted contact and its key directly with `TestOwners`.

### Invitations, the bot and the Mini App (DIP-41)

- `TELEGRAM_BOT_TOKEN` from `.env` (Compose passes it as `DL_TELEGRAM_BOT_TOKEN`): the token of the bot named in `DL_TELEGRAM_BOT_USERNAME`. With it the backend polls the bot (`dl.telegram.long-polling`, on by default) and checks the Mini App's `initData`. Without it, or with the placeholder, the bot is off and every Mini App request gets 401.
- Only one process may poll a bot. Do not run a second backend with the same token, for example `./mvnw spring-boot:run` next to the stand; tests switch polling off.
- The Mini App opens from the bot only over HTTPS: the button uses the first of `DL_WEB_ORIGINS`, which the stand scripts set to the tunnel's address. Without a tunnel the bot says that the Mini App is not available.
- A Mini App request is authenticated by `X-Telegram-Init-Data` (`InitDataAuthenticator` of the `telegram` module); read the user with `CurrentTelegramUser.get()` and open the path in `SecurityConfiguration` with `hasRole(TelegramAuthentication.ROLE)`.
- `UnansweredInvitations` deletes the name and phone of expired invitations (FR-INV-08). The Quartz job `PersonUpkeepJob` calls it every hour of the real clock (`dl.persons.tick`); tests switch the scheduler off and call it themselves. A new column that can hold text must be classified in `InvitationRetentionTests`.
- `KeyCheckReminders` asks for a key check every 180 days (FR-CRY-10), from 10:00 to 18:00 of Kazakhstan time; the same hourly job calls it.
- The bot's texts are in `BotTexts` until the templates of DIP-46.

### The person's key (DIP-42)

- `PersonKeys` of the `trust` module: key checks, a lost key, a new key, giving up a role. One Telegram user has one key for every owner, so a change locks all of the person's owners with `OwnerLock.lockAll` (in the order of their IDs), then the contact row.
- Notices to owners about their persons are in `PersonNotices`: email, Telegram once linked, and SMS for the events of FR-NOT-05.
- Key-check challenges live in memory (`KeyCheckChallenges`), 5 minutes of the real clock.

### Activation engine (DIP-43)

- `ActivationEngine` of the `activation` module runs one process per owner; every transition, its timer (`activation_process.due_event`, `due_at`, business time) and its history line are one transaction under `OwnerLock`.
- Due events are processed by `DueEvents`: the periodic Quartz job (`dl.activation.tick`, 1 second; `DL_ACTIVATION_SCHEDULER=false` switches it off) and `/dev/clock/advance`, one event per transaction under one advisory lock (ADR 0006). Tests switch the job off and call `DueEventProcessor.processDue()` after moving the clock.
- `InvalidShares` asks trusted persons for new shares when a released capsule does not open (FR-CRY-15); they answer through `Confirmations`, and `ReleaseStore.sharesFor` puts a new share in the place of the reported one. The Quartz job `ShareRequestsJob` (every minute) sends the messages that did not go at once. Design: [`invalid-shares.md`](../../docs/verification/dip43/invalid-shares.md).
- `ActivationEngine.report` lets a trusted person start the confirmations without missed check-ins (FR-ACT-17); the due event `REPORT_EXPIRED` ends a report that nobody confirmed. Design and price of the rule: [`report-path.md`](../../docs/verification/dip54/report-path.md).
- `ConfirmationNotices` tells the owner of a confirmation or withdrawal on every channel (FR-NOT-05). What is due is the difference between `confirmation` and `confirmation_notice`. A message counts as told only after a channel took it, and `ShareRequestsJob` sends what did not go. The other notices of FR-NOT-05 are in `PersonNotices` of the `trust` module.
- Changes of capsules, persons, settings and channels call `ActivationPhase.requireChangesAllowed` after the owner lock.
- Other modules do not depend on the bot: messages to people go through `TelegramMessenger` and `SmsGateway` of the `notifications` module. New code does not call them itself but gives the message to `Outbox` (next section). A change of trusted persons publishes `TrustChanged`, and the engine checks after the commit whether ACTIVE still has k trusted persons with VERIFIED keys.

### Messages and retries (DIP-27)

- `Outbox` of the `notifications` module sends every message to an owner or a person, stores each attempt and repeats transient failures 1, 5 and 15 minutes after the first attempt, by the real clock. `enqueue` stores the message in the current transaction and sends it after the commit; `store` and `send` do the same when the caller needs the result; `sendNow` makes the first attempt inside the transaction, only for a step whose state depends on it. A new kind of message needs a line in the `DeliveryListener` of its module (`ProcessDeliveries`, `TrustDeliveries`): whether a retry still makes sense.
- The retries run in one Quartz job per channel (`dl.notifications.tick`, 5 seconds). Tests do not run the jobs: they move the clock and call `Outbox.sendDue`. After an `enqueue` they wait with `Settled.await`.
- The text waits encrypted under a key from `DL_SERVER_SECRET`. After a change of the secret the waiting texts cannot be read, and those messages fail.
- Design, the table of every place that sends, and limits: [`delivery-attempts.md`](../../docs/verification/dip27/delivery-attempts.md).

### SMS emulator (DIP-42)

- SMS go through `SmsGateway` of the `notifications` module. Its implementation is the SMS emulator of the `telegram` module: a second test bot, `SMS_EMULATOR_BOT_TOKEN` in `.env` (Compose passes it as `DL_SMS_EMULATOR_BOT_TOKEN`). It must never be the main bot's token; the backend does not start then.
- A test phone starts the emulator bot and shares its own number; what would go to that number by SMS then comes from the emulator bot. Without the token no SMS is sent and `smsSent` is false.
- `DL_SMS_EMULATOR_DROP_RATE` (0 to 1) drops that share of messages on purpose. Tests switch the polling off and record the emulator's messages (`TelegramTestConfiguration`).

### Demo profile

With the Spring profile `demo` the business clock runs at speed 8640 (1 day = 10 seconds), and `/api/v1/dev/clock` is served on a second port, 8081 by default (`dl.demo.dev-port`), reachable only from this machine: it listens on `127.0.0.1` (`dl.demo.dev-address`). In Docker it listens on `0.0.0.0` inside the container and `compose.demo.yaml` publishes it on `127.0.0.1` of the host; any other address stops the start-up. Every request to it needs the header `X-DL-Demo-Token` with the value of `DL_DEMO_TOKEN` from `.env`, at least 32 characters; without it the application does not start. Never point a tunnel at the dev port, and never put the token in a file of the repository.
