# TLA+ model of the activation process (DIP-30, M14)

`Activation.tla` models the activation process of one owner as the backend implements it. TLC, the TLA+ model checker, visits every state of the model and checks the properties S1-S5. The definitions, results and findings are in the [report](../../../docs/verification/dip30/tla-activation.md).

## Run

```bash
bash tests/formal/activation/run.sh            # every check, about 30 minutes with 2 workers
bash tests/formal/activation/run.sh code-2-of-3 # only the checks whose name contains the text
bash tests/formal/activation/run.sh --save     # also rewrites counterexamples/
```

It needs Java 11 or later and `curl`. The script downloads the TLA+ tools 1.7.4 into `.tools/` (ignored by Git) and checks their SHA-256. Version 1.8.0 is not used, because its published file is replaced from time to time and then no longer has the checked hash. TLC runs with 4 workers and a 700 MB heap; `TLA_WORKERS` and `TLA_HEAP` change this. Logs and generated configurations are in `.out/`.

The exit code is 0 only if every check gave the expected result: the code passes, and every reachability statement, limit and broken variant gives the result listed in the script. An unexpected result is marked with `!`. CI runs the script in `.github/workflows/formal.yml` when this folder or a backend class that the model follows changes.

| File | Content |
|---|---|
| `Activation.tla` | The model, the observer variables and the properties |
| `sizes/*.cfg` | Constants: `2-of-3` (main), `1-of-2`, `2-of-2`, `week` (7-day check-in interval and 7-day waiting period in half-days) |
| `run.sh` | The list of checks with their expected results |
| `counterexamples/` | One shortest counterexample per expected failure of a finding, a limit or a broken variant (liveness counterexamples are not always the shortest). A line shows the action and only the values that changed |

## Actions and code

All classes are in `src/backend/src/main/java/kz/dlp/activation/` unless a module is named.

| Model action | Code |
|---|---|
| `OwnerArms` | `ActivationEngine.arm`, `Readiness.issues` |
| `OwnerAnswers` | `ActivationEngine.checkIn`, `answerByLink`, `answerByTelegram`, `answer` |
| `OwnerCancels` | `ActivationEngine.cancel`, `Confirmations.cancelled`, `ReleaseStore.deleteConfirmations`, `saveRekeyBaseline` |
| `OwnerCommitsShares` | `Capsules.commit` (module `capsules`), `ActivationPhase.requireChangesAllowed`, `requireNoRekey`; before it `PersonKeys.replace` and `Persons.verifyKey` (module `trust`) |
| `PersonReports` | `ActivationEngine.report`, `Confirmations.reporter`, `Readiness.canConfirm` (FR-ACT-17) |
| `PersonConfirms` | `Confirmations.submit`, `task` (404 without a recipient who has a VERIFIED key), `Readiness.canConfirm`, `ReleaseStore.confirm`, `count`, `Release.startWaiting` |
| `PersonSendsStaleConfirmation` | `Confirmations.submit`, the check `STALE_ACTIVATION` |
| `PersonWithdraws` | `Confirmations.withdraw`; the last withdrawal of a reported episode starts the 24 hours of the report again |
| `PersonLosesKey`, `RecipientLosesKey` | `PersonKeys.reportLost` (module `trust`) |
| `TrustChangedStops` | `ActivationEngine.trustChanged`, `stop` |
| `PicksDueEvent` | `DueEvents.processDue`, `ActivationStore.nextDue`: the read before the owner lock |
| `ProcessesDueEvent` | `ActivationEngine.process` under the owner lock, with `send`, `finalAtNextCheckInTime`, `awaitConfirmation`, `reportExpired`, `stop`, `Release.notice`, `Release.end`, `Release.release` |
| `ServerStops`, `ServerStarts` | The process ends and starts; the rows stay (ADR 0006) |
| `Tick` | One time unit passes |
| `Settles` | Not code: the moment after which the premise of S4 holds |

`StepAfter`, `NextStep` and `RetryAt` are `ActivationEngine.stepAfter`, `nextStep` and `retryAt`; `Notify` is `Release.notice`. The state CANCELLED is not a value of `state`: as in the code, it is only recorded, and the same transaction returns to ACTIVE.

The variables `open`, `sinceSent`, `full`, `reported`, `given`, `waited`, `sinceTold`, `stopped` and `flaws` belong to an observer. The rules never read them, so they cannot change the behaviour.

## What is left out, and why

| Left out | Reason |
|---|---|
| Cryptography: signatures, `issuedAt`, sealed shares | S1-S4 are about the order of events. A forged confirmation is outside the model |
| Several capsules and recipients, release delays | One process per owner (FR-ACT-14). What several capsules change for the quorum is kept as the `partial` person, whose confirmation is stored but does not count. Which recipient gets which share is not modelled, only whether at least one recipient has a VERIFIED key |
| Several owners | Rows of different owners are independent. For S4 this is true since commit 59d29d9: before it, one event that always failed stopped the events of all owners |
| The request to the trusted persons | S4 assumes that every able person confirms in the end. The backend asks only once: if neither Telegram nor SMS accepts the message, the person is not told. DIP-27 is to close this |
| Deletion of the account | Ends the process in every state and deletes its row |
| Changes of k, of the interval and of the waiting period | Refused during an activation (`requireChangesAllowed`) |
| Removed and declined persons | For the quorum the same as a lost key |
| Activation IDs | The code only compares them with the current one. The model keeps "current" and "of a cancelled episode" |
| HTTP, sessions, rate limits, the check of the master password | They decide who may act, not what the action does |
| Separate channels | Only "at least one channel accepted the message" matters to the rules. The result of every sending is free |
| `delivery_fault` | Shown to the owner, read by no rule. The effect of the fault (retry, pause) is modelled |
| A message sent just before the server stops and rolls back | The message is repeated after the restart. The observer counts only committed sendings |
| Failures of the database or of one event | They look like a stopped server: the event stays and is tried again |
| `/dev/clock`, the owner's test clock and the demo minimum window | Demo profile only |

The check-in after an ended report is due at its old time, or at the next check-in time if that has passed. The model does not store the time of the last answer and allows every day of the interval instead, which includes the behaviour of the code.

## Time

Time is discrete and timers are countdowns, so a behaviour may be infinitely long while the state space is finite. No state constraint and no symmetry reduction is used. A running server handles a due event before the next time unit begins (the job runs every second). A day has 2 or 3 units, so one hour is rounded up to one unit. An event that is overdue by a unit is late (`LateEvents`); a shorter delay is inside the tolerance and not visible in the model.

The model follows the backend at commit 6e9a822 (pull request #87) and the report of a trusted person of DIP-54.

When the backend rules change, change the model first in the same way, run the script, and only then trust the result: nothing compares the model with the Java code automatically.
