# DIP-43: verification of the activation engine

Checked on 17.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, Quartz from the Spring Boot BOM;
- PostgreSQL 18 in Testcontainers;
- CI: Ubuntu with Temurin 21.

Part 1 covers the owner's side of the process, by contract v0.8.0 ("The owner's channels", "Activation"):
- the owner's channels: the Telegram account bound with a single-use bot link, and the SMS number verified with a code (`OwnerChannels`);
- the process: arming, check-ins by Telegram and SMS, the repeated and final check-ins, AWAITING_CONFIRMATION, answers, cancellation, and the return to NOT_ARMED (`ActivationEngine`);
- due events: one periodic Quartz job and `/dev/clock/advance` (`DueEvents`, ADR 0006);
- the history (`GET /activation/history`) and the check-in page of the SMS link (`/checkins/{token}`);
- `409 ACTIVATION_IN_PROGRESS` for changes of capsules, persons, settings and channels during the process.

Part 2 (17.12.2026) covers the trusted persons' and recipients' side:
- the request to trusted persons, their signed confirmations and withdrawals (`Confirmations`);
- the waiting period with its notices, the release and the recipients' capsules (`Release`);
- migration `V8__confirmations_release.sql`.

## How it works

1. The owner binds Telegram and/or verifies an SMS number, chooses the channels in the settings, and arms the process when the configuration is ready. Arming counts as an answer.
2. The scheduled check-in is due `checkInIntervalDays` after the last answer, at `checkInTime` in the owner's time zone. Sending it moves the process to CHECK_IN_PENDING. Without an answer, the repeated check-in follows 2 days later and the final one 1 day after that; one hour after the final one, the process moves to AWAITING_CONFIRMATION.
3. The Telegram check-in has an "I'm OK" button that counts only for the owner's linked account. The SMS check-in has the link `<web origin>/checkin#<token>`; the page shows the check-in and answers only with its button. Each step has a new token.
4. A step counts as sent only when a chosen channel confirmed transport. Otherwise the process keeps its state, shows `deliveryFault`, and tries the same step again at the next check-in time; the answer window starts at the confirmed send (FR-NOT-13).
5. The confirmations needed are the owner's k, or more while a capsule still has shares made with a larger k. ACTIVE needs at least that many trusted persons who can really confirm: their key is VERIFIED, and they hold a share of every committed capsule sealed to exactly this key. When that stops, the process returns to NOT_ARMED and the owner gets an email and a Telegram message.

6. When the final check-in goes unanswered, every trusted person gets a Telegram message with a button to the Mini App, or an SMS with the bot link when Telegram does not take it. A confirmation is accepted only when it is signed with the person's current key (`dl/v2/confirmation`), its `issuedAt` is within 10 minutes of the real clock, and its items are exactly the pairs of the task; a second one of the same person replaces the first. An accepted confirmation counts only when the person can really confirm at that moment (rule 5). Otherwise its shares are stored, but it is not in the number that `GET /activation` shows and does not start the waiting period. A confirmation that already counts stays when the person loses the key later. The task lists only shares sealed to the person's current key, because the phone cannot open the others; a person without such a share gets 404 like a person without shares.
7. The waiting period starts when the number of confirmations that count (rule 6) reaches the number needed (rule 5): the largest of the owner's k and the k of every stored share set. Then every capsule has at least the k shares of its own for each recipient whose key stayed VERIFIED while the persons confirmed. The owner is told at its start and every 24 hours by email, Telegram and SMS; when no channel confirms a notice, the countdown pauses, and the next confirmed notice starts the full waiting period again (FR-NOT-14).
8. At its end the process is RELEASED. Each capsule becomes AVAILABLE after its release delay, and its recipients get a Telegram message. A recipient sees the capsule, gets the shares the trusted persons sealed to their key, and downloads the ciphertext.
9. A cancellation deletes the confirmations, tells the trusted persons, and blocks a new activation until every capsule has a new key version. Until then a re-split of the current key is refused with `REKEY_REQUIRED`; only a commit with a new key version is accepted.

## Rules and their tests

The tests are in [`OwnerChannelsTests`](../../../src/backend/src/test/java/kz/dlp/telegram/OwnerChannelsTests.java), [`ActivationProcessTests`](../../../src/backend/src/test/java/kz/dlp/telegram/ActivationProcessTests.java) and [`DueEventsJobTests`](../../../src/backend/src/test/java/kz/dlp/activation/DueEventsJobTests.java). The business clock equals the security clock outside the demo, so the tests move the clock, process the due events themselves and log in again. The bots' messages and the emails are recorded; every answer is checked against the contract.

| Rule | Source | Tests |
|---|---|---|
| A single-use bot link of 15 minutes binds the owner's Telegram account; a used, replaced or expired link is refused; a Telegram account belongs to one owner; unbinding works | Contract | `aSingleUseLinkBindsTheOwnersTelegram`, `aLinkExpiresAfterFifteenMinutesAndANewOneReplacesIt`, `aTelegramAccountBelongsToOneOwner` |
| A 6-digit SMS code verifies the number: a wrong code is 422 and counted, 5 attempts and 10 minutes, then 410; the session shows the masked number | FR-ACT-02, contract | `theCodeFromTheSmsVerifiesTheNumber`, `aCodeHasFiveAttemptsAndTenMinutes` |
| Links and codes: each at most one a minute and 10 in 24 hours, then 429 with the wait of the limit that refuses in `Retry-After`; a number that never subscribed to the SMS emulator gets no code | Contract v0.9.0 | `codesAndLinksAreLimitedToOneAMinuteAndTenADayBecauseEachCostsAMessage`, `aNumberThatNeverSubscribedGetsNoCode` |
| A code replaced by a newer one fails and the newer one still works: counting the attempt, comparing and binding the number are one transaction under the owner lock that a new code request takes too (review of #62) | Contract | `aCodeReplacedByANewerOneFailsAndTheNewerOneStillWorks` |
| An upload during the process is refused with `ACTIVATION_IN_PROGRESS` before its body is read (review of #54) | Contract | `CapsulesTests.anUploadDuringACheckInIsRefusedBeforeItsBodyIsRead` |
| `activationId` is the same on every read in NOT_ARMED, from the first one, and arming keeps it | Contract v0.9.0, `ActivationState` | `theActivationIdStaysTheSameFromTheFirstReadThroughArming` |
| The first read and the first arm at once both succeed with one `activationId` (no deadlock); a read of a stored process writes nothing and does not wait for an owner transaction (review of the fix above) | Contract, `OwnerLock` | `theFirstReadAndTheFirstArmAtOnceBothSucceedWithOneActivationId`, `aReadOfAStoredProcessDoesNotWaitForAnOwnerTransaction` |
| A new link, or the deletion of the account, at the moment the bot uses the old link: no deadlock, and the old link is refused | Contract, `OwnerLock` | `aNewLinkWhileTheBotUsesTheOldOneDoesNotDeadlock`, `aLinkOfAnAccountDeletedAtTheSameTimeIsInvalid` |
| Arming needs a ready configuration (`NOT_READY` with the readiness issues, among them `CHANNEL_NOT_LINKED`); arming counts as an answer, the first check-in is due at 10:00 after the interval; arming again changes nothing | FR-INV-07, FR-ACT-01, FR-NOT-09 | `armingNeedsAReadyConfiguration` |
| Silence: scheduled, repeated after 2 days, final after 1 more day, AWAITING_CONFIRMATION exactly one hour after the final one; an old step's button no longer works; the dashboard answer is refused with `CANCEL_REQUIRED` there | FR-ACT-03, FR-ACT-07 | `silenceEscalatesThroughThreeCheckInsToAwaitingConfirmation` |
| The button of the owner's linked account answers, another account's press does not; the dashboard answers too; the next check-in is scheduled from the answer | FR-NOT-02 | `theOwnersButtonOrTheDashboardAnswersAndSchedulesTheNextCheckIn` |
| The SMS link opens a page that changes nothing; only its button answers; a used token is 410 | FR-ACT-16, FR-NOT-03 | `theSmsLinkOpensAPageThatAnswersOnlyWithItsButton` |
| Without confirmed transport the step is not missed: ACTIVE with `deliveryFault`, one attempt per day, ten days of failures never escalate; after recovery the window starts at the confirmed send | FR-NOT-13 | `aCheckInWithoutConfirmedTransportIsNotMissed` |
| Cancellation only after trusted persons were asked (`NOTHING_TO_CANCEL` before), needs the authentication key (401), returns to ACTIVE with a new activation ID and `rekeyRequired` | FR-ACT-10, FR-CRY-18 | `onlyAProcessThatAskedTrustedPersonsCanBeCancelled` |
| During CHECK_IN_PENDING changes get `ACTIVATION_IN_PROGRESS`; a larger k than the verified trusted persons returns ACTIVE to NOT_ARMED, and the owner gets an email and a Telegram message | Contract, section 7.5 | `changesWaitUntilTheOwnerAnswersAndTooFewTrustedPersonsStopTheProcess` |
| `ActivationState.k` is the number of confirmations needed: the largest of the owner's k and the k of every stored share set. After 3 → 2 it stays 3 until every capsule has new shares or is deleted; a larger k counts at once | FR-ACT-04, FR-CRY-04 | `aLowerKCountsOnlyWhenEveryCapsuleHasNewShares` |
| ACTIVE returns to NOT_ARMED when too few persons can confirm: a removal after a lowered k; a lost key while another person's share is sealed to a replaced key; a removal while a new person holds shares of only some capsules. A person who is only added never stops the checks | Section 7.5, FR-CRY-17 | `aRemovalStopsTheChecksWhenTheStoredSharesNeedMorePersonsThanTheNewK`, `aPersonWithAReplacedKeyCountsOnlyWithANewShare`, `aNewPersonNeverStopsTheChecksAndCountsOnlyWithAShareOfEveryCapsule` |
| The email and the Telegram message about stopped checks say to open the cabinet, which shows what is missing, updates the keys and starts the checks again | Section 7.5 | `changesWaitUntilTheOwnerAnswersAndTooFewTrustedPersonsStopTheProcess` |
| Two processors at once send every check-in once (ADR 0005, check 3) | ADR 0006 | `twoProcessorsAtOnceSendEveryCheckInOnce` |
| The periodic Quartz job processes a due event by itself | ADR 0006 | `theJobProcessesAnEventWhoseTimeHasCome` |
| Every trusted person is asked with a Mini App button; the task lists the capsules with the person's share and the recipients' VERIFIED keys; k − 1 confirmations or a repeated one do not start the waiting period; a withdrawal counts down; the k-th starts it, and the owner gets the start notice by email and Telegram; no withdrawal during the waiting period | FR-ACT-08, FR-ACT-09, FR-ACT-12, FR-NOT-04, FR-TRU-05 | `trustedPersonsAreAskedAndTheKthConfirmationStartsTheWaitingPeriod` (in `ConfirmationReleaseTests`) |
| A confirmation counts only signed with the person's key (`SIGNATURE_INVALID`), with `issuedAt` within 10 minutes (`ISSUED_AT_OUT_OF_RANGE`), with exactly the task's pairs (`ITEMS_MISMATCH`), without `null` among them (`INVALID`), for the current episode (`STALE_ACTIVATION`), and only in AWAITING_CONFIRMATION; a recipient has no task | FR-CRY-16, FR-ACT-08 | `aConfirmationCountsOnlySignedRecentAndExact` |
| The release lists a capsule under its delay as SCHEDULED without a title and refuses its keys (`NOT_AVAILABLE`); after the delay the recipient is told, sees it AVAILABLE, gets the share sealed to them and the ciphertext; a trusted person who is no recipient gets 404 | FR-ACT-11, FR-ACT-15, FR-NOT-06, FR-TRU-08, FR-TRU-09 | `theReleaseGivesTheRecipientTheSharesAndTheContentAfterTheDelay` |
| Without a confirmed owner notice the waiting period pauses: thirty days never release; the next confirmed notice starts the full period again | FR-NOT-14 | `withoutAConfirmedNoticeTheWaitingPeriodPausesAndStartsAgain` |
| A capsule is released only to the recipients who have k shares of their own, where k is the one the capsule was split with: a recipient whose key was lost between two confirmations has one share, does not see the capsule and gets 404 for its keys (review of #63) | FR-ACT-11, contract v0.8.0 | `aRecipientWithoutKSharesOfTheirOwnGetsNothing`, `aCapsuleSplitWithALargerKIsNotReleasedToARecipientWithFewerShares`, `aCapsuleSplitWithASmallerKIsReleasedToARecipientWithEnoughShares` |
| With k lowered from 3 to 2 and the old shares still stored, two confirmations do not start the waiting period; the third does, and the recipient gets three shares | FR-ACT-08, FR-CRY-04 | `aLowerKWithoutNewSharesStillNeedsTheConfirmationsThatOpenTheCapsule` |
| A confirmation counts only from a person with a VERIFIED key and a current share of every capsule: a person added while only one of two capsules was split again, and a person with a replaced key and a new share of only one of two capsules, are accepted but not counted; withdrawing such a confirmation leaves the others. Both capsules then open with their own k shares. A share sealed to an earlier key is not in the task, and with no other share the task is 404. A counted confirmation and its shares stay when the person's key is replaced. When too few persons can still confirm, the process waits, and the owner can cancel | FR-ACT-08, FR-ACT-12, FR-CRY-17 | `aPersonWithSharesOfOnlySomeCapsulesDoesNotCount`, `aPersonWithAReplacedKeyIsAskedOnlyForSharesSealedToItAndDoesNotCount`, `aCountedConfirmationStaysWhenThePersonsKeyIsReplaced`, `theProcessWaitsForTheOwnerWhenTooFewPersonsCanStillConfirm` |
| A withdrawal after the release is 409 `WAITING_PERIOD`, as during the waiting period, and the recipient keeps the shares | FR-ACT-12, FR-ACT-11 | `aWithdrawalAfterTheReleaseIsRefusedAndKeepsTheShares` |
| Reading, sending or withdrawing a confirmation for an owner whose account is deleted is 404, not 401 | Contract | `anOwnerWhoNoLongerExistsIsNotFound` |
| A recipient whose notice no channel accepted is tried again every hour, for at most 7 days, and is told once | FR-NOT-06, section 13.1 | `aRecipientsNoticeIsTriedAgainUntilAChannelTakesIt` |
| A cancellation deletes the re-sealed shares and tells the trusted persons; with the old capsule keys the process cannot reach AWAITING_CONFIRMATION again; a re-split of the old key is refused with `REKEY_REQUIRED`, and a re-split of the new one works; new key versions clear `rekeyRequired` | FR-ACT-10, FR-CRY-18 | `aCancellationDeletesTheConfirmationsTellsTrustedPersonsAndNeedsNewKeys` |
| Server down over the waiting-period notices or over the end: a fresh notice and the full period again, and the owner can cancel; a late notice that no channel takes pauses the countdown; a delay of up to one hour changes nothing | Section 13.4, FR-NOT-14, NFR-REL-01 | `anOutageOverTheWaitingPeriodStartsTheFullPeriodAgain`, `anOutageOverTheEndOnlyStartsTheFullPeriodAgainAndTheOwnerCanCancel`, `aLateNoticeThatNoChannelTakesPausesTheCountdown`, `anOutageOfAnHourChangesNothing` |
| Server down over the final check-in or its window, back more than an hour late (at 03:00): nothing is sent at night and nobody is asked; the final check-in goes out at the next check-in time with a new token and a full window; if it cannot be sent then, it is tried again a day later. Until then the button and the link that the owner already has still answer | Sections 13.3 and 13.4, FR-NOT-09, FR-NOT-13 | `anOutageInTheFinalWindowSendsTheFinalCheckInAgainAtTheNextCheckInTime`, `aFinalCheckInDueWhileTheServerWasDownWaitsForTheNextCheckInTime`, `theOldButtonAnswersUntilTheFinalCheckInGoesOutAgain`, `theOldLinkAnswersUntilTheFinalCheckInGoesOutAgain`, `theRepeatedFinalWindowEndsInTheRequestToTrustedPersons`, `aFinalCheckInThatCannotBeSentAgainIsNotMissed`, `anOutageOfAnHourAfterTheFinalWindowChangesNothing` |
| A check-in sent at 23:30 moves the next one by a day. One sent an hour late does not, and neither does one sent on the day before a change to summer time, which has 23 hours | Section 13.3, FR-NOT-13 | `aCheckInSentLateInTheDayKeepsItsFullWindow`, `aCheckInSentAnHourLateKeepsTheSchedule`, `aChangeToSummerTimeKeepsTheSchedule` |
| At demo speeds the ticks of the job are not lateness, also when events fall between two ticks. A move of `/dev/clock/advance` or of the owner's clock over the whole period releases once, with every notice and without a restart; `/dev/clock/advance` stops at most 1,000 times | ADR 0003, section 13.4 | `DemoSpeedTests`, `DevControllerTests`, `OwnerClockTests.aMoveOverTheWaitingPeriodReleasesOnceWithEveryNotice` |
| An event that always fails stops only its own owner: the events of other owners are processed in the same run and, in a move of the demo clock, at their own times; later events of the failing owner wait, and the next run tries the owner again | Contract, `advanceDemoClock`; NFR-REL-01 | `anEventThatAlwaysFailsStopsOnlyItsOwnOwner`, `anAdvanceProcessesTheEventsOfOtherOwnersAtTheirTimesWhenOneAlwaysFails` |

### Do the tests catch mistakes?

| Change | Tests that failed |
|---|---|
| A step that no channel sent counts as sent | `aCheckInWithoutConfirmedTransportIsNotMissed` |
| Any Telegram account may press the check-in button | `theOwnersButtonOrTheDashboardAnswersAndSchedulesTheNextCheckIn` |
| An upload checks the phase only after reading its body | `anUploadDuringACheckInIsRefusedBeforeItsBodyIsRead` |
| A confirmation with an old `issuedAt` counts | `aConfirmationCountsOnlySignedRecentAndExact` |
| `null` allowed inside arrays (`StrictJson` of DIP-38) | `aConfirmationCountsOnlySignedRecentAndExact` (500 instead of 422) |
| A waiting-period notice that no channel confirmed lets the countdown run | `withoutAConfirmedNoticeTheWaitingPeriodPausesAndStartsAgain` |
| One share is enough for a release to a recipient | `aRecipientWithoutKSharesOfTheirOwnGetsNothing` |
| Confirmations counted with the k of the settings only (the code before the fix) | `aLowerKWithoutNewSharesStillNeedsTheConfirmationsThatOpenTheCapsule` (WAITING_PERIOD after two), `aCapsuleSplitWithALargerKIsNotReleasedToARecipientWithFewerShares` |
| Every accepted confirmation counts (the code before the fix) | `aPersonWithSharesOfOnlySomeCapsulesDoesNotCount`, `aPersonWithAReplacedKeyIsAskedOnlyForSharesSealedToItAndDoesNotCount` |
| The task ignores the key a share was sealed to (the code before the fix) | `aPersonWithAReplacedKeyIsAskedOnlyForSharesSealedToItAndDoesNotCount`, `aCountedConfirmationStaysWhenThePersonsKeyIsReplaced`, `theProcessWaitsForTheOwnerWhenTooFewPersonsCanStillConfirm` |
| A withdrawal is refused only in WAITING_PERIOD (the code before the fix) | `aWithdrawalAfterTheReleaseIsRefusedAndKeepsTheShares` (204, and one of two shares is left) |
| The release compares with the k of the settings (the code before the fix) | `aCapsuleSplitWithASmallerKIsReleasedToARecipientWithEnoughShares` (the recipient gets nothing) |
| ACTIVE counts every trusted person with a VERIFIED key (the code before the fix) | `aRemovalStopsTheChecksWhenTheStoredSharesNeedMorePersonsThanTheNewK`, `aPersonWithAReplacedKeyCountsOnlyWithANewShare`, `aNewPersonNeverStopsTheChecksAndCountsOnlyWithAShareOfEveryCapsule` (ACTIVE instead of NOT_ARMED) |
| A recipient's notice that no channel accepted is not tried again | `aRecipientsNoticeIsTriedAgainUntilAChannelTakesIt` |
| `GET /activation` of an owner without a process row reads without creating one | `theActivationIdStaysTheSameFromTheFirstReadThroughArming` (a second read gives another ID) |
| The limit of codes and links back to 5 in 24 hours without the minute | `codesAndLinksAreLimitedToOneAMinuteAndTenADayBecauseEachCostsAMessage` (the second code at once is accepted) |
| `findOrCreate` inserts the NOT_ARMED row on every read, without the owner lock (the first version of the fix) | `theFirstReadAndTheFirstArmAtOnceBothSucceedWithOneActivationId` (deadlock, arm or read gets 500), `aReadOfAStoredProcessDoesNotWaitForAnOwnerTransaction` (the read waits until the owner transaction ends) |
| The bot uses the link before it takes the owner lock (the code before the fix) | `aNewLinkWhileTheBotUsesTheOldOneDoesNotDeadlock`, `aLinkOfAnAccountDeletedAtTheSameTimeIsInvalid` (deadlock in both) |
| A late waiting-period notice keeps the old end (the code before the fix) | `anOutageOverTheWaitingPeriodStartsTheFullPeriodAgain`, `anOutageOverTheEndOnlyStartsTheFullPeriodAgainAndTheOwnerCanCancel` |
| A late end of the waiting period releases (the code before the fix) | `anOutageOverTheEndOnlyStartsTheFullPeriodAgainAndTheOwnerCanCancel` (RELEASED) |
| A late end of the final window asks the trusted persons (the code before the fix) | `anOutageInTheFinalWindowSendsTheFinalCheckInAgainAtTheNextCheckInTime`, `theOldButtonAnswersUntilTheFinalCheckInGoesOutAgain`, `theOldLinkAnswersUntilTheFinalCheckInGoesOutAgain`, `theRepeatedFinalWindowEndsInTheRequestToTrustedPersons`, `aFinalCheckInThatCannotBeSentAgainIsNotMissed` |
| A late final check-in goes out at once | `aFinalCheckInDueWhileTheServerWasDownWaitsForTheNextCheckInTime` (a message at 03:00) |
| The next step ignores how late the last check-in was sent (the code before the fix) | `aCheckInSentLateInTheDayKeepsItsFullWindow` |
| The next step without the tolerance of one hour | `aCheckInSentAnHourLateKeepsTheSchedule`, `aChangeToSummerTimeKeepsTheSchedule` |
| The next step measured in days of 24 hours | `aChangeToSummerTimeKeepsTheSchedule` |
| The tolerance is one hour also at demo speeds | `theJobWalksThroughTheWaitingPeriodWithoutARestart` (two of three speeds) |
| The fresh notice names the old end | `anOutageOverTheWaitingPeriodStartsTheFullPeriodAgain` |
| `/dev/clock/advance` moves in one jump (the code before the fix) | `anAdvanceStopsAtEveryEventAndReleasesAfterOneWaitingPeriod`, `anAdvanceWalksThroughTheCheckIns`, `anAdvanceProcessesTheEventsOfOtherOwnersAtTheirTimesWhenOneAlwaysFails`, both tests of `DevControllerTests` |
| A failed event ends the run (the code before the fix) | `anEventThatAlwaysFailsStopsOnlyItsOwnOwner`, `anAdvanceProcessesTheEventsOfOtherOwnersAtTheirTimesWhenOneAlwaysFails` |

## Found and fixed

**An outage could end in a release without warnings (TLA+ model, DIP-30, 23.12).** The model of the process had a server that may be down when an event becomes due. TLC found that a late WAITING_NOTICE kept the old end of the waiting period; when that end had passed too, the same run of the job sent the notice and released the capsules. On the backend, 8 days without the job after the start of a 7-day waiting period gave the notice, RELEASED and CAPSULE_AVAILABLE at the same time: the owner had one notice in 8 days and no time to cancel. The model also showed that a check-in sent late in the day got a shorter window (10.5 hours instead of 24 for a repeated check-in at 23:30), and that the final window could pass while the server was down. Now `LateEvents` decides what is late, and rule 4 of section 13.4 applies. `/dev/clock/advance` jumped over all events at once and would have looked like an outage, so it now stops at every event, as the owner's clock always did.

**The first version of that fix sent the final check-in at night and could lose an answer (review, 24.12).** After an outage the final check-in went out at once, for example at 03:00, and the trusted persons were asked at 04:00. Its new token also replaced the old one, so an answer that Telegram had kept for the bot during the outage was refused when the job ran first. Now a late final check-in waits for the next check-in time, and the old token stays valid until then.

**One event that always failed stopped the events of all owners (review of the TLA+ model, 24.12).** A run of the job ended at the first exception, and the next run read the same event first again. No check-in, notice or release of any other owner was processed. The review found it when it checked the claim of the model that the rows of different owners are independent. Now the owner of a failed event is left out for the rest of the run only.

**A lowered k gave capsules that nobody could open (testing of the cabinet, 22.12).** The engine counted confirmations with the k of the settings, while the shares of a capsule keep the k they were made with until the owner's browser splits the key again. With k lowered from 3 to 2 and the shares not updated, two confirmations were enough for the process and too few for the capsule: the recipient got two shares of a key that needs three. The number needed now covers the stored shares, and ACTIVE counts only persons who hold a current share of every committed capsule. The check runs after a change of k, a role or a removal, a declined role, and a lost or replaced key. A commit of shares, a deleted capsule and a newly verified key can only add persons who can confirm or lower the number needed, so they do not run it.

**A confirmation without shares of every capsule started the waiting period (review of the k fix, 22.12).** Confirmations were counted per person. A person added while only some capsules were split again, or a person with a replaced key and old shares, counted like the others, so another capsule could end with fewer shares than its k and was not released. The number now contains only persons who could confirm every capsule at that moment; `confirmation.counted` stores it.

**A withdrawal after the release destroyed shares (review, 22.12).** RELEASED keeps the `activationId`, and a withdrawal was refused only in WAITING_PERIOD. A trusted person could still delete the confirmation, and with it the shares that recipients open the capsule with; a capsule with k = 2 was left with one share for good. A withdrawal now works only in AWAITING_CONFIRMATION.

**The bot's Start could deadlock with a new link (final review, 22.12).** `bindTelegram` deleted the row of the link and then took the owner lock. A request for a new link, or the deletion of the account, takes the owner lock first and then writes the same row, so each waited for the other and PostgreSQL ended one of them with "deadlock detected". Now `bindTelegram` finds the owner of the link, locks the owner and only then uses the link. A link that was replaced or deleted in the meantime is refused like any invalid link.

**`activationId` changed on every read in NOT_ARMED (found by API testing on the stand, 20.12).** An owner who had never armed had no row in `activation_process`, and each read made up a new random ID. The first `GET /activation` now stores a NOT_ARMED row with its ID (`ActivationStore.findOrCreate`); arming keeps it, and only a cancellation starts a new one.

**The first version of that fix deadlocked with the first arm (found in review, 21.12).** `findOrCreate` ran `insert … on conflict do nothing` on every read and without the owner lock. Its foreign-key check waited for the owner row that a concurrent arm held, while the arm waited for the inserted row: PostgreSQL broke the cycle with "deadlock detected", a 500. Later reads also waited behind any uncommitted change of the row, such as a move of the owner's clock that sends messages. Now a stored row is read with a plain select; only an owner without a row takes the owner lock, inserts and reads again.

**One typo locked the owner out of codes for a day (found by API testing on the stand, 20.12).** Codes and links were limited to 5 in a rolling 24 hours, so five quick tries at a mistyped number refused the next code for about 24 hours. Contract v0.9.0 sets, per owner and kind, at most one a minute and 10 in 24 hours; `OwnerChannels` now checks both, and `Retry-After` is the longer of the two waits.

**A re-split was accepted while new keys were required (22.12).** After a cancellation `PUT /capsules/{id}/shares` stored new shares of the old key version, although the contract refuses it. It now answers 409 `REKEY_REQUIRED`.

## Decisions made in the code

- **The first commit of shares saves the default k** (DIP-39). `capsules` publishes `SharesCommitted`, and `activation` saves its settings in the same transaction.
- **k moved to the trust module.** Capsules checked their shares against k through the activation module, and the engine needs the capsules, so the dependency is now capsules → trust only.
- **The check-in page needs no session.** A browser that has the owner's session would otherwise turn the page's POST into a CSRF refusal; like the auth operations without a session, it needs the Origin of the web application.
- **One token per step** serves the SMS link and the Telegram button. A step that could not be sent keeps the previous token.
- **The owner is notified by email and Telegram** when the process stops; the email's result is not known before the commit, so the history shows the attempt without a result.
- **Messages are sent inside the transaction of their step.** The bot and the SMS emulator give up after 5 seconds.
- **`issuedAt` is a string in the contract.** With `format: date-time` the generated server parsed it and lost the exact string that the signature covers, so no confirmation could ever verify (found while writing part 2; contract v0.8.0).
- **The waiting-period notice is sent by email now, not after the commit,** so its transport is known before the countdown decides.
- **Blocked recipients** (no VERIFIED key at the confirmation) get nothing from this activation, as the contract says.
- **A trusted person with nothing to re-seal** (no current share sealed to their current key, for a recipient with a VERIFIED key) gets 404 for the task.

## Known limits

- **A process that already asked is not stopped.** ACTIVE is the only state that returns to NOT_ARMED. When a trusted person loses the key or gives up the role in CHECK_IN_PENDING, the next scheduled check-in after an answer stops the checks. In AWAITING_CONFIRMATION the process then waits until enough persons who can confirm every capsule do so or the owner cancels; it never releases a capsule with too few shares. Confirmations that are already stored stay valid.
- **The process can wait although one capsule could be opened.** Example: k = 2, A and B hold shares of capsules X and Y, D was added and only X was split again. The check-ins expire, A loses the key, B and D confirm. X has two shares, but D's confirmation does not count, so the process stays in AWAITING_CONFIRMATION without end. The owner can cancel.
- **A confirmation cannot be withdrawn in the Mini App after the key was replaced.** The Mini App takes the `activationId` for the withdrawal from the task, and with a new key the task is 404. The confirmation keeps counting; the owner can cancel.
- **A recipient's key lost after the confirmations.** The shares are sealed to the lost key. The recipient is still told that the capsule is available, but cannot open it, and the server cannot repair this.
- **FR-INV-08 expiry** (deleting the name and phone 14 days after an unanswered invitation) and the **180-day key check reminder** (FR-CRY-10) are not scheduled yet. The bot no longer promises the deletion after 14 days.
- **FR-CRY-15** (asking more trusted persons after an invalid share) is not there; the Mini App reports invalid shares.
- **Notification attempts** are lines of the history with the channel and the result; the full log of FR-NOT-12 (attempt numbers, provider IDs) is not there.
- **The check-in page** is the frontend's part.
- **Kazakh texts** need a native speaker's reading.

## Not checked yet

- **Real bots and phones**, and the demo stand at 1 day = 10 seconds. The minimum window of 15 seconds of real time is computed by the clock, but no test runs the demo profile through a whole escalation.
