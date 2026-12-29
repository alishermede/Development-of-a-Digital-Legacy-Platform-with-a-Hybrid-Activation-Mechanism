# 7. Architecture and Diagrams

### Selected-file browser export

Android Telegram clients that cannot save a local file use `POST /api/v1/mini/file-exports` and `GET /api/v1/mini/file-exports/{token}` through `save-file.html`. Only an accepted recipient of an already available released capsule may upload, authenticated with Telegram initData. The Mini App encrypts one selected attachment with a fresh export-only key; the relay stores bounded temporary ciphertext for five real minutes and consumes the capability on one GET. The browser receives the token, export ID and fresh key in the fragment, removes it before fetching, and decrypts locally without cookies or initData. Upload uses nonblocking reads and a two-minute total deadline. HEAD does not consume; DELETE discards. Link exposure risk: section 14, selected-file export.

| Section | Responsible |
|---|---|
| 7.1 System context | Alisher Medebaev (DIP-16) |
| 7.2 Use cases | Aibyn Samat (DIP-17) |
| 7.3 Components, 7.4 Trust boundaries and data protection, 7.5 Activation state machine | Alisher Medebaev (DIP-18; backend modules in 7.3: DIP-36) |
| 7.6 Deployment, 7.7 Key scenarios, 7.8 Database schema, 7.9 Domain model | Alisher Medebaev (DIP-53) |

## 7.1 System context

![System context diagram](../diagrams/export/01-system-context.png)

Source: [`diagrams/src/01-system-context.puml`](../diagrams/src/01-system-context.puml) (C4 model, level 1)

The diagram shows the Digital Legacy Platform as one system, the people who use it and the external services it depends on.

### People

| Actor | Interface | Interaction with the system | Related requirements |
|---|---|---|---|
| Owner | Web application (registered account) | Creates encrypted capsules, configures trusted persons, recipients, check-in interval and waiting period, answers check-ins, cancels the activation | FR-CRY-01…03, FR-ACT-01…05, FR-ACT-10 |
| Trusted person | Telegram bot and Mini App (no registration) | Accepts the invitation, generates a key pair on the phone, keeps an encrypted key share, reports and confirms the event | FR-CRY-03a, FR-CRY-05, FR-CRY-06, FR-ACT-17, FR-INV-01…05 |
| Recipient | Telegram bot and Mini App (no registration) | Accepts the invitation, generates a key pair on the phone, receives and decrypts the capsule after release | FR-CRY-03a, FR-CRY-07, FR-ACT-11, FR-INV-01…05 |

### External systems

| System | Purpose | Data exchanged | Related requirements |
|---|---|---|---|
| Telegram (Bot API, Mini App platform) | Invitations, check-ins, confirmation requests and notifications; runs the Mini App; SecureStorage keeps private keys on the user's phone | Bot messages; from the Mini App: public keys, encrypted shares, confirmations; to the Mini App: encrypted capsules and shares | FR-ACT-02, FR-INV-04, FR-CRY-03a, CON-01…04 |
| SMS gateway | SMS invitations with a link to the bot, check-ins | Invitation links, check-in messages | FR-INV-02, FR-ACT-02 |
| Email service | Owner registration and waiting-period notifications | Email messages | FR-ACT-09 |

### Key properties shown by the diagram

- The platform receives and stores only ciphertext, encrypted key shares and public keys (NFR-SEC-01). Private keys stay in the owner's browser (encrypted) or in Telegram SecureStorage on the phones of trusted persons and recipients.
- Trusted persons and recipients interact only through Telegram; a Telegram bot cannot write first, so the first contact is an SMS invitation (CON-01).
- Telegram, SMS and email carry only messages and links; they never receive keys or plaintext capsule content.

## 7.2 Use cases

![Use Case diagram (Owner Flow)](../diagrams/export/02-use-cases-owner.png)

Source: [`diagrams/src/02-use-cases-owner.puml`](../diagrams/src/02-use-cases-owner.puml) (UML use case diagram)

![Use Case diagram (System & Trusted Persons)](../diagrams/export/02-use-cases-system.png)

Source: [`diagrams/src/02-use-cases-system.puml`](../diagrams/src/02-use-cases-system.puml) (UML use case diagram)

The diagrams show what each actor can do in the platform. The actors are the same as in the system context diagram (section 7.1); the system timer is added as the actor that drives the activation process.

### Actors

| Actor | Interface | Role in the diagram |
|---|---|---|
| Owner | Web application (registered account) | Prepares capsules and rules, answers check-ins, cancels activation |
| Trusted person | Telegram bot and Mini App | Reports and confirms the event, keeps and checks a key share |
| Recipient | Telegram bot and Mini App | Receives and opens capsules after release |
| Invited person | Telegram bot and Mini App | Generalization of the trusted person and the recipient: both accept or decline an invitation in the same way |
| System timer | Scheduler (Quartz) | Starts check-ins, escalation and release by time; the waiting period starts on the counted confirmation that reaches the number needed |

### Use cases and requirements

| Use case | Actor | Main requirements |
|---|---|---|
| UC-01 Register and confirm email | Owner | FR-OWN-01, FR-CRY-02, FR-CRY-03, FR-CRY-09 |
| UC-02 Create capsule | Owner | FR-OWN-02, FR-OWN-03, FR-OWN-04, FR-ACT-15, FR-OWN-12, FR-CRY-01, FR-CRY-04, FR-CRY-05 |
| UC-03 Edit or delete capsule | Owner | FR-OWN-05, FR-CRY-01 |
| UC-04 Recover access with recovery key | Owner | FR-CRY-09 |
| UC-05 Delete account | Owner | FR-OWN-11 |
| UC-06 Manage trusted persons, recipients, *n* and *k* | Owner | FR-OWN-06, FR-ACT-04, FR-CRY-04, FR-CRY-05, FR-CRY-08, FR-INV-02, FR-INV-03, FR-INV-07, FR-OWN-13 |
| UC-07 Configure check-ins and waiting period | Owner | FR-OWN-07, FR-ACT-01, FR-ACT-02, FR-ACT-05, FR-NOT-09, FR-NOT-10 |
| UC-08 View dashboard, history and invitation status | Owner | FR-OWN-08, FR-OWN-10, FR-ACT-13, FR-INV-07 |
| UC-09 Answer check-in ("Are you OK?") | Owner | FR-NOT-02, FR-NOT-03, FR-ACT-03, FR-ACT-16 |
| UC-10 Cancel activation | Owner | FR-OWN-09, FR-ACT-10 |
| UC-11 Accept or decline invitation | Invited person | FR-INV-04, FR-INV-05, FR-INV-06, FR-TRU-01, FR-TRU-06, FR-CRY-03a, FR-CRY-11 |
| UC-12 Check own key | Invited person (trusted person or recipient) | FR-TRU-07, FR-CRY-10 |
| UC-13 Confirm event | Trusted person | FR-TRU-03, FR-TRU-04, FR-ACT-08, FR-CRY-06 |
| UC-14 Withdraw confirmation | Trusted person | FR-TRU-05, FR-ACT-12 |
| UC-15 Open released capsule | Recipient | FR-TRU-08, FR-CRY-07, FR-ACT-11 |
| UC-16 Download file from capsule (extends UC-15) | Recipient | FR-TRU-09 |
| UC-17 Send check-ins and escalate | System timer | FR-ACT-02, FR-ACT-03, FR-ACT-07, FR-ACT-16, FR-NOT-02, FR-NOT-03, FR-NOT-09 |
| UC-18 Start activation and notify trusted persons | System timer (final check-in unanswered); trusted person (via UC-22) | FR-ACT-03, FR-ACT-06, FR-ACT-17, FR-NOT-04 |
| UC-19 Start waiting period (enough confirmations) | Trusted person (via UC-13, on the counted confirmation that reaches the number needed) | FR-ACT-06, FR-ACT-08, FR-ACT-09 |
| UC-20 Release capsules and notify recipients | System timer | FR-ACT-06, FR-ACT-11, FR-ACT-15, FR-NOT-06 |
| UC-21 Request key checks | System timer | FR-CRY-10, FR-TRU-07, FR-NOT-05 |
| UC-22 Report the event | Trusted person | FR-ACT-17, FR-NOT-05 |

### Notes

- The system timer triggers use cases that need no human action. A missed check-in or a report (UC-22) only starts the process (UC-18); the data is never released without *k* confirmations (UC-13, UC-19) and the end of the waiting period (UC-20), see FR-ACT-07.
- Requirements that apply to many use cases are not repeated in the table: FR-TRU-02 and FR-TRU-10 (what a trusted person sees, help screens), FR-NOT-01, FR-NOT-07, FR-NOT-08 (notification catalogue, no sensitive data in messages, language), NFR-SEC, NFR-USE and NFR-L10N. FR-NOT-11 (WhatsApp) is not planned for this version.
- The owner can cancel (UC-10) in every state before RELEASED.

## 7.3 Components

![Component diagram](../diagrams/export/03-components.png)

Source: [`diagrams/src/03-components.puml`](../diagrams/src/03-components.puml) (C4 model, levels 2–3)

The backend is a **modular monolith** on Spring Boot 4.2 (section 5.1): one deployable application with modules separated by interfaces. For a team of two this keeps one deployment, one database transaction for a state change and its timer (section 5.4b), and still allows a module to be extracted later. The frontend is one React code base with two entry points: the owner web application and the Telegram Mini App (section 5.6).

| Zone | Component | Responsibility | Main requirements |
|---|---|---|---|
| Owner's browser | Owner Web App | Capsule editor, setup wizard, dashboard, settings | FR-OWN-01…13, NFR-USE-04 |
| Owner's browser | Crypto Core (`src/crypto-core`) | AES-256-GCM with versioned format, Argon2id + HKDF (encryption and authentication keys), account and recovery keys, Ed25519 keys with X25519 sealed boxes, key splitting, safety codes | FR-CRY-01…05, FR-CRY-09, FR-CRY-11…15, FR-CRY-17, FR-CRY-18 |
| Phone of trusted person / recipient | Telegram Mini App | Invitation and consent, key check, confirmation, opening capsules | FR-INV-04…08, FR-TRU-01…10 |
| Phone of trusted person / recipient | Crypto Core + SecureStorage adapter | Ed25519 key pair in SecureStorage, share re-encryption, signed confirmations, key reconstruction with detection of invalid shares | FR-CRY-03a, FR-CRY-06, FR-CRY-07, FR-CRY-10, FR-CRY-15, FR-CRY-16 |
| Server | REST API | Single entry point for both clients; per-endpoint rate limiting | NFR-SEC-04, NFR-SEC-05 |
| Server | Identity & Auth | Owner accounts and sessions, TOTP, validation of Telegram init data | FR-OWN-01, FR-CRY-12, NFR-SEC-06 |
| Server | Capsule Service | Stores and returns ciphertext through the `FileStorage` interface; 50 MB limit | FR-OWN-02…05, NFR-CAP-01 |
| Server | Trust Network Service | Trusted persons, recipients, invitations, consent, public keys, key verification status | FR-INV-01…08, FR-CRY-11, FR-OWN-06 |
| Server | Share Vault | Encrypted shares; release after the waiting period and the capsule delay | FR-CRY-05, FR-CRY-06, FR-ACT-11, FR-ACT-15 |
| Server | Activation Engine | State machine (section 7.5); check-ins, escalation, waiting period and release are due events processed by one periodic Quartz job (ADR 0003) | FR-ACT-01…17, NFR-REL-01 |
| Server | Notification Service | Notification catalogue; `SmsGateway`, `EmailGateway`, `TelegramGateway`; retries | FR-NOT-01…10, NFR-REL-02 |
| Server | Telegram Bot Adapter | Webhook, welcome message, buttons, contact sharing | FR-INV-04, FR-INV-05, CON-01 |
| Server | Audit Log | History of transitions and notifications without sensitive data | FR-ACT-13, NFR-SEC-07 |
| Storage | PostgreSQL | All persistent data, including Quartz job tables; schema managed by Flyway | section 5.2, ADR 0005 |

### Backend implementation (DIP-36)

The server components are packages of one Spring Boot application, [`src/backend`](../src/backend/), with the base package `kz.dlp`; the decisions behind it are recorded in [`docs/adr/`](adr/). Each direct sub-package is a Spring Modulith module. A test fails the build if a module uses classes outside the top-level package of another module or if two modules depend on each other in a cycle.

| Package | Component | State on 15.12.2026 |
|---|---|---|
| `contract` | REST API: interfaces and models generated from [`openapi.yaml`](../prototype/api/openapi.yaml) in every build (ADR 0002) | 9 interfaces; implemented: `SystemApi`, `DevApi`, `AuthApi`, `CapsulesApi`, `PersonsApi`; of `ActivationApi` only the settings; of `MiniAppApi` the invitations |
| `shared` | Shared kernel: the two clocks, error format, security, health check, demo clock, the owner lock | Implemented |
| `auth` | Identity & Auth | Registration with email confirmation, login, sessions with a CSRF token, password change, recovery, account deletion (DIP-38); the owner's name for invited persons (DIP-41); tables `owner`, `owner_session`, `pending_registration` |
| `notifications` | Notification Service | The outbox: every message, its attempts and its retries on each channel (`Outbox`, tables `delivery` and `delivery_attempt`, DIP-27). Email through SMTP (Mailpit on the development machine; on a tester stand a real server, only over STARTTLS); the interfaces `SmsGateway`, implemented by the SMS emulator until a real provider (DIP-42), and `TelegramMessenger`, implemented by the bot (DIP-43) |
| `capsules` | Capsule Service | Capsules, recipients and content behind `FileStorage` (table `capsule_content`): uploads streamed through a temporary file, downloads in 1 MiB slices, the commit of content, title, wrapped key and shares in one transaction (DIP-39) |
| `trust` | Trust Network Service | Trusted persons and recipients, invitation links to the stand's bot, key status and verification (DIP-39); binding an invitation to the Telegram user who shared their own contact, acceptance with a key and decline (DIP-41); key checks, a lost key and its replacement, giving up a role, emails to the owner about them (DIP-42); deletion of the data of unanswered invitations and the regular key check every 180 days (hourly job) |
| `shares` | Share Vault | Sealed shares of the current key version, with the key each was sealed to (DIP-39); release comes with DIP-43 |
| `activation` | Activation Engine | Owner-level settings (DIP-39); the owner's channels, the state machine with check-ins by Telegram and SMS, escalation, cancellation and the return to NOT_ARMED, due events in `activation_process` processed by one periodic Quartz job, the history (DIP-43, part 1; ADR 0006); confirmations of trusted persons, the waiting period with its notices, the release and the recipients' capsules (DIP-43, part 2); requests for new shares when a released capsule does not open (FR-CRY-15) |
| `telegram` | Telegram Bot Adapter | Long polling with TelegramBots 10.4.0 (ADR 0004), the invitation dialog of the bot, the check of the Mini App's `initData`, the Mini App invitation operations (DIP-41) and the operations of the person's key (DIP-42); the SMS emulator, a second bot that delivers SMS as Telegram messages (DIP-42); the webhook comes with deployment |
| `audit` | Audit Log | Empty module |

Rules that every module follows:

- **Contract first** (ADR 0002). A controller implements an interface generated from the contract and adds no paths of its own; a controller that misses an operation does not compile.
- **Two clocks** (ADR 0003). Activation timing uses `BusinessClock`, which the demo profile runs faster (1 day = 10 seconds). Sessions, tokens, `initData` and signatures use `SecurityClock`, which is never accelerated. A test fails the build if any other class reads the system clock.
- **Deny by default.** Spring Security opens only `GET /api/v1/health`, the auth operations without a session, with an owner session the owner's auth, capsule, person and settings operations, and with valid `initData` the Mini App invitation operations. An operation that exists but that no rule opens gets 401 `UNAUTHENTICATED` without a session and 403 `FORBIDDEN` with one. A path under `/api/v1` that the contract does not define, or a method that a path does not define, gets 404 `NOT_FOUND` (problem+json) with or without a session, never 401, 403 or 405. HEAD is answered where GET is, with the authentication of GET; OPTIONS on a defined path answers with an `Allow` header and needs the authentication of the path's operations. One exception: a POST, PUT, PATCH or DELETE with a session but without its CSRF token gets 403 `CSRF` before the path is looked up. Each later task opens its own paths with the security scheme the contract gives them.
- **One error format.** Every error is `application/problem+json` (RFC 9457) with a `code` from the contract. A malformed request gets 422 `INVALID`, never 400. Messages name the wrong fields but never contain submitted values (NFR-SEC-07).
- **Data** (ADR 0005, proposed). PostgreSQL through `JdbcClient` with explicit SQL; the schema changes only through Flyway migrations. Tokens are stored only as SHA-256 hashes, and times are written by the application from its clocks, not by the database. Every change of an owner's persons, capsules, shares and settings first locks the owner's row, so limits and the share rules are checked and written without races.
- **Demo clock** (ADR 0003). Only in the `demo` profile: `/api/v1/dev/clock` listens on a second port that is reachable only from this machine and needs the demo token. The tunnels point only to the web server of the development stand (DIP-40), which passes `/api/v1` to the main port and answers `/api/v1/dev/**` with 404 itself.
- **The owner's clock** (ADR 0003, point 6). Also only in the `demo` profile, for testers of one stand: with the owner session, `/api/v1/dev/owner-clock` moves only this owner's process by shifting its stored business times back (`OwnerClockStore`) and lets the activation engine process the events within the move, one by one (`OwnerClocks`). The web server passes exactly these three paths; the page `/clock` shows them.

## 7.4 Trust boundaries and data protection

There are two trusted zones: the owner's browser and the phone of each trusted person or recipient. Everything else — the server, the database, Telegram, the SMS gateway and the email service — is **untrusted for confidentiality**: it may see metadata, but never plaintext or keys.

| Data | Where it is stored | Form | Requirements |
|---|---|---|---|
| Capsule content and files | PostgreSQL | Ciphertext only (AES-256-GCM) | FR-CRY-01, NFR-SEC-01 |
| Capsule key | Nowhere as a whole | *k* ≥ 2: Shamir shares, each sealed for one trusted person; *k* = 1: a sealed copy per trusted person | FR-CRY-04, FR-CRY-05 |
| Master password | Nowhere | Known only to the owner | FR-CRY-02 |
| Owner's authentication key | PostgreSQL | Slow hash only | FR-CRY-12 |
| Owner's private key | PostgreSQL | Encrypted with the key derived from the master password | FR-CRY-03 |
| Private key of a trusted person or recipient | Telegram SecureStorage on their phone | Never leaves the device | FR-CRY-03a |
| Public keys | PostgreSQL | Plain; authenticity checked with safety codes | FR-CRY-11 |
| Shares submitted on confirmation | PostgreSQL | Sealed for the recipient | FR-CRY-06 |
| Name and phone number of invited persons | PostgreSQL | Plain (needed for SMS); deleted at once after a decline and within 24 hours after an invitation expired | FR-INV-08, NFR-LAW-01 |
| Messages via Telegram, SMS, email | External providers | Owner's name and links only | FR-NOT-07 |

**What the server is trusted for.** The server cannot read capsules, but it is trusted for **availability and timing**: it runs the timers and decides when shares are released (waiting period, capsule delay). A compromised server alone still cannot decrypt anything; a compromised server colluding with a recipient could release shares to that recipient early. This, the substitution of public keys (mitigated by FR-CRY-11) and the suppression of activation by a person holding the owner's phone are recorded for the threat model (NFR-SEC-03).

## 7.5 Activation state machine

![Activation state machine](../diagrams/export/04-activation-state-machine.png)

Source: [`diagrams/src/04-activation-state-machine.puml`](../diagrams/src/04-activation-state-machine.puml) (UML state machine)

There is one process per owner (FR-ACT-14). Every transition and the timer that belongs to it (a due event, ADR 0003) are changed in one database transaction (section 5.4b) and recorded in the audit log (FR-ACT-06, FR-ACT-13).

| From | Event | To | Effect | Requirements |
|---|---|---|---|---|
| NOT ARMED | At least *k* trusted persons and every recipient have accepted | ACTIVE | First check-in is scheduled | FR-INV-07 |
| ACTIVE | Fewer trusted persons with a verified key and current shares remain than confirmations are needed (declined, removed, key lost, larger *k*) | NOT ARMED | Owner notified | FR-TRU-06, FR-CRY-10 |
| ACTIVE | Scheduled check-in missed | CHECK-IN PENDING | Repeated check-in at +2 days | FR-ACT-03 |
| CHECK-IN PENDING | Answer (Telegram button, or SMS link and "I'm OK") | ACTIVE | Next check-in scheduled | FR-ACT-03, FR-ACT-16 |
| CHECK-IN PENDING | Final check-in (day +3) missed | AWAITING CONFIRMATION | Trusted persons notified | FR-ACT-07, FR-NOT-04 |
| ACTIVE, CHECK-IN PENDING | A trusted person who can confirm reports the event | AWAITING CONFIRMATION | Owner notified on all channels at once; the other trusted persons asked; the report ends after 24 h without a confirmation | FR-ACT-17, FR-NOT-04, FR-NOT-05 |
| AWAITING CONFIRMATION, started by a report | 24 h without any confirmation, also after all were withdrawn | ACTIVE (NOT ARMED if too few persons can confirm) | Owner notified; the check-ins continue from the last answer | FR-ACT-17 |
| AWAITING CONFIRMATION | Confirmation or withdrawal by a trusted person | AWAITING CONFIRMATION | Count of distinct confirmations updated; the owner is told on every configured channel | FR-ACT-08, FR-ACT-12, FR-NOT-05 |
| AWAITING CONFIRMATION | *k*-th distinct confirmation that counts (verified key and current shares of every capsule) | WAITING PERIOD | Owner notified on all channels, then every 24 h | FR-ACT-08, FR-ACT-09 |
| AWAITING CONFIRMATION, WAITING PERIOD | Owner cancels with the master password | CANCELLED → ACTIVE | Submitted shares deleted, trusted persons notified | FR-ACT-10 |
| WAITING PERIOD | Waiting period ends | RELEASED | Each capsule enters LOCKED | FR-ACT-11 |

**Two ways to start, one way to the release.** Silence and a report differ only in how the process reaches AWAITING CONFIRMATION (`startedBy` in the contract, `started_by` in the database). From there the rules are the same: *k* counted confirmations start the waiting period at once, and missed check-ins are not a condition for it.

After RELEASED, each capsule follows its own release delay (FR-ACT-15): **LOCKED → AVAILABLE** when the delay is 0, otherwise **LOCKED → SCHEDULED → AVAILABLE**. A recipient is notified when a capsule becomes AVAILABLE (FR-NOT-06) and sees a SCHEDULED capsule only as unavailable until its date (FR-TRU-08).

Notification transition guards: [section 13](13-notification-reliability.md) applies in addition to the table. A check-in cannot be missed without confirmed transport; total check-in-channel failure holds ACTIVE/CHECK-IN PENDING with a persisted delivery-fault flag. WAITING PERIOD pauses when every permitted owner channel fails; recovery delivers a fresh notice and restarts the full waiting period (FR-NOT-13/14). **An event that is processed more than one hour late does not count against the owner.** A late waiting-period notice or end restarts the full waiting period with a fresh notice. A final check-in that is late, or whose window ended late, goes out at the next check-in time, and nobody is asked before its new window ends. A check-in sent more than one hour after the check-in time moves the next step by a day, so its answer window keeps its length. An outage that ends within the hour is not seen; section 13.4 lists what this allows, up to a release after a waiting period of one day in which the owner could not cancel. Existing diagram transitions are conditional on those guards; the delivery fault is metadata, not an extra activation state.

Any transition not listed in the table is rejected. In particular, an SMS check-in link cannot leave WAITING PERIOD (FR-ACT-16), and neither missed check-ins nor a report can lead to RELEASED without *k* confirmations (FR-ACT-07). A report is refused in WAITING PERIOD and RELEASED, and while new capsule keys are owed after a cancellation (FR-CRY-18).

## 7.6 Deployment

![Deployment diagram](../diagrams/export/06-deployment.png)

Source: [`diagrams/src/06-deployment.puml`](../diagrams/src/06-deployment.puml) (C4 model, deployment)

**Purpose.** The diagram shows where each part of the system runs, which connections leave the machine and what is reachable from the internet. It describes the development stand, the only environment that exists now.

| Node | What runs there | Reachable from |
|---|---|---|
| Owner's phone or laptop | Owner web application with the crypto core; the master password and the plaintext stay here | — |
| Phone of a trusted person or recipient | Mini App with the crypto core; private key in Telegram SecureStorage | — |
| Tunnel provider | Public HTTPS address: Tailscale Funnel, or a Cloudflare quick tunnel as the fallback | Internet |
| `web` | Caddy: static files, security headers, `/api/v1` passed to the backend | The tunnel and this machine, port 8088 |
| `backend` | Spring Boot application with the periodic job | This machine, port 8080; the demo clock on 8081 only with the `demo` profile |
| `postgres` | PostgreSQL 18 with the volume `postgres-data` | Only the Compose network |
| `mailpit` | Catches emails unless `.env` names a real SMTP server | This machine, port 8025 |

**Decisions and alternatives**

| Decision | Alternative | Reason | Recorded in |
|---|---|---|---|
| One web server in front of the backend; the backend serves no files | The backend also serves the web application | A compromised backend application cannot change the code that runs in the browser | NFR-SEC-08, section 14 (RR-2) |
| One address for the cabinet, the Mini App and the API | Separate addresses | The session cookie stays `SameSite=Strict` | [`Caddyfile`](../deploy/web/Caddyfile) |
| Tailscale Funnel | Cloudflare quick tunnel | The address is permanent, so the bot's menu button is set once; the quick tunnel gives a new one at every start and stays as the fallback | section 8.4, [`scripts/README.md`](../scripts/README.md) |
| PostgreSQL also stores the encrypted files | Files on the server, S3-compatible storage | A capsule and its content change in one transaction; one backup; no extra service | section 5.2 |
| Long polling for the bots | Webhook | Used in development; the webhook is planned for deployment | ADR 0004 |

**Limits.** The stand runs on one laptop: when it sleeps, nothing is sent and nothing is released, and due events are processed after it wakes up. There are no replicas; encrypted backups exist but are switched off by default ([`deploy/backup`](../deploy/backup/README.md)). The production environment is not built. It must keep personal data in Kazakhstan (LD-01, section 12.3), and the provider is not chosen yet, so no real personal data may be used on the stand.

**In the code:** [`compose.yaml`](../compose.yaml), [`compose.stand.yaml`](../compose.stand.yaml), [`compose.demo.yaml`](../compose.demo.yaml), [`deploy/web/`](../deploy/web/), [`src/backend/Dockerfile`](../src/backend/Dockerfile). How the stand was checked: [DIP-40 report](verification/dip40/stand.md).

## 7.7 Key scenarios

Four sequence diagrams show the scenarios where keys and shares move between devices or where a failure could release data too early or lose it. Green marks the devices that may see plaintext; grey marks the server, which sees only ciphertext. The other use cases (section 7.2) are ordinary requests to the API and are described by the contract.

UML sequence diagrams were chosen because the order of the messages and the place of each cryptographic step matter here. The state machine (section 7.5) shows the same process as states, but not who does what.

The diagrams follow contract v0.12.0, the backend and the client code. The automatic key update after a cancellation, the retry of an unfinished save and the message about a replaced key are in PR #80.

### 7.7.1 Capsule creation and distribution of key shares

![Capsule creation](../diagrams/export/07-sequence-capsule-creation.png)

Source: [`diagrams/src/07-sequence-capsule-creation.puml`](../diagrams/src/07-sequence-capsule-creation.puml)

**What it shows.** The capsule key exists in plain form only in the owner's browser. The server receives the ciphertext, the capsule key wrapped with the account key, and shares that only their trusted persons can open.

**Main decision.** The content is uploaded first and becomes valid only together with the shares, in one transaction. A capsule therefore never has content without shares that fit it. Two commits of one upload cannot both succeed (ADR 0005, check 2).

| Failure | Result |
|---|---|
| The upload expires after 24 hours or is replaced | 409 `STALE_UPLOAD`; the committed version stays |
| Another tab has saved a newer version | 409 `STALE_VERSION`; nothing is overwritten |
| The answer is lost | The client does not repeat a write by itself; on a retry it first reads what the server has |

**Requirements:** FR-OWN-02, FR-OWN-03, FR-CRY-01, FR-CRY-04, FR-CRY-05, FR-CRY-17, NFR-CAP-01. **In the code:** `cabinet-api.ts` (`create`), `Capsules` (`create`, `upload`, `commit`), `ShareVault`.

### 7.7.2 Start of the activation and confirmation

![Confirmation by trusted persons](../diagrams/export/08-sequence-confirmation.png)

Source: [`diagrams/src/08-sequence-confirmation.puml`](../diagrams/src/08-sequence-confirmation.puml)

**What it shows.** The trusted persons are asked in two cases: the final check-in stayed unanswered, or one of them reported the event (FR-ACT-17). Neither of them releases anything alone; both only lead to the question. Each of them opens the own share on the phone, seals it to every recipient and signs the whole confirmation.

**Main decision.** The share is sealed again on the phone, not on the server, so the server never sees an open share (FR-CRY-06). The signature is checked with the key registered for this person, so access to the Telegram account without the key is not enough (FR-CRY-16).

| Failure | Result |
|---|---|
| No channel accepts a check-in | The step does not count as missed; it is sent again at the next check-in time (FR-NOT-13) |
| Nobody confirms a report for 24 hours | The process returns to ACTIVE, the owner is told, the check-ins go on (FR-ACT-17) |
| Telegram does not accept the request to a trusted person | An SMS with the bot link is sent (FR-NOT-04) |
| The confirmation belongs to an earlier activation, or its time or items do not match | 409 or 422; nothing is stored |
| The person has no verified key or no current share of some capsule | The confirmation is stored but does not count (FR-ACT-08) |

**Requirements:** FR-ACT-03, FR-ACT-07, FR-ACT-08, FR-ACT-17, FR-CRY-06, FR-CRY-16, FR-NOT-04, FR-NOT-05, FR-NOT-13. **In the code:** `ActivationEngine` (`send`, `awaitConfirmation`, `report`, `reportExpired`), `Confirmations`, `Readiness`, `mini-api.ts` (`reportEvent`, `confirm`).

### 7.7.3 Cancellation in the waiting period

![Cancellation by the owner](../diagrams/export/09-sequence-cancellation.png)

Source: [`diagrams/src/09-sequence-cancellation.puml`](../diagrams/src/09-sequence-cancellation.puml)

**What it shows.** The owner is told at the start of the waiting period and every 24 hours, and can stop the release with the master password. After that every capsule gets a new key.

**Main decision.** Deleting the confirmations on the server is not enough, because trusted persons may already have opened their shares on their phones. So the old keys count as exposed, and the server asks nobody for a new confirmation until every capsule has a newer key version (FR-CRY-18, threat T-12).

| Failure | Result |
|---|---|
| No channel accepts the notice | The countdown stops; a new attempt every hour; after an accepted notice the full waiting period starts again (FR-NOT-14) |
| Wrong master password | 401; the process goes on |
| The waiting period has already ended | 409 `RELEASED`; the cancellation is too late |
| The key update is interrupted | The old version of each capsule stays valid until its new one is committed; the update continues later |

**Requirements:** FR-ACT-09, FR-ACT-10, FR-CRY-18, FR-NOT-14. **In the code:** `Release` (`notice`), `ActivationEngine` (`cancel`), `Confirmations` (`cancelled`), `key-update.ts` (PR #80).

### 7.7.4 Release and opening by the recipient

![Release and opening](../diagrams/export/10-sequence-release.png)

Source: [`diagrams/src/10-sequence-release.puml`](../diagrams/src/10-sequence-release.puml)

**What it shows.** After the waiting period the server decides who may open each capsule. The recipient's phone rebuilds the key and decrypts the content; the server only delivers sealed shares and ciphertext.

**Main decision.** A recipient gets access only when at least *k* shares are sealed to this recipient, with the *k* the capsule was split with. Otherwise the recipient would see a capsule that cannot be opened. The list of these recipients is fixed at the moment of the release (table `released_recipient`).

| Failure | Result |
|---|---|
| The server restarts | The due event is a row of the database and is processed after the start (ADR 0006) |
| No channel accepts the notice to the recipient | A new attempt every hour for 7 days; the capsule is visible in the Mini App in any case |
| A share is damaged | The Mini App tries other sets of *k* shares (FR-CRY-15) |
| The recipient's key was replaced after the confirmations | The capsule cannot be opened; known limit, see the [DIP-43 report](verification/dip43/activation.md#known-limits) |

**Requirements:** FR-ACT-11, FR-ACT-15, FR-CRY-07, FR-CRY-15, FR-NOT-06, FR-TRU-08, FR-TRU-09. **In the code:** `DueEvents`, `Release`, `ReleaseStore`, `mini-api.ts` (`open`).

**Limits of the four diagrams.** They show the messages between the parts, not the classes inside the backend. Registration, invitations and the comparison of safety codes come before them and are not drawn. The order of time is enforced by the server: a compromised server could skip the waiting period after *k* confirmations (residual risk RR-1, section 14).

## 7.8 Database schema

![ER diagram, part 1](../diagrams/export/11-er-accounts-capsules.png)

Source: [`diagrams/src/11-er-accounts-capsules.puml`](../diagrams/src/11-er-accounts-capsules.puml)

![ER diagram, part 2](../diagrams/export/12-er-activation.png)

Source: [`diagrams/src/12-er-activation.puml`](../diagrams/src/12-er-activation.puml)

**Purpose.** The diagrams show the PostgreSQL schema after migrations V1–V10: 28 tables. It is split into two parts to stay readable on a page. An asterisk marks a column that cannot be null; PK, FK and UQ mark primary, foreign and unique keys. Two groups of columns are shortened: the four KDF columns of `owner` are on one line, and `pending_registration` repeats the key columns of `owner`.

| Module | Tables | What they hold |
|---|---|---|
| `auth` | `owner`, `owner_session`, `pending_registration` | Accounts, wrapped keys, slow hashes; sessions and tokens only as SHA-256 |
| `trust` | `person`, `contact`, `invitation_send`, `lost_key`, `key_change` | `person` is one owner's entry; `contact` is the Telegram user with one key, shared by all owners who invited them |
| `capsules` | `capsule`, `capsule_recipient`, `capsule_content` | Encrypted title and content; at most one committed and one pending version of the content |
| `shares` | `share_set`, `sealed_share` | Shares of the current key version with the key each was sealed to |
| `activation` | `activation_settings`, `owner_telegram`, `owner_telegram_link`, `owner_phone`, `owner_phone_code`, `owner_channel_request`, `activation_process`, `audit_event`, `confirmation`, `confirmation_share`, `released_capsule`, `released_recipient`, `rekey_baseline`, `owner_clock` | Settings, channels, the state with its only timer, history, confirmations, release |
| `telegram` | `sms_emulator_number` | Numbers of the SMS emulator, development only |

**Decisions and alternatives**

| Decision | Alternative | Reason | Recorded in |
|---|---|---|---|
| Relational schema with explicit SQL and Flyway | JPA entities, jOOQ | Secrets are opaque bytes; compare-and-write and ordered events are easiest to check as SQL | ADR 0005 |
| The timer is a pair of columns of `activation_process` | Quartz JDBC JobStore | It changes in the same transaction as the state, without 11 more tables | ADR 0006 |
| Content in `bytea`, stored outside the row | Files, object storage | One transaction with the shares | section 5.2, ADR 0005 |

**Limits.** The tables of migrations V11–V15 (invalid shares, notices about confirmations, deliveries and their attempts) are not drawn; the column `started_by` of V16 is. `audit_event.person_id` and `capsule_id` have no foreign key. `confirmation.activation_id` is not a foreign key to `activation_process` either: it names one episode of the process and changes after a cancellation. Rules that need several rows, such as the limits per owner, are checked in the code under the lock of the owner's row, not by the schema.

**In the code:** [`db/migration`](../src/backend/src/main/resources/db/migration). The diagrams were compared with the schema that the ten migrations create in PostgreSQL: tables, columns, types, null constraints, keys and all 33 relations match.

## 7.9 Domain model

![Domain model](../diagrams/export/13-domain-model.png)

Source: [`diagrams/src/13-domain-model.puml`](../diagrams/src/13-domain-model.puml) (UML class diagram without operations)

**Purpose.** The model names the concepts of the subject area and their relations, without tables, tokens and technical counters. It gives the text of the thesis, the interface and the code one vocabulary.

| Concept | Meaning | Table |
|---|---|---|
| Owner | Registered user who creates capsules | `owner` |
| Person | One owner's entry for an invited person: trusted person, recipient or both | `person` |
| Contact | The Telegram user behind the entry, with one key for all owners | `contact` |
| Capsule, Capsule content | Data for certain recipients; the title and the content are encrypted | `capsule`, `capsule_recipient`, `capsule_content` |
| Share set, Sealed share | The capsule key split *k* of *n*, one share per trusted person | `share_set`, `sealed_share` |
| Activation settings, Activation process | Rules chosen by the owner; the state machine of section 7.5 | `activation_settings`, `activation_process` |
| Confirmation, Recipient share | Signed statement of a trusted person with shares sealed to the recipients | `confirmation`, `confirmation_share` |
| Released capsule | Which recipients may open a capsule, and from when | `released_capsule`, `released_recipient` |
| History event | Entry of the owner's history | `audit_event` |

**Decisions and alternatives**

- *Person* and *Contact* are separate because one Telegram user can be invited by several owners but has one key (CON-02).
- *Trusted person* and *recipient* are roles of a person, not two classes, because one person can have both.
- There is one activation process per owner, not per capsule (FR-ACT-14). The capsules differ only in their release delay (FR-ACT-15).

**Limits.** The model is not a diagram of Java classes: the backend works with records and SQL (ADR 0005) and has no class for every concept. At most 5 persons of one owner can be trusted persons, and at most 20 persons are active (contract, "Limits per owner"); the multiplicity `0..*` also covers those who declined.
