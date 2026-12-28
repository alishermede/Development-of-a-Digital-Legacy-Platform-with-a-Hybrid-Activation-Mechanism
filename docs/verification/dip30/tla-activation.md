# DIP-30: TLA+ model of the activation process, properties S1-S5 (M14)

**Update of 26.12.2026 (DIP-54).** A trusted person can report the event without unanswered check-ins (FR-ACT-17). The model has the new action `PersonReports`, the due event `REPORT_EXPIRED` and the restart of its time after the last withdrawal; S2 names the report as the second way to start; S5 and the broken variants 11 to 13 are new. All checks were run again on Linux with 2 workers: all 123 give the result listed in the script. In the first run two results differed from the list written before it: variant 5 now breaks S1 and S2 too, because a stale timer can release in a new episode that a report has begun. The list was corrected after the counterexamples were read. The section "What the model found" describes the state before the report existed.

First checked on 24.12.2026 with TLC of the TLA+ tools 1.8.0 (the build before the release of 24.12.2026; since 28.12.2026 the script and CI use version 1.7.4, because the published file of 1.8.0 was replaced twice; results and numbers of states are the same, only some liveness counterexamples take another path), JDK 25, Windows 10, 4 workers, 700 MB heap. The model follows the backend at commit 6e9a822 (pull request #87, the rules for late events of section 13.4). Model, script and the table "action - Java method": [`tests/formal/activation/`](../../../tests/formal/activation/README.md).

**Result.** All 123 checks gave the expected result.
- The model of the code satisfies S1 to S5, also when the server may stop at any moment and be down for any time. **S2 is about messages that a channel accepted, not about whether the server was up to take an answer.** An outage that ends at most one hour after the next event is not noticed: the owner can lose the final hour, the last day and, in the extreme, every window (see "What is still not guaranteed").
- The first model followed `main` at 0ba42c6. There TLC found that an outage could end in a release without the required warnings: **S2 did not hold**. This was reproduced on the backend and fixed; the old rules are now a broken variant that fails on S2 (see "What the model found").
- Each of the 13 variants with a broken rule of the process fails on exactly the properties it should break, and without any one of the 5 rules for late events one property fails.
- The review of the model found a second fault of the backend: one event that always failed stopped the events of all owners. It is fixed too.

This is a check of a model of the rules, not a proof about the Java code. See "Limits".

## What was modelled

One owner; the states of section 7.5 with the stored due event; an owner who answers, cancels or stays silent; messages that a channel accepts or not; the pause and the full restart of the waiting period; confirmations, withdrawals and an old confirmation of a cancelled episode; reports of trusted persons and their end after 24 hours; lost keys of trusted persons and of the recipients, persons with shares of only some capsules, new shares and new keys; the return to NOT_ARMED when too few persons can confirm; a server that stops at any moment. The due event is read before the owner lock and checked again after it, as in the code, so an answer or a cancellation can come in between.

An **episode** lasts from the first accepted check-in or the report of a trusted person after the last answer, cancellation or ended report until the next answer, cancellation, end of a report or release. The activation ID of the code changes only at a cancellation. That is enough: confirmations exist only after AWAITING_CONFIRMATION is reached, and from there only a cancellation leads back.

## Definitions

Observer variables record what really happened: `given` (able persons whose confirmation in this episode was not withdrawn), `full` (accepted check-ins in a row whose window ended without an answer), `waited` (waiting time since the owner was told of a full period, reset by every notice that no channel accepted), `reported` (a trusted person reported the event in this episode), `stopped` (the owner answered or cancelled, or a report ended, and no new escalation began), `flaws` (what an outage took away; `"short"`: a window shorter than FR-ACT-03 states by an hour or more; `"gap"`: a required notice was missing).

| | In words | In TLA+ |
|---|---|---|
| **S1 Quorum** | The waiting period and the release are reached only if, in the same episode, at least k different trusted persons who were able to confirm did so and did not withdraw before the waiting period began | `state \in {"WAITING_PERIOD", "RELEASED"} => Cardinality(given) >= K` |
| **S2 Warned waiting** | Release only after (a) the report of a trusted person, or three check-ins that a channel accepted and that stayed unanswered through their full windows (up to one hour less, see "Rounded time"), and (b) a full waiting period during which the owner was told at its start and at every required interval; time before a failed notice does not count. S2 does not promise that the server was up to take an answer | `S2a == Released => reported \/ (full = 3 /\ "short" \notin flaws)`<br>`S2b == Released => waited >= Waiting /\ "gap" \notin flaws`<br>`S2 == S2a /\ S2b` |
| **S3 Owner's stop** | In ACTIVE and CHECK_IN_PENDING an answer, and in AWAITING_CONFIRMATION and WAITING_PERIOD a cancellation, is always possible while the server runs, and returns the process to ACTIVE. The stopped episode asks nobody and never releases. Only confirmations of the current episode count. Nobody is asked before new keys | `up /\ ~settled /\ AnswerAllowed => ENABLED OwnerAnswers`<br>`up /\ ~settled /\ CancelAllowed => ENABLED OwnerCancels`<br>`Asked => ~stopped`<br>`state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD"} => {p : conf[p] = "counted"} \subseteq given`<br>`Asked => ~oldKeys`<br>and the action properties `S3Effect`, `Final` |
| **S4 Progress** | If from some moment the owner is silent, channels accept messages, the server does not stop again, nobody loses a key or withdraws, and at that moment the process is armed, at least k persons are able to confirm, a recipient has a VERIFIED key and no new keys are owed, then the process reaches RELEASED | `(settled /\ state # "NOT_ARMED" /\ Enough /\ ~oldKeys /\ recipient) ~> Released` |
| **S5 Report without support** | A report that nobody confirms does not stay: the process leaves AWAITING_CONFIRMATION, whatever the trusted persons do | `(settled /\ Unsupported) ~> ~Unsupported`, where `Unsupported` means AWAITING_CONFIRMATION, started by a report, without a stored confirmation |

`Asked` means AWAITING_CONFIRMATION, WAITING_PERIOD or RELEASED. S1-S3 are safety properties, S4 and S5 are liveness properties.

**Fairness assumed for S4**: time passes; a stopped server starts again; the job reads a due event and processes it (weak fairness); every person who is able and is asked again and again confirms in the end (strong fairness, because a report that nobody confirms ends and the chance to confirm goes with it). S5 assumes nothing about the persons. Nothing is assumed about the owner, about failures, or about whether the quiet moment (`settled`) ever comes. No state constraint and no symmetry reduction is used.

The last assumption hides one thing: the backend asks each trusted person only once. If neither Telegram nor SMS accepts that message, the person is not told, also when the channels work a minute later. The delivery retries of DIP-27 are to close this. The assumption that the job processes a due event also needs the events of other owners not to block it; commit 59d29d9 makes this true (see "What the model found").

S4 needs the conditions on new keys and on the recipient. Without either one TLC finds a counterexample (see "What is still not guaranteed"). S4 is about the state RELEASED: which recipient gets which capsule is not modelled.

Three more statements describe the rules for late events. `FinalAtCheckInTime`: the final check-in goes out only at the check-in time, and the late end of its window sends nothing, so the button and link that the owner has still answer until then. `NoLateDecision`: trusted persons are not asked after a late end of the final window, and nothing is released after a late end of the waiting period. `TimeToCancel`: there is time between the last notice and the release.

## Mapping of the older name P1-P3

`git log --all -S"P1-P3" -- docs tests src` found, before this report, one commit, 59ebb27 (02.12.2026, DIP-32), which added the M14 row "State-machine properties P1-P3 and deliberately broken variants in TLA+/TLC". Commit b90176a (10.12.2026) changed that row to S1-S4, because P1-P3 are the respondent profiles of the interview guide. **No commit contains a definition of the properties P1-P3.** The only description is a sentence in the review of PR #35, which already calls the property S1.

| Earlier text | Now |
|---|---|
| Review of PR #35: "the hybrid releases no earlier than *k* confirmations and a full waiting period" | S1 (the confirmations) and S2 (the waiting period, extended by the check-ins and the notices) |
| P1, P2, P3 as names | No definition existed, so there is nothing to map one to one |
| - | S3 and S4 are new here |

## Results: the code

"On time": the server may stop and restart, but runs when an event becomes due. "Any outage": it may be down for any time. In both cases S1 to S5, `NoLateDecision`, `TimeToCancel` and `FinalAtCheckInTime` hold. Every run searched the whole state space (0 states left on the queue).

| Server | Size | States generated | Distinct states | Depth | S1-S3, `NoLateDecision`, `TimeToCancel`, `FinalAtCheckInTime` | S4 | S5 |
|---|---|---|---|---|---|---|---|
| On time | k = 2 of 3 | 951,820 | 248,224 | 42 | hold, 6 s | holds, 29 s | holds, 14 s |
| On time | k = 1 of 2 | 186,944 | 54,388 | 36 | hold, 2 s | holds, 9 s | holds, 6 s |
| On time | k = 2 of 2 | 340,279 | 101,028 | 57 | hold, 3 s | holds, 10 s | holds, 8 s |
| On time | `week` | 2,700,313 | 701,740 | 78 | hold, 13 s | holds, 1 min | holds, 45 s |
| Any outage | k = 2 of 3 | 2,343,254 | 571,528 | 48 | hold, 17 s | holds, 1 min | holds, 29 s |
| Any outage | k = 1 of 2 | 470,045 | 127,508 | 42 | hold, 3 s | holds, 13 s | holds, 8 s |
| Any outage | k = 2 of 2 | 831,379 | 234,672 | 63 | hold, 5 s | holds, 19 s | holds, 16 s |
| Any outage | `week` | 5,829,899 | 1,474,156 | 85 | hold, 42 s | holds, 3 min | holds, 1 min |

With several workers the reported depth can differ by one between runs.

**Reachability.** TLC refutes each of these false statements, so the properties are not true only because nothing happens: never released; never paused; never resumed after a pause; never cancelled in the waiting period; never released in an episode after a cancellation; never stopped to NOT_ARMED for too few persons; never a stored confirmation that does not count; never a due event skipped because the state changed; never released after a report; never released after silence; never a report that ended, in ACTIVE or in NOT_ARMED.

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

### What was changed for findings 1 to 3

The change is in pull request #87 (section 13.4). An event is late when it is processed more than one hour of business time after its due time.

| Rule in the code | In the model | Without it TLC refutes |
|---|---|---|
| A late WAITING_NOTICE starts the full waiting period again after an accepted notice | `late-notice` | S2 |
| A late WAITING_END does the same instead of releasing | `late-end` | `NoLateDecision` |
| A check-in sent late in the day moves the next step to the next day | `late-step` | S2 |
| A late FINAL_EXPIRED does not ask the trusted persons; the final check-in goes out again | `late-final` | `NoLateDecision` |
| A late final check-in, first or repeated, waits for the next check-in time | `late-night` | `FinalAtCheckInTime` |
| All five missing: the code before the change | `before-fix` | S2, `NoLateDecision`, `TimeToCancel`; S1, S3 and S4 hold |

The last rule was added after a review: the first version of the change sent the final check-in at once, for example at 03:00, and its new token refused an answer that Telegram had kept for the bot during the outage. For every rule there is at least one backend test that failed on the code without it; see [the verification of DIP-43](../dip43/activation.md).

### 4. One failing event stopped the events of all owners

The model has one owner. Its first README gave the reason that the rows of different owners are independent. The review of the model checked this against the code, and it was not true: `DueEvents.processDue` ended a run at the first exception, and the next run read the same event first again. An event of one owner that always fails would have stopped the check-ins, notices and releases of every other owner. S1 to S3 were not affected; S4 was, for all owners. No such event is known; a test with a broken time zone in the database showed the effect. Commit 59d29d9 leaves out only the owner of the failed event, and only for that run. This was found by the formal work, but not by TLC: the model could not show it.

## What is still not guaranteed

**An outage that ends before the event is late is not seen by the modelled rules.** Since 29.12.2026 the backend covers it with a heartbeat, which the model does not contain; see below. The modelled rules look at the delay of an event, not at the outage. S1, S2 and S3 hold in all these cases. Examples that TLC finds:
- *Final window* (`limit-final-window-unheard.txt`): the final check-in goes out at 10:00, the server stops at 10:01 and is back at 11:55. FINAL_EXPIRED is 55 minutes late, inside the tolerance of one hour, so the trusted persons are asked although the owner had one minute to answer. The tolerance is as long as the window itself. The owner can still cancel in the waiting period, if the server runs then.
- *Last day* (`limit-last-day-unheard.txt`): the server stops right after the last notice and is back when the period ends. The capsules are released, although the owner could not cancel after that notice.
- *Every window* (`limit-no-time-to-act.txt`): the server runs only at the moments of the events. The owner gets every check-in and every notice, but has no time to answer or cancel from the first check-in to the release. With a waiting period of 7 days (`limit-week-no-time-to-cancel.txt`) the server is up only for the notices and the end. With a period of one day a single outage is enough: the first notice and the end are its only events.

A server that runs but cannot be reached from outside is not late at all. The model does not contain this case.

The remedy for the outages is a heartbeat, implemented on 29.12.2026 (section 13.4): the job stores the time of its last run, and the time of an outage longer than 60 seconds is given back to the final window, the window of a report and the waiting period. It is checked by backend tests (`UptimeTests`), among them the cases *Final window* and a waiting period of one day. **It is not checked by TLC:** the model and its results above describe the backend without it. The heartbeat only moves the end of an open window to a later time.

**After a cancellation without new keys there is no release (by design).** If the owner cancels and then stays silent for ever before the client has made new capsule keys, the process stays in CHECK_IN_PENDING. FR-CRY-18 and S3 require this. It is a limit of availability (`limit-no-progress-without-keys.txt`).

**Without a recipient who has a VERIFIED key there is no release** (`limit-no-recipient-key.txt`). `Confirmations.task` answers 404 when no recipient of the person's capsules has a VERIFIED key, so nobody can confirm. If the only recipient loses the key after the arming and the owner stays silent, the process stays in AWAITING_CONFIRMATION: only the owner can verify a new key, and not during an activation. This was found by reading the code and with the model; it was not run on the backend.

**A report every day without a confirmation in time can hold up the release** (`limit-report-every-day.txt`). Each report interrupts the check-ins, and if nobody confirms within 24 hours, they start again. If a trusted person repeats this for ever and all others are always too late, a silent owner's data is not released. One confirmation in time, also of the person who reports, ends the loop, because a report with a confirmation does not expire. S4 excludes this case by its fairness assumption.

## Broken variants

Each variant changes one rule of the process. Every property was checked on its own, size k = 2 of 3, server on time. The variants of the rules for late events are in the table above. "Fails" means that TLC found a counterexample.

| # | Broken rule | S1 | S2 | S3 | S4 | S5 |
|---|---|---|---|---|---|---|
| 1 | The quorum is k - 1 | **fails** | holds | holds | holds | holds |
| 2 | Confirmations of the cancelled episode are kept and count | **fails** | holds | **fails** | holds | holds |
| 3 | A check-in that no channel accepted counts as sent | holds | **fails** | holds | holds | holds |
| 4 | The waiting period does not pause after a failed notice | holds | **fails** | holds | holds | holds |
| 5 | The release does not check that the event is still valid, so it ignores a cancellation that came in between | **fails** | **fails** | **fails** | holds | holds |
| 6 | A restart loses the due event | holds | holds | holds | **fails** | **fails** |
| 7 | Timer baseline of section 9.3: no confirmations, no waiting period | **fails** | **fails** | holds | holds | holds |
| 8 | A confirmation with an old activation ID is accepted | **fails** | holds | **fails** | holds | holds |
| 9 | The trusted persons are asked although new keys are owed after a cancellation | holds | holds | **fails** | holds | holds |
| 10 | The owner cannot cancel while the waiting period is paused | holds | holds | **fails** | holds | holds |
| 11 | The report counts as a confirmation | **fails** | holds | **fails** | holds | holds |
| 12 | A report without a confirmation never ends | holds | holds | holds | holds | **fails** |
| 13 | A report is accepted although new keys are owed after a cancellation | holds | holds | **fails** | holds | holds |

Variant 5 in short (`broken-5-stale-timer-S3.txt`): the job reads WAITING_END; the owner cancels; the job releases. The code prevents it with the second check under the owner lock in `ActivationEngine.process`.

## Limits

- **A model of the rules, not of the Java code.** The model was written by hand from the code. A mistake in the Java code that the model does not repeat is not found. Tests and scenarios E1-E11 check the code itself.
- **Small constants.** At most 3 persons, periods of a few time units (the `week` size has 7-day periods in half-days). TLC checks exactly these sizes; it does not prove other values of n, k and the periods.
- **Rounded time.** One hour is one unit of a third or half of a day. A delay shorter than one unit is not seen; it stands for the tolerance of one hour. For the same reason a check-in window can be up to one hour shorter in the code: a check-in sent at 11:00 is followed by the next one 47 hours later, not 48.
- **Cryptography is assumed to work.** A confirmation comes from the person, and the server follows its rules. S1 is no protection against k persons who collude (E5) or a server under an attacker's control.
- **"Accepted" is not "read".** S2 speaks about messages that a channel accepted. An owner whom the messages do not reach is not protected by it.
- **S3 checks the rule, not the access.** An answer or a cancellation is possible in the model whenever its guard allows it. In the code the owner also needs a session, and for a cancellation the master password; ten failed logins a minute close the login for that minute.
- One owner, one capsule in effect, only one fact about the recipients: the README of the model lists everything that is left out.
