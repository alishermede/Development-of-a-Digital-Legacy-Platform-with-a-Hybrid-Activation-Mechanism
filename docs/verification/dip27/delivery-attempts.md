# DIP-27: verification of the delivery attempts and retries

Checked on 24.12.2026. Environment: Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, PostgreSQL 18 in Testcontainers. No real provider was called: the tests record what Telegram, the SMS emulator and the mail server would get and choose their answers.

Requirements: FR-NOT-12, FR-NOT-13, FR-NOT-14, NFR-REL-02; sections 13.1 to 13.5 of [`13-notification-reliability.md`](../../13-notification-reliability.md). Contract v0.11.0. Migration `V15__deliveries.sql`. The code is `Outbox` with its neighbours in the `notifications` module, `ProcessDeliveries` in `activation` and `TrustDeliveries` in `trust`.

## How it works

1. **A gateway answers with a result** (`DeliveryResult`): accepted, with the provider's message ID when there is one; a transient failure; or a permanent one. A failure has a category such as `TIMEOUT` or `BLOCKED` and may have the waiting time the provider asked for. It never holds an address or a text.
2. **A message on a channel is a row** of `delivery`. The rows of one logical message share `message_id`. Every attempt is a row of `delivery_attempt`: its number, the planned and the actual time, the status, the category, the provider's ID.
3. **Schedule.** After a transient failure there are three more attempts, 1, 5 and 15 minutes after the first one, by the real clock, also in the demo. Two attempts have at least one minute between them. `Retry-After` moves an attempt later, never earlier; more than 24 hours ends the message on that channel. A permanent failure ends it at once.
4. **Workers.** One Quartz job per channel runs every 5 seconds (`dl.notifications.tick`), so a slow channel does not hold another one.
5. **An attempt of a worker is two short transactions** with the sending between them, without a lock and without a database connection. The first one takes the row, asks the owning module whether the message still makes sense, reads the address again and stores the attempt as `STARTED`. The second one stores the result under the owner lock, writes the history line and lets the module act on it.
6. **First attempts.** Check-ins, waiting-period notices, requests and cancellations to trusted persons, and "a capsule is available" are tried first inside the transaction of their step, as before: the state depends on the result, or the owner's request waits for it. What failed is stored in the same transaction. All other messages are stored in the transaction of their event and sent right after it. If the server stops in between, a worker sends them after a minute.
7. **The text** waits in the database only while an attempt is left. It is encrypted with AES-256-GCM. The key is derived from the server secret with a label of its own, `dl/v1/outbox-payload`, and the value is bound to its row. It is deleted when the channel accepts the message, refuses it for good, has no attempt left, or the message loses its meaning.

## The retries and the guards of the process

- **A check-in step counts as sent from the moment the first channel accepts it**, also when that is a retry. The full answer window starts at that moment (FR-NOT-13). The result counts only if the process still waits for this message: its ID is in `activation_process.message_id`.
- **When all attempts fail,** the process stays where it was, `deliveryFault` stays set, and the step is tried again at the next check-in time with a new link.
- **A waiting notice that nobody accepted pauses the countdown.** A retry that is accepted starts the full waiting period from that moment (FR-NOT-14). Its text names the new end, not the old one.
- **A late result of an old step or an old episode** is written into the history and changes nothing else.
- **After an outage** (section 13.4) the retries of the message before a late event stop, also when the worker runs before the event. A late final check-in waits for the next check-in time, and until then no copy of the old one goes out. A retry that was already under way confirms nothing: neither the new check-in nor the new waiting period.
- **A button or link that reached the owner works.** The token of a check-in without a confirmed transport is in `pending_token_hash`. It answers until a new check-in replaces it, because a message can arrive although its result was a timeout.
- **A retry never looks like an outage.** The end of a window that a retry started is counted from that retry, so it is on time.

## The fallback of 60 seconds

Section 13.1 asks for an SMS to a person after an explicit Telegram failure or 60 seconds without confirmation. Every call to Telegram ends within 5 seconds, with an answer or as a timeout. The SMS therefore follows at once after any failed first attempt, also a transient one. It always goes out before the 60 seconds are over, and no second timer is needed. The first channel that accepts the message ends the other one.

## Every place that sends

"Retries" means the schedule above. "Recorded" means rows in `delivery` and `delivery_attempt`; "history" means lines in the owner's activation history.

| Message | Receiver and channels | Retries | Recorded | Stops when |
|---|---|---|---|---|
| Check-in: scheduled, repeated, final | Owner: the chosen channels, each on its own | Yes; then the next check-in time | Yes, history | The owner answers, the next step is sent, the checks stop |
| No check-in channel works | Owner: email | Yes; again at most every 7 days while it lasts, or with the next failed check-in when email did not take it | Yes, history | A check-in is accepted, the owner answers, the checks stop |
| Waiting-period notice, at the start and every 24 hours | Owner: email, Telegram, SMS, each on its own | Yes; while no channel accepts, a new notice every hour | Yes, history | Cancellation, release, the next notice |
| The checks stopped | Owner: email, Telegram | Yes | Yes, history | The owner starts the checks again |
| A trusted person confirmed or withdrew | Owner: email, Telegram, SMS | Yes; then a message with the state of that moment every hour | Yes, history | The state it tells about changed, the waiting period starts, cancellation |
| Shares do not open a capsule | Owner: email, Telegram, SMS | Yes; then every hour for 7 days | Yes, history | A newer message of this kind |
| Code for the owner's phone number | Owner: SMS | **No.** The owner waits for it on the page and can ask for a new one, and a late code would be the wrong one | Yes | |
| Request to confirm | Trusted person: Telegram, otherwise SMS | Yes | Yes, history | The person confirms, the waiting period starts, cancellation |
| "Not needed any more" after a cancellation | Trusted person: Telegram, otherwise SMS | Yes | Yes, history | The trusted persons are asked again |
| Request for a new share | Trusted person: Telegram, otherwise SMS | Yes; then every hour for 7 days | Yes, history | The person has no open request |
| A capsule is available | Recipient: Telegram, otherwise SMS | Yes; then every hour for 7 days | Yes, history | The person was told, a newer message about this capsule |
| A new share arrived | Recipient: Telegram, otherwise SMS | Yes | Yes, history | A newer message of this kind |
| Invitation, first and sent again | Invited person: SMS | Yes | Yes; the owner sees `invitationSms` | The person opens the link, declines or is deleted, the invitation ends or is sent again |
| Regular request to check the key, and its reminder | Trusted person or recipient: Telegram, otherwise SMS | Yes | Yes | The person checks the key or reports it lost |
| A key check failed or was missed; a key is lost or new; a role or an invitation declined | Owner: email, Telegram; SMS for the events of FR-NOT-05 | Yes | Yes | The person is deleted, a newer message of this kind about the person |
| Registration emails: confirmation link, "somebody tried to register" | The address typed at registration: email | **No.** There is no owner yet to keep records for, and the page has a button to send the link again | **No**, only a log line without the address | |
| Answers of the bot and of the SMS emulator, answers to button presses | Whoever wrote to the bot | **No.** The person is in the chat and repeats the action | **No** | |

## Rules and their tests

The tests are in [`DeliveryTests`](../../../src/backend/src/test/java/kz/dlp/telegram/DeliveryTests.java) unless another class is named. The clock is moved by hand, and a "restart" is a new worker that knows only what is in the database.

| Rule | Source | Tests |
|---|---|---|
| SMS times out and Telegram works: Telegram is not delayed; SMS has 4 attempts at 0, 1, 5 and 15 minutes; one logical message | NR-01, NFR-REL-02 | `aFailingChannelIsTriedFourTimesAndDelaysNothing` |
| `Retry-After` is respected, and the attempts after it do not follow at once | 13.3 | `theProvidersWaitingTimeIsRespected` |
| A blocked bot is not called again | 13.3 | `aPermanentFailureIsNotRepeated` |
| A new worker continues the schedule and repeats nothing that was accepted | NR-04 | `aFreshWorkerContinuesWhereTheOldOneStopped` |
| An attempt cut off by a stop becomes `UNKNOWN` after 3 minutes, counts, and the next one follows | NR-04 | `anAttemptThatTheRestartCutOffCountsAndTheNextOneFollows` |
| A message that was stored but not sent is sent by a worker | 13.3 | `aStoredMessageThatNobodySentIsSentByTheWorker` |
| Two workers at once send each of 20 messages once | 13.3 | `twoWorkersNeverSendTheSameAttempt` |
| Every channel failed, a retry succeeds: the full answer window starts then, also for the final check-in | NR-06, FR-NOT-13 | `aStepCountsAsSentFromTheRetryThatAChannelAccepted` |
| Every attempt failed: no escalation, `deliveryFault`, the next check-in time | FR-NOT-13 | `whenEveryRetryFailsTheStepWaitsForTheNextCheckInTime` |
| No channel took a check-in after its retries: one email with the channels and without a token; the process does not move; again every 7 days; nothing after the recovery; a new fault warns again | FR-NOT-13, NR-02 | `theOwnerIsWarnedByEmailWhenTheLastRetryOfEveryChannelFailed`, `theWarningIsRepeatedEverySevenDaysAndNothingFollowsTheRecovery`, `aRetryThatSucceedsSendsNoWarning`, `aSecondFailedRoundWarnsAlsoWhenTheRetriesOfTheFirstWereCutShort`, `theLastAttemptCutOffByAStopEndsTheRoundToo`, `aWarningThatEmailDidNotTakeGoesWithTheNextFailedCheckInAndStopsWithTheFault` |
| The result of an old step arrives during the next step: the process does not change, the history shows it | NR-05 | `aLateResultOfAnOldStepChangesNothing` |
| A final window that the last retry started ends on time, without a second final check-in; a retry on another channel moves nothing | NR-06, 13.4 | `theLastRetryOfAStepDoesNotLookLikeAnOutage`, `aLateRetryOnAnotherChannelLeavesTheFinalWindowAsItIs` |
| After an outage the old final check-in is not repeated, and a retry of it that was under way does not start a window | NR-05, NR-09, 13.4 | `afterAnOutageTheOldFinalCheckInIsNotRepeated`, `aRetryOfAReplacedFinalCheckInDoesNotConfirmTheNewOne`, `aFinalCheckInWithoutConfirmationStartsNoWindowAfterAnOutageButAnswers` |
| The link of a check-in without a confirmed transport answers until a new check-in replaces it | FR-ACT-16, 13.4 | `aCheckInThatArrivedWithoutConfirmationAnswersUntilItIsReplaced`, `aFinalCheckInWithoutConfirmationStartsNoWindowAfterAnOutageButAnswers` |
| The same for a waiting notice: the countdown stays paused until a retry of the new notice | NR-05, NR-09, 13.4 | `aRetryOfAReplacedWaitingNoticeDoesNotStartTheCountdown` |
| A retried waiting notice starts the full period once and names the new end | FR-NOT-14 | `aRetriedWaitingNoticeStartsTheFullPeriodAgain` |
| An answer, a cancellation, a deleted person, a used invitation: no more attempts, and the text is gone | 13.3 | `anAnswerStopsTheRetriesOfTheCheckIn`, `afterACancellationNeitherTheRequestNorTheWaitingNoticeIsRepeated`, `aDeletedPersonAndAUsedInvitationGetNoMoreSms` |
| The first channel that reaches a person ends the other one | 13.1 | `theFirstChannelThatReachesAPersonEndsTheOther` |
| Deleting the owner deletes the records | FR-OWN-11 | `aDeletedOwnerLeavesNoRecordsAndGetsNoMessage` |
| The owner sees `FAILED`, `RETRYING` and `ACCEPTED` for the SMS of an invitation | 13.1 | `theOwnerSeesHowTheSmsOfAnInvitationWent` |
| No token, phone number, Telegram ID, name, address or text in any column of the records and the history, and none in the log | NFR-SEC-07 | `theRecordsAndTheLogHoldNoPersonalData` |
| The text is encrypted, bound to its row and deleted at the end | 13.3 | `PayloadCipherTests`, `theTextIsDeletedWhenAChannelAcceptsTheMessage` |
| Answers of the Bot API and of SMTP are sorted into transient and permanent | 13.3 | `BotApiAnswersTests`, `SmtpAnswersTests` |

## Known limits

- **A message can arrive twice.** When a provider took a message but its answer was lost, the next attempt repeats it. Neither Telegram nor SMTP offers a key against repetition. The link and the button of a repeated check-in are the same.
- **"Accepted" is not "delivered".** For SMS the emulator gives a Telegram acknowledgement. Delivery reports (13.2), a known bounce after SMTP accepted the email (NR-08) and authenticated callbacks need a real provider and are not implemented.
- **No circuit breakers** (13.3). At most 200 deliveries of a channel are tried in one run, and every call has a time limit.
- **Demo.** The retries follow the real clock while the process runs faster, so at 1 day = 10 seconds the next step usually replaces a retry.
- **A name can outlive its deletion for minutes.** A notice that a person declined names them, as the owner typed the name. While the notice waits for a retry, the name is in its encrypted text, although the row of the person no longer has it. The text is deleted after the last attempt, 15 minutes after the first one, or up to 24 hours when a provider asks to wait.
- **The attempts of the trust network** (invitations, key checks, notices about persons) are in the records, not in the owner's history.
- **A changed server secret** makes the waiting texts unreadable. Those messages end as `FAILED`; the process sends its next ones as usual.
- **Not checked:** real providers, a real network failure, and a restart of the whole server during a sending. The last one is replaced by a new worker on the same database.
