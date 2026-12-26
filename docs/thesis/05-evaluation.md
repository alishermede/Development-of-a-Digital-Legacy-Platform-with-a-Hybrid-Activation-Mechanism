# 4. Evaluation and Discussion

Sections 4.1–4.6 present the results. Their interpretation follows separately in Section 4.7. A target without a measurement is named as open and never as reached. The results refer to the state of the repository on 26 December 2026.

## 4.1. Test environment

The backend tests run in GitHub Actions on Ubuntu with Java 21 and PostgreSQL 18 in a container. The channels are replaced by test doubles that record each message and answer as the test demands. The business clock is moved by the test, so a process of several weeks takes seconds. The TypeScript tests run on Node.js 22, and the formal model is checked with TLC 1.8.0. The measurements on devices were made on 9 December 2026 on three phones and one laptop with a public benchmark page. Table @tbl:runs shows the runs.

Table: Automated test runs {#tbl:runs}

| Part | Tests | Passed | Where |
|---|---|---|---|
| Backend | 547 | 547 | GitHub Actions, 26.12.2026 |
| Frontend | 344 | 344 | Local run, 26.12.2026 |
| Cryptographic core | 93 | 93 | Local run, 26.12.2026 |
| Simulation models | 31 | 31 | Local run, 26.12.2026 |

Code coverage was not measured, so the number of tests says nothing about the share of the code that they execute.

## 4.2. Functional test cases

Table @tbl:cases contains the test cases of the main path. Each of them is an automated test with a real database, except the first one, which belongs to the core.

Table: Test cases of the activation and their results {#tbl:cases}

| ID | Preconditions | Action | Expected result | Actual result |
|---|---|---|---|---|
| TC-01 | A key divided for every 2 ≤ *k* ≤ *n* ≤ 5 | Restore with *k* and with *k* − 1 shares | *k* shares give the key in 1,000 of 1,000 runs, *k* − 1 never | As expected |
| TC-02 | Two trusted persons, *k* = 2, no missed check-in | One person reports the event | The owner is warned, the other person is asked, 0 confirmations are counted | As expected |
| TC-03 | After TC-02 | Both persons confirm | The waiting period of 7 days starts with the second confirmation; release after 7 days; no check-in was sent | As expected |
| TC-04 | After TC-02 | Nobody confirms for 24 hours | ACTIVE again, the owner is told, the next check-in is scheduled | As expected |
| TC-05 | A reported process with 1 confirmation | 5 days pass; the confirmation is withdrawn; 24 hours pass | The process waits, then returns to ACTIVE | As expected |
| TC-06 | The process is ACTIVE | A recipient, a person without a current share, and the same person for the sixth time report | 404, 409 and 429; the state does not change | As expected |
| TC-07 | All check-ins unanswered, nobody confirms | 60 days pass | AWAITING CONFIRMATION, nothing is released | As expected |
| TC-08 | Waiting period after a report | The owner cancels | ACTIVE, confirmations deleted, a new report is refused until new keys exist | As expected |
| TC-09 | Check-in due, no channel works | Days pass | The step is repeated and not counted as missed | As expected |
| TC-10 | Waiting period, no channel accepts the notice | The old end passes, then a channel works again | No release; the full period starts again | As expected |
| TC-11 | Waiting period, the server is down over its end | The server returns more than 1 hour late | No release; a new notice and the full period | As expected |
| TC-12 | SMS link of a check-in | The page is opened without the button; the link is used twice | No answer is counted; the second use is refused | As expected |
| TC-13 | Two processors work at the same time | Both process the same due event | One message is sent | As expected |

A manual session on 21 December 2026 complemented the automated tests. Two persons completed registration, invitation, comparison of codes, check-in, confirmation, release and cancellation on two phones; a third phone was used for the key check. It found five defects, for example an image that an iPhone showed as text, which were corrected. The session was carried out before FR-ACT-17 and used *k* = 1.

## 4.3. Formal verification

The model describes one owner, the trusted persons, the channels, a server that can stop at any moment, and time. TLC visits every reachable state of the model. Table @tbl:formal lists the properties.

Table: Properties of the formal model {#tbl:formal}

| Property | Meaning | Result |
|---|---|---|
| S1 Quorum | The waiting period and the release need confirmations of at least *k* different able persons in the same episode | Holds |
| S2 Warned waiting | A release needs three unanswered check-ins with their full windows or the report of a trusted person, and in both cases a full waiting period with every required notice | Holds |
| S3 Owner's stop | An answer or a cancellation is always possible before the release, and the stopped episode never releases | Holds |
| S4 Progress | If the owner is silent, the channels work and enough persons confirm, the process reaches the release | Holds |
| S5 Report without support | A report that nobody confirms does not remain | Holds |

The properties hold for four sizes of the model, with a server that runs at the time of each event and with one that is down for any time. The largest run visited 1,474,156 distinct states. All 123 checks of the script gave the expected result. Among them are 13 variants of the model with one deliberately broken rule; each of them violates exactly the expected properties. This shows that the properties can detect errors.

The model found a real defect. In an earlier version the backend could release data after a long outage without the required notices to the owner. The case was reproduced in a test and corrected with rules for late events.

## 4.4. Simulation: false releases and time to the release

**Start by silence only.** The first model compares paired synthetic owners who are absent for a random time. In the proposed primary scenario (100,000 owners, median absence 10 days, check-in interval 30 days, *k* = 2 of 3, waiting period 7 days, 4% probability of a mistaken confirmation) the timer released the data of 33.71% of the living owners, a timer with the same waiting period 19.23%, and the hybrid mechanism 0.07%. The paired reduction in comparison with the timer is 33.64 percentage points (95% interval 33.35–33.94). For deceased owners 2.87% of the data had not arrived within 180 days.

**With the report of a trusted person.** A second model compares three rules for the same synthetic owners. Table @tbl:falserelease shows the share of living owners whose data was released before they returned. The owner is assumed to be unreachable for the whole absence, and each of three persons believes by mistake with probability *p* that something happened.

Table: False releases for three rules (100,000 owners per row, interval 7 days, waiting period 7 days, *k* = 2 of 3) {#tbl:falserelease}

| Absence, days | *p* | Timer | Question only after silence | With the report |
|---|---|---|---|---|
| 9 | 0.05 | 0% | 0% | 0.03% |
| 9 | 0.2 | 0% | 0% | 0.59% |
| 14 | 0.05 | 100% | 0% | 0.16% |
| 14 | 0.2 | 100% | 0% | 2.80% |
| 30 | 0.05 | 100% | 0.43% | 0.43% |
| 30 | 0.2 | 100% | 6.35% | 6.35% |
| 60 | 0.05 | 100% | 0.57% | 0.57% |
| 60 | 0.2 | 100% | 8.30% | 8.30% |

With *p* = 0 no rule with trusted persons released anything. Table @tbl:timetorelease shows the time after a death with the default settings.

Table: Days from the death to the release, median and 90th percentile (interval 30 days, waiting period 7 days, *k* = 2 of 3) {#tbl:timetorelease}

| A person learns of the death after (median) | Timer | Question only after silence | With the report |
|---|---|---|---|
| 1 day | 33.0 / 33.0 | 40.0 / 40.0 | 8.0 / 9.3 |
| 3 days | 33.0 / 33.0 | 40.0 / 40.0 | 10.0 / 14.0 |
| 7 days | 33.0 / 33.0 | 40.0 / 40.0 | 14.0 / 23.4 |
| 30 days | 33.0 / 33.0 | 40.0 / 77.5 | 36.9 / 77.5 |

## 4.5. Performance

Table @tbl:performance shows the medians of ten runs with the chosen parameters of Argon2id (64 MiB, 3 iterations).

Table: Time of cryptographic operations, median in ms {#tbl:performance}

| Operation | Target | POCO F6 | iPhone 15 Pro | Redmi 10C | Laptop, Chrome |
|---|---|---|---|---|---|
| Key derivation | ≤ 2,000 | 267 | 92 | 648 | 438 |
| Encryption of 10 MB, division 2 of 3, sealing | ≤ 3,000 | 33 | 12 | 62 | 28 |

The measurements were made in browsers. The same operations inside the Mini App have not been measured yet.

**Load, crash and restore.** The whole server was tested on one laptop on 25 December 2026 (Table @tbl:load). The load generator ran on the same machine, so the times describe this laptop and not a production server.

Table: Load, crash and restore of the server {#tbl:load}

| Test | Result |
|---|---|
| 1,000 concurrent owners, target p95 ≤ 1 s | 0 errors in six runs; p95 0.09–0.79 s in five runs and 2.95 s in the run right after a restore |
| 900 events due while the backend and the database were killed three times, two runs | 0 events lost, 0 repeated state changes; 2 of 300 owners got one email twice in the second run |
| Time until the server answered after a crash | 7.0–12.3 s |
| Deleted database restored from an encrypted backup (2,200 owners) | 26 s; the same counts and the same checksum of the contents |

## 4.6. Comparison with the success criteria

Table @tbl:verdict compares the results with the criteria of the introduction.

Table: Results by success criteria {#tbl:verdict}

| Criterion | Result | Verdict |
|---|---|---|
| No false activation with honest trusted persons | 0 in the tests and in the simulation with *p* = 0 | Met in tests |
| No reading with fewer than *k* shares or with a copy of the database | 0 with *k* − 1 shares. The test string did not appear in the data that the core gives to the server; the scan of a full database and of the logs is not part of this state of the repository | Partly met |
| Timers survive a restart, at most 1 hour late | 0 of 900 events lost when the backend and the database were killed; holds in the model for any outage | Met in tests |
| No release caused by a failure of the channels | 0 in the tests of check-ins and waiting-period notices | Met in tests |
| Encryption and division of 10 MB in at most 3 s | 28 ms on the laptop | Met |
| Key derivation in at most 2 s | At most 648 ms on three phones, in the browser | Met in the browser; Mini App open |
| SUS of at least 70 | The sessions have not been held | Open |

## 4.7. Discussion

**What the confirmation by people gives.** The difference between the timer and the hybrid mechanism is large in every cell with an absence longer than the period of silence. Part of it comes simply from waiting longer. The control with the same waiting period shows that the persons themselves remove most of the remaining errors: 19.23% falls to 0.07%. The size of the effect depends on the assumed probability of a mistake and on independent persons. If they influence each other, the benefit becomes smaller.

**What the report changes.** The report removes the dependence on silence. Its benefit is the time: when relatives know about the death within a few days, the family receives the data after about 10 days and not after 40. Its price is also visible in Table @tbl:falserelease. For an absence of 14 days the earlier rule could not release anything, because 10 days of silence and 7 days of waiting are longer than 14 days. Now two mistaken persons are enough. For absences of 8 to 10 days the timer releases nothing, while the new rule can. The statement “the mechanism is never worse than the timer” therefore holds only for the start by silence. For long absences the rules do not differ.

We consider this price acceptable for three reasons. At least *k* persons have to be wrong. The owner is warned on every channel at the first report and has the whole waiting period to cancel. An owner who often travels without connection can choose a longer waiting period. The simulation assumes the worst case, an owner whom no message reaches and who cannot cancel.

**Comparison with existing systems.** The numbers must not be read as a comparison with the products in Chapter 1. Their mistakes in practice are not published. The timer in the simulation represents a class of solutions and not a certain service.

**Security.** The tests confirm the central promise for the honest server and for a thief of the shares. They do not cover a server that delivers changed code to the browser. The report makes the collusion of *k* persons easier, since they can start the process themselves. For *k* = 1 one person is enough to start the waiting period at any time; the interface recommends at least two.

## 4.8. Threats to validity

- *Assumptions of the simulation.* The probabilities of mistakes, the lengths of absences and the times of reaction are assumed. The persons are independent in the second model. The results show relations between rules and not frequencies in reality.
- *The model is not the code.* The formal model and the simulation were written by hand from the rules. An error in the Java code that they do not repeat would remain undetected. The integration tests reduce this risk.
- *One machine.* The load and the crash were tested on one laptop. The uptime over weeks and the loss of a machine were not tested.
- *Small samples.* Four devices and two persons in a manual session are not representative. Three interviews do not describe the population.
- *Emulated SMS.* The emulator uses Telegram, so a real failure of one channel with a working second one was tested only with test doubles.
- *An outage inside the tolerance.* An outage that ends less than one hour after an event is not noticed. In the extreme case the owner can lose the final hour of an answer window.
- *Selection of the primary scenario.* The scenario of the first simulation was chosen after exploratory results. The hypothesis has not yet been confirmed by the supervisor, so the test is exploratory.

## 4.9. Conclusions of Chapter 4

The activation mechanism behaves as specified in the tests and in the formal model. In the simulation it removes most of the false releases of a timer, and the report of a trusted person shortens the time to the release considerably at a small and measured price. The cryptographic operations are fast enough for inexpensive phones. The usability with participants, the measurements in the Mini App, the scan of the full database and the external security scan remain open.
