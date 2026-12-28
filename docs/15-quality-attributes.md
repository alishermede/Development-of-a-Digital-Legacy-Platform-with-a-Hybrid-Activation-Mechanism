# 15. Quality Attributes and Metrics

Responsible: Alisher Medebaev. Reviewer: Aibyn Samat. Requirements: sections 6.4 and 6.8; evaluation plan: section 9.

This document sets measurable targets for the quality attributes of the platform, shows how the architecture meets them, and names what is not proven yet. Each result is marked as **measured**, **tested on a branch** (not merged into `main` yet) or **not measured**. A target without a measurement is never presented as a result. Section 15.7 lists the evidence.

## 15.1 Quality priorities

Three goals of the product decide the priorities:

- **No false release.** Data opened while the owner is alive destroys trust in the product.
- **No reading by the operator.** Two of our three interview respondents doubted that stored data is safe, and one of them named the employees of the service.
- **The release must still work years later.** The system waits silently for a long time and must act correctly once, after restarts and failures of the message channels.

The component diagram shows the six scenarios of section 15.3 on the components that carry them. The server is trusted for timing, but not for confidentiality: keys exist only in the browser and on the phones.

![Component diagram with the quality scenarios QA-01 to QA-06](../diagrams/export/14-quality-components.png)

## 15.2 Characteristics, metrics and targets

Six characteristics of ISO/IEC 25010:2023 were selected. In this model availability, fault tolerance and recoverability are sub-characteristics of Reliability, and Interaction Capability is the new name of Usability.

| Characteristic | Sub-characteristic | Relevance to the system | Quality metric | Target value |
|---|---|---|---|---|
| Security | Confidentiality | The operator and a thief of the database must not be able to read capsules; this is the main promise to owners. | Ciphertexts opened with a full copy of the database and logs; occurrences of planted test values (“canaries”) outside the devices | 0 opened<br>0 occurrences |
| Security | Resistance | An attacker who guesses the master password could cancel the activation or read the capsules. | Failed logins accepted per minute from one account or IP address | ≤ 10; the 11th gets HTTP 429 |
| Reliability | Recoverability | The process runs for months, so the server will be restarted during it. | Lost or repeated timers after a restart; delay of a timer after its due time | 0 lost, 0 repeated<br>≤ 60 min |
| Reliability | Fault tolerance | A message that never arrived looks like silence of the owner and could start a false activation. | Escalations or releases caused by a failure of the message channels; attempts per failed message | 0<br>≥ 4 (first + 3 retries) |
| Reliability | Availability | An owner who cannot reach the cabinet cannot cancel. | Monthly uptime of the web application and the API | ≥ 99.5% (≤ 3.65 h of downtime per month) |
| Performance Efficiency | Time behaviour | The key is derived on the owner's phone, and many owners in Kazakhstan use inexpensive phones. | Median time of Argon2id key derivation (10 runs)<br>p95 response time of check-in answers | ≤ 2.0 s on a phone with 4 GB RAM<br>≤ 1 s with 1,000 concurrent users |
| Interaction Capability | Learnability, user error protection | Owners and their relatives have no technical background, and a confirmation given by mistake is dangerous. | Share of first-time owners who create a capsule with two trusted persons without help; System Usability Scale (SUS) | ≥ 80% within 15 min<br>SUS ≥ 70 |
| Maintainability | Modularity, modifiability | Two developers maintain the system, and the SMS emulator must be replaced by a paid provider. | Forbidden dependencies between modules; effort to replace the SMS provider | 0 (the build fails otherwise)<br>≤ 2 person-days |
| Flexibility | Adaptability | Owners use different browsers; trusted persons use Telegram on Android and iOS. | Key scenarios passed in the current and previous major versions of Chrome, Safari, Firefox and Edge; smallest screen width | 100%<br>360 px without horizontal scrolling |

## 15.3 Quality attribute scenarios

The six scenarios cover six quality attributes: availability, reliability, security, performance, modifiability and usability. Each response measure contains only values that a test can check. The last row of each table shows the current evidence.

### QA-01. Availability: The server restarts during the waiting period

| Part | Description |
|---|---|
| **Source** | Host operating system or operator |
| **Stimulus** | The backend stops and starts again; the due time of a daily notice or of the release passes while it is down |
| **Artifact** | Activation Engine and its due events in PostgreSQL |
| **Environment** | Waiting period of 7 days is running; the server returns within one hour after the due time (variant: later than one hour) |
| **Response** | The periodic job finds the overdue events in the database and processes each one in a single transaction. If an event is more than one hour late, the owner gets a new notice and the waiting period starts again |
| **Response measure** | 0 lost and 0 repeated events; each event at most 60 min after its due time and at most 5 s after the start of the application.<br>Variant: 0 releases at the restart; the full 7 days run again |
| **Evidence** | **Tested on a branch.** Restart 40 min after the due time: the notice and the release came once each, 0.7 s after the start. After 8 days of downtime: a new notice and 7 more days. The application was stopped in order. In a second test the application and the database were killed three times while 900 events were due: 0 lost, 0 processed twice, the server answered again after 9 to 12 s; 2 of 300 owners got the same email twice. |

![Sequence for QA-01: restart during the waiting period](../diagrams/export/15-quality-restart.png)

### QA-02. Reliability: All check-in channels fail for 60 days

| Part | Description |
|---|---|
| **Source** | Telegram and the SMS provider |
| **Stimulus** | Every call fails or times out for 60 days |
| **Artifact** | Notification Service and Activation Engine |
| **Environment** | The owner is alive, check-ins are active, email still works |
| **Response** | Each message is tried again. The check-in is not counted as missed, the state does not change, a delivery fault is stored and the owner is warned by email |
| **Response measure** | 0 transitions to AWAITING CONFIRMATION and 0 releases; 4 attempts per message (0, 1, 5 and 15 min); the next check-in at most 24 h after the channels recover |
| **Evidence** | **Tested on a branch.** Outage from day 0: 108 failed attempts, no escalation, no release; the first check-in went out on day 61. Telegram and SMS were test doubles. Retries and the email warning are on a second branch. |

![Sequence for QA-02: failure of all check-in channels](../diagrams/export/16-quality-channel-outage.png)

### QA-03. Security: The database and the logs are stolen

| Part | Description |
|---|---|
| **Source** | External attacker or dishonest employee |
| **Stimulus** | Copies the full database, its data files and all server logs |
| **Artifact** | Capsule Service, Share Vault and PostgreSQL |
| **Environment** | Normal operation at three moments: armed, waiting period, released; k = 2 of n = 3; random master password |
| **Response** | The copy contains only ciphertext, sealed shares and hashes. Keys are neither stored nor logged |
| **Response measure** | 0 of 6 ciphertexts and 0 of 5 sealed shares opened; 0 occurrences of the title, text, file, master password, recovery key and private keys in all copied files |
| **Evidence** | **Tested on a branch.** 0 opened after 5.6 to 5.9 million decryptions at each moment; 0 occurrences in 29 files. With two phones or the recovery key added, the same program read the capsule, so the test can fail. Before the theft the test stops the database and the backend, so the logs have errors of this cycle; no secret and no token was in them. |

![Sequence for QA-03: capsule creation and theft of the database](../diagrams/export/17-quality-stolen-database.png)

### QA-04. Performance: The owner logs in on an inexpensive phone

| Part | Description |
|---|---|
| **Source** | Owner |
| **Stimulus** | Enters the master password |
| **Artifact** | Crypto Core in the browser |
| **Environment** | Phone with 4 GB RAM, mobile browser, page in the foreground |
| **Response** | The browser derives the keys with Argon2id (64 MiB, 3 iterations) and sends only an authentication key |
| **Response measure** | Median of 10 runs ≤ 2.0 s; the master password appears in 0 requests |
| **Evidence** | **Measured** on 09.12.2026: 648 ms on Redmi 10C (4 GB), 267 ms on POCO F6, 92 ms on iPhone 15 Pro. Not measured inside the Telegram Mini App. |

### QA-05. Modifiability: The SMS emulator is replaced by a real provider

| Part | Description |
|---|---|
| **Source** | Developer |
| **Stimulus** | Must connect a paid SMS provider instead of the emulator |
| **Artifact** | Notification Service, interface SmsGateway |
| **Environment** | Design time; all tests are green before the change |
| **Response** | The developer writes one new implementation of the interface and changes the configuration |
| **Response measure** | ≤ 2 person-days; 1 module changed; 0 changes in the modules activation and trust and in the API contract; 0 failed module-boundary and regression tests |
| **Evidence** | **Not measured.** Checked in the code: both calling modules use only the interface, and the module-boundary test runs in every build. The provider has not been replaced yet. |

### QA-06. Usability: A new owner creates the first capsule

| Part | Description |
|---|---|
| **Source** | First-time owner without a technical background |
| **Stimulus** | Wants to leave documents to a relative and choose two trusted persons |
| **Artifact** | Owner Web App, setup steps |
| **Environment** | First use, laptop, no help from the observer |
| **Response** | The application leads through four steps (capsule, trusted persons and k, settings, review) and explains k of n in plain language |
| **Response measure** | At least 4 of 5 participants finish within 15 min without a hint; every irreversible action needs a second confirmation that names the consequence |
| **Evidence** | **Not measured.** The test plan, tasks and forms are ready; no session with participants has been held. Two people, one of them a developer, completed the main cycle on three phones; this is not a usability test. |

## 15.4 Tactics and trade-offs

| Scenario | Tactics | Gain | Cost |
|---|---|---|---|
| QA-01<br>Availability | State resynchronisation from persistent due events; transactions; one periodic job; escalating restart (new notice after a long outage) | 0 lost and 0 repeated events; no release that the owner could not stop | Depends on one database; the job queries it every second; a long outage delays a correct release by a full waiting period |
| QA-02<br>Reliability | Retry; redundant channels; timeouts (5 s); fail-safe state (“not delivered” is never “missed”); exception reporting by email | A failure of the providers cannot start an activation | While all channels are down, a real death is not noticed either; a message can arrive twice |
| QA-03<br>Security | Encrypt data in the client; split the key (k of n); limit exposure (no keys on the server); separate static web server | A stolen database opens nothing; one trusted person can read nothing | No password reset by support, no search on the server; if k shares are lost, the data is lost |
| QA-04<br>Performance | Bound execution time by tuning Argon2id; move the computation to the client | 648 ms on the slowest tested phone; no load on the server from the expensive step | Stronger parameters cost time and memory on old phones |
| QA-05<br>Modifiability | Encapsulate and use an intermediary (SmsGateway); restrict dependencies (Spring Modulith test); defer binding (configuration) | A provider can be replaced in one module | One more layer; the interface can hide what only one provider offers, for example delivery reports |
| QA-06<br>Usability | Support user initiative (cancel, step back); task model (four-step setup); confirmation of irreversible actions | Fewer mistaken confirmations; setup without help | One extra step in every critical action slows down a real confirmation |

**Trade-off 1. Security against performance: strength of Argon2id.** More memory and iterations make guessing the master password more expensive, but the owner pays the same price at every login. On Redmi 10C the weakest allowed setting (19 MiB, 2 iterations) takes 133 ms, the chosen one (64 MiB, 3) 648 ms and the next one (128 MiB, 3) 1,280 ms. We chose 64 MiB: login is 4.9 times slower than with the minimum, but it stays under the target of 2.0 s with a reserve for phones slower than the tested ones.

**Trade-off 2. Protection from a false release against timely delivery.** Confirmations and the waiting period protect a living owner, but they delay the release after a real death. With default settings a simple timer releases after 33 days of silence. Our system releases after 41 to 47 days if nobody reports the event and the second confirmation comes 1 to 7 days after the question. Since 26.12.2026 a trusted person can report the event without waiting for the silence (FR-ACT-17): if the persons learn of the death after a median of 3 days, the median time falls from 40 to 10 days. In return, in a simulation of 1,000 living owners silent for 30 days, the timer released the data of all of them. Our system released 0, 8 and 100 when each trusted person confirmed by mistake with an assumed probability of 0, 5% and 20%. The report has a price: for an absence of 14 days, where the earlier rule released nothing, 0.16% and 2.80% of the owners are now released by mistake ([DIP-54](verification/dip54/report-path.md)). We accept the delay because a late release can still help the family, while a false one cannot be undone.

**Trade-off 3. Confidentiality against recoverability and usability.** The server has no keys, so it cannot reset a password or repair a capsule. An owner who loses both the master password and the recovery key loses access to the capsules. Fewer than k working phones make the release impossible. We keep this property because it is the main reason to trust the service, and we reduce its cost with a recovery key, a recommendation of n greater than k and regular key checks.

**Trade-off 4. Consistency and simplicity against scalability.** A modular monolith with one PostgreSQL database changes the state, its timer and the history in one transaction, which QA-01 needs. The price is that modules cannot be scaled separately and the database is a single point of failure. For two developers and a pilot this is acceptable; module boundaries keep a later extraction possible.

## 15.5 Utility tree and architecture analysis

The first letter is the importance for the business, the second the difficulty for the architecture. The leaves L-07 to L-09 are not among the six scenarios; they complete the tree.

![Utility tree; red marks the (H, H) and (H, M) scenarios](../diagrams/export/18-quality-utility-tree.png)

| Quality attribute | Refinement | Scenario | Priority | Reason for the rating |
|---|---|---|---|---|
| Availability | Recovery after a restart | QA-01: 0 lost or repeated timers, ≤ 60 min late | (H, H) | A lost timer means no release or a false one; state, time and messages must agree |
| Availability | Uptime | L-07: ≥ 99.5% per month | (M, H) | A short outage is tolerable, because deadlines are in days; a crash costs about 10 s, but failover needs a second host. Uptime is not measured |
| Reliability | Failure of the channels | QA-02: 0 escalations during a 60-day outage | (H, H) | Can start a false activation; external providers are not under our control |
| Security | Confidentiality at rest | QA-03: 0 ciphertexts opened from stolen files | (H, H) | Main promise of the product; decides where every key is kept |
| Security | Password guessing | L-08: 11th attempt gets 429 | (H, L) | Important, but a known and local solution; limits are implemented and tested |
| Performance | Key derivation on a phone | QA-04: median ≤ 2.0 s | (H, M) | Every login depends on it; needs measurements on real phones |
| Performance | Server load | L-09: p95 ≤ 1 s, 1,000 users | (M, M) | Few requests per owner; measured on one laptop: p95 0.55 s after a start, 0.27 s warm |
| Modifiability | New SMS provider | QA-05: ≤ 2 person-days, 1 module | (M, L) | Needed before a pilot; the interface already exists |
| Usability | First setup | QA-06: ≥ 4 of 5 owners within 15 min | (H, M) | Without a finished setup there is no protection; needs tests with people |

The three (H, H) scenarios and QA-04 (H, M) were analysed against the architecture.

| Scenario | Decision that carries it | Finding |
|---|---|---|
| QA-01 (H, H) | Due events are rows of the process table; one job per second; one-hour tolerance | Achieved in tests for the process. Not protected: loss of the host or of the database |
| QA-02 (H, H) | Four attempts per channel; a delivery fault stops the escalation | Achieved with test doubles. Not proven with real providers; SMS is emulated through Telegram |
| QA-03 (H, H) | Encryption in the browser; k-of-n shares sealed to phones | Achieved for a stolen copy. A server that is actively controlled by an attacker is a different case (AR-3) |
| QA-04 (H, M) | Argon2id with 64 MiB and 3 iterations in the browser | Achieved on three phones with a reserve of about three times |

**Sensitivity points**

- **SP-1. Tolerance for late events (1 hour) and job period (1 s) → QA-01.** With a larger tolerance the owner can lose the time to answer without a new notice. With a smaller one, every short restart begins the waiting period again. Shorter outages are therefore handled by the heartbeat: they make the open windows longer by their own length.
- **SP-2. Retry schedule (0, 1, 5, 15 min) → QA-02.** Outages shorter than 15 minutes do not move the process. A longer one costs a full day, until the next check-in time.
- **SP-3. Memory and iterations of Argon2id → QA-04.** Going from 64 to 128 MiB doubles the time on Redmi 10C (648 to 1,280 ms).

**Trade-off points**

- **TP-1. Length of the waiting period (1 to 60 days, default 7).** A longer period gives a living owner more time to cancel (protection from a false release ↑), but the family waits longer (timeliness ↓).
- **TP-2. Threshold k of n.** A larger k needs more people to collude (confidentiality ↑), but more people must react (availability of the data ↓). If each of three persons confirms a real death with an assumed probability of 0.9, the data is never released in 0.1% of cases for k = 1, 2.8% for k = 2 and 27.1% for k = 3 (calculation). The default is therefore 2 of 3.
- **TP-3. Strength of Argon2id.** It raises the cost of guessing a password from a stolen database (security ↑) and the login time on the phone (performance ↓).

**Risks**

- **AR-1. One host, one database, backups off by default.** Encrypted backups and the restore are built and tested, but nobody has switched them on yet. Until then a disk failure loses all capsules and timers.
- **AR-2. The SMS emulator works through Telegram.** The two check-in channels fail together, so the redundancy in QA-02 does not exist until a real SMS provider is connected.
- **AR-3. The server delivers the web application and controls the time.** An attacker who controls the server can change the JavaScript or skip the waiting period after k confirmations.
- **AR-4. An outage shorter than one hour was not noticed (closed on 29.12.2026).** If it covered the final answer window, the owner lost the last chance to answer. The job now stores a heartbeat, and the time of an outage longer than 60 seconds is given back to the open windows (section 13.4). What remains: a server that runs but cannot be reached from outside.
- **AR-5. Server load was measured only on one laptop.** Five of six runs with 1,000 users met the target; the run right after a restore did not (p95 2.95 s). The load generator ran on the same machine, uptime (99.5%) has no evidence, and encrypted files share the database.

**Non-risks**

- **NR-1. The timer and the state change in one transaction.** A restart leaves either both or neither. Tests with restarts found no lost and no repeated event.
- **NR-2. Encryption takes place before the upload.** The attack program with all stolen files opened 0 ciphertexts, while the same program with the right key opened them.
- **NR-3. Module boundaries are checked by a test in every build.** A forbidden dependency or a cycle between modules fails the build, so the structure cannot erode unnoticed.

## 15.6 Risk register and scorecard

Probability and impact are the team's estimates from 1 (low) to 5 (high). The register is sorted by their product. “Owner” is the person responsible for the mitigation. These risks belong to the architecture; the project risks are in section 10.3, so the IDs here start with QR.

| ID | Risk | Probability (1–5) | Impact (1–5) | P × I | Mitigation and owner |
|---|---|---|---|---|---|
| QR-01 | One host and one database, backups built but switched off: a hardware failure loses capsules and timers (AR-1) | 3 | 5 | 15 | Switch on the encrypted backup every 6 hours to a second location in Kazakhstan and repeat the restore test monthly; later a standby database.<br>Owner: A. Medebaev, before the pilot |
| QR-02 | Telegram and the emulated SMS fail together, so check-ins do not reach the owner (AR-2) | 3 | 4 | 12 | Connect a real SMS provider behind SmsGateway; keep email as the warning channel.<br>Owner: A. Samat, before the pilot |
| QR-03 | Fewer than k trusted persons can act: lost phones, new Telegram accounts, no reaction | 3 | 4 | 12 | Recommend n > k; key check every 180 days; tell the owner to create new shares when a key is lost.<br>Owner: A. Medebaev |
| QR-04 | A server controlled by an attacker delivers changed JavaScript or releases early after k confirmations (AR-3) | 2 | 5 | 10 | Strict Content Security Policy, a separate static server, published hashes of each build; study of time-lock encryption.<br>Owner: A. Medebaev |
| QR-05 | A weak master password is guessed offline from a stolen database | 2 | 5 | 10 | At least 12 characters, a strength hint in the form, Argon2id with 64 MiB; review the parameters every year.<br>Owner: A. Medebaev, A. Samat (form) |
| QR-06 | The setup is too difficult for owners without a technical background; not tested with people yet | 3 | 3 | 9 | Sessions with 5 owners and 3 helpers; correct every critical and major problem.<br>Owner: A. Samat |
| QR-07 | The server runs but cannot be reached from outside, so the owner cannot answer or cancel in time (rest of AR-4) | 2 | 4 | 8 | Outages of the server itself are covered by the heartbeat (section 13.4). Add a check from outside that alerts the operator.<br>Owner: A. Medebaev |
| QR-08 | The server becomes slow under load; large files share the database with the process state (AR-5) | 1 | 3 | 3 | Repeat the load test with 1,000 users on the server of the pilot; move files behind the FileStorage interface if p95 exceeds 1 s.<br>Owner: A. Medebaev |

Scale: 5 = target met and confirmed in operation; 4 = target met in tests, known limits remain; 3 = only partly verified; 2 = an important part is missing; 1 = no solution. Security and availability have the largest weights, because they carry the business drivers from section 15.1.

| Dimension | Evidence | Target | Weight (%) | Score (1–5) | Weighted |
|---|---|---|---|---|---|
| Performance | Key derivation 648 ms on the slowest phone; 1,000 concurrent users: p95 0.27 s, 0 errors (0.55 s right after a start) | ≤ 2.0 s; p95 ≤ 1 s | 15 | 4 | 0.60 |
| Availability | Timers survive a crash, recovery in about 10 s; restore from an encrypted backup in 26 s, but backups are off by default; one host, no failover, uptime not measured | ≥ 99.5%; 0 lost timers | 25 | 3 | 0.75 |
| Security | 0 ciphertexts opened, 0 canaries found, rate limits tested; OWASP ZAP reported nothing of low risk or higher. Open: trusted persons' Mini Apps do not check the recipients' keys (RR-9 in #96); residual risks AR-3 and QR-05 | 0 opened; 0 High/Critical | 30 | 4 | 1.20 |
| Usability | Main cycle completed on three phones; no sessions with participants | ≥ 80% in 15 min; SUS ≥ 70 | 15 | 3 | 0.45 |
| Maintainability | Module boundaries tested, API generated from a contract, 352 backend tests in CI; code coverage not measured | 0 violations; new SMS provider ≤ 2 days | 15 | 4 | 0.60 |
| **Total** |  |  | **100** |  | **3.60 of 5.00** |

The total is 3.60 of 5.00. The architecture is strong where the product makes its main promise (security) and in its internal structure. The lowest scores are availability and usability, 3 of 5. Availability matters more because of its weight: the logic survives a crash and a backup can be restored, but the backups are not switched on, there is no second host, and uptime has not been measured. Usability has not been tested with participants. Both gaps have to be closed before real users are invited.

To raise availability further, the backups have to be switched on and stored in another location, and a second host with a standby PostgreSQL database and automatic failover is needed. The new risk is a difference between the two databases: a cancellation lost during a failover could release data against the owner's will. Replication must therefore be synchronous for state changes, which makes every write slower.

## 15.7 Evidence and its status

State of the repository on 26.12.2026.

| Evidence | Location | Status |
|---|---|---|
| Requirements, architecture, verification plan, threat model | [06](06-requirements.md), [07](07-architecture.md), [09](09-verification-plan.md), [14](14-threat-model.md) | `main` |
| Key derivation and encryption on three phones and a laptop (QA-04) | [verification/dip29](verification/dip29/) | `main`, measured 09.12.2026 |
| Rate limits, sessions (L-08) | [verification/dip38](verification/dip38/) | `main`, automated tests |
| Module boundaries, two clocks, API contract (QA-05, NR-3) | [verification/dip36](verification/dip36/), [adr](adr/) | `main`, automated tests |
| Main cycle on three phones | [verification/dip47](verification/dip47/) | `main`, manual session 21.12.2026 |
| Work after an outage (QA-01) | [#87](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/87), [13](13-notification-reliability.md), section 13.4 | `main`, automated tests |
| Restart, channel outage, comparison with a timer (QA-01, QA-02, trade-off 2) | [#97](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/97), `docs/verification/dip43/evaluation-scenarios.md` | In review |
| Retries, delivery records, email warning (QA-02) | [#95](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/95), `docs/verification/dip27/delivery-attempts.md` | In `main` |
| Stolen database (QA-03) | [#98](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/98), `docs/verification/dip34/stolen-database.md` | In review; run of 26.12.2026 |
| Load with 1,000 users, killed processes, encrypted backup and restore | [#93](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/93), `docs/verification/load-and-recovery.md` | In `main`; measured on one laptop on 25.12.2026 |
| Attack tests and OWASP ZAP scan | [#96](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/96), `docs/verification/dip34/attack-tests.md` | In review |
| Formal model of the activation process (QA-01) | [#94](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/94) | In `main` |
| Usability sessions, uptime, code coverage | – | Not done |
