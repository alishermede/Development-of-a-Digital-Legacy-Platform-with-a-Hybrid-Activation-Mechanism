# DIP-27: verification of the delivery attempts and retries

Checked on 24.12.2026, the one-hour rule for check-ins and the end named in a repeated waiting notice on 26.12.2026. Environment: Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, PostgreSQL 18 in Testcontainers. No real provider was called: the tests record what Telegram, the SMS emulator and the mail server would get and choose their answers.

Requirements: FR-NOT-12, FR-NOT-13, FR-NOT-14, NFR-REL-02; sections 13.1 to 13.5 of [`13-notification-reliability.md`](../../13-notification-reliability.md). Contract v0.11.0. Migration `V15__deliveries.sql`. The code is `Outbox` with its neighbours in the `notifications` module, `ProcessDeliveries` in `activation` and `TrustDeliveries` in `trust`.

## How it works

1. **A gateway answers with a result** (`DeliveryResult`): accepted, with the provider's message ID when there is one; a transient failure; or a permanent one. A failure has a category such as `TIMEOUT` or `BLOCKED` and may have the waiting time the provider asked for. It never holds an address or a text.
2. **A message on a channel is a row** of `delivery`. The rows of one logical message share `message_id`. Every attempt is a row of `delivery_attempt`: its number, the planned and the actual time, the status, the category, the provider's ID.
3. **Schedule.** After a transient failure there are three more attempts, 1, 5 and 15 minutes after the first one, by the real clock, also in the demo. Two attempts have at least one minute between them. `Retry-After` moves an attempt later, never earlier; more than 24 hours ends the message on that channel. A check-in is not sent more than one hour after it was created, so a longer `Retry-After` ends it too, and its step goes out again at the next check-in time. A permanent failure ends it at once.
4. **Workers.** One Quartz job per channel runs every 5 seconds (`dl.notifications.tick`), so a slow channel does not hold another one.
5. **An attempt of a worker is two short transactions** with the sending between them, without a lock and without a database connection. The first one takes the row, asks the owning module whether the message still makes sense, reads the address again and stores the attempt as `STARTED`. The second one stores the result under the owner lock, writes the history line and lets the module act on it.
6. **First attempts.** Check-ins, waiting-period notices, requests and cancellations to trusted persons, and "a capsule is available" are tried first inside the transaction of their step, as before: the state depends on the result, or the owner's request waits for it. What failed is stored in the same transaction. All other messages are stored in the transaction of their event and sent right after it. If the server stops in between, a worker sends them after a minute.
7. **The text** waits in the database only while an attempt is left. It is encrypted with AES-256-GCM. The key is derived from the server secret with a label of its own, `dl/v1/outbox-payload`, and the value is bound to its row. It is deleted when the channel accepts the message, refuses it for good, has no attempt left, or the message loses its meaning.

## The retries and the guards of the process

- **A check-in step counts as sent from the moment the first channel accepts it**, also when that is a retry. The full answer window starts at that moment (FR-NOT-13). The result counts only if the process still waits for this message: its ID is in `activation_process.message_id`.
- **When all attempts fail,** the process stays where it was, `deliveryFault` stays set, and the step is tried again at the next check-in time with a new link.
- **A waiting notice that nobody accepted pauses the countdown.** A retry that is accepted starts the full waiting period from the moment the attempt began (FR-NOT-14). The text is written for each attempt, and the end that it names is the end that counts, to the minute. The channels of this notice are tried one after the other: after the first success the others name the end that already counts.
- **A late result of an old step or an old episode** is written into the history and changes nothing else.
- **After an outage** (section 13.4) the retries of the message before a late event stop, also when the worker runs before the event. A late final check-in waits for the next check-in time, and until then no copy of the old one goes out. A retry that was already under way confirms nothing: neither the new check-in nor the new waiting period.
- **A button or link that reached the owner works.** The token of a check-in without a confirmed transport is in `pending_token_hash`. It answers until a new check-in replaces it, because a message can arrive although its result was a timeout.
- **A check-in that no channel took** is not late for the rule above, because its step waits for the next check-in time. So a retry of it does not start more than one hour after it was created. Before this rule, a server that came back at 03:00 sent the final check-in of the day before, and the trusted persons were asked at 04:00. Nothing could be released without the waiting period.
- **After a restore from a backup** ([`after-restore.sql`](../../../deploy/backup/after-restore.sql)) check-ins and waiting notices that waited for a retry are dropped in the transaction of the restore, before a worker starts. The owner may have answered or cancelled after the backup. The process sends new ones at their time, the link of an old check-in still answers, and all other messages are kept.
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
| Request to confirm | Trusted person: Telegram, otherwise SMS | Yes; then a new request 24 hours after the last one, until a channel takes it | Yes, history | The person confirms, the waiting period starts, cancellation |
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
| A check-in that no channel took does not go out at night after an outage, nor more than an hour after its time | NR-05, 13.4 | `afterAnOutageAnUnconfirmedFinalCheckInDoesNotGoOutAtNight`, `aCheckInIsNotSentMoreThanAnHourAfterItsTime` |
| After a restore an old check-in or waiting notice is not sent, and its text is gone; the fresh one starts the full window or period | 13.4 | `afterARestoreTheOldFinalCheckInIsNotRepeated`, `afterARestoreTheOldWaitingNoticeIsNotRepeated`, `tests/docker/backup.sh` |
| The link of a check-in without a confirmed transport answers until a new check-in replaces it | FR-ACT-16, 13.4 | `aCheckInThatArrivedWithoutConfirmationAnswersUntilItIsReplaced`, `aFinalCheckInWithoutConfirmationStartsNoWindowAfterAnOutageButAnswers` |
| The same for a waiting notice: the countdown stays paused until a retry of the new notice | NR-05, NR-09, 13.4 | `aRetryOfAReplacedWaitingNoticeDoesNotStartTheCountdown` |
| A retried waiting notice starts the full period once and names the end that counts, on every channel and also after midnight | FR-NOT-14 | `aRetriedWaitingNoticeStartsTheFullPeriodAgain`, `aRetriedWaitingNoticeNamesTheEndThatCounts`, `theOtherChannelOfAWaitingNoticeNamesTheSameEnd` |
| An answer, a cancellation, a deleted person, a used invitation: no more attempts, and the text is gone | 13.3 | `anAnswerStopsTheRetriesOfTheCheckIn`, `afterACancellationNeitherTheRequestNorTheWaitingNoticeIsRepeated`, `aDeletedPersonAndAUsedInvitationGetNoMoreSms` |
| The first channel that reaches a person ends the other one, and the two are never tried at the same time | 13.1 | `theFirstChannelThatReachesAPersonEndsTheOther`, `theChannelsOfOnePersonAreNotTriedAtTheSameTime` |
| No channel took the request to confirm: the person is asked again after 24 hours, every day until a channel takes it, and then no more; the state and the times of the process do not change | FR-NOT-04, 13.1 | `aRequestThatNoChannelTookGoesAgainAfterADay`, `theRequestIsRepeatedEveryDayUntilAChannelTakesIt` |
| No repeat beside a retry that is still open, after a cancellation, for an older activation or to a person who confirmed; a confirmation stops the retries too | 13.1, 13.3 | `aRequestWhoseRetryIsStillOpenIsNotRepeated`, `aCancellationStopsTheRepeatedRequest`, `aRequestOfAnOlderActivationIsNotRepeatedInTheNextOne`, `aPersonWhoConfirmedIsNotAskedAgain`, `aRetryOfTheRequestStopsWhenThePersonConfirmed` |
| One order of locks: the owner, then the contact or the delivery | 13.3 | `aResultWaitsForTheOwnerLockBeforeItTouchesTheDelivery`, `aFailedKeyCheckAndAChangeOfTheKeyDoNotBlockEachOther`, `KeyCheckReminderTests.theNoticeToTheOwnersAndAChangeOfTheKeyDoNotBlockEachOther` |
| The link of the last window is gone (410) when the process waits for an answer without a next event; an answer still counts | FR-ACT-16 | `theLinkOfAnEndedWindowIsGoneWhileTheProcessWaitsForAnAnswer` |
| Deleting the owner deletes the records | FR-OWN-11 | `aDeletedOwnerLeavesNoRecordsAndGetsNoMessage` |
| The owner sees `FAILED`, `RETRYING` and `ACCEPTED` for the SMS of an invitation | 13.1 | `theOwnerSeesHowTheSmsOfAnInvitationWent` |
| No token, phone number, Telegram ID, name, address or text in any column of the records and the history, and none in the log | NFR-SEC-07 | `theRecordsAndTheLogHoldNoPersonalData` |
| The text is encrypted, bound to its row and deleted at the end; one that cannot be read ends as `FAILED` with the category `UNREADABLE` | 13.3 | `PayloadCipherTests`, `theTextIsDeletedWhenAChannelAcceptsTheMessage`, `aTextThatIsNotAMessageEndsTheDelivery` |
| Answers of the Bot API and of SMTP are sorted into transient and permanent | 13.3 | `BotApiAnswersTests`, `SmtpAnswersTests` |

## Known limits

- **A message can arrive twice.** When a provider took a message but its answer was lost, the next attempt repeats it. Neither Telegram nor SMTP offers a key against repetition. The link and the button of a retried check-in are the same.
- **A stop during the first attempt of a step leaves no trace.** That attempt runs inside the transaction of the step, so the token, the delivery and the attempt are undone. A message that went out all the same is not in the records, and its link and button say that the check is over. After the restart the step is sent again with another link. A stop during a retry loses nothing: the token and the records were stored before.
- **The records are not cleaned up.** Rows of `delivery` and `delivery_attempt` stay until the owner, the person or the Telegram user is deleted. They hold no text after the last attempt, but their number only grows; there is no retention period yet.
- **"Accepted" is not "delivered".** For SMS the emulator gives a Telegram acknowledgement. Delivery reports (13.2), a known bounce after SMTP accepted the email (NR-08) and authenticated callbacks need a real provider and are not implemented.
- **No circuit breakers** (13.3). At most 200 deliveries of a channel are tried in one run, and every call has a time limit.
- **Demo.** The retries follow the real clock while the process runs faster, so at 1 day = 10 seconds the next step usually replaces a retry.
- **A name can outlive its deletion for minutes.** A notice that a person declined names them, as the owner typed the name. While the notice waits for a retry, the name is in its encrypted text, although the row of the person no longer has it. The text is deleted after the last attempt, 15 minutes after the first one, or up to 72 hours when a provider asks to wait 24 hours each time.
- **The history is not the full list of attempts.** The attempts of the trust network (invitations, key checks, notices about persons) are only in the records. So is an attempt that a stop of the server cut off: its line is missing, and the numbers around it show the gap.
- **A changed server secret** makes the waiting texts unreadable, and so can an update of the server that changes their format. Those messages end as `FAILED` with the category `UNREADABLE`; the process sends its next ones as usual.
- **Not checked:** real providers, a real network failure, and a restart of the whole server during a sending. The last one is replaced by a new worker on the same database.
