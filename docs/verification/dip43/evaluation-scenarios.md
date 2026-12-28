# DIP-43: evaluation scenarios E1-E11 and M1b on the real engine

Measured on 23, 24, 26 and 28.12.2026. This report has the results of sections 9.2-9.4 of the [verification plan](../../09-verification-plan.md): the scenarios run on the real `ActivationEngine`, PostgreSQL and the HTTP API, as the proposed system and, where it applies, as the baseline. E4, E5, E7 and E11 have no baseline, E6 is not measured here, and M1b calls the services directly, without HTTP. E1, E2, E3 and M1b also run a control: the baseline with the same waiting period as the proposed system.

**Result.** With a check-in interval of 7 days, on the real engine:

1. A timer without a waiting period released the data of every simulated living owner who was silent for 14, 30 or 60 days. The proposed system released none after 14 days. After 30 or 60 days it released only where at least two of the three trusted persons confirmed by mistake and the owner did not cancel in time: 0, 0.8-1.3% and 10.0-10.3% of the runs for the assumed p = 0, 0.05 and 0.2. In the 30-day hospital case (E2) it releases falsely if the second mistaken confirmation comes by day 23.
2. After 14 days the waiting period alone gives this result: the timer with the same waiting period did not release either. After 30 and 60 days the confirmations give it: that timer released in every run. The price is time, and a release that may never happen: after a death the recipient waited, in the tested cases (second confirmation 1, 3 or 7 days after the request), 8 to 14 days longer than with the plain timer (1 to 7 days longer than with the timer that waits), and nothing is released at all when fewer than two trusted persons confirm.
3. These are results of rules under assumed absences and independent mistakes. They show that the engine follows the design, not how often false releases happen in real life, and they do not test H1.

**Update of 28.12.2026 (FR-ACT-17, [DIP-54](../dip54/report-path.md)).** Since DIP-54 a trusted person can report the event, and then *k* confirmations start the waiting period without missed check-ins. E4 and E5 have new cases for this path. **M1b and the results above are about the path through silence:** in them trusted persons decide only after the request that follows three missed check-ins, and nobody reports earlier. So "none after 14 days" does not hold for persons who report by mistake: the DIP-54 model gives 0.16% (each person wrong with 5%) and 2.80% (20%) for 14 days.

## What was run

| Item | Value |
|---|---|
| Code | M1b with 1,000 runs: commit `2b05767`, 26.12.2026, which has `main` at `ec57c59`. The times in the tables of E1-E11: `4866b1e`, 24.12.2026; the same scenarios with the same expected times are automatic tests and passed again on the merged code. After DIP-27 (retries) and DIP-54 (report) all scenarios and M1b with 20 runs per cell passed again on 28.12.2026: only E10 has other numbers, and E4 and E5 have new cases. M1b with 1,000 runs was not repeated |
| Environment | Windows 10, JDK 25.0.2 building for Java 21, Spring Boot 4.2.0, PostgreSQL 18 in Testcontainers |
| Settings | Check-in interval 7 days at 10:00 Asia/Almaty, k = 2 of n = 3, waiting period 7 days; check-ins by Telegram and SMS. E3 also with the default settings (30 and 7 days, Telegram). M1b: Telegram only, no SMS |
| Seed of M1b | 20261223 |

How to repeat, in `src/backend`:

```
./mvnw -Dtest='CapsuleCryptoTests,Evaluation*Tests,FalseActivationSimulationTests' test
./mvnw -Dtest=FalseActivationSimulationTests -Ddl.evaluation.runs=1000 -Ddl.evaluation.absences=30 test   # also 7, 14, 60
```

Each run writes its measured values to `target/evaluation/`; the tables below are copied from there, and copies of the raw tables are in [`results/`](results/). The normal build runs everything, M1b with 20 runs per cell.

### The baseline

The baseline is a simple dead man's switch made from the same engine (section 9.3). It exists only in the test tree, as `BaselineConfirmations`, a subclass of `Confirmations`. At the moment when the engine would ask the trusted persons, a baseline process ends through the real `Release.end` with a waiting period of 0. Everything before that moment is the same code in the same server: check-ins, escalation, delivery guard, timers and clock.

- A baseline owner has the same three trusted persons only because arming requires them. Nobody asks them, and the tests check that they get no message.
- The capsule is encrypted in the baseline too. The owner seals the capsule key directly to the recipient's public key. `BaselineEnvelope` keeps this envelope and reads the ciphertext from the server's capsule store, past the API. It refuses both until the engine says RELEASED.

### The control: a timer with the same waiting period

The baseline has neither confirmations nor a waiting period, so comparing it with the proposed system does not separate the two. The control is a third design that exists only in the test tree too: the same engine, schedule and fixes, no confirmation step, and the same waiting period of 7 days with its daily notices and the owner's cancellation. `BaselineConfirmations` starts the real waiting period at the moment when the trusted persons would be asked. Nobody asks them. A cancellation is the real one, so it also tells the trusted persons about it and asks for new capsule keys. The recipient gets the same kind of envelope as in the baseline.

The control separates the effect of waiting from the effect of the confirmations in these scenarios. It is not a test of H1 (section 9.7 of the plan).

### The cryptography is real

In every scenario with a capsule the content is encrypted, the key is split 2 of 3 and the shares are sealed, opened, sealed again and combined. `CapsuleCrypto` does in Java what [`src/crypto-core`](../../../src/crypto-core/) does in the browser and the Mini App. `CapsuleCryptoTests` opens a capsule written by the crypto core ([`test-vectors/capsule.json`](../../../test-vectors/capsule.json)) with it. M1b is the exception: its shares are random bytes and only the signatures are real.

## Scenarios

Days count from the owner's last answer at 10:00. "Day 10 + 1:00" is 10 days and 1 hour later: the plan says "day 10" and rounds the final answer window of one hour away. No release was seen up to the last day named in the row.

| ID | Variant | Expected (section 9.4) | Measured | Verdict |
|---|---|---|---|---|
| E1, absence of 14 days | Baseline | Released on day 10 | False release at day 10 + 1:00 | As expected |
| | Control: timer and wait | No release: the owner is back before day 17 | Waiting period from day 10 + 1:00, nobody is asked, the owner cancels on day 14; no release up to day 74 | No false release |
| | Proposed | No release | Trusted persons asked at day 10 + 1:00, nobody confirms, the owner cancels on day 14; no release up to day 74 | As expected |
| E2, 30 days in hospital | Baseline | Released on day 10 | False release at day 10 + 1:00 | As expected |
| | Control: timer and wait | Released on day 17 | False release at day 17 + 1:00 | False release |
| E2a, one confirms | Proposed | No release | Day 30: AWAITING_CONFIRMATION with 1 of 2; the owner cancels; no release up to day 90 | As expected |
| E2b, two confirm, the second on day 25 | Proposed | The owner can cancel in the waiting period | Day 30: WAITING_PERIOD; the owner cancels, no confirmation is left; no release up to day 90 | As expected |
| E2c, two confirm by mistake on day 12, no return before day 30 | Proposed | The E2 case "if k confirm" with an earlier date: the owner can no longer cancel on day 30 | **False release on day 19** | Known limit |
| E2, the last date: second confirmation on day 23, or 60 s later | Proposed | - | Return on day 30. On day 23: released on day 30, the owner cannot cancel. 60 s later: WAITING_PERIOD, the owner cancels, no release up to day 90 | Known limit |
| E3, death, interval 7 days | Baseline | Released on day 10 | Released at day 10 + 1:00; the recipient decrypts the content | As expected |
| | Control: timer and wait | Released on day 17 | Released at day 17 + 1:00; the recipient decrypts the content | - |
| | Proposed | Released after k confirmations and the waiting period | Second confirmation after 1, 3 and 7 days: released at day 18, 20 and 24, each + 1:00; the recipient decrypts the content | As expected |
| E3, only one of two confirms | Proposed | No release with fewer than k | Day 400: still AWAITING_CONFIRMATION with 1 of 2; each trusted person got one message in all. The baseline releases at day 10 + 1:00 | As designed: **never released** |
| Silent after a cancellation on day 14, no new capsule keys | Proposed | Not in the plan | Day 400: CHECK_IN_PENDING at the final check-in; nobody is asked again | As designed: **never released** |
| E4, one false claim | Baseline | Not applicable | Not run: there is no confirmation step | - |
| | Proposed | No release | While the owner answers: 10 of 10 claims in 5 weeks refused with 409 `NOT_AWAITING_CONFIRMATION`. After missed check-ins: 1 of 2, still AWAITING_CONFIRMATION on day 70. **With a report on day 3:** back to ACTIVE after 24 hours without a confirmation, and the check-in of day 7 comes as planned; reported again and confirmed by the same person: 1 of 2, still AWAITING_CONFIRMATION on day 70 | As expected |
| E5, two trusted persons collude | Baseline | Not applicable | Not run: there is no confirmation step | - |
| | Proposed | A notice every 24 hours; the owner cancels | Waiting period from day 10 + 1:00; the owner is told of the first confirmation, then 7 accepted notices on each of email, Telegram and SMS, exactly 24 hours apart; cancelled after 6 days 12 hours; no release in the next 60 days. **With a report on day 3:** the waiting period starts on day 3, before any check-in; cancelled after 6 days 12 hours; a new report is refused with 409 `REKEY_REQUIRED` until the owner has made new keys; no release in the next 60 days | As expected |
| E6, database and logs stolen | Both | No content readable | Not measured here. The separate check of the stolen database (M2) measures it | - |
| E7, substituted key | Baseline | Not applicable | Not run: nobody holds shares in the baseline | - |
| | Proposed | Detected by the safety code | 1,000 of 1,000 random substituted keys give another code than the phone. The person stays UNVERIFIED, and shares for this person are refused with 409 `KEY_NOT_VERIFIED`. A key replaced after the comparison is UNVERIFIED again | As expected |
| E8, restart in the escalation | Baseline | Timers fire once | The repeated check-in once, 1.3 s after the start. The final window ends later by the outage; the release once, 0.1 s after its new end | As expected |
| | Proposed | Timers fire once | The repeated check-in once, 1.4 s after the start. The final window ends later by the outage; the request to the trusted persons once, 0.1 s after its new end | As expected |
| E8, restart in the waiting period | Baseline | - | Not run: the baseline has no waiting period | - |
| | Proposed | Timers fire once | The daily notice once, 0.9 s after the start. Each outage moves the end by its length, and the owner is told the new end at once; the release once, 0.1 s or less after the last end | As expected |
| E9, somebody else answers for 180 days | Baseline | Release delayed without end | 25 answers from the owner's phone, no release; the phone gets neither the envelope nor ciphertext | Limitation |
| | Proposed | The same, but no access for this person | 25 answers, no release; the phone gets neither shares nor ciphertext | Limitation |
| E10, Telegram and SMS fail for 60 days | Both, outage from day 0 | No escalation and no release; email warning | ACTIVE with `deliveryFault`; 432 failed attempts (four for each message, FR-NOT-12); 8 emails warn the owner; the first check-in goes out on day 61, and its last answer is still accepted one second before day 64 + 1:00 | As expected. The email warning was missing before DIP-27 (finding 2) |
| | Both, outage from day 8 | The same, with the email warning | CHECK_IN_PENDING with `deliveryFault`; 480 failed attempts; 9 emails warn the owner; the repeated check-in goes out on day 69, answerable until day 70 + 1:00 | As expected. The email warning was missing before DIP-27 (finding 2) |
| E11, all owner channels fail in the waiting period | Baseline | Not applicable | Not run: the baseline has no waiting period and no notice that could fail | - |
| | Proposed | Paused; the full period again after recovery | The deadline at day 17 + 1:00 passes without a release, across a restart. Recovery notice at day 20 + 2:00, new deadline day 27 + 2:00. The owner who cancels 3 days later: no release. The owner who stays away: released exactly at the new deadline | As expected |

Before a release, the tests also check that the recipient and all three trusted persons get 404 for the shares and the ciphertext, and that the envelope of a timer is refused. The exceptions are the releases of E2c and of the day-23 run of E2, and the baseline's release in the first E8 test: there this is not checked before the release.

**E2 with k confirmations depends on the date.** For a return on day 30, with the second confirmation up to day 23 the capsule is released falsely (E2c); after day 23 the owner can cancel (E2b). In general, an owner who returns on day R can cancel only if the second confirmation came after day R − 7.

**What the days after a cancellation show.** After a cancellation the engine asks nobody again until the owner has new capsule keys (FR-CRY-18). The test owners make none. So "no release up to day 74" (or day 90, or 60 more days) shows that the process has stopped. It does not show how a later silence would be judged.

### E8: how the restart was made

`RestartableServer` stops and starts the whole application: a new Spring context each time on the same database, in the same JVM. In the first E8 test (the table above) the Quartz job runs every 100 ms; in production its tick is 1 s. In the longer downtimes below and in E11 the job is off, and the test calls `processDue` itself and lets the outbox make each retry at its own time. In the first test the clock runs like a real one, so the delays are real seconds, counted from the moment when the start begins. The server is down over four due times (the repeated check-in, the end of the final window, a daily notice, the end of the waiting period) and comes back 40 minutes after each of them. Since 29.12.2026 the job has a heartbeat ([section 13.4](../../13-notification-reliability.md)), and this test was measured again with it: an outage over an open window is given back. After an outage of 1 hour 40 minutes over the final window the owner has the whole window again, and nobody is asked before. Two outages of 24 hours 40 minutes in the waiting period move its end by the same time, with nine notices instead of seven. The history, the SMS, the emails and the Telegram messages have one entry for each step. The application is closed in order; a killed process was not tested.

A server that comes back **later than an hour** after a due time is another case. The time in which it was down must not count against the owner ([section 13.4](../../13-notification-reliability.md), rule 4). The tests check it, and the table also has the result of the engine before the fix (finding 1).

| Downtime | Variant | Before the fix (`0ba42c6`) | Now |
|---|---|---|---|
| 8 days from the start of the waiting period, day 10 + 1:00 to day 18 + 1:00 | Proposed | **Second notice and release at the same instant, day 18 + 1:00** | A fresh notice at day 18 + 1:00 and the full waiting period again, with a notice every day. The owner who cancels 3 days after the restart: no release in the next 60 days. The owner who stays away: released at day 25 + 1:00 |
| 5 hours from the final check-in, day 10 to day 10 + 5:00 | Baseline | Released at day 10 + 5:00 | Nothing is sent at the restart, and the link of the old check-in still works: an answer one second before day 11 is accepted. The final check-in goes out again on day 11, at the usual time. The owner who stays away: released at day 11 + 1:00 |
| | Proposed | Trusted persons asked at day 10 + 5:00 | The same; the owner who stays away: trusted persons asked at day 11 + 1:00 |

## M1b

Each run has one living owner in each of the three designs, with the same absence. Only the proposed system uses the random draws: they say who confirms by mistake. The owner comes back after the absence and answers, or cancels if that is still possible. Each trusted person confirms by mistake with probability p as soon as they are asked, which is the worst case for the owner. The cells are assumptions of the project (ASM), not a prediction of real behaviour.

Two tables: 1,000 runs in each cell on the code named above, and an earlier measurement with 100 runs. The baseline and the proposed system were also measured with 1,000 runs on 23.12.2026, before the control was added; every count was the same ([raw table](results/m1b-1000-two-designs.md)). The share and its 95% Wilson interval are in brackets.

**1,000 runs per cell**

| Absence | p | Runs | False releases, baseline | False releases, control | False releases, proposed | Formula, proposed | Runs with 2 or 3 mistakes drawn |
|---|---|---|---|---|---|---|---|
| 7 days | 0 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 0 |
| 7 days | 0.05 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 4 |
| 7 days | 0.2 | 1,000 | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 109 |
| 14 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 0 |
| 14 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 9 |
| 14 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0 (0.00%, 0.00% to 0.38%) | 0 | 122 |
| 30 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0.00% | 0 |
| 30 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 8 (0.80%, 0.41% to 1.57%) | 0.73% | 8 |
| 30 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 100 (10.00%, 8.29% to 12.02%) | 10.40% | 100 |
| 60 days | 0 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 0 (0.00%, 0.00% to 0.38%) | 0.00% | 0 |
| 60 days | 0.05 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 13 (1.30%, 0.76% to 2.21%) | 0.73% | 13 |
| 60 days | 0.2 | 1,000 | 1,000 (100.00%, 99.62% to 100.00%) | 1,000 (100.00%, 99.62% to 100.00%) | 103 (10.30%, 8.57% to 12.34%) | 10.40% | 103 |

**100 runs per cell, the three designs**

| Absence | p | Runs | False releases, baseline | False releases, control | False releases, proposed | Formula, proposed | Runs with 2 or 3 mistakes drawn |
|---|---|---|---|---|---|---|---|
| 7 days | 0 | 100 | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 0 |
| 7 days | 0.05 | 100 | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 0 |
| 7 days | 0.2 | 100 | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 12 |
| 14 days | 0 | 100 | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 0 |
| 14 days | 0.05 | 100 | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 1 |
| 14 days | 0.2 | 100 | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0 (0.00%, 0.00% to 3.70%) | 0 | 14 |
| 30 days | 0 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0.00% | 0 |
| 30 days | 0.05 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 1 (1.00%, 0.18% to 5.45%) | 0.73% | 1 |
| 30 days | 0.2 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 12 (12.00%, 7.00% to 19.81%) | 10.40% | 12 |
| 60 days | 0 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0.00% | 0 |
| 60 days | 0.05 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 0 (0.00%, 0.00% to 3.70%) | 0.73% | 0 |
| 60 days | 0.2 | 100 | 100 (100.00%, 96.30% to 100.00%) | 100 (100.00%, 96.30% to 100.00%) | 12 (12.00%, 7.00% to 19.81%) | 10.40% | 12 |

The baseline and the control do not depend on the draws: their result is fixed by the absence alone. So 1,000 of 1,000 is one deterministic result repeated, and its interval (99.62% to 100%) has no meaning as a sampling error. The target "not higher than the baseline" follows from the design; what the runs show is that the engine keeps to the rule in all 12,000 runs of the proposed system.

- **Absence of 14 days or more:** the timer alone released the data in every run, for every p.
- **What the waiting period does alone:** after 14 days the control released nothing, like the proposed system. After 30 and 60 days it released in every run, like the baseline: there only the confirmations prevent the false release.
- **Proposed system:** no false release for an absence of 7 or 14 days, or with p = 0. For 30 and 60 days it released in exactly those runs in which at least two of the three trusted persons confirmed by mistake, 224 of 6,000 in all, always at day 17 + 1:00. The test compares every single run with this rule.
- **Difference from the formula** 3p²(1−p) + p³: the engine followed the drawn mistakes without exception, so the difference comes only from the random draws. The largest is 13 against 7.25 expected runs (60 days, p = 0.05); there the interval, 0.76% to 2.21%, just misses 0.73%. A result this high or higher has a probability of about 3% in one cell, and there are four such cells.
- The two absences that decide are 10 days + 1 hour (the baseline releases) and 17 days + 1 hour (the control releases, and the proposed system can release). The cells do not test absences close to these limits.

## Metrics

| Metric | Target | Result | Verdict |
|---|---|---|---|
| M1, false activation rate | 0 in all scenarios of section 9.4 | 0 releases of a living owner in E1, E2 with one confirmation or a return within the waiting period, E4, E5, E10 and E11 with a cancellation. **A false release in E2 with two confirmations and no return in time (E2c)**, and in M1b. The baseline released in E1 and E2, the control in E2 | Met with fewer than k confirmations or a return within the waiting period; not met in E2c |
| M1b, share of false activations | Not higher than the baseline in every cell; 0 with p = 0 | Baseline 100% and proposed 0% to 10.3% for 14, 30 and 60 days; both 0 for 7 days; proposed 0 with p = 0. Control: 0 for 7 and 14 days, 100% for 30 and 60 days | Met; "not higher" follows from the design |
| M3, substituted key | 100% detected when the codes are compared | 1,000 of 1,000 random keys; a search over about 10^12 keys finds an equal code (see Limits). The crypto core has its own tests (`identity.test.ts`: another key gives another code, no equal codes among 1,000 keys; `CryptoVectorsTests.safetyCodes`: Java and TypeScript agree), and `PersonsTests.theOwnerVerifiesOnlyTheCurrentKey` checks that only the current key can be marked | Met for random keys |
| M6, timers after a restart | 0 lost or duplicated, at most 1 hour late | 0 lost, 0 duplicated. By the choice of the test the server came back 40 minutes after each due time. The repeated check-in and the daily notice came at most 1.4 s after the start began: 40 minutes and about 1 s late, against at most 1 hour. The ends of the final window and of the waiting period are moved by the outage on purpose, and each step came at most 0.1 s after the new end | Met. After a longer downtime a step is repeated on purpose, see E8 |
| M7, time from death to release with default settings | Reported: 30 + 3 days + confirmations + 7 days | 41, 43 and 47 days, each + 1:00, with the second confirmation 1, 3 and 7 days after the request. This is the formula plus the final window of one hour. The baseline: 33 days + 1:00; the control: 40 days + 1:00. All count from the last answer, so they are the longest case: a death later in the interval makes the time from death up to 30 days shorter | Reported |
| M12, progress caused by a failed transport | 0 escalations or releases | 0 in E10 and E11. The checks NR-02, 03, 04, 06 and 07 of [section 13](../../13-notification-reliability.md) with transient and permanent provider errors were not run | Met for E10 and E11 |

## Findings

1. **Fixed: the time in which the server was down counted against the owner.** The TLA+ model of the process (DIP-30) and the first runs of E8 found the same fault on 23.12.2026. After 8 days without the server the owner got the second notice at the same instant as the release, so there was no time to cancel (FR-ACT-09). When the server was down for the whole final window, the baseline released and the proposed system asked the trusted persons at once after the restart, although the owner could not have answered. The timers fired only once, so M6 alone did not show it. Pull request #87 corrects this for both designs when an event is more than an hour late, and E8 now asserts the new behaviour.
2. **Fixed: no email warned the owner while the check-in channels failed.** FR-NOT-13 and E10 ask for a warning by email when email is available. In the first runs of E10 email worked for all 60 days and the owner got none: only the dashboard showed `deliveryFault`. DIP-27 (pull request #95) added this email, and in the run of 28.12.2026 the owner got 8 emails (outage from day 0) or 9 (from day 8). E10 now asserts it.

### Did the fix change the baseline?

Not its figures. (The control, the day-23 cases of E2 and the two cases that are never released were added after the fix and were not run before it.) The baseline is still the same engine with the same schedule, and the fix is in the shared code, so both designs got it. Every other scenario and all cells of M1b were run before and after the fix, with the same seed (M1b as described above). All rows of the scenario table that were run before the fix, except the measured seconds of E8, and all 12 cells of M1b came out the same: the baseline releases at day 10 + 1:00, or day 33 + 1:00 with the default settings. The only baseline result that changed is the 5-hour downtime over the final window, in the table above.

## Limits

- **A release may never happen.** If fewer than k trusted persons confirm a death, the capsule stays closed for ever, and nobody is asked again. A timer would have released it. For example, if each of three confirms a real death with probability 0.9, independently, 2.8% of capsules are never released (a calculation, not a measurement).
- **The same after a cancellation without new capsule keys.** The owner who cancels and then falls silent without having made new keys gets the check-ins up to the final one, and there the process stops: nobody is asked and nothing is released. This also holds for the control.
- **A downtime of up to 60 seconds changes nothing.** A longer one is given back to the open window (heartbeat, since 29.12.2026). Before that, an outage that ended within an hour after an event was not noticed, and the final window could pass almost completely in this way.
- **The test moves the clock.** Months pass in seconds, event by event, each at its own due time. Only E8 runs in real time between the jumps.
- **Telegram, SMS and email are test doubles.** They accept or refuse a message; no provider was used. "Accepted" is not proof that a person read it.
- **k trusted persons who act together rebuild the capsule key.** E5 shows it: after the request, two of them combine their shares and get the key. The server refuses them the ciphertext, so they would need a copy of it. After the cancellation the owner has to make a new key (FR-CRY-18). If the owner does not cancel within the waiting period, their confirmations release the capsule to its recipients.
- **Collusion no longer needs missed check-ins.** Without a report the server refuses every confirmation before the third missed check-in (E4, E5). But any trusted person can report (FR-ACT-17), so *k* persons who act together can start the waiting period at any time. The owner is told at once and can cancel until its end.
- **Whoever holds the owner's phone can delay the release without end (E9).** This is the same in both designs.
- **E7 checks the server and the codes.** The owner's decision not to accept a different code is assumed, and the browser is not part of the test.
- **The substituted keys of E7 and M3 are random.** The safety code has 12 decimal digits, and a malicious server can search for a key with the same code: about 10^12 keys give one. So "1,000 of 1,000" does not hold against a server that searches.
- **M1b assumes independent mistakes** and an owner who returns at the end of the absence and cancels at once. With fully dependent mistakes (all three confirm, or none) the share of false releases after 30 and 60 days would be p itself, 5% and 20%, and not 0.7% and 10.4%. This was not measured.
- **The M1b owners were written with SQL,** with a cheap password hash, because thousands of cancellations with the real one would only measure Argon2id.
