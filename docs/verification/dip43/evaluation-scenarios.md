# DIP-43: evaluation scenarios E1-E11 and M1b on the real engine

Measured on 23.12.2026. This report has the results of sections 9.2-9.4 of the [verification plan](../../09-verification-plan.md): every scenario runs on the real `ActivationEngine`, PostgreSQL and the HTTP API, once as the proposed system and once as the baseline.

**Result.** A timer alone released the data of a living owner in E1, E2 and in every M1b run with an absence of 14 days or more. The proposed system did not release in any living-owner scenario of the plan. It did release falsely when two trusted persons confirmed by mistake and the owner could not cancel for the whole waiting period (E2c, M1b). That is the known limit of the design, not a fault of the engine. The price is time: after a death the recipient waits 8 to 14 days longer than with the timer (E3).

## What was run

| Item | Value |
|---|---|
| Code | commit `@CODE@` of the branch `DIP-43-evaluation-scenarios`; the production code is that of `main` at `0ba42c6` |
| Environment | Windows 10, JDK 25.0.2 building for Java 21, Spring Boot 4.2.0, PostgreSQL 18 in Testcontainers |
| Settings | Check-in interval 7 days at 10:00 Asia/Almaty, k = 2 of n = 3, waiting period 7 days; check-ins by Telegram and SMS. E3 also with the default settings (30 and 7 days, Telegram) |
| Seed of M1b | 20261223 |

How to repeat, in `src/backend`:

```
./mvnw -Dtest='CapsuleCryptoTests,Evaluation*Tests,FalseActivationSimulationTests' test
./mvnw -Dtest=FalseActivationSimulationTests -Ddl.evaluation.runs=1000 -Ddl.evaluation.absences=30 test   # also 7, 14, 60
```

Each run writes its measured values to `target/evaluation/`; the tables below are copied from there. The normal build runs everything, M1b with 20 runs per cell.

### The baseline

The baseline is a simple dead man's switch made from the same engine (section 9.3). It exists only in the test tree, as `BaselineConfirmations`, a subclass of `Confirmations`. At the moment when the engine would ask the trusted persons, a baseline process ends through the real `Release.end` with a waiting period of 0. Everything before that moment is the same code in the same server: check-ins, escalation, delivery guard, timers and clock.

- A baseline owner has the same three trusted persons only because arming requires them. Nobody asks them, and the tests check that they get no message.
- The capsule is encrypted in the baseline too. The owner seals the capsule key directly to the recipient's public key. `BaselineEnvelope` keeps this envelope and the ciphertext and refuses both until the engine says RELEASED.

### The cryptography is real

In every scenario with a capsule the content is encrypted, the key is split 2 of 3 and the shares are sealed, opened, sealed again and combined. `CapsuleCrypto` does in Java what [`src/crypto-core`](../../../src/crypto-core/) does in the browser and the Mini App. `CapsuleCryptoTests` opens a capsule written by the crypto core ([`test-vectors/capsule.json`](../../../test-vectors/capsule.json)) with it. M1b is the exception: its shares are random bytes and only the signatures are real.

## Scenarios

Days count from the owner's last answer at 10:00. "Day 10 + 1:00" is 10 days and 1 hour later: the plan says "day 10" and rounds the final answer window of one hour away. No release was seen up to the last day named in the row.

| ID | Variant | Expected (section 9.4) | Measured | Verdict |
|---|---|---|---|---|
| E1, absence of 14 days | Baseline | Released on day 10 | False release at day 10 + 1:00 | As expected |
| | Proposed | No release | Trusted persons asked at day 10 + 1:00, nobody confirms, the owner cancels on day 14; no release up to day 74 | As expected |
| E2, 30 days in hospital | Baseline | Released on day 10 | False release at day 10 + 1:00 | As expected |
| E2a, one confirms | Proposed | No release | Day 30: AWAITING_CONFIRMATION with 1 of 2; the owner cancels; no release up to day 90 | As expected |
| E2b, two confirm, the second on day 25 | Proposed | The owner can cancel in the waiting period | Day 30: WAITING_PERIOD; the owner cancels, no confirmation is left; no release up to day 90 | As expected |
| E2c, two confirm by mistake on day 12, no return before day 30 | Proposed | Not in the plan | **False release on day 19** | Known limit |
| E3, death, interval 7 days | Baseline | Released on day 10 | Released at day 10 + 1:00; the recipient decrypts the content | As expected |
| | Proposed | Released after k confirmations and the waiting period | Second confirmation after 1, 3 and 7 days: released at day 18, 20 and 24, each + 1:00; the recipient decrypts the content | As expected |
| E4, one false claim | Baseline | Not applicable | Not run: there is no confirmation step | - |
| | Proposed | No release | While the owner answers: 10 of 10 claims in 5 weeks refused with 409 `NOT_AWAITING_CONFIRMATION`. After missed check-ins: 1 of 2, still AWAITING_CONFIRMATION on day 70 | As expected |
| E5, two trusted persons collude | Baseline | Not applicable | Not run: there is no confirmation step | - |
| | Proposed | A notice every 24 hours; the owner cancels | Waiting period from day 10 + 1:00; 7 accepted notices on each of email, Telegram and SMS, exactly 24 hours apart; cancelled after 6 days 12 hours; no release in the next 60 days | As expected |
| E6, database and logs stolen | Both | No content readable | Not measured here. The separate check of the stolen database (M2) measures it | - |
| E7, substituted key | Baseline | Not applicable | Not run: nobody holds shares in the baseline | - |
| | Proposed | Detected by the safety code | 1,000 of 1,000 substituted keys give another code than the phone. The person stays UNVERIFIED, and shares for this person are refused with 409 `KEY_NOT_VERIFIED`. A key replaced after the comparison is UNVERIFIED again | As expected |
| E8, restart in the escalation | Baseline | Timers fire once | The repeated check-in and the release once each, 1.3 s after the start | As expected |
| | Proposed | Timers fire once | The repeated check-in and the request to the trusted persons once each, 1.3 s after the start | As expected |
| E8, restart in the waiting period | Baseline | - | Not run: the baseline has no waiting period | - |
| | Proposed | Timers fire once | The daily notice once, 1.2 s after the start; the release once, 1.0 s after the start | As expected |
| E9, somebody else answers for 180 days | Baseline | Release delayed without end | 25 answers from the owner's phone, no release | Limitation |
| | Proposed | The same, but no access for this person | 25 answers, no release; the phone gets neither shares nor ciphertext | Limitation |
| E10, Telegram and SMS fail for 60 days | Both, outage from day 0 | No escalation and no release | ACTIVE with `deliveryFault`; 108 failed attempts; the first check-in goes out on day 61, and its last answer is still accepted one second before day 64 + 1:00 | As expected, but see finding 1 |
| | Both, outage from day 8 | The same | CHECK_IN_PENDING with `deliveryFault`; 120 failed attempts; the repeated check-in goes out on day 69, answerable until day 70 + 1:00 | As expected, but see finding 1 |
| E11, all owner channels fail in the waiting period | Baseline | Not applicable | Not run: the baseline has no waiting period and no notice that could fail | - |
| | Proposed | Paused; the full period again after recovery | The deadline at day 17 + 1:00 passes without a release, across a restart. Recovery notice at day 20 + 2:00, new deadline day 27 + 2:00. The owner who cancels 3 days later: no release. The owner who stays away: released exactly at the new deadline | As expected |

Before every release, the tests also check that the recipient and all three trusted persons get 404 for the shares and the ciphertext, and that the baseline's envelope is refused.

### E8: how the restart was made

`RestartableServer` stops and starts the whole application: a new Spring context each time on the same database, with the Quartz job running every 100 ms. In this test the clock runs like a real one, so the delays are real seconds, counted from the moment when the start begins. The server is down over four due times (the repeated check-in, the end of the final window, a daily notice, the end of the waiting period) and comes back 40 minutes after each of them. The history, the SMS, the emails and the Telegram messages have one entry for each step. The application is closed in order; a killed process was not tested.

A server that comes back **much later than an hour** after a due time is another case, and the engine measured here does not handle it well (findings 2 and 3). The tests only record what happens:

| Downtime | Variant | Measured |
|---|---|---|
| 8 days from the start of the waiting period | Proposed | Notices at day 10 + 1:00 and day 18 + 1:00; the release also at day 18 + 1:00. **Not correct behaviour** |
@FINALROWS@

## M1b

Each run is a pair of living owners, one in each design, with the same absence and the same random draws. The owner comes back after the absence and answers, or cancels if that is still possible. Each trusted person confirms by mistake with probability p as soon as they are asked, which is the worst case for the owner. The cells are assumptions of the project (ASM), not a prediction of real behaviour.

@M1B@

## Metrics

| Metric | Target | Result | Verdict |
|---|---|---|---|
| M1, false activation rate | 0 in all scenarios of section 9.4 | 0 releases of a living owner in E1, E2 (one confirmation, or a return within the waiting period), E4, E5, E10 and E11 with a cancellation. The baseline released in E1 and E2. E2c, which is not in the plan, and M1b show that k mistakes without a cancellation do release | Met for the scenarios of the plan |
| M1b, share of false activations | Not higher than the baseline in every cell; 0 with p = 0 | @M1BRESULT@ | Met |
| M3, substituted key | 100% detected when the codes are compared | 1,000 of 1,000. The crypto core has its own tests (`identity.test.ts`: another key gives another code, no equal codes among 1,000 keys; `CryptoVectorsTests.safetyCodes`: Java and TypeScript agree), and `PersonsTests.theOwnerVerifiesOnlyTheCurrentKey` checks that only the current key can be marked | Met |
| M6, timers after a restart | 0 lost or duplicated, at most 1 hour late | 0 lost, 0 duplicated; at most 1.3 s after the start began | Met for restarts within an hour of the due time; longer downtimes: findings 2 and 3 |
| M7, time from death to release with default settings | Reported: 30 + 3 days + confirmations + 7 days | 41, 43 and 47 days, each + 1:00, with the second confirmation 1, 3 and 7 days after the request. This is the formula plus the final window of one hour. The baseline: 33 days + 1:00 | Reported |
| M12, progress caused by a failed transport | 0 escalations or releases | 0 in E10 and E11. The checks NR-02 to NR-07 of [section 13](../../13-notification-reliability.md) with transient and permanent provider errors were not run | Met for E10 and E11 |

## Findings

1. **No email warns the owner while the check-in channels fail.** FR-NOT-13 and E10 ask for a warning by email when email is available. In E10 email worked for all 60 days and the owner got none: `ActivationEngine.send` stores `deliveryFault`, which only the dashboard shows. The safe part of the requirement holds: no escalation and no release.
2. **A downtime longer than the waiting period takes away the time to cancel.** With the server down for 8 days from the start of the waiting period, the owner gets one notice at the start. After the restart the second notice and the release happen at the same instant. The timers fire only once, but the owner could not cancel while the server was down and got no daily notices (FR-ACT-09). FR-NOT-14 pauses the countdown only when the channels refuse a notice, not when the server could not send it. The TLA+ model found the same fault. The branch `DIP-43-late-events` changes it; this report measures the engine before that change.
3. **The answer window of the final check-in also runs while the server is down.** With the server down for this whole hour, the owner cannot answer. After the restart the proposed system asks the trusted persons at once, and the baseline releases at once. The same branch changes it.

The changed engine needs a new measurement of E8. By its rules E11 and the restarts within an hour should give the same results; the new measurement has to show it.

## Limits

- **The test moves the clock.** Months pass in seconds, event by event, each at its own due time. Only E8 runs in real time between the jumps.
- **Telegram, SMS and email are test doubles.** They accept or refuse a message; no provider was used. "Accepted" is not proof that a person read it.
- **k trusted persons who act together rebuild the capsule key.** E5 shows it: after the request, two of them combine their shares and get the key. The server refuses them the ciphertext, so they would need a copy of it. After the cancellation the owner has to make a new key (FR-CRY-18). If the owner does not cancel within the waiting period, their confirmations release the capsule to its recipients.
- **Collusion works only after three missed check-ins.** Before that the server refuses every confirmation (E4, E5).
- **Whoever holds the owner's phone can delay the release without end (E9).** This is the same in both designs.
- **E7 checks the server and the codes.** The owner's decision not to accept a different code is assumed, and the browser is not part of the test.
- **M1b assumes independent mistakes** and an owner who returns at the end of the absence and cancels at once.
- **The M1b owners were written with SQL,** with a cheap password hash, because thousands of cancellations with the real one would only measure Argon2id.
