# DIP-30: TLA+ model of the activation process, properties S1-S4 (M14)

Checked on 23.12.2026 with TLC of the TLA+ tools 1.8.0, JDK 25, Windows 10, 4 workers, 700 MB heap. The model describes the backend of `main` at 0ba42c6. Model, script and the table "action - Java method": [`tests/formal/activation/`](../../../tests/formal/activation/README.md).

**Result.** All 63 checks gave the expected result.
- While the server handles each event on time (restarts included), the model of the code satisfies S1, S2, S3 and S4.
- When the server is down at the time of an event, S1, S3 and S4 still hold, but **S2 does not**: the capsules can be released after a waiting period in which the owner was told only at its start (finding 1). A check-in window can also be shorter than required (finding 2). Both were reproduced on the Java code.
- Each of the 8 broken variants fails on exactly the properties it should break.

This is a check of a model of the rules, not a proof about the Java code. See "Limits".

## What was modelled

One owner; the states of section 7.5 with the stored due event; an owner who answers, cancels or stays silent; messages that a channel accepts or not; the pause and the full restart of the waiting period; confirmations, withdrawals and an old confirmation of a cancelled episode; lost keys, persons with shares of only some capsules, new shares and new keys; the return to NOT_ARMED when too few persons can confirm; a server that stops at any moment. The due event is read before the owner lock and checked again after it, as in the code, so an answer or a cancellation can come in between.

An **episode** lasts from the first accepted check-in after the last answer or cancellation until the next answer, cancellation or release. The activation ID of the code changes only at a cancellation. That is enough: confirmations exist only after AWAITING_CONFIRMATION is reached, and from there only a cancellation leads back.

## Definitions

Observer variables record what really happened: `given` (able persons whose confirmation in this episode was not withdrawn), `full` (accepted check-ins in a row whose window ended without an answer), `waited` (waiting time since the owner was told of a full period, reset by every notice that no channel accepted), `stopped` (the owner answered or cancelled and no new escalation began), `flaws` (`"short"`: a window shorter than FR-ACT-03 states; `"gap"`: a required notice was missing).

| | In words | In TLA+ |
|---|---|---|
| **S1 Quorum** | The waiting period and the release are reached only if, in the same episode, at least k different trusted persons who were able to confirm did so and did not withdraw before the waiting period began | `state \in {"WAITING_PERIOD", "RELEASED"} => Cardinality(given) >= K` |
| **S2 Warned waiting** | Release only after (a) three check-ins that a channel accepted stayed unanswered through their full windows, and (b) a full waiting period during which the owner was told at its start and at every required interval; time before a failed notice does not count | `S2a == Released => full = 3 /\ "short" \notin flaws`<br>`S2b == Released => waited >= Waiting /\ "gap" \notin flaws`<br>`S2 == S2a /\ S2b` |
| **S3 Owner's stop** | In ACTIVE and CHECK_IN_PENDING an answer, and in AWAITING_CONFIRMATION and WAITING_PERIOD a cancellation, is always possible while the server runs, and returns the process to ACTIVE. The stopped episode asks nobody and never releases. Only confirmations of the current episode count. Nobody is asked before new keys | `up /\ ~settled /\ AnswerAllowed => ENABLED OwnerAnswers`<br>`up /\ ~settled /\ CancelAllowed => ENABLED OwnerCancels`<br>`Asked => ~stopped`<br>`state \in {"AWAITING_CONFIRMATION", "WAITING_PERIOD"} => {p : conf[p] = "counted"} \subseteq given`<br>`Asked => ~oldKeys`<br>and the action properties `S3Effect`, `Final` |
| **S4 Progress** | If from some moment the owner is silent, channels accept messages, the server does not stop again, nobody loses a key or withdraws, and at that moment the process is armed, at least k persons are able to confirm and no new keys are owed, then RELEASED is reached | `(settled /\ state # "NOT_ARMED" /\ Enough /\ ~oldKeys) ~> Released` |

`Asked` means AWAITING_CONFIRMATION, WAITING_PERIOD or RELEASED. S1-S3 are safety properties, S4 is a liveness property.

**Fairness assumed for S4** (weak fairness): time passes; a stopped server starts again; the job reads a due event and processes it; every person who is able confirms in the end. Nothing is assumed about the owner, about failures, or about whether the quiet moment (`settled`) ever comes. No state constraint and no symmetry reduction is used.

S4 needs the condition on new keys. Without it TLC finds a counterexample (finding 4).

## Mapping of the older name P1-P3

`git log --all -S"P1-P3" -- docs tests src` finds one commit, 59ebb27 (02.12.2026, DIP-32), which added the M14 row "State-machine properties P1-P3 and deliberately broken variants in TLA+/TLC". Commit b90176a (10.12.2026) changed that row to S1-S4, because P1-P3 are the respondent profiles of the interview guide. **No commit contains a definition of the properties P1-P3.** The only description is a sentence in the review of PR #35, which already calls the property S1.

| Earlier text | Now |
|---|---|
| Review of PR #35: "the hybrid releases no earlier than *k* confirmations and a full waiting period" | S1 (the confirmations) and S2 (the waiting period, extended by the check-ins and the notices) |
| P1, P2, P3 as names | No definition existed, so there is nothing to map one to one |
| - | S3 and S4 are new here |

## Results: the code

"On time": the server may stop and restart, but runs when an event becomes due. "Late": it may be down for any time. Every run searched the whole state space (0 states left on the queue).

| Size | Server | Properties that hold | States | Distinct | Depth | Time, safety / S4 |
|---|---|---|---:|---:|---:|---|
| k = 2 of 3 | on time | S1, S2, S3, S4 | 300,844 | 87,704 | 56 | 1 s / 5 s |
| k = 1 of 2 | on time | S1, S2, S3, S4 | 57,751 | 18,470 | 50 | 1 s / 3 s |
| k = 2 of 2 | on time | S1, S2, S3, S4 | 109,322 | 35,848 | 78 | 1 s / 4 s |
| k = 2 of 3, 7-day periods | on time | S1, S2, S3, S4 | 870,226 | 249,394 | 100 | 5 s / 21 s |
| k = 2 of 3 | late | S1, S2Core, S3, S4 | 1,219,923 | 344,830 | 60 | 4 s / 25 s |
| k = 1 of 2 | late | S1, S2Core, S3, S4 | 198,858 | 61,580 | 52 | 1 s / 5 s |
| k = 2 of 2 | late | S1, S2Core, S3, S4 | 533,311 | 171,928 | 77 | 2 s / 11 s |
| k = 2 of 3, 7-day periods | late | S1, S2Core, S3, S4 | 3,587,394 | 1,029,128 | 101 | 11 s / about 1 min |

`S2Core` is what remains of S2 with a late server: three accepted check-ins went unanswered until the next step, and the full waiting time passed after an accepted notice, with no failed notice in between. With several workers the reported depth can differ by one between runs.

**Reachability.** TLC refutes each of these false statements, so the properties are not true only because nothing happens: never released; never paused; never resumed after a pause; never cancelled in the waiting period; never released in an episode after a cancellation; never stopped to NOT_ARMED for too few persons; never a stored confirmation that does not count; never a due event skipped because the state changed.

## Findings about the code

The production code was not changed. Findings 1 and 2 were reproduced with temporary tests on the real backend (Testcontainers, PostgreSQL), which are not part of the repository. Finding 3 comes from the model and from reading the code. The counterexamples are in [`tests/formal/activation/counterexamples/`](../../../tests/formal/activation/counterexamples/).

### 1. A late server releases without the required notices (violates S2b, FR-NOT-14)

`Release.notice` (`Release.java`, lines 110-145) starts the period again only after a notice that no channel accepted (`waitingPaused`). It does not check whether the notice itself is late. Interleaving:

1. The k-th confirmation starts the waiting period; the first notice is accepted. `waiting_ends_at` = day 7, WAITING_NOTICE is due on day 1.
2. The server stops and is down until day 8.
3. `DueEvents.processDue` reads WAITING_NOTICE. `notice` keeps the old end (line 115), sends "the period ends on day 7", and because `now + 24 h` is not before the end, sets WAITING_END at day 7, which is past (lines 141-142).
4. The loop of `processDue` (`DueEvents.java`, line 40) reads WAITING_END in its next pass. `Release.end` releases the capsules.

On the real code: one notice at the start, 8 days without the server, one run of the job. The history shows the late notice, the change to RELEASED and CAPSULE_AVAILABLE with the same time. The owner got no notice for 8 days, could not cancel because the server was down, and had no time to cancel after the restart. FR-NOT-14 and section 13 ask for the opposite: the countdown runs only while the required daily notice is confirmed, and an expired deadline is not used again. A shorter outage has a weaker form of the same effect: the missing notices are not made up for. Quorum still applies: k persons must have confirmed.

Counterexamples: `finding-1-missing-notice.txt`, `finding-1-no-time-to-cancel.txt`.

### 2. A late check-in gets a shorter answer window (violates S2a, FR-NOT-13)

`ActivationEngine.stepAfter` (`ActivationEngine.java`, lines 388-395) adds whole days to the date of the last sending and takes the check-in time of that day. If a check-in is sent late in the day, after an outage, the window is shorter by that delay. On the real code: check-in time 10:00, the repeated check-in sent at 23:30 after an outage, the final check-in due at 10:00 the next day: 10.5 hours instead of 24. With a check-in time shortly after midnight it can be minutes. FR-NOT-13 asks that recovery restarts the response window of the step.

A retry after a channel failure is not affected: it happens at the check-in time.

Counterexample: `finding-2-short-window.txt`.

### 3. The final window can pass while the server is down

The final window is one hour. If the server is down during this hour, the owner cannot answer: the SMS page does not open and a Telegram button press is not received until the restart. After the restart FINAL_EXPIRED is due at once, and trusted persons are asked. This does not violate S2a as defined (the window passed unanswered), and nothing is released: the owner can still cancel. The backend cannot see the outage from the stored row alone.

Counterexample: `finding-3-final-window-unheard.txt`.

### 4. After a cancellation without new keys there is no release (by design)

If the owner cancels and then stays silent for ever before the client has made new capsule keys, FINAL_EXPIRED clears the due event and the process stays in CHECK_IN_PENDING. This is what FR-CRY-18 and the comment in `ActivationEngine.process` ask for, and S3 requires it. It is a limit of availability: capsules of such an owner are never released.

Counterexample: `finding-4-no-progress-without-keys.txt`.

### A change that would close findings 1 and 2

The variant `fixed` changes two rules: a WAITING_NOTICE that is overdue starts the full waiting period again, and a step sent after the check-in time gets one more day. With them S1, S2, S3 and S4 hold also with a late server (601,578 states, 169,700 distinct, depth 60), and the owner always has time between the last notice and the release. In the code the first rule needs a tolerance, for example the one hour of NFR-REL-01. This is a proposal, not implemented.

## Broken variants

Each variant changes one rule. Every property was checked on its own, size k = 2 of 3, server on time. "Fails" means that TLC found a counterexample.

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
- **Rounded time.** One hour is one unit of a third or half of a day. A delay shorter than one unit is not seen.
- **Cryptography is assumed to work.** A confirmation comes from the person, and the server follows its rules. S1 is no protection against k persons who collude (E5) or a server under an attacker's control.
- **"Accepted" is not "read".** S2 speaks about messages that a channel accepted. An owner whom the messages do not reach is not protected by it.
- One owner, one capsule in effect, no recipients: the README of the model lists everything that is left out.
