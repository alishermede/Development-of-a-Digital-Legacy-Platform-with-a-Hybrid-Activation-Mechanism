# DIP-30: TLA+ model of the activation process, properties S1-S4 (M14)

Checked on 24.12.2026 with TLC of the TLA+ tools 1.8.0, JDK 25, Windows 10, 4 workers, 700 MB heap. The model follows the backend at commit b419512 (branch `DIP-43-late-events`, the rules for late events of section 13.4). Model, script and the table "action - Java method": [`tests/formal/activation/`](../../../tests/formal/activation/README.md).

**Result.** All 71 checks gave the expected result.
- The model of the code satisfies S1, S2, S3 and S4, also when the server may stop at any moment and be down for any time.
- The first model followed `main` at 0ba42c6. There TLC found that an outage could end in a release without the required warnings: **S2 did not hold**. This was reproduced on the backend and fixed; the old rules are now a broken variant that fails on S2 (see "What the model found").
- Each of the 8 variants with a broken rule of the process fails on exactly the properties it should break, and without any one of the 4 rules for late events one property fails.
- Two limits remain: an outage that ends before an event is late is not seen (see "What is still not guaranteed").

This is a check of a model of the rules, not a proof about the Java code. See "Limits".

## What was modelled

One owner; the states of section 7.5 with the stored due event; an owner who answers, cancels or stays silent; messages that a channel accepts or not; the pause and the full restart of the waiting period; confirmations, withdrawals and an old confirmation of a cancelled episode; lost keys, persons with shares of only some capsules, new shares and new keys; the return to NOT_ARMED when too few persons can confirm; a server that stops at any moment. The due event is read before the owner lock and checked again after it, as in the code, so an answer or a cancellation can come in between.

An **episode** lasts from the first accepted check-in after the last answer or cancellation until the next answer, cancellation or release. The activation ID of the code changes only at a cancellation. That is enough: confirmations exist only after AWAITING_CONFIRMATION is reached, and from there only a cancellation leads back.

## Definitions

Observer variables record what really happened: `given` (able persons whose confirmation in this episode was not withdrawn), `full` (accepted check-ins in a row whose window ended without an answer), `waited` (waiting time since the owner was told of a full period, reset by every notice that no channel accepted), `stopped` (the owner answered or cancelled and no new escalation began), `flaws` (what an outage took away; `"short"`: a window shorter than FR-ACT-03 states; `"gap"`: a required notice was missing).

| | In words | In TLA+ |
|---|---|---|
| **S1 Quorum** | The waiting period and the release are reached only if, in the same episode, at least k different trusted persons who were able to confirm did so and did not withdraw before the waiting period began | `state \in {"WAITING_PERIOD", "RELEASED"} => Cardinality(given) >= K` |
| **S2 Warned waiting** | Release only after (a) three check-ins that a channel accepted stayed unanswered through their full windows, and (b) a full waiting period during which the owner was told at its start and at every required interval; time before a failed notice does not count | `S2a == Released => full = 3 /\ "short" \notin flaws`<br>`S2b == Released => waited >= Waiting /\ "gap" \notin flaws`<br>`S2 == S2a /\ S2b` |
| **S3 Owner's stop** | In ACTIVE and CHECK_IN_PENDING an answer, and in AWAITING_CONFIRMATION and WAITING_PERIOD a cancellation, is always possible while the server runs, and returns the process to ACTIVE. The stopped episode asks nobody and never releases. Only confirmations of the current episode count. Nobody is asked before new keys | `up /\ ~settled /\ AnswerAllowed => ENABLED OwnerAnswers`<br>`up /\ ~settled /\ CancelAllowed => ENABLED OwnerCancels`<br>`Asked => ~stopped`<br>`state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD"} => {p : conf[p] = "counted"} \subseteq given`<br>`Asked => ~oldKeys`<br>and the action properties `S3Effect`, `Final` |
| **S4 Progress** | If from some moment the owner is silent, channels accept messages, the server does not stop again, nobody loses a key or withdraws, and at that moment the process is armed, at least k persons are able to confirm and no new keys are owed, then RELEASED is reached | `(settled /\ state # "NOT_ARMED" /\ Enough /\ ~oldKeys) ~> Released` |

`Asked` means AWAITING_CONFIRMATION, WAITING_PERIOD or RELEASED. S1-S3 are safety properties, S4 is a liveness property.

**Fairness assumed for S4** (weak fairness): time passes; a stopped server starts again; the job reads a due event and processes it; every person who is able confirms in the end. Nothing is assumed about the owner, about failures, or about whether the quiet moment (`settled`) ever comes. No state constraint and no symmetry reduction is used.

S4 needs the condition on new keys. Without it TLC finds a counterexample (see "What is still not guaranteed").

Two more statements describe the rules for late events. `NoLateDecision`: trusted persons are not asked after a late end of the final window, and nothing is released after a late end of the waiting period. `TimeToCancel`: there is time between the last notice and the release.

## Mapping of the older name P1-P3

`git log --all -S"P1-P3" -- docs tests src` finds one commit, 59ebb27 (02.12.2026, DIP-32), which added the M14 row "State-machine properties P1-P3 and deliberately broken variants in TLA+/TLC". Commit b90176a (10.12.2026) changed that row to S1-S4, because P1-P3 are the respondent profiles of the interview guide. **No commit contains a definition of the properties P1-P3.** The only description is a sentence in the review of PR #35, which already calls the property S1.

| Earlier text | Now |
|---|---|
| Review of PR #35: "the hybrid releases no earlier than *k* confirmations and a full waiting period" | S1 (the confirmations) and S2 (the waiting period, extended by the check-ins and the notices) |
| P1, P2, P3 as names | No definition existed, so there is nothing to map one to one |
| - | S3 and S4 are new here |

## Results: the code

"On time": the server may stop and restart, but runs when an event becomes due. "Any outage": it may be down for any time. In both cases S1, S2, S3, S4, `NoLateDecision` and `TimeToCancel` hold. Every run searched the whole state space (0 states left on the queue).

| Server | Size | States generated | Distinct states | Depth | S1-S3, `NoLateDecision`, `TimeToCancel` | S4 |
|---|---|---|---|---|---|---|
| On time | k = 2 of 3 | 326,122 | 95,212 | 56 | hold, 2 s | holds, 9 s |
| On time | k = 1 of 2 | 65,543 | 21,018 | 50 | hold, 1 s | holds, 3 s |
| On time | k = 2 of 2 | 116,640 | 38,288 | 78 | hold, 1 s | holds, 3 s |
| On time | `week` | 914,272 | 261,894 | 101 | hold, 4 s | holds, 19 s |
| Any outage | k = 2 of 3 | 863,550 | 239,058 | 61 | hold, 3 s | holds, 17 s |
| Any outage | k = 1 of 2 | 182,011 | 55,096 | 55 | hold, 1 s | holds, 4 s |
| Any outage | k = 2 of 2 | 325,759 | 103,500 | 81 | hold, 1 s | holds, 8 s |
| Any outage | `week` | 2,005,074 | 561,380 | 105 | hold, 6 s | holds, 38 s |

With several workers the reported depth can differ by one between runs.

**Reachability.** TLC refutes each of these false statements, so the properties are not true only because nothing happens: never released; never paused; never resumed after a pause; never cancelled in the waiting period; never released in an episode after a cancellation; never stopped to NOT_ARMED for too few persons; never a stored confirmation that does not count; never a due event skipped because the state changed.

## What the model found

The first version of the model followed `main` at 0ba42c6. With a server that may be down when an event is due, TLC refuted S2. S1, S3 and S4 held, and so did a weaker S2: three accepted check-ins went unanswered and the full waiting time passed after an accepted notice (`S2Core`). The counterexamples are in [`tests/formal/activation/counterexamples/`](../../../tests/formal/activation/counterexamples/). Line numbers are those of 0ba42c6.

**1. A late server released without the required notices (S2b, FR-NOT-14).** `Release.notice` (`Release.java`, lines 110-145) started the period again only after a notice that no channel accepted. It did not check whether the notice itself was late:

1. The k-th confirmation starts the waiting period; the first notice is accepted. `waiting_ends_at` = day 7, WAITING_NOTICE is due on day 1.
2. The server stops and is down until day 8.
3. The job reads WAITING_NOTICE. `notice` keeps the old end (line 115), and because `now + 24 h` is not before the end, sets WAITING_END at day 7, which is past (lines 141-142).
4. The loop of `DueEvents.processDue` (line 40) reads WAITING_END in its next pass, and `Release.end` releases the capsules.

On the real backend (a temporary test with PostgreSQL): one notice at the start, 8 days without the job, one run of the job. The history showed the late notice, RELEASED and CAPSULE_AVAILABLE with the same time. The owner had no notice for 8 days and no time to cancel. The k confirmations were still needed. Counterexamples: `finding-1-missing-notice.txt`, `finding-1-no-time-to-cancel.txt`.

**2. A late check-in got a shorter answer window (S2a, FR-NOT-13).** `ActivationEngine.stepAfter` (lines 388-395) counted calendar days. On the real backend, a repeated check-in sent at 23:30 after an outage made the final one due at 10:00: 10.5 hours instead of 24. Counterexample: `finding-2-short-window.txt`.

**3. The final window could pass while the server was down.** The owner could not answer, and the trusted persons were asked right after the restart. This releases nothing by itself. It was found in the model and by reading the code. Counterexample: `finding-3-late-decision.txt`.

### What was changed

The change is in the branch `DIP-43-late-events` (section 13.4). An event is late when it is processed more than one hour of business time after its due time.

| Rule in the code | In the model | Without it TLC refutes |
|---|---|---|
| A late WAITING_NOTICE starts the full waiting period again after an accepted notice | `late-notice` | S2 |
| A late WAITING_END does the same instead of releasing | `late-end` | `NoLateDecision` |
| A check-in sent late in the day moves the next step to the next day | `late-step` | S2 |
| A late FINAL_EXPIRED sends the final check-in again | `late-final` | `NoLateDecision` |
| All four missing: the code before the change | `before-fix` | S2, `NoLateDecision`, `TimeToCancel`; S1, S3 and S4 hold |

For every rule there is at least one backend test that failed on the old code and passes on the new one; see [the verification of DIP-43](../dip43/activation.md).

## What is still not guaranteed

**An outage that ends before the event is late is not seen.** The rules look at the delay of an event, not at the outage. TLC finds two cases:
- *Final window* (`limit-final-window-unheard.txt`): the final check-in goes out at 10:00, the server stops at 10:01 and is back at 11:55. FINAL_EXPIRED is 55 minutes late, inside the tolerance of one hour, so the trusted persons are asked although the owner had one minute to answer. The tolerance is as long as the window itself. Nothing is released, and the owner can cancel for the whole waiting period.
- *Last day* (`limit-last-day-unheard.txt`): the server stops right after the last notice and is back when the period ends. The capsules are released, although the owner could not cancel after that notice. In the days before, the owner had the notices and could cancel, unless the server was down between those notices too.

Closing them needs a record of when the server ran, for example the time of the last run of the job.

**After a cancellation without new keys there is no release (by design).** If the owner cancels and then stays silent for ever before the client has made new capsule keys, the process stays in CHECK_IN_PENDING. FR-CRY-18 and S3 require this. It is a limit of availability (`limit-no-progress-without-keys.txt`).

## Broken variants

Each variant changes one rule of the process. Every property was checked on its own, size k = 2 of 3, server on time. The variants of the rules for late events are in the table above. "Fails" means that TLC found a counterexample.

| # | Broken rule | S1 | S2 | S3 | S4 |
|---|---|---|---|---|---|
| 1 | The quorum is k - 1 | **fails** | holds | holds | holds |
| 2 | Confirmations of the cancelled episode are kept and count | **fails** | holds | **fails** | holds |
| 3 | A check-in that no channel accepted counts as sent | holds | **fails** | holds | holds |
| 4 | The waiting period does not pause after a failed notice | holds | **fails** | holds | holds |
| 5 | The release does not check that the event is still valid, so it ignores a cancellation that came in between | holds | holds | **fails** | holds |
| 6 | A restart loses the due event | holds | holds | holds | **fails** |
| 7 | Timer baseline of section 9.3: no confirmations, no waiting period | **fails** | **fails** | holds | holds |
| 8 | A confirmation with an old activation ID is accepted | **fails** | holds | **fails** | holds |

Variant 5 in short (`broken-5-stale-timer-S3.txt`): the job reads WAITING_END; the owner cancels; the job releases. The code prevents it with the second check under the owner lock in `ActivationEngine.process`.

## Limits

- **A model of the rules, not of the Java code.** The model was written by hand from the code. A mistake in the Java code that the model does not repeat is not found. Tests and scenarios E1-E11 check the code itself.
- **Small constants.** At most 3 persons, periods of a few time units (the `week` size has 7-day periods in half-days). TLC checks exactly these sizes; it does not prove other values of n, k and the periods.
- **Rounded time.** One hour is one unit of a third or half of a day. A delay shorter than one unit is not seen; it stands for the tolerance of one hour.
- **Cryptography is assumed to work.** A confirmation comes from the person, and the server follows its rules. S1 is no protection against k persons who collude (E5) or a server under an attacker's control.
- **"Accepted" is not "read".** S2 speaks about messages that a channel accepted. An owner whom the messages do not reach is not protected by it.
- One owner, one capsule in effect, no recipients: the README of the model lists everything that is left out.
