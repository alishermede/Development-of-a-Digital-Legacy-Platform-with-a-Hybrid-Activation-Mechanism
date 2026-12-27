# DIP-42: verification of the person's key

Checked on 15.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, Bouncy Castle 1.87;
- PostgreSQL 18 in Testcontainers;
- CI: Ubuntu with Temurin 21.

The code implements "The person's key" of contract v0.7.0:
- `trust` module ([`src/backend/src/main/java/kz/dlp/trust`](../../../src/backend/src/main/java/kz/dlp/trust/)): key checks, a lost key and its replacement, giving up a role (`PersonKeys`), the challenges (`KeyCheckChallenges`) and the emails to owners (`PersonNotices`);
- `telegram` module: 5 more operations of `MiniAppApi` (`GET` and `POST /mini/key-check`, `POST /mini/key/lost`, `PUT /mini/key`, `POST /mini/owners/{ownerId}/decline-role`), and `GET /mini/capsules`, which answers an empty list until the activation (DIP-43) can release a capsule;
- migration `V5__person_key.sql`: the time of the last key check and of the last failure notice, the lost keys, and the key changes of the last 24 hours.

One Telegram user has one key for every owner who accepted them (CON-02). So a loss report or a new key changes the key status for all of them at once.

## Rules and their tests

The tests are in [`PersonKeyTests`](../../../src/backend/src/test/java/kz/dlp/telegram/PersonKeyTests.java). Persons join through the bot and the Mini App as in DIP-41. The Mini App signs with a real Ed25519 key (Bouncy Castle) in the format of `signKeyCheck` of the crypto core. Emails are recorded instead of sent, and every answer is checked against the contract.

| Rule | Source | Tests |
|---|---|---|
| A key check needs a challenge of 32 random bytes, valid for 5 minutes of the real clock. A correct signature gives 204 and the server keeps the time of the check. Any answer uses the challenge up; a new challenge replaces the previous one; a used, replaced or expired challenge gives 410 and notifies nobody | FR-CRY-10, FR-TRU-07 | `aKeyCheckProvesTheKeyAndUsesUpTheChallenge` |
| A signature that does not verify gives 422 `KEY_CHECK_FAILED` and an email to every owner who accepted the person, at most once in 24 hours per person. The email names the person as the owner typed the name, and shows no phone | FR-NOT-05, FR-NOT-07 | `aFailedKeyCheckNotifiesEveryOwnerOnceADay` |
| A failed check and a role given up go by email, Telegram and SMS; the SMS names nobody. A lost key sends no SMS, and an unverified number gets none | FR-NOT-05, NFR-L10N-03 | `aFailedKeyCheckAndARoleGivenUpAlsoGoByTelegramAndSms`, `anSmsAboutARefusalOrAFailedKeyCheckFitsInTwoSegments`, `aNewKeySendsNoSmsAndAnUnverifiedNumberGetsNone` |
| Without a key there is nothing to check or lose: 409 `NO_KEY`; a new key without a loss report: 409 `KEY_NOT_LOST`; no role with the owner: 404. Without `initData` every new path gives 401 | Contract | `withoutAKeyThereIsNothingToCheckOrLose` |
| A loss report makes the key `LOST` for every owner, who are notified. The Mini App no longer gets the key, and a challenge issued before is refused. A second report notifies nobody. A new key is never a lost one and has 32 bytes; it is `UNVERIFIED` for every owner, even one who verified the old key, and they are notified again | FR-CRY-17, CON-02 | `aLostKeyIsLostForEveryOwnerAndNeverComesBack` |
| At most 5 loss reports and new keys in 24 hours per Telegram user, because each one notifies every owner; then 429 with `Retry-After` | Contract, NFR-SEC-05 | `lossReportsAndNewKeysAreLimitedBecauseEachNotifiesTheOwners` |
| Four loss reports at the same moment: all get 204, one change is recorded, each owner gets one email | Contract | `twoLossReportsAtOnceNotifyOnce` |
| Giving up a role ends it with one owner only: `DECLINED`, the name and phone are deleted, that owner gets an email; the roles with other owners stay | FR-TRU-06, FR-INV-08 | `decliningARoleEndsItWithOneOwnerOnly` |
| An owner reads the notices in their language | FR-NOT-01 | `anOwnerReadsNoticesInTheirLanguage` |
| A recipient's capsule list is empty before any release, instead of 403: the Mini App loads it after every acceptance | FR-TRU-08 | `aRecipientHasNoCapsulesBeforeAnyRelease` (in `InvitationsTests`) |

### Do the tests catch mistakes?

| Change | Tests that failed |
|---|---|
| `PUT /mini/key` accepts a lost key again | `aLostKeyIsLostForEveryOwnerAndNeverComesBack` |
| Every failed key check notifies the owners | `aFailedKeyCheckNotifiesEveryOwnerOnceADay` |

## The regular check every 180 days (23.12.2026, contract v0.10.0)

`KeyCheckReminders` in the `trust` module finds who is due. The hourly job of DIP-41 (`PersonUpkeepJob`) calls it, and all of it runs on the real clock. Migration `V12__key_check_schedule.sql` keeps the time of the registration, the request, the reminder, the notice to the owners, the last failed check and the acceptance of each invitation. The tests are in [`KeyCheckReminderTests`](../../../src/backend/src/test/java/kz/dlp/telegram/KeyCheckReminderTests.java).

| Rule | Source | Tests |
|---|---|---|
| 180 days after the last successful check or the registration the bot sends one message with a button that opens the Mini App. After 7 days without a reaction there is one reminder. After 7 more days every owner is told once. Then nothing until 180 days after the request | FR-CRY-10, FR-TRU-07 | `aRequestAReminderAndANoticeToEveryOwnerThenSilenceForTheRestOfThePeriod` |
| One message per Telegram user, not per owner; it names no owner and no phone | CON-02, FR-NOT-07 | the same test: the person has two owners |
| A check that succeeds before the request moves it; one that succeeds after it stops the reminder and the notice | FR-CRY-10 | `aCheckThatSucceededMeanwhileMovesTheRequest`, `aCheckAfterTheRequestStopsTheReminderAndTheNotice` |
| A failed check is a reaction: its own notice went out at once, or an earlier one less than 24 hours before | FR-NOT-05 | `aFailedCheckIsAReactionAndItsOwnNoticeIsEnough`, `aFailedCheckWithinADayOfAnEarlierFailureIsAReactionToo` |
| An owner whose invitation the person accepted after the request is not told about it | Contract, "The person's key" | `anOwnerWhosePersonAcceptedAfterTheRequestIsNotTold` |
| A new key after a loss starts a new period of 180 days | FR-CRY-10 | `aNewKeyAfterALossStartsANewPeriod` |
| A failure for one person does not stop the messages to the others | - | `onePersonsFailureDoesNotStopTheOthers` |
| With a Telegram that does not answer, a notice to the owner holds neither the request nor a connection | - | `aSlowTelegramHoldsNeitherTheRequestNorAConnection` |
| Nothing goes to a person whose key is lost or whom no owner has | FR-CRY-17 | `nothingIsSentWithoutACurrentKeyOrAnAcceptedOwner` |
| Messages go only from 10:00 to 18:00 in Kazakhstan | decision below | `messagesGoOnlyDuringTheDayInKazakhstan` |
| When Telegram refuses the message, an SMS with the bot link goes instead; the other people are still asked, and nothing is repeated before the next step | Section 13.1 | `aBlockedBotGetsTheSmsAndIsNotCalledAgainBeforeTheNextStep` |
| Four runs at once send one message; a check that succeeds while the message is prepared stops it. The tests hold the row, so the runs really wait for each other | - | `runsAtOnceSendOneMessage`, `aCheckThatSucceedsWhileTheMessageIsPreparedStopsIt` |
| An owner who linked Telegram gets the notice there as well as by email | Contract, "The owner's channels" | `anOwnerWithALinkedTelegramReadsTheNoticeThereToo` |

Deliberate faults, each caught by at least one of these tests:
- the step is claimed without checking again that it is due;
- the last successful check does not count; 179 days instead of 180;
- the request, the reminder or the notice to the owners is not limited to one in a period;
- a failed check does not count as a reaction; a lost key is asked about;
- the first or the last hour of the window is ignored;
- only the failures the owners were told of count; an owner of a later acceptance is told; a new key does not start a new period; one failure stops the others; the notice to the owner's Telegram is sent in the request.

Decisions:
- **A fixed window of hours.** The system does not know the person's time zone. Kazakhstan has one zone since 2024, and most users are there, so 10:00 to 18:00 of `Asia/Almaty` is used for all.
- **At most two requests in 180 days**: the request and one reminder. The step is claimed and its message stored in one transaction before the sending, so no step is done twice. Each message has the retries of [section 13.3](../../13-notification-reliability.md); after them it is not repeated before the next step. A retry can repeat a message whose first copy arrived without a confirmation.
- **The owner is told once, 14 days after the request**, not at the first silence: a person who is on holiday for a week is not a reason to worry the owner.
- **People who had a key before this version** count from their last check or, without one, from the day the contact was created.

## Decisions made in the code

- **A change locks every owner of the person first.** A loss report or a new key changes the key status for several owners. It locks their rows in the order of their IDs, then the contact row. So an owner's share commit never sees half of a change, and two such changes never wait for each other in a circle.
- **A failed check is one transaction** that is kept although the answer is 422: the failure, the right to notify and the stored notices. It locks the owners before the contact, like the other changes, because a stored notice also locks the row of its owner. The right to notify is taken in one SQL statement, so two failures at once notify once.
- **Challenges are kept in memory.** After a restart the Mini App asks for a new one. Only a user with a current key gets a challenge, so nobody can fill the memory from outside.
- **The lost keys are kept** in `lost_key`, so a key reported lost is never accepted again, even after several replacements.
- **Owners are notified by email, and by Telegram once they linked it** (since 23.12.2026 for every notice of this module). A failed check, a role given up and a declined invitation also go by SMS once the owner verified a number (FR-NOT-05, [section 13](../../13-notification-reliability.md)). All channels go through the outbox ([`delivery-attempts.md`](../dip27/delivery-attempts.md)): the messages are stored in the transaction of the event and sent after it, so a full queue or a restart only delays them. The texts are in `PersonNotices` until the templates of DIP-46.

## Known limits

- **The Mini App does not run the check by itself yet**, neither on opening nor with `?key-check=1`: the person has to press "Check the key" there. One tap (FR-TRU-07) needs a change of the frontend.
- **The bot has no button to give up a role yet.** FR-TRU-06 allows the bot or the Mini App; the Mini App screen is Aibyn's part (DIP-45).
- **A recipient who loses the key during an activation** (`blockedRecipients`): decided with the activation in DIP-43.
- **Kazakh texts** of the emails are written by the developer and need a native speaker's reading.

## Not checked yet

- **A real phone.** The Mini App screens for the key check, the loss report and the new key are Aibyn's part; the signature format is the one of the crypto core vectors (DIP-37).
