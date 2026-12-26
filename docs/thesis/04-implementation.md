# 3. Implementation

## 3.1. Overview of the product

The product consists of four parts in one repository: the cryptographic core (TypeScript), the frontend with the owner's web application and the Mini App (React, TypeScript), the backend (Java 21, Spring Boot 4.2, PostgreSQL) and the infrastructure of the stand (Docker Compose, a web server, scripts). Table @tbl:size shows their size on 26 December 2026.

Table: Size of the parts (lines of source files with comments, generated code excluded) {#tbl:size}

| Part | Lines | Automated tests |
|---|---|---|
| Backend, main code | about 14,500 | 547 |
| Backend, test code | about 13,900 | – |
| Frontend and cryptographic core, main code | about 12,900 | 344 and 93 |
| Simulations | – | 31 |

The main path of the product works end to end: registration, capsule, invitation, comparison of safety codes, check-ins, report or silence, confirmations, waiting period, release and opening on the recipient's phone. The contract of the API contains 51 paths and 65 operations.

## 3.2. Cryptographic core

The core contains no own cryptographic primitive. It combines WebCrypto (AES-256-GCM, HKDF), libsodium (Argon2id, Ed25519, sealed boxes) and an audited library for Shamir's scheme. Its modules correspond to the tasks of the protocol: encryption with a bound context, key derivation, account and recovery keys, identities and signatures, division of keys, and capsules.

Three details of the implementation were not obvious from the design:

- **Checking a restored key.** Shamir's scheme returns some value for any set of shares. The core therefore checks each candidate key by decrypting the title of the capsule. If the check fails and more than *k* shares are available, it tries other subsets and names the invalid share.
- **The case *k* = 1.** The library and the mathematics exclude it. The key is then not divided, and every trusted person receives an encrypted copy. The interface warns that one person will be enough.
- **Unambiguous signatures.** The signed statement is a binary encoding with lengths and not a JSON text, so two different statements cannot have the same bytes. The browser and the Java server check the same test vectors.

## 3.3. Backend

The backend is divided into the modules `auth`, `capsules`, `trust`, `shares`, `activation`, `notifications` and `telegram` on a common kernel. The following decisions determine its behaviour.

**Contract first.** The build generates the Java interfaces from the OpenAPI file. A controller that misses an operation does not compile. Every integration test also validates the answer against the contract, so an undocumented error code fails the test. All errors have one format, problem details by RFC 9457 [@rfc9457].

**Two clocks.** Business time drives the activation and can run faster on the demonstration stand (one day is ten seconds). Security time drives sessions, tokens and signatures and is never accelerated. A test fails if any other class reads the system clock.

**Lock and transaction.** Every change of an owner's process first locks the row of this owner. The *k*-th confirmation, a cancellation and a due event can therefore not overlap. The state, its timer and the history line are written in one transaction.

**Due events.** The next event of a process is stored as a name and a time in the row of the process. A periodic job reads the events that are due, takes the lock and checks that the event is still the same. If the owner has cancelled in the meantime, the event no longer matches and is skipped.

## 3.4. Activation engine

The engine implements Table @tbl:transitions. The method for the final check-in and the method for the report lead to the same state and store only a different cause in `started_by`. Appendix L contains the listing.

The report (FR-ACT-17) is processed in the following order:

1. The server checks the person: an accepted trusted person, a registered key that is not lost, and the hourly limit.
2. Under the lock of the owner it checks the state. In ACTIVE and CHECK-IN PENDING the report is accepted; in AWAITING CONFIRMATION it changes nothing, because the persons were asked already; otherwise a specific error explains the reason.
3. It checks that no new keys are owed after a cancellation, and that the confirmation of this person would count.
4. In one transaction it sets the state, the cause and the due event `REPORT_EXPIRED` after 24 hours, writes the history, and queues the warning to the owner and the requests to the other trusted persons.

The person then confirms in the usual way. When the *k*-th counted confirmation is stored, the same transaction starts the waiting period and replaces the due event. When a report ends without a confirmation, the next check-in is calculated from the owner's last answer, so a report does not extend the silence that the owner is allowed.

**Confirmations.** The server checks the state, the identifier of the activation, the time of signing, the exact set of capsules and recipients, and the signature. A confirmation of a person without a current share of every capsule is stored but not counted. A repeated confirmation replaces the earlier one, and a withdrawal is possible until the waiting period starts.

**Cancellation.** The owner needs the master password. The confirmations are deleted, the activation gets a new identifier, and the server refuses a new activation until every capsule has a new key version. The web application performs this update automatically and can continue it after an interruption.

## 3.5. Notifications

A message is stored in the transaction of its event and then sent on every channel independently. A transient failure is repeated after 1, 5 and 15 minutes; a permanent failure ends the attempts on this channel. The text waits in the database only while an attempt is left, and it is encrypted there. Each attempt is recorded with its result, but without an address or a text.

The result of a delivery changes the process only when it belongs to the current step. A late success of an old check-in is written to the history and has no other effect. The channels are Telegram, email and SMS. SMS is emulated by a second Telegram bot during the development. This has a consequence for the evaluation: on the stand Telegram and “SMS” are not independent channels.

## 3.6. Web application and Mini App

The owner's application offers registration with a recovery key, a step-by-step creation of capsules, the management of people with safety codes, the settings and the state of the process with its history. It never sends the master password: the form derives the keys in the browser first.

The Mini App opens from the bot. It creates the key pair of a person at the acceptance of an invitation, stores it in SecureStorage, shows the safety code and offers the actions of the role. For a trusted person these are *Report the event*, *Confirm the event*, *Withdraw* and *Check my key*. The report has its own explanation and a second tap. The text says that the owner will be warned at once, that the data is not opened by the report, and that missed check-ins are not needed. After the report the Mini App continues directly to the confirmation, which again needs two steps.

The interface exists in Russian and Kazakh. The Kazakh texts have not been checked by a native speaker yet.

## 3.7. Integration

Table @tbl:integration shows how the parts are connected and how each connection is checked.

Table: Integration of the parts {#tbl:integration}

| Connection | Mechanism | Check |
|---|---|---|
| Web application – backend | Types generated from the contract | Compiler; tests with recorded answers |
| Core in the browser – Java server | Shared test vectors for signatures, hashes and safety codes | The same file is tested on both sides |
| Mini App – Telegram | Signed launch data (`initData`), at most one hour old | Tests with valid, old and changed data |
| Backend – bots | Long polling with a time limit of 5 seconds per call | Recorded calls in tests; manual session on phones |
| Backend – database | Versioned migrations at the start | Every build runs all migrations on an empty PostgreSQL |

## 3.8. Infrastructure and process of development

Three containers and a tunnel form the stand: the web server, the backend and PostgreSQL. One script builds and starts everything and prints the public address. The ports are bound to the local machine, the containers run without additional rights, and the demonstration clock is not reachable from the internet. The instructions for the installation are in Appendix M.

Continuous integration in GitHub Actions runs on every pull request. It builds and tests the backend with a real PostgreSQL in a container, tests the frontend and the core, runs the simulations and the formal model when their files change, and starts the complete stand to check its ports and headers. An encrypted backup can be made every few hours and restored by a script; it is switched off by default. After a restore every waiting period starts again in full, because a cancellation made after the backup would be lost. A change is accepted only after a review by the other member of the team. Secrets are read from the environment and are not part of the repository.

**External components.** The product uses open-source libraries, the most important of which are named in Table @tbl:technologies. Telegram, an email server and later an SMS provider are external services. Their failure is part of the design and not an exceptional case.

## 3.9. Conclusions of Chapter 3

The main path of the platform is implemented and connected. The rule of the release is concentrated in one module and one transaction, which made it possible to add the second way to start (FR-ACT-17) without a change of the cryptographic protocol, the confirmation or the release. What is still missing for a pilot is a real SMS provider, hosting in Kazakhstan, switched-on backups and a check of the texts by a native speaker.
