# DIP-43: evaluation scenarios E1-E11 and M1b on the real engine

Measured on 23 and 24.12.2026. This report has the results of sections 9.2-9.4 of the [verification plan](../../09-verification-plan.md): every scenario runs on the real `ActivationEngine`, PostgreSQL and the HTTP API, once as the proposed system and once as the baseline.

**Result.** A timer alone released the data of a living owner in E1, E2 and in every M1b run with an absence of 14 days or more. The proposed system did not release in any living-owner scenario of the plan. It did release falsely when two trusted persons confirmed by mistake and the owner could not cancel for the whole waiting period (E2c, M1b). That is the known limit of the design, not a fault of the engine. The price is time: after a death the recipient waits 8 to 14 days longer than with the timer (E3).

## What was run

| Item | Value |
|---|---|
| Code | commit `63d2446` of the branch `DIP-43-evaluation-scenarios`; the production code is that of the branch `DIP-43-late-events` at `06b66ea`, which is `main` at `0ba42c6` and the fix of finding 1. The runs of 1,000 of M1b used the first version of that fix (`f9bdafd`), see [M1b](#m1b) |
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
| E8, restart in the escalation | Baseline | Timers fire once | The repeated check-in and the release once each, 1.0 and 1.2 s after the start | As expected |
| | Proposed | Timers fire once | The repeated check-in and the request to the trusted persons once each, 1.0 and 1.2 s after the start | As expected |
| E8, restart in the waiting period | Baseline | - | Not run: the baseline has no waiting period | - |
| | Proposed | Timers fire once | The daily notice and the release once each, 0.9 and 0.7 s after the start | As expected |
| E9, somebody else answers for 180 days | Baseline | Release delayed without end | 25 answers from the owner's phone, no release | Limitation |
| | Proposed | The same, but no access for this person | 25 answers, no release; the phone gets neither shares nor ciphertext | Limitation |
| E10, Telegram and SMS fail for 60 days | Both, outage from day 0 | No escalation and no release | ACTIVE with `deliveryFault`; 108 failed attempts; the first check-in goes out on day 61, and its last answer is still accepted one second before day 64 + 1:00 | As expected, but see finding 2 |
| | Both, outage from day 8 | The same | CHECK_IN_PENDING with `deliveryFault`; 120 failed attempts; the repeated check-in goes out on day 69, answerable until day 70 + 1:00 | As expected, but see finding 2 |
| E11, all owner channels fail in the waiting period | Baseline | Not applicable | Not run: the baseline has no waiting period and no notice that could fail | - |
| | Proposed | Paused; the full period again after recovery | The deadline at day 17 + 1:00 passes without a release, across a restart. Recovery notice at day 20 + 2:00, new deadline day 27 + 2:00. The owner who cancels 3 days later: no release. The owner who stays away: released exactly at the new deadline | As expected |

Before every release, the tests also check that the recipient and all three trusted persons get 404 for the shares and the ciphertext, and that the baseline's envelope is refused.

### E8: how the restart was made

`RestartableServer` stops and starts the whole application: a new Spring context each time on the same database, with the Quartz job running every 100 ms. In this test the clock runs like a real one, so the delays are real seconds, counted from the moment when the start begins. The server is down over four due times (the repeated check-in, the end of the final window, a daily notice, the end of the waiting period) and comes back 40 minutes after each of them. The history, the SMS, the emails and the Telegram messages have one entry for each step. The application is closed in order; a killed process was not tested.

A server that comes back **later than an hour** after a due time is another case. The time in which it was down must not count against the owner ([section 13.4](../../13-notification-reliability.md), rule 4). The tests check it, and the table also has the result of the engine before the fix (finding 1).

| Downtime | Variant | Before the fix (`0ba42c6`) | Now |
|---|---|---|---|
| 8 days from the start of the waiting period, day 10 + 1:00 to day 18 + 1:00 | Proposed | **Second notice and release at the same instant, day 18 + 1:00** | A fresh notice at day 18 + 1:00 and the full waiting period again, with a notice every day. The owner who cancels 3 days after the restart: no release in the next 60 days. The owner who stays away: released at day 25 + 1:00 |
| 5 hours from the final check-in, day 10 to day 10 + 5:00 | Baseline | Released at day 10 + 5:00 | Nothing is sent at the restart, and the link of the old check-in still works: an answer one second before day 11 is accepted. The final check-in goes out again on day 11, at the usual time. The owner who stays away: released at day 11 + 1:00 |
| | Proposed | Trusted persons asked at day 10 + 5:00 | The same; the owner who stays away: trusted persons asked at day 11 + 1:00 |

## M1b

Each run is a pair of living owners, one in each design, with the same absence and the same random draws. The owner comes back after the absence and answers, or cancels if that is still possible. Each trusted person confirms by mistake with probability p as soon as they are asked, which is the worst case for the owner. The cells are assumptions of the project (ASM), not a prediction of real behaviour.

1,000 pairs in each cell. The measurement was made with the first version of the fix (`f9bdafd`) and gave the same counts in every cell as the one before the fix. With the final version (`06b66ea`) all 12 cells were run with 100 pairs each; they gave the same counts as 100 pairs before the fix. The share and its 95% Wilson interval are in brackets.

| Absence | p | Runs | False releases, baseline | False releases, proposed | Formula, proposed | Runs with 2 or 3 mistakes drawn |
|---|---|---|---|---|---|---|
| 7 days | 0 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 0 |
| 7 days | 0.05 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 4 |
| 7 days | 0.2 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 109 |
| 14 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 0 |
| 14 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 9 |
| 14 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 122 |
| 30 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0.00% | 0 |
| 30 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 8 (0.80%, 0.41% to 1.57%) | 0.73% | 8 |
| 30 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 100 (10.00%, 8.29% to 12.02%) | 10.40% | 100 |
| 60 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0.00% | 0 |
| 60 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 13 (1.30%, 0.76% to 2.21%) | 0.73% | 13 |
| 60 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 103 (10.30%, 8.57% to 12.34%) | 10.40% | 103 |

- **Absence of 14 days or more:** the timer alone released the data in every run, for every p.
- **Proposed system:** no false release for an absence of 7 or 14 days, or with p = 0. For 30 and 60 days it released in exactly those runs in which at least two of the three trusted persons confirmed by mistake, 224 of 6,000 in all, always at day 17 + 1:00. The test compares every single run with this rule.
- **Difference from the formula** 3p²(1−p) + p³: the engine followed the drawn mistakes without exception, so the difference comes only from the random draws. The largest is 13 against 7.25 expected runs (60 days, p = 0.05); there the interval, 0.76% to 2.21%, just misses 0.73%. A result this high or higher has a probability of about 3% in one cell, and there are four such cells.
- The two absences that decide are 10 days + 1 hour (the baseline releases) and 17 days + 1 hour (the proposed system can release). The cells do not test absences close to these limits.

## Metrics

| Metric | Target | Result | Verdict |
|---|---|---|---|
| M1, false activation rate | 0 in all scenarios of section 9.4 | 0 releases of a living owner in E1, E2 (one confirmation, or a return within the waiting period), E4, E5, E10 and E11 with a cancellation. The baseline released in E1 and E2. E2c, which is not in the plan, and M1b show that k mistakes without a cancellation do release | Met for the scenarios of the plan |
| M1b, share of false activations | Not higher than the baseline in every cell; 0 with p = 0 | Baseline 100% and proposed 0% to 10.3% for 14, 30 and 60 days; both 0 for 7 days; proposed 0 with p = 0 | Met |
| M3, substituted key | 100% detected when the codes are compared | 1,000 of 1,000. The crypto core has its own tests (`identity.test.ts`: another key gives another code, no equal codes among 1,000 keys; `CryptoVectorsTests.safetyCodes`: Java and TypeScript agree), and `PersonsTests.theOwnerVerifiesOnlyTheCurrentKey` checks that only the current key can be marked | Met |
| M6, timers after a restart | 0 lost or duplicated, at most 1 hour late | 0 lost, 0 duplicated; at most 1.2 s after the start began | Met. After a longer downtime a step is repeated on purpose, see E8 |
| M7, time from death to release with default settings | Reported: 30 + 3 days + confirmations + 7 days | 41, 43 and 47 days, each + 1:00, with the second confirmation 1, 3 and 7 days after the request. This is the formula plus the final window of one hour. The baseline: 33 days + 1:00 | Reported |
| M12, progress caused by a failed transport | 0 escalations or releases | 0 in E10 and E11. The checks NR-02 to NR-07 of [section 13](../../13-notification-reliability.md) with transient and permanent provider errors were not run | Met for E10 and E11 |

## Findings

1. **Fixed: the time in which the server was down counted against the owner.** The TLA+ model of the process (DIP-30) and the first runs of E8 found the same fault on 23.12.2026. After 8 days without the server the owner got the second notice at the same instant as the release, so there was no time to cancel (FR-ACT-09). When the server was down for the whole final window, the baseline released and the proposed system asked the trusted persons at once after the restart, although the owner could not have answered. The timers fired only once, so M6 alone did not show it. The branch `DIP-43-late-events` corrects this for both designs when an event is more than an hour late, and E8 now asserts the new behaviour.
2. **Open: no email warns the owner while the check-in channels fail.** FR-NOT-13 and E10 ask for a warning by email when email is available. In E10 email worked for all 60 days and the owner got none: `ActivationEngine.send` stores `deliveryFault`, which only the dashboard shows. The safe part of the requirement holds: no escalation and no release.

### Did the fix change the baseline?

Not its figures. The baseline is still the same engine with the same schedule, and the fix is in the shared code, so both designs got it. Every scenario and all cells of M1b were run before and after the fix, with the same seed (M1b as described above). All rows of the scenario table except the measured seconds of E8, and all 12 cells of M1b, came out the same: the baseline releases at day 10 + 1:00, or day 33 + 1:00 with the default settings. The only baseline result that changed is the 5-hour downtime over the final window, in the table above.

## Limits

- **A downtime of less than an hour past a due time changes nothing.** The engine sees the delay of an event, not the outage. An outage that begins just after one event and ends within an hour after the next one is not noticed, although the owner could not act in that time. The final window can pass almost completely in this way, and so can the 24 hours between two notices. E8 does not test this case.
- **The test moves the clock.** Months pass in seconds, event by event, each at its own due time. Only E8 runs in real time between the jumps.
- **Telegram, SMS and email are test doubles.** They accept or refuse a message; no provider was used. "Accepted" is not proof that a person read it.
- **k trusted persons who act together rebuild the capsule key.** E5 shows it: after the request, two of them combine their shares and get the key. The server refuses them the ciphertext, so they would need a copy of it. After the cancellation the owner has to make a new key (FR-CRY-18). If the owner does not cancel within the waiting period, their confirmations release the capsule to its recipients.
- **Collusion works only after three missed check-ins.** Before that the server refuses every confirmation (E4, E5).
- **Whoever holds the owner's phone can delay the release without end (E9).** This is the same in both designs.
- **E7 checks the server and the codes.** The owner's decision not to accept a different code is assumed, and the browser is not part of the test.
- **M1b assumes independent mistakes** and an owner who returns at the end of the absence and cancels at once.
- **The M1b owners were written with SQL,** with a cheap password hash, because thousands of cancellations with the real one would only measure Argon2id.
