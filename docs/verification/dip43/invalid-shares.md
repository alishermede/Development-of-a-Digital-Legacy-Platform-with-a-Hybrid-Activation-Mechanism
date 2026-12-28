# DIP-43: invalid shares after the release (FR-CRY-15, T-18)

Design of 23.12.2026, contract v0.10.0.

**The problem.** A capsule is released to a recipient who has at least k shares. The server stores them but cannot read them. If a trusted person sealed a damaged or false share, fewer than k good shares may be left, and the capsule does not open although other trusted persons still hold good shares.

**Who reports.** The recipient's Mini App. It tries every k-subset and checks the rebuilt key against the encrypted title. If one subset works, the capsule opens, the Mini App shows how many shares are invalid, and nothing is reported. If none works, it calls `POST /mini/capsules/{capsuleId}/invalid-shares` with the shares it could not use, exactly as it received them. When no subset works, nobody can tell a good share from a bad one, so these are all shares, or, if the shares that open are fewer than k, only the ones that do not open.

**What the server does.** Under the owner lock it finds the trusted persons it may ask about this capsule and recipient. Such a person has a VERIFIED key, holds a share of the current key version sealed to exactly this key, and either has not sent a share for this recipient or sent one that was just reported. If nobody can be asked, or these persons and the usable shares are together fewer than k, the answer is `NOT_ENOUGH_PERSONS`: nobody is asked, and the Mini App tells the recipient that the capsule cannot be opened. Usable are the shares left out of the report; when the report names every share, the good ones among them are unknown, so each still counts as possibly good. Otherwise each of these persons gets an open request, the answer is `REQUESTED`, and then the persons get a message and the owner is told on every channel. That is a request, not a promise: the persons may not answer, and a share that was not reported can still be bad.

**How a trusted person answers.** With the operations of a confirmation. `GET /mini/confirmations/{ownerId}` gives, after the release, a task with `afterRelease: true` and only the requested capsules and recipients. `POST` takes the same signed `dl/v2/confirmation`: it covers the owner, the person, the `activationId` of the release and every item, so no crypto format changes. The new share takes the place of the reported one of the same person, or is added. The bot tells the recipient about every new share, because each one can complete a subset that works, also together with a share that was reported although it is good.

| State of a request (capsule, recipient, trusted person) | Next |
|---|---|
| none | a report opens it |
| open: the person sees `SHARE_REQUESTED` | a valid answer closes it; a new report renews it, with a new message when the last one is a day old |
| closed: the recipient gets the new share | a report of this share opens it again |

**Messages.** A trusted person gets at most one message for an owner in 24 hours, and the owner at most one notice, whatever the number of capsules, recipients and reports: one person who sent bad shares usually sent them for every capsule, and one answer covers all open requests. The times are in `share_notice`, by the real clock.

Nothing is sent inside the transaction of a report or an answer. The rows are committed first; then `MessageQueue` (4 threads, 200 places, in memory) takes the right to send in a short transaction and calls Telegram, SMS and email with no lock and no connection. What happens to a message:

| Case | Result |
|---|---|
| The queue is full, or the server restarts before the right was taken | Not lost. The job `ShareRequestsJob` (every minute, `dl.activation.share-requests-tick`) finds the open requests and reports nobody was told of, for 7 days |
| A report within 24 hours of the last message | The job sends one message when the 24 hours are over: to a trusted person only if a request is still open, to the owner in any case, because the notice is about the report. Without a new report there are no reminders |
| The server stops between taking the right and the end of the sending | Not lost. The message counts as told only after a channel took it, so the job sends it again an hour after the restart. If a channel had already taken it, it comes a second time |
| A channel fails for a while | It is tried again 1, 5 and 15 minutes later ([`delivery-attempts.md`](../dip27/delivery-attempts.md)) |
| No channel accepts it | Not lost. The job sends a new message after an hour, until one message is accepted or 7 days after the last report are over: at most 168 messages for a report, however many capsules it concerns. A refused attempt does not use up the 24 hours. The history shows every attempt |
| The message to the recipient about a new share finds the queue full, or a restart cuts it off | Not lost: it is stored, and a worker sends it after a minute |

**What is kept.** Every answer stays whole in `share_answer` and `share_answer_item`: the signed time, the signature, and all shares in the order they were signed. The recipient gets the newest share of each person. So every stored signature can be checked later (T-19), also when only one pair was requested again. For the same reason `confirmation_share` now has the position of each share.

**What the server can check:** that the reporter is a recipient the available capsule was released to, that the reported values are shares they have now, that their key is VERIFIED, and the signature, the pairs and the time of an answer. **What it cannot check:** that a share is really bad, before or after.

**What a dishonest party gains**

| Who | Can do | Limit |
|---|---|---|
| Recipient | Report good shares: collect more shares of a key they can rebuild anyway, and trouble the trusted persons | Learns no names and not how many persons were asked. One request in 24 hours and 5 in 30 days for each capsule and recipient; one message to each person in 24 hours for all of them. No share is deleted by a report |
| Trusted person | Send a bad share again, or not answer | The same as at the confirmation; the others can still be asked. A share nobody reported cannot be replaced |
| Someone with the recipient's Telegram account but not the key | Report the shares, because a report needs the account only: the recipient's key is still VERIFIED. So they can trouble the trusted persons and use up the reports of 30 days | They read nothing: every share, also a new one, is sealed to the recipient's key. The same account can already report the key lost, which does more harm. With a new key of their own they get 409 `KEY_NOT_VERIFIED`, and after the release the owner cannot verify one |
| Server | Invent a report, or hide one | No new power: it can already ask for confirmations at any time, and the shares are sealed to the key shown in the task (T-03, FR-CRY-11). It learns nothing from the shares |

**What never changes:** k, the release, the capsule's date, the recipients, and who counted as confirming. A report never cancels anything.

**Not covered.** Two reports of all shares in a row do not say who cheated; with fewer than k good shares nobody can know. A recipient who lost the key gets nothing (section "Known limits" of [`activation.md`](activation.md)).

**More than 204 messages due at once** (4 being sent and 200 places in the queue), for example after a long stop: the rest is refused and comes with a later run of the job. While the queue is full, the notices about persons (`PersonNotices`) wait in the outbox, and a worker sends them after a minute. This is not expected at the size of this project.

The frontend does not report or answer yet.

## Rules and their tests

The code is `InvalidShares` in the `activation` module, with migration `V13__invalid_shares.sql`. The tests are in [`ConfirmationReleaseTests`](../../../src/backend/src/test/java/kz/dlp/telegram/ConfirmationReleaseTests.java).

| Rule | Test |
|---|---|
| Every share is reported: all who can send one are asked, the owner is told, nobody is named. An answer needs a valid signature and exactly the pairs of the task. It replaces the person's earlier share or adds one, the recipient is told, and the request closes. The process stays RELEASED with the same number of confirmations | `afterAReportOfEveryShareThePersonsWhoCanSendANewOneAreAskedAndTheirSharesReachTheRecipient` |
| The sender of a share nobody reported is not asked | `aShareNobodyReportedIsNotAskedForAgain` |
| Only the recipient who reported gets new shares and a message | `onlyTheRecipientWhoReportedGetsNewShares` |
| Too few persons: `NOT_ENOUGH_PERSONS`, nobody is told, the report is not counted. A lost or replaced key cannot be asked | `theRecipientLearnsWhenTooFewPersonsAreLeft`, `aPersonWhoseShareIsSealedToAnEarlierKeyIsNotAsked`, `theGoodSharesAndThePersonsToAskMustReachK` |
| One request in 24 hours (429 with `Retry-After`), five in 30 days (409 `REPORT_LIMIT`), by the real clock also when the demo runs faster; 20 reports an hour | `aReportIsLimitedToOneADayAndFiveInThirtyDays`, `theDayBetweenReportsIsRealTimeAlsoWhenTheDemoRunsFaster`, `reportsThatAskNobodyAreLimitedToTwentyAnHour` |
| With a Telegram that does not answer, a report and an answer return at once, no connection is in use, the persons already see the request and the recipient the new share | `messagesGoAfterTheCommitAndASlowTelegramHoldsNothing` |
| One message to a person and one notice to the owner in 24 hours for several capsules; a later request is told after that time, once, and only while it is open | `aPersonGetsOneMessageADayForAnOwnerWhateverTheNumberOfCapsules` |
| A message that no channel accepted is tried every hour until one is accepted, then the 24 hours count; after 7 days it is given up | `aMessageNoChannelAcceptedIsTriedAgainEveryHourUntilOneIsAccepted`, `aMessageIsGivenUpSevenDaysAfterTheReport` |
| A message interrupted by a stop of the server goes an hour later, once | `aRequestForANewShareInterruptedByAStopGoesAfterTheRestart` |
| The 24 hours and the 7 days of the messages are real time | `theDayBetweenMessagesIsRealTimeAlsoWhenTheDemoRunsFaster`, `theSevenDaysOfAWaitingMessageAreRealTimeAlsoWhenTheDemoRunsFaster` |
| The job runs by itself, and waits while earlier messages are in the queue | [`ShareRequestsJobTests`](../../../src/backend/src/test/java/kz/dlp/activation/ShareRequestsJobTests.java), `theJobWaitsWhileEarlierMessagesAreInTheQueue` |
| At a stop the queue closes after the jobs and the web server | `theQueueStopsAfterTheJobsAndTheWebServer` |
| A message the queue refused goes with the next run of the job | `aMessageThatWasNotSentGoesWithTheNextRunOfTheJob`, `theJobAlsoFindsARenewedRequestButTellsNobodyWhoCannotAnswer` |
| A report waits for the owner lock and then sees the shares of now | `aReportWaitsForTheOwnerLock` |
| A person who did not answer is asked again, also when their share is not in the new report; one with a new key shows no request | `aPersonWhoDidNotAnswerIsAskedAgainAndOneWhoCannotAnswerIsNot` |
| Every stored signature verifies, also after a second answer to only one of the pairs | `everyStoredSignatureCanBeCheckedAlsoAfterAPartialSecondAnswer` |
| Refused: a value that is not a share of now, an empty list, the same share twice (422), another person, a key that is not VERIFIED, a capsule before its date | `aReportNeedsTheRecipientsOwnCurrentSharesAndAVerifiedKey`, `aScheduledCapsuleCannotBeReported` |

Deliberate faults, each caught by at least one of these tests:
- a person whose share nobody reported is asked; a person with a lost key, or whose share is sealed to an earlier key, is asked;
- with every share reported, none counts as possibly good; with some reported, all count; the comparison with k is left out;
- no limit in 30 days, in 24 hours or in an hour; the 24 hours run on the business clock; the report takes no owner lock; an unknown value or a key that is not VERIFIED is accepted;
- the task after the release lists every capsule and recipient; an answer leaves the request open; a new share goes to every recipient of the capsule;
- a message counts as told when its right is taken, before the sending; a message is sent inside the transaction; the limit of one message a day is left out; the job forgets who was told or does not see that a request was renewed; the job is not scheduled, or runs while messages are waiting; there is no limit of 7 days; the times of the messages run on the business clock; a refused message counts as sent, or is tried again at once; the queue stops before the web server; a person who cannot answer is told;
- the order of the signed shares is not kept; an older answer wins over a newer one; equal shares count as different values.
