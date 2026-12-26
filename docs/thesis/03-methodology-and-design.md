# 2. Methodology and Design

## 2.1. Methodology

The project follows the logic of design science: a problem from practice is turned into requirements, an artefact is built, and the artefact is evaluated against a baseline. Four methods of evaluation complement each other, because no single one can show that a rare and serious event is handled correctly:

- **automated tests** check the code with a controllable clock, a real database and test doubles for the message channels;
- **formal modelling** in TLA+ [@lamport] checks the rules of the activation in all reachable states of a small model, including restarts at any moment;
- **simulation** compares the mechanism with a timer for thousands of synthetic owners under stated assumptions;
- **measurements on devices** check the time of the cryptographic operations.

The **baseline** is a simple dead man's switch: the data is released after a fixed time of silence, without trusted persons and without a waiting period. The central hypothesis is that the hybrid mechanism reduces false releases for living owners in comparison with this timer, while a deceased owner's data still reaches the recipients. Its exact form (H1, Appendix G) was proposed after exploratory results and awaits the approval of the supervisor. The object of the study is the process of handing over digital data, and the subject is the mechanism that decides when it may happen. The unit of analysis in the simulation is one synthetic owner. No data of real owners is used, and all tests work with synthetic accounts.

The work is organised with a task tracker (YouTrack) and pull requests in GitHub. Each task has an assignee, a reviewer, a due date and evidence of completion. This organises the work, but is not itself a research method.

## 2.2. Requirements specification

The requirements specification contains functional requirements for the cryptographic core (FR-CRY), the activation (FR-ACT), the invitations (FR-INV), the owner's cabinet (FR-OWN), the interface of trusted persons and recipients (FR-TRU) and the notifications (FR-NOT), as well as non-functional requirements and constraints. Each requirement has a priority by the MoSCoW method, a source and an acceptance criterion. The complete list is in Appendix D. Table @tbl:requirements shows the requirements that shape the architecture.

Table: Key requirements {#tbl:requirements}

| ID | Requirement in short | Consequence for the design |
|---|---|---|
| FR-CRY-01, 02 | Content is encrypted in the browser; the master password is never sent | Cryptography belongs to the client |
| FR-CRY-04, 05 | The capsule key is divided *k* of *n* (at most 5) and every share is sealed to one person | The server stores only sealed shares |
| FR-CRY-11 | The owner compares a safety code with each person | A replaced public key can be noticed |
| FR-CRY-18 | After a cancellation all capsule keys are replaced | Shares that were already opened become useless |
| FR-ACT-03 | Check-ins on day 0, +2 and +3, then the trusted persons are asked | Durable timers |
| FR-ACT-07 | Silence or a report only starts the process and never releases data | Two gates stay in every path |
| FR-ACT-08 | The waiting period starts with the *k*-th counted confirmation | Count of distinct persons in one transaction |
| FR-ACT-09, 10 | The owner is notified every 24 hours and can cancel | Several independent channels |
| FR-ACT-17 | A trusted person can report the event without waiting for missed check-ins | A second way into the same state |
| FR-NOT-13, 14 | An undelivered check-in does not count as missed; an undelivered notice pauses the waiting period | The result of a delivery is part of the state |
| NFR-SEC-01 | The server never has plaintext, passwords or a complete key | Zero-knowledge architecture |
| NFR-REL-01 | Timers survive a restart and fire at most 1 hour late | Timers are stored with the state |
| NFR-LAW-01 | Personal data is stored in Kazakhstan | Constraint for the hosting of a pilot |

FR-ACT-17 was added on 26 December 2026. In the earlier version the trusted persons were asked only after three unanswered check-ins, so silence, confirmations and the waiting period all had to follow one another. This delayed the release by up to 33 days even when the family knew about the death. Section 4.4 shows what the change gives and what it costs.

## 2.3. System context and use cases

![System context of the platform](../../diagrams/export/01-system-context.png){#fig:context width=88%}

Figure @fig:context shows the boundary of the system, its users and the external services. Its purpose is to make visible which data leaves the platform. The owner works in a web application with a registered account. Trusted persons and recipients use only Telegram. Telegram, the SMS gateway and the email service carry messages and links and never receive keys or readable content. A separate cabinet for relatives was considered as an alternative and rejected, because it would require registration and one more password. The price of the decision is the dependence on Telegram: a person without it cannot take part.

![Use cases of the owner](../../diagrams/export/02-use-cases-owner.png){#fig:ucowner width=38%}

![Use cases of trusted persons, recipients and the system timer](../../diagrams/export/02-use-cases-system.png){#fig:ucsystem width=52%}

Figures @fig:ucowner and @fig:ucsystem describe the roles. The system timer is an actor, because check-ins and the release happen without human action. Two use cases can start the activation: the timer after an unanswered final check-in (UC-18), and a trusted person who reports the event (UC-22). Both lead to the same confirmation (UC-13), which includes the start of the waiting period when *k* confirmations are reached (UC-19). Important exceptions are a declined invitation, a lost key and a withdrawn confirmation. The mapping of use cases to requirements is part of the architecture document in the repository.

## 2.4. Components

![Components of the platform](../../diagrams/export/03-components.png){#fig:components width=100%}

The backend in Figure @fig:components is a modular monolith: one deployable application whose modules have explicit interfaces. The alternative, separate services, was rejected, because a state change, its timer and the history have to be written in one transaction, and because two developers have to operate the system. The limit of this decision is that the modules cannot be scaled separately. In the code every module is a package of Spring Modulith, and a test fails the build when a module uses an internal class of another one or when a cycle appears.

The cryptographic core is a separate TypeScript library used by both clients. The server contains only the verification of signatures and the hashing of authentication keys, and it has no code that could decrypt a capsule. The REST interface is defined first in an OpenAPI file. The Java interfaces and the TypeScript types are generated from it, so the two sides cannot diverge unnoticed.

## 2.5. Activation state machine

![State machine of the activation](../../diagrams/export/04-activation-state-machine.png){#fig:state width=72%}

Figure @fig:state shows the central model of the project. There is one process per owner. Table @tbl:transitions lists the transitions, and every transition that is not listed is rejected.

Table: Transitions of the activation process {#tbl:transitions}

| From | Event | To | Effect |
|---|---|---|---|
| NOT ARMED | Enough persons can confirm and all recipients have accepted; the owner starts the checks | ACTIVE | The first check-in is scheduled |
| ACTIVE | The scheduled check-in is sent | CHECK-IN PENDING | Repeated after 2 days, final after 1 more day |
| CHECK-IN PENDING | The owner answers | ACTIVE | The next check-in is scheduled |
| CHECK-IN PENDING | The final check-in stays unanswered for 1 hour | AWAITING CONFIRMATION | Trusted persons are asked |
| ACTIVE, CHECK-IN PENDING | A trusted person reports the event | AWAITING CONFIRMATION | The owner is warned at once, the other persons are asked |
| AWAITING CONFIRMATION | 24 hours after a report without any confirmation | ACTIVE | The check-ins continue |
| AWAITING CONFIRMATION | The *k*-th counted confirmation | WAITING PERIOD | The owner is notified, then every 24 hours |
| AWAITING CONFIRMATION, WAITING PERIOD | The owner cancels with the master password | CANCELLED, then ACTIVE | Confirmations are deleted, new keys are required |
| WAITING PERIOD | The period ends | RELEASED | Every capsule follows its own delay |

**One rule for the release.** Silence and a report differ only in how the process reaches AWAITING CONFIRMATION. From this state the rules are equal: *k* counted confirmations start the waiting period immediately, whether or not the owner missed a check-in. The two gates before a release, *k* confirmations and a waiting period without a cancellation, exist on both paths. Neither silence nor a report can replace them.

**Why a report is not a confirmation.** A confirmation must be signed on the phone and must contain the person's share sealed to each recipient. The server hands out the sealed shares only in AWAITING CONFIRMATION. The report therefore only opens this state, and the reporting person then confirms like the others. This keeps a single point where shares leave the server.

**Protection against misuse of a report.** Only a person whose confirmation would count can report. The report ends after 24 hours if nobody confirms it, so one person cannot stop the check-ins for long. After a cancellation no report is accepted until the owner's client has created new keys. At most five reports per hour are accepted from one Telegram account.

**Failures of messages.** A step of the check-ins counts only from the moment when a channel accepted the message. If no channel works, the escalation stops at the same step. During the waiting period a notice that no channel accepts pauses the countdown, and the full period starts again after the next accepted notice. An event that is processed more than one hour late never counts against the owner.

## 2.6. Key scenarios

![Capsule creation and distribution of key shares](../../diagrams/export/07-sequence-capsule-creation.png){#fig:seqcreate width=76%}

Figure @fig:seqcreate shows where the capsule key exists. The key is created in the owner's browser, encrypts the title and the content, and is divided into shares. Each share is sealed to the public key of one trusted person. The server receives only ciphertext and sealed shares. The content is uploaded first and becomes valid together with the shares in one transaction. A capsule can therefore never have content without fitting shares. If the answer of the server is lost, the client reads the state again and does not repeat the write blindly.

![Start of the activation and confirmation](../../diagrams/export/08-sequence-confirmation.png){#fig:seqconfirm width=86%}

Figure @fig:seqconfirm shows both ways to start and the confirmation. The trusted person's phone opens the person's share with the private key from SecureStorage, seals it again to every recipient and signs the whole statement. An alternative would be to do this on the server, but then the server would see open shares. The signature protects against someone who controls the Telegram account but not the phone. Time limits, repeated confirmations and refusals are part of the diagram, because errors at this point would release data too early or make it unavailable. The scenarios of cancellation and release are shown in Appendix E.

## 2.7. Cryptographic protocol and threat model

![Data flows and trust boundaries](../../diagrams/export/05-threat-model-dfd.png){#fig:dfd width=100%}

Table @tbl:keys lists the keys of the protocol.

Table: Keys and their storage {#tbl:keys}

| Key | Origin | Where it is stored | Purpose |
|---|---|---|---|
| Master password | Chosen by the owner | Nowhere | Input of Argon2id |
| Encryption key | Argon2id, then HKDF [@hkdf] | Only in the browser | Wraps the account key |
| Authentication key | Argon2id, then HKDF with another label | Slow hash on the server | Login |
| Account key | Random | Wrapped by the encryption key and by the recovery key | Wraps the private key and the capsule keys |
| Recovery key | Random | Shown once to the owner | Access after a forgotten password |
| Capsule key | Random, 256 bits | Wrapped for the owner; divided into sealed shares | Encrypts one capsule |
| Key pair of a person | Random, Ed25519 [@rfc8032] | Private part only in Telegram SecureStorage | Signatures; the X25519 key for sealed boxes is derived from it |

A ciphertext starts with a version byte, and its associated data binds the version, the purpose, the object and the field. A ciphertext that is moved to another capsule or field cannot be decrypted. The client refuses parameters of Argon2id below a built-in minimum, whatever the server sends.

Figure @fig:dfd shows the data flows and trust boundaries used for the threat model, which follows the STRIDE method [@shostack]. It contains 33 threats, each with a rating, countermeasures and a test (Appendix F). The server is not trusted for confidentiality, but it is trusted for time: a compromised server could skip the waiting period after *k* confirmations. The most important residual risks are:

- *k* trusted persons who collude can restore the keys, and since FR-ACT-17 they do not have to wait for missed check-ins. This is inherent in threshold trust: by choosing *k* and the persons the owner decides which group is trusted. The owner's notices, the waiting period and the new keys after a cancellation limit the damage;
- a compromised server could deliver a changed web application; strict security headers, a separate static server and published hashes reduce this risk but do not remove it;
- if the service shuts down, the recipients receive nothing.

## 2.8. Data model

![ER diagram, part 1: accounts, persons, capsules and shares](../../diagrams/export/11-er-accounts-capsules.png){#fig:er1 width=100%}

![ER diagram, part 2: activation and release](../../diagrams/export/12-er-activation.png){#fig:er2 width=92%}

Figures @fig:er1 and @fig:er2 show the relational schema after migration V10, together with the column `started_by` of migration V16. The tables of V11–V15 for invalid shares, notices and deliveries are not drawn, so that the diagrams stay readable. The decisions are:

- the timer is a pair of columns of `activation_process` and not a row of a scheduler, so it changes in the same transaction as the state;
- encrypted content is stored in the database, because content and shares have to change together; the alternative, object storage, would need an additional protocol for failures;
- secrets are opaque bytes, and tokens are stored only as hashes;
- the schema changes only through versioned migrations.

![Domain model](../../diagrams/export/13-domain-model.png){#fig:domain width=74%}

The domain model in Figure @fig:domain gives the text, the interface and the code one vocabulary. *Trusted person* and *recipient* are roles of one person and not two classes, because one person can have both. A *contact* is separated from a *person*, because one Telegram user with one key can be invited by several owners. The model is not a diagram of Java classes: the backend works with records and explicit SQL.

## 2.9. Deployment

![Deployment of the development stand](../../diagrams/export/06-deployment.png){#fig:deployment width=60%}

Figure @fig:deployment shows the only environment that exists now, a development stand in Docker Compose. A web server delivers the static files with strict security headers and passes the API to the backend. The backend does not serve the web application, so a compromised backend cannot change the code in the browser. The database is reachable only inside the internal network. A tunnel provides an HTTPS address for phones and Telegram. The limits are one machine and no replicas; encrypted backups exist but are switched off by default. A pilot needs hosting in Kazakhstan.

## 2.10. Test plan

The plan connects requirements, metrics and types of tests (Table @tbl:testplan). The full plan with the scenarios E1–E12 is in Appendix G.

Table: Test plan {#tbl:testplan}

| Level | What is tested | Tools | Metrics |
|---|---|---|---|
| Unit | Cryptographic core, texts, rules without a database | Vitest, JUnit 5 | M2, M4 |
| Integration | API, database, timers, deliveries with test doubles; every answer is checked against the contract | Spring Boot Test, Testcontainers | M6, M8, M12 |
| Interface | Web application and Mini App against recorded answers of the contract | Vitest, jsdom | – |
| Formal model | Rules of the activation with restarts and outages | TLA+, TLC | M14 |
| Simulation | False release and time to release compared with a timer | Node.js, fixed random seeds | M1b, M7, M13 |
| Performance | Key derivation and encryption on real phones | Benchmark page | M10, M11 |
| Security | Rate limits, tokens, access to foreign objects | Integration tests; OWASP ZAP planned | M3, M5, M9 |
| Usability | Eight participants, tasks and SUS [@sus] | Moderated sessions, planned | M15 |

Quality goals follow the model of ISO/IEC 25010 [@iso25010] and are described as scenarios with a stimulus, a response and a measure [@bass] (Appendix J).
