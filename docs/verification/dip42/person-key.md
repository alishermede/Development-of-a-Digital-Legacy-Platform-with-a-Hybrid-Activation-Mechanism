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

## Decisions made in the code

- **A change locks every owner of the person first.** A loss report or a new key changes the key status for several owners. It locks their rows in the order of their IDs, then the contact row. So an owner's share commit never sees half of a change, and two such changes never wait for each other in a circle.
- **A failed check is not one transaction.** The right to notify is taken in one SQL statement, which is kept although the answer is 422. Two failures at once notify once.
- **Challenges are kept in memory.** After a restart the Mini App asks for a new one. Only a user with a current key gets a challenge, so nobody can fill the memory from outside.
- **The lost keys are kept** in `lost_key`, so a key reported lost is never accepted again, even after several replacements.
- **Owners are notified by email**, their only channel until the owner's Telegram channel exists. The texts are in `PersonNotices` until the templates of DIP-46.

## Known limits

- **The 180-day schedule of FR-CRY-10 is not here.** The bot's reminder needs a periodic job; it comes with the activation (DIP-43). The time of the last check is already kept for it, and the Mini App may run the check every time it opens.
- **The bot has no button to give up a role yet.** FR-TRU-06 allows the bot or the Mini App; the Mini App screen is Aibyn's part (DIP-45).
- **A recipient who loses the key during an activation** (`blockedRecipients`): decided with the activation in DIP-43.
- **Kazakh texts** of the emails are written by the developer and need a native speaker's reading.

## Not checked yet

- **A real phone.** The Mini App screens for the key check, the loss report and the new key are Aibyn's part; the signature format is the one of the crypto core vectors (DIP-37).
