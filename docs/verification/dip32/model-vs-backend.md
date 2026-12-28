# DIP-49: do the models and the backend agree?

Date: 29.12.2026. The Monte Carlo results of [DIP-32](summary.md), [DIP-48](delays.md) and [DIP-54](../dip54/report-path.md) come from models that share no code with the platform. This check runs 20 scenarios of those models through the real activation of the backend and compares the times.

**Result: in all 20 scenarios the backend reaches every compared state exactly when the model does, to the millisecond.** Compared are the time at which the trusted persons are asked, the start of the waiting period, the release, the time at which the capsule can be opened, and the last state.

## Method

1. [`scenarios.cjs`](../../../tests/simulation/dip49/scenarios.cjs) chooses policies and worlds and takes every expected time from the models: `timeline` (DIP-48) for a death, `evaluate` (DIP-32) for a living owner who comes back, `release` (DIP-54) for a report. It writes [`scenarios-for-backend.json`](../../../tests/simulation/dip49/scenarios-for-backend.json).
2. [`ModelScenariosTests`](../../../src/backend/src/test/java/kz/dlp/activation/ModelScenariosTests.java) creates an owner with these settings, real keys and an encrypted capsule, and plays the events through the HTTP API on PostgreSQL. A manual clock moves from event to event; the Quartz thread is off.
3. Agreed before the run:
   - **Time.** Whole milliseconds from the last answer, which is at the check-in time (10:00, Asia/Almaty). Random times of the models are rounded to milliseconds before the model computes the result.
   - **Order of simultaneous events.** The owner first, then the due events of the activation, then the trusted persons. This is the rule of the model: at equal times the cancellation wins.
   - **Horizon.** A death: 180 days from the death, or one day after the capsule can be opened if that is later. A living owner: 60 days after the return. A report: one day after the release.
   - **Tolerance.** None.

D01 to D08, D11 and D12 use random worlds of the models (seed 20261229 plus the number of the scenario), D06 to D08 the first world with the wanted property. The others are written by hand for the boundaries.

## Scenarios and measured times

Settings: n, k, check-in interval, waiting period, capsule delay in days. Times are measured on the backend and count from the last answer.

| ID | Settings | Case | Persons asked | Waiting period from | Released | Capsule can be opened |
|---|---|---|---|---|---|---|
| D01 | 3, 2, 30, 7, 0 | Default settings, everybody confirms | day 33 + 1:00 | day 34 + 13:06 | day 41 + 13:06 | same |
| D02 | 1, 1, 7, 1, 0 | One trusted person, the shortest waiting period | day 10 + 1:00 | day 10 + 23:16 | day 11 + 23:16 | same |
| D03 | 5, 3, 7, 7, 30 | The capsule opens 30 days after the release | day 10 + 1:00 | day 11 + 1:11 | day 18 + 1:11 | day 48 + 1:11 |
| D04 | 5, 5, 30, 30, 0 | All five must confirm | day 33 + 1:00 | day 34 + 2:04 | day 64 + 2:04 | same |
| D05 | 3, 2, 90, 30, 180 | Long interval, the capsule opens 180 days after the release | day 93 + 1:00 | day 94 + 11:56 | day 124 + 11:56 | day 304 + 11:56 |
| D06 | 3, 2, 30, 7, 0 | The second confirmation takes more than two days | day 33 + 1:00 | day 36 + 15:45 | day 43 + 15:45 | same |
| D07 | 3, 2, 30, 7, 0 | One person withholds, the other two confirm | day 33 + 1:00 | day 37 + 22:48 | day 44 + 22:48 | same |
| D08 | 3, 2, 7, 7, 0 | Only one of three confirms | day 10 + 1:00 | never | never | never |
| D09 | 3, 2, 7, 7, 0 | Both confirm at the very moment the answer window ends | day 10 + 1:00 | day 10 + 1:00 | day 17 + 1:00 | same |
| D10 | 3, 2, 7, 7, 0 | The second and the third confirm at the same millisecond | day 10 + 1:00 | day 11 + 7:00 | day 18 + 7:00 | same |
| D11 | 1, 1, 1, 1, 0 | The smallest settings | day 4 + 1:00 | day 5 + 21:45 | day 6 + 21:45 | same |
| D12 | 5, 5, 180, 60, 365 | The largest settings | day 183 + 1:00 | day 184 + 22:32 | day 244 + 22:32 | day 609 + 22:32 |
| A01 | 3, 2, 7, 7, 0 | Back before the second confirmation | day 10 + 1:00 | never | never | never |
| A02 | 3, 2, 7, 7, 0 | Back in the middle of the waiting period | day 10 + 1:00 | day 11 + 17:00 | never | never |
| A03 | 3, 2, 7, 7, 0 | Back 1 ms before the end of the waiting period | day 10 + 1:00 | day 11 + 17:00 | never | never |
| A04 | 3, 2, 7, 7, 0 | Back exactly at its end: the cancellation wins | day 10 + 1:00 | day 11 + 17:00 | never | never |
| A05 | 3, 2, 7, 7, 0 | Back 1 ms after its end: false release | day 10 + 1:00 | day 11 + 17:00 | day 18 + 17:00 | same |
| A06 | 3, 2, 7, 7, 0 | Back exactly at the end of the final answer window: the answer wins | never | never | never | never |
| R01 | 3, 2, 7, 7, 0 | Two persons act before the first missed check-in | day 2 + 6:00 | day 3 + 12:00 | day 10 + 12:00 | same |
| R02 | 3, 2, 7, 7, 0 | The second person acts after silence alone would have asked | day 5 | day 12 + 18:00 | day 19 + 18:00 | same |

In A01 to A04 and A06 the owner is ACTIVE after the return, and nothing is released within the next 60 days.

## What the comparison showed

- **The capsule delay starts at the end of the waiting period.** The report of DIP-48 left this open; the backend does the same (D03, D05, D12).
- **Confirmations after the k-th.** The model ignores them; the backend refuses them with 409 `NOT_AWAITING_CONFIRMATION`, as the contract says. The release does not depend on them.
- **The test notices a difference of 1 ms.** With three expected times changed by one millisecond, exactly those three scenarios failed.
- No error was found in the models or in the backend.

## Limits

- The agreement is shown for these 20 scenarios, not for every setting. It covers the smallest and largest settings, the boundaries and one random world each for the usual ones.
- It confirms the arithmetic of the models, not their assumptions: how often people err or how fast they answer is still assumed.
- The models assume that every message arrives and that the server always runs. Outages are tested separately (E8, E10, E11 in [the evaluation scenarios](../dip43/evaluation-scenarios.md)).
- The time at which the job runs is not measured here. With the real scheduler an event is processed by the next run of the job, and the job runs every second.

## Run it

```sh
node --test tests/simulation/dip49/
cd src/backend && ./mvnw test -Dtest=ModelScenariosTests
```

Both run in CI. The first also fails when a model changes and the stored scenarios were not generated again (`node tests/simulation/dip49/scenarios.cjs`).
