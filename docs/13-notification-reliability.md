# 13. Notification Reliability Specification

Task: DIP-27. Specification owner: Aibyn Samat. Reviewer and integration-test owner (M6/M8/M12): Alisher Medebaev. Version: 24.10.2026, pre-defense 1.

This specification was written before the implementation. What the server does today is in section 13.7; no production delivery measurements are claimed.

## 13.1 Event, channel and fallback matrix

Only channels configured for that recipient and covered by the applicable consent may be used. Email may warn about failure but cannot answer a check-in or replace the Telegram Mini App's cryptographic operations.

| Event | Receiver | Primary dispatch | Fallback / parallel channel | All permitted channels unavailable |
|---|---|---|---|---|
| Invitation | Invited person | SMS in the synthetic-data prototype (FR-INV-02) | Owner shares a prepared Telegram message (FR-INV-03); real-data use is gated by legal analysis 12.4 | Invitation stays SENT/failed-delivery; never accepted automatically; owner sees failure. |
| Scheduled, repeated and final check-in | Owner | Configured SMS and Telegram, independently | Use the remaining configured check-in channel; email is an operational warning only | Freeze this escalation step; do not count it as missed or enter AWAITING CONFIRMATION. Retry next configured daily check-in time. |
| No check-in channel works (FR-NOT-13) | Owner | Email only | None: Telegram and SMS are what failed | The cabinet shows the delivery fault. An email that was not accepted goes again with the next failed check-in. |
| Event-confirmation request, after an unanswered final check-in or a report (FR-ACT-17) | Each accepted trusted person, except the one who reported | Telegram | SMS after explicit Telegram failure or 60 seconds without confirmation | Keep the request pending; no confirmation is invented and k cannot be bypassed. While the process waits for confirmations, a person whom no channel reached is asked again 24 hours of business time after the last request, until a channel takes it. |
| A failed key check; a trusted person or recipient gives up the role or declines the invitation | Owner | Email, Telegram once linked and SMS once the number is verified, independently | The other channels | Each channel has the retries of 13.3. The cabinet shows the status of the key and of the invitation; the attempts are not in the history. |
| A missed key check; a lost or new key | Owner | Email, and Telegram once linked, independently; no SMS | None | Each channel has the retries of 13.3. The cabinet shows the key status. |
| A trusted person reports the event; the report ends without a confirmation | Owner | Email, Telegram once linked and SMS once the number is verified, independently | The other channels | Each channel has the retries of 13.3. The report does not wait for them: nothing is released without the notices of the waiting period, which pause it when no channel works (FR-NOT-14). |
| A trusted person confirms or withdraws before the waiting period | Owner | Email, Telegram once linked and SMS once the number is verified, independently | The other channels | Tried again after an hour with the state of that moment, while the process waits for confirmations. Later changes by the same person are told after an hour, and after 5 messages that a channel took after 24 hours. Every attempt is in the history. |
| Waiting period start and each 24-hour notice | Owner | All configured SMS, Telegram and email independently | The other configured channels | Pause the release countdown; do not enter RELEASED on an unnotified waiting-period deadline. |
| Cancellation | Trusted persons | Telegram | SMS if Telegram fails and contact use is permitted | Cancellation takes effect immediately; queue the notice. Notification failure never undoes an owner's veto. |
| Capsule becomes AVAILABLE | Assigned recipients | Telegram | SMS if permitted and Telegram fails | Queue the notice, show status on next Mini App visit; do not revoke access already correctly released. |
| Released capsule does not open (FR-CRY-15) | Trusted persons who can send a new share; the recipient when one arrives; the owner | Telegram; the owner on all configured channels | SMS if Telegram fails | The Mini App shows the request. A person and an owner get at most one message in 24 hours; a message the server could not send, or that no channel accepted, is tried again for 7 days (a refused one after an hour), except the one to the recipient about a new share, which has only the retries of 13.3. |
| Periodic key check | Trusted persons and recipients | Telegram | SMS reminder/link if Telegram fails and consent permits | One reminder after 7 days, and after 7 more a notice to the owner by email and Telegram; the key status does not change. Never count silence as a confirmation. |

**FR-NOT-05 is met by the server since 23.12.2026.** All these events go to every configured channel: email always, Telegram once the owner linked it, SMS once the owner verified a number. The channels of the check-ins (`ActivationSettings.channels`) do not limit these notices. An email names the person as the owner typed the name, which the cabinet shows the owner too; an SMS names nobody and fits in two segments. The Telegram message about a confirmation or withdrawal says "a trusted person" without the name: the owner may not have answered for days, someone else may hold the phone, and the preview is on the locked screen. In the other notices Telegram names the person like the email. The confirmation that starts the waiting period causes only the notice of the waiting period, and an answer to a request for a new share after the release is not a confirmation. Rules, limits and tests: [`dip43/activation.md`](verification/dip43/activation.md). Delivery by a real SMS provider is not checked: SMS goes to the emulator.

For confirmation requests, send the initial Telegram attempt at t=0, start SMS fallback by t=60 seconds if needed, and aim to receive a positive transport confirmation within 5 minutes under the assumptions of FR-NOT-04. A provider outage is reported as a failed target, not hidden as successful delivery.

## 13.2 What confirmation means

| Channel | Positive transport confirmation | Not sufficient | Limitation |
|---|---|---|---|
| SMS | Authenticated delivery report/status lookup with a final delivered status and matching provider message ID | HTTP success for enqueueing, a timeout or pending status | A delivery report is not proof that the owner read or understood the SMS. |
| Telegram | Successful Bot API response with a matching chat/message ID | A request merely sent, invalid chat, blocked bot or timeout | Telegram API acceptance confirms dispatch to a chat, not reading on the device. |
| Email | SMTP/provider accepted-for-delivery response and message ID | Connection attempt, rejection, known bounce | Acceptance is not inbox placement or reading; a later failure invalidates the current notification evidence. |

In the prototype, SMS go through the SMS emulator, a second Telegram bot (DIP-42). Its "accepted" is a Telegram acknowledgement, not a delivery report, and it fails together with Telegram, so it does not test SMS as an independent channel. Real SMS are not measured in this project: the team pays for no provider (decision of 28.12.2026). The delivery share, latency and cost of SMS therefore remain unknown and are reported as a limitation.

The internal field is `transportConfirmed`, not `humanRead`. The OR of current permitted channel confirmations is used for the notification guard. A reply is a separate authenticated event; link previews never count (FR-ACT-16). Unknown/pending status never counts as success. These are explicit design assumptions (ASM); transport acknowledgements cannot guarantee human awareness or exclude every false release.

Record `eventId`, process/step version, pseudonymous recipient ID, channel, attempt number, due/actual times, provider message ID, status and sanitized failure category. Keep full phone numbers, tokens, credentials and capsule data out of logs. Callbacks are authenticated and matched to the current event/version; duplicates and stale callbacks are idempotent and cannot advance the state twice.

## 13.3 Retries and recovery

Initial attempt at t=0; at least three retries at +1, +5 and +15 minutes after the initial attempt for transient failures (4 total attempts). Values are project defaults (ASM), not provider guarantees. Honor Retry-After without a busy loop; log deferred attempts. Permanent errors such as invalid address or blocked bot trigger immediate fallback and are not retried unchanged; the three-retry test uses a transient-failure double.

Channels have separate jobs, deadlines and circuit breakers. A failed SMS call cannot block Telegram/email. Use provider idempotency where available; otherwise deduplicate logical actions and tolerate duplicate messages after an ambiguous timeout. Exactly-once external SMS delivery is not promised.

Persist notification intents and timers transactionally with the process transition (outbox + Quartz JDBC JobStore). A restart reloads outstanding attempts rather than clearing them or creating another activation. Delayed callbacks must carry the event version. Recovery of timers must meet NFR-REL-01 (within one hour); timely recovery does not override the transport guard. An event that fails stays due and is tried again in every run of the job; the other events of its owner wait, those of other owners do not.

After a retry batch is exhausted, persist a visible delivery fault. For check-ins reattempt at the next configured daily time, with new expiry tokens; old tokens cannot count. The ordinary escalation schedule is day 0, +2 and +3 only when transport is confirmed on schedule. An outage suspends that schedule: after successful redispatch restart the full response window for the current step, then preserve the +2/+1 spacing. Never release immediately because an outage consumed the original deadlines. The repeated and final check-ins are due at the check-in time, but never earlier than 2 and 1 calendar days after the confirmed sending of the previous one, less the tolerance of one hour; otherwise they move to the next day. A calendar day has 23 hours at the change to summer time. If the check-in time is inside the hour that this change skips (for example 02:30), the step after the change moves by a day; this happens at most once a year. A final check-in that is more than one hour late is not sent at once, which could be at night, but at the next check-in time. The final check-in has a one-hour response window after confirmed dispatch/redispatch (project assumption). Thus the precise ideal escalation deadline is interval + 3 days + 1 hour. Day-granularity M1b rounds away that hour; exact timer tests must not. The cabinet's approximate total silence text remains interval + 3 days and must disclose the final reply window in detailed settings.

## 13.4 Fail-closed state guards

**The warning by email.** While no check-in channel works, the owner learns of it by email (FR-NOT-13). The rules:

- The first email goes when a step has failed on every chosen channel and none of them has an attempt left. If all of them refuse for good, that is at once; otherwise it is after the last retry, usually 15 minutes. If the retries were cut short, for example by a stop of the server, the email goes when the next daily try fails too.
- While the fault lasts, a failed try sends it again at most every 7 days of business time. When the mail server did not take it, the next failed try sends it again.
- An accepted check-in, an answer or the end of the checks ends the fault: an email still waiting is dropped, and a later fault starts afresh.
- It names the channels and links to the cabinet. It has no token, and it never counts as a check-in or as confirmed transport.

`notificationFault` is a persisted flag on the existing activation state, not a new state that silently changes the diagram's vocabulary.

1. A check-in step is missed only after a positive transport confirmation for that step and expiry of its response window with no valid answer. Without confirmation, the current state stays ACTIVE or CHECK-IN PENDING; no escalation based solely on failed transport occurs (FR-NOT-13).
2. Reaching k confirmations enters WAITING PERIOD, but the countdown runs only while the required owner start/daily notification is transport-confirmed. Total owner-channel failure pauses it. After channels recover, deliver a fresh owner notice and restart the full configured waiting period. Record the reset; do not reuse an expired deadline (FR-NOT-14). The implementation stores the new end and shows it in the notice and the cabinet, but the history has no entry of its own for a reset, only the notices: this is a gap.
3. A valid owner cancellation always succeeds before RELEASED while the server can be reached, also when every notification channel fails; delete submitted shares and invalidate release jobs transactionally.
4. **Events processed late.** While the server is down, the owner cannot be warned, answer or cancel. Therefore an event that comes late does not count against the owner. An event is late when it is processed more than one hour of business time after its stored due time (NFR-REL-01; in the demo, more than the shortest answer window). A late waiting-period notice or a late end of the period is an interruption as in rule 2: a fresh notice is sent, and once a channel confirms it, the full waiting period starts again. When the final check-in or the end of its window is late, nobody is asked: the final check-in goes out at the next check-in time with a new token and a full window. Until then the previous button and link still answer. One exception: while new capsule keys are owed after a cancellation, a late end of the window sends nothing, and the process waits for an answer of the owner, as it does when the window ends on time.
5. At the final release transaction recheck k, process version, cancellation, waiting-period expiry and the notification guard. A racing stale timer cannot bypass a pause/cancellation.

This chooses confidentiality and protection from false activation over availability. A permanent total outage can prevent legitimate release indefinitely, and so can shorter outages that come over a notice more often than once per waiting period. Report this as a limitation, not as reliability success; the cabinet shows a delivery fault and the next recovery action.

**Old messages of a late event.** When a check-in or a notice is late, the message before it is not retried any more: the event replaces it.

- **The final check-in.** From the restart until the next check-in time no copy of the old final check-in goes out, so it never arrives beside the new one. An attempt that was already under way is recorded and starts no window. Its button and link still answer, like those of every copy sent before, until the new check-in goes out with a new token. After that they say that the check is over.
- **A check-in that no channel took.** Its step waits for the next check-in time, so after an outage nothing is late for this rule. A retry is therefore not started more than one hour of real time after the check-in was created. Otherwise a restart at night would send the final check-in, open its window of one hour and ask the trusted persons while the owner sleeps. The step goes out again at the next check-in time.
- **An unconfirmed copy.** A message whose transport was not confirmed, for example after a timeout, may still have arrived. Its button and link therefore answer too, until a new check-in replaces it. The same holds for a retry that a stop of the server cut off. It does not hold for the first attempt of a step: that one runs inside the transaction of the step, so a stop during it also undoes the token and the records. If the message went out all the same, its link and button say that the check is over, and after the restart the step is sent again with a new token. An answer needs only the token, not a confirmed transport; a missed step always needs one.
- **The waiting notice.** The old one is not retried, and a late result of it does not start the countdown.
- **Not an outage.** A window or a period that starts with an accepted retry gets its due time from that moment, so its end is not late.

**Limits of rule 4.** The rule sees the delay of an event, not the outage. An outage between two events, or one that ends at most one hour after an event was due, changes nothing, although the owner could not act during it:

- **The final window.** It is one hour, as long as the tolerance. If the server is down for most of the window and returns within an hour after it, the trusted persons are asked at once. An answer that Telegram kept for the bot during the outage can then come too late.
- **A waiting period of one day.** Its only events are the first notice and the end. If the server stops right after the start and returns 59 minutes after the end, the capsules are released: the owner got the first notice, in the worst case one email, and had no chance to cancel.
- **A server that is up only for moments.** If it runs for a moment within the hour after each event, a longer waiting period also ends in a release. The owner got every notice but could cancel only in those moments. For the same reason, nobody can cancel on the last day if the server is down from the last notice to the end.
- **A server that runs but cannot be reached.** If only the way in is broken, for example the tunnel, the events are processed on time. The notices go out and the period ends as planned, but the owner cannot open the cabinet to cancel.

Possible remedy, not implemented: a heartbeat. The job stores the time of its last run; a gap longer than the tolerance then interrupts every waiting period and repeats every final window, whatever events were due. It covers the first three cases when the gap is longer than the tolerance. The fourth needs a check from outside.

## 13.5 Acceptance and test cases

| Case | Setup / action | Expected result | Metric / requirement |
|---|---|---|---|
| NR-01 | SMS transient failures, Telegram success | Telegram not delayed; at least 3 SMS retries logged with due times; one logical event | M8, NFR-REL-02 |
| NR-02 | Both SMS and Telegram fail for 60 simulated days | No outage-caused escalation to AWAITING CONFIRMATION and no release; log fault, email warning only if email is available | M12, E10, FR-NOT-13 |
| NR-03 | All owner channels fail at waiting-period start or daily notice | Countdown pauses, no RELEASED despite a fast-forward beyond original deadline; recovery starts a full new waiting period | M12, E11, FR-NOT-14 |
| NR-04 | Restart during retries, check-in escalation or paused waiting period | Persisted jobs recover within one hour, no duplicate transition; pause/confirmation status survives | M6, NFR-REL-01 |
| NR-05 | Repeated/out-of-order callback or webhook for an old process | No duplicate confirmation or release; stale event ignored and audited | FR-NOT-12, FR-ACT-06 |
| NR-06 | Delivery recovers after original check-in deadline | Current step gets a fresh response window; no immediate escalation; old token cannot answer | FR-NOT-13, FR-ACT-16 |
| NR-07 | Owner cancels while a delayed release job is queued | Cancellation wins before release; job rejects stale process version | FR-ACT-10, FR-NOT-14 |
| NR-08 | A positive SMTP enqueue is followed by a known bounce | Mark failed, use another permitted owner channel; if none succeeds, apply the waiting-period guard | FR-NOT-12, FR-NOT-14 |
| NR-09 | The server is down over a waiting-period notice or the end of the period for more than an hour, over the final window and back more than an hour after it, or when a check-in is due | Full waiting period again after a fresh notice; the final check-in again at the next check-in time; the next check-in not before its full window. A shorter delay changes nothing | M6, FR-NOT-13, FR-NOT-14, NFR-REL-01 |

Specification review and a standalone model can be run for pre-defense 1. Backend integration tests with actual persistence, callbacks and provider contracts are not yet executable; Alisher owns those results in DIP-21. Results must distinguish `model checked`, `integration not run` and `live-provider not run`.

## 13.6 Operations and alerting

Monitor failed/pending attempts by channel, oldest outbox age, delayed Quartz jobs and paused processes. Alert the operator via a separate operational route after a failed retry batch; expose the same fault at next login. Acknowledging an operational alert does not mark a user message delivered. Store alert/contact metadata in the Kazakhstan deployment and assess third-party transfers under section 12.3. Before a pilot, set thresholds from actual provider behavior and document rate limits; no delivery percentage is claimed from the present mockups.

## 13.7 What is implemented

State of 23.12.2026, contract v0.11.0. Design, the table of every place that sends, and the tests: [`dip27/delivery-attempts.md`](verification/dip27/delivery-attempts.md).

| Part | State |
|---|---|
| Record of every attempt (13.2, FR-NOT-12) | Done: tables `delivery` and `delivery_attempt`; the owner's history shows the number and the result of each attempt of the activation process. Not in the history: an attempt that a stop of the server cut off, which has no result, and the messages of the trust network (invitations, key checks, notices about persons); both are in the records. Not recorded at all: a first attempt inside the transaction of its step that a stop cut off, registration emails, which have no owner yet, and the bots' answers in a chat |
| Retries at +1, +5 and +15 minutes, `Retry-After`, no retry of a permanent failure (13.3, NFR-REL-02) | Done for every message except the code for a phone number, registration emails and answers in a chat, which the person asks for again |
| Request to a trusted person whom no channel reached (13.1) | Done: repeated every 24 hours of business time while the process waits for confirmations. The repeat is no step of the process: it changes neither its state nor its times |
| Channels independent of each other | Done for retries: one job per channel. The first attempts of one step still go one after the other inside its transaction, each call with a time limit |
| Fallback of a person's message to SMS within 60 seconds (13.1) | Done: at once after a failed or timed-out Telegram call, which ends within 5 seconds |
| Outbox in the transaction of the event, restart (13.3) | Done. The jobs are found by their time in the tables, not in a Quartz job store ([ADR 0006](adr/0006-due-events.md)) |
| Guards of 13.4 with a late success | Done: the window or the waiting period starts at the confirmed attempt |
| NR-01, NR-04, NR-05, NR-06, and NR-09 with a retry under way | Tested with gateway doubles. NR-04 replaces the restart by a new worker on the same database |
| Delivery reports of SMS, callbacks, a bounce after SMTP accepted an email (NR-08) | Not implemented: they need a real provider |
| Circuit breakers (13.3), an operational alert route (13.6) | Not implemented. A failed batch of retries is one warning in the log, without the receiver |
