# DIP-39: verification of capsules, persons and shares

Checked on 15.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0;
- PostgreSQL 18 in Testcontainers;
- Docker 29.2.1, Docker Compose 5.1.0;
- CI: Ubuntu with Temurin 21.

The code is in four modules of the backend:
- `capsules` ([`src/backend/src/main/java/kz/dlp/capsules`](../../../src/backend/src/main/java/kz/dlp/capsules/)): the 8 operations of `CapsulesApi` in contract v0.5.0;
- `trust` ([`kz/dlp/trust`](../../../src/backend/src/main/java/kz/dlp/trust/)): the 6 operations of `PersonsApi`;
- `shares` ([`kz/dlp/shares`](../../../src/backend/src/main/java/kz/dlp/shares/)): storage of the sealed shares;
- `activation` ([`kz/dlp/activation`](../../../src/backend/src/main/java/kz/dlp/activation/)): `GET` and `PUT /activation/settings`. The other operations of `ActivationApi` come with DIP-43 and are closed until then.

The tables are created by migration `V3__capsules_persons_shares.sql`.

## Rules and their tests

The tests send real HTTP requests to the running application and check every answer against the contract. The security clock stands still until a test moves it.

Accepting an invitation needs the bot and the Mini App (DIP-41, DIP-42). Until then the tests write the contact of an invited person and their key into the database directly (`TestOwners.accept`, `changeKey`, `loseKey`). Everything the owner does goes through HTTP.

### Persons ([`PersonsTests`](../../../src/backend/src/test/java/kz/dlp/trust/PersonsTests.java))

| Rule | Source | Tests |
|---|---|---|
| A new person gets a single-use link to the stand's bot, valid for 14 days. The database keeps only the SHA-256 of its token. The list shows the name and a masked phone (`+7 701 *** ** 00`), never the full number | FR-INV-02, FR-INV-06 | `anInvitationHasASingleUseBotLinkAndTheListShowsThePerson` |
| One phone is one person of the owner; the person may have both roles. A second person with the same phone gets 409 `PERSON_EXISTS` | FR-OWN-06 | `onePhoneIsOnePersonWithBothRoles` |
| A wrong phone, no role, an empty name or a name over 80 characters gets 422 | Contract | `invalidPersonsAreRefused` |
| A name with a control character or a bidirectional control gets 422 with the detail `Invalid value: name.`; letters of any alphabet, apostrophes, hyphens and emoji stay allowed | Contract, "Conventions" | `aNameWithControlCharactersIsRefused` |
| A repeated role or more than two roles get 422, never merged | Contract, "Conventions" | `repeatedOrTooManyRolesAreRefused` |
| `null` among the roles gets 422 and is not dropped | Contract, "Conventions" | `nullInRolesIsRefusedAndNotDropped`, `UniqueItemsTests.nullInASetIsRefusedWithTheStrictTypes` |
| At most 5 trusted persons and 20 persons; a role change that passes the limit also gets 409 `LIMIT_REACHED` | FR-ACT-04, contract | `fiveTrustedPersonsAndTwentyPersonsAtMost` |
| A person who declined takes no place among the 5 and the 20 and does not count in the default k. The whole list, with the declined entries the owner has not deleted, has at most 100 entries | FR-ACT-04, contract | `personsWhoDeclinedDoNotCountInTheLimitsNorInTheDefaultK`, `theListOfPersonsIsBoundedWithTheDeclinedOnes` |
| Two tabs cannot pass the limit together: of four parallel requests for the fifth trusted person, one gets 201 | Contract | `twoTabsCannotPassTheLimitTogether` |
| At most 20 invitations, new or resent, in 24 hours. Then 429 with `Retry-After` until the oldest of them is 24 hours old | Contract | `twentyInvitationsInTwentyFourHours` |
| After 14 days the invitation is `EXPIRED`. A resend gives a new link, and the old one stops working | FR-INV-06, FR-INV-07 | `anInvitationExpiresAfterFourteenDaysAndResendGivesANewLink` |
| An accepted or declined invitation is not resent: 409 `INVITATION_ACCEPTED` or `INVITATION_CLOSED` | Contract | `acceptedAndDeclinedInvitationsAreNotResent` |
| The owner can verify only the current key of the person. Any change of the key makes it `UNVERIFIED` again; a lost key is `LOST` and is not shown | FR-CRY-11, FR-CRY-17 | `theOwnerVerifiesOnlyTheCurrentKey` |
| Rename, role change and deletion | FR-OWN-06 | `renameAndChangeRoles` |
| A person of another owner is not found (404) for every operation | Contract | `anotherOwnersPersonIsNotFound` |
| Every operation needs a session, and every change its CSRF token | Contract, "Authentication" | `personsNeedASessionAndChangesItsCsrfToken` |

### Capsules, content and shares ([`CapsulesTests`](../../../src/backend/src/test/java/kz/dlp/capsules/CapsulesTests.java))

| Rule | Source | Tests |
|---|---|---|
| A new capsule has the ID the browser chose, key version 0, no content and no shares. The same ID again gets 409 `CAPSULE_EXISTS` | Contract | `aNewCapsuleHasNoContentAndNoShares` |
| Recipients must be persons of this owner with the role of recipient, at least one | FR-ACT-14 | `recipientsMustBeTheOwnersRecipients` |
| A person who declined cannot be made a recipient: 422. A capsule that already has them can still be changed, freed of them and deleted | Contract | `aPersonWhoDeclinedCannotBecomeARecipientButCanBeRemoved` |
| At most 20 capsules | Contract | `twentyCapsulesAtMost` |
| The same recipient twice (also in another letter case) or more than 20 recipients get 422, never merged; `null` among them gets 422 too | Contract, "Conventions" | `repeatedOrTooManyRecipientsAreRefused` |
| An upload without `Content-Type` or with another type gets 415. A missing `X-DL-Key-Version`, or one that is not a whole number of at least 1, gets 422 with the detail `Invalid value: X-DL-Key-Version.` | Contract | `anUploadNeedsOctetStreamAndAValidKeyVersionHeader` |
| A capsule of another owner is not found (404) for every operation, the upload included | Contract | `anotherOwnersCapsuleIsNotFound` |
| Recipients and the release delay can be changed. A person who is a recipient of a capsule cannot be deleted or lose the role: 409 `RECIPIENT_IN_USE` | FR-OWN-04, contract | `recipientsAndDelayChangeAndAListedRecipientStays` |
| The content of version 1 becomes current only when its shares are committed, together with the new title and wrapped key. The download gives the same bytes with `X-DL-Key-Version` and `Content-Length`. A committed upload cannot be committed again; the same version can be re-split without an upload | Contract, FR-CRY-08 | `contentAndSharesOfVersionOneAreCommittedTogether` |
| A new upload replaces the pending one, and the old `uploadId` gets 409 `STALE_UPLOAD`. An upload must have the next version. After a commit only the current content is kept | Contract | `aNewUploadReplacesThePendingOne` |
| A pending upload expires after 24 hours of the real clock | Contract | `aPendingUploadExpiresAfterTwentyFourHours` |
| Content up to 50,000,029 bytes is uploaded without `Content-Length` and downloaded with the same SHA-256. The server threads allocate less than 16 MiB for the upload. One byte more gets 413 `TOO_LARGE` and leaves no pending upload | NFR-CAP-01 | `contentUpToTheLimitIsStreamedBothWays` |
| A declared `Content-Length` above the limit gets 413 before the body is sent. Fewer than 29 bytes get 422 | NFR-CAP-01 | `aDeclaredLengthAboveTheLimitIsRefusedBeforeTheBody` |
| The body of an upload goes to a reader that streams it, not to the default one that reads it into memory | ADR 0005 | `uploadBodiesAreNotReadIntoMemory` |
| Shares go exactly to the trusted persons whose keys are verified, with the owner's k: fewer persons, another k, a recipient instead of a trusted person or an unverified key get 409 `SHARES_MISMATCH` or `KEY_NOT_VERIFIED`; k above n, a missing `uploadId` at version 1, `copy` with k ≥ 2 or a wrong n get 422 | FR-CRY-04, FR-CRY-05, FR-CRY-17 | `sharesGoExactlyToTheTrustedPersonsWithVerifiedKeys` |
| Two commits of the same upload at once: one gets 204, the other 409. Two re-splits at once both get 204, and the stored set is one of the two, never a mix | Contract | `concurrentCommitsNeverMixTwoShareSets` |
| `sharesReady` follows the owner's settings and persons. It becomes false after a new k, a changed key (even once it is verified again, since the share was sealed to the old key) and a new verified trusted person. A person who has not accepted does not count. Taking the role away deletes the person's shares | FR-CRY-08, FR-CRY-17 | `readinessFollowsKKeysAndRoles` |
| The title changes only with the current version and while no upload is pending | Contract | `theTitleChangesOnlyWithTheCurrentVersionAndNoPendingUpload` |
| Deleting a capsule deletes its content, recipients and shares | FR-OWN-11 | `deletingACapsuleDeletesItsContentAndShares` |
| Deleting the account deletes its capsules (with content and shares) and persons, also a person listed as recipient. On its own, the database still refuses to delete a listed recipient | FR-OWN-11 | `deletingTheOwnerDeletesCapsulesAndPersonsButAListedRecipientStaysGuarded` |

### Activation settings ([`ActivationSettingsTests`](../../../src/backend/src/test/java/kz/dlp/activation/ActivationSettingsTests.java))

| Rule | Source | Tests |
|---|---|---|
| Before the first save: 30 days, `"10:00"`, `Asia/Almaty`, Telegram, k = 2 (k = 1 while the owner has exactly one trusted person), waiting period 7 days | FR-ACT-04, FR-NOT-09 | `defaultsBeforeTheFirstSave` |
| The first commit of shares saves the k in force, the default included: a second trusted person does not turn 1 into 2, and the removal of one of two does not turn 2 into 1. After it only `PUT /activation/settings` changes k. A refused commit saves nothing | FR-ACT-04 | `CapsulesTests.theFirstCommitKeepsTheDefaultKWhenAPersonComesOrGoes`, `CapsulesTests.aRefusedCommitKeepsNoK` |
| A save returns the total silence before trusted persons are asked: the interval + 3 days | FR-ACT-03 | `savedSettingsComeBackWithTheTotalSilence` |
| Values out of range, unknown time zones, a repeated channel and `null` among the channels get 422 and change nothing | Contract | `valuesOutOfRangeAreRefused` |

### Database ([`DatabaseMigrationTests`](../../../src/backend/src/test/java/kz/dlp/DatabaseMigrationTests.java))

| Rule | Tests |
|---|---|
| A person has a role; name and phone are both kept or both erased; one phone per owner. The error names the constraint but not the phone | `aPersonKeepsBothNameAndPhoneOrNeitherAndOnePhonePerOwner` |
| A capsule has at most one current and one pending content of at least 29 bytes. The content is stored outside the row and uncompressed, so a slice of 1 MiB reads only its own part | `aCapsuleHasOneCommittedAndOnePendingContentAtMost` |
| A share set uses copies exactly when k = 1, and k ≤ n. Deleting the account deletes the capsules with their shares | `aShareSetUsesCopiesExactlyWhenKIsOne` |

### Limits

| What | Limit |
|---|---|
| Capsules per owner | 20 |
| Persons per owner | 20 who did not decline, of them at most 5 trusted persons; 100 entries with the declined ones |
| Invitations, new or resent | 20 in 24 hours per owner |
| Encrypted content | 29 to 50,000,029 bytes (50,000,000 bytes of container and the AES-GCM overhead) |
| Encrypted title | 29 to 4096 bytes |
| Wrapped capsule key | 29 to 1024 bytes |
| Sealed share | 1 to 1024 bytes |
| Pending upload | 24 hours |

### Do the tests catch mistakes?

| Change | Tests that failed |
|---|---|
| The streaming reader of uploads turned off, so the default reader takes the body | `uploadBodiesAreNotReadIntoMemory`; `contentUpToTheLimitIsStreamedBothWays` (103,435,952 bytes allocated instead of less than 16 MiB) |
| The key from `capsule_recipient` to `person` checked at once instead of at commit | `deletingTheOwnerDeletesCapsulesAndPersonsButAListedRecipientStaysGuarded` (`delete from owner` fails on `capsule_recipient_person_id_fkey`) |
| The check of control characters in `Persons` removed | `aNameWithControlCharactersIsRefused` (201 for `a\nb`) |
| `UniqueItems` removed | `repeatedOrTooManyRolesAreRefused`, `repeatedOrTooManyRecipientsAreRefused` (201) |
| `null` allowed inside arrays (`StrictJson` of DIP-38) | `valuesOutOfRangeAreRefused` and `sharesGoExactlyToTheTrustedPersonsWithVerifiedKeys` (500), `nullInRolesIsRefusedAndNotDropped` (201), `nullInASetIsRefusedWithTheStrictTypes` |
| The check of repeated channels removed | `valuesOutOfRangeAreRefused` (200) |
| The check of a missing `Content-Type` removed | `anUploadNeedsOctetStreamAndAValidKeyVersionHeader` (201) |
| Header names in `ApiExceptionHandler` replaced by the Java parameter names again | `anUploadNeedsOctetStreamAndAValidKeyVersionHeader` (`xDLKeyVersion`), `ApiExceptionHandlerTests.outOfRangeParametersAreNamedAsTheClientSendsThem` (`javaCount`) |

### In Docker, through the web server

[`tests/docker/smoke.sh`](../../../tests/docker/smoke.sh) continues after the owner's login through the stand's address `http://127.0.0.1:8088`:
1. A new person gets an invitation link to the bot named in `DL_TELEGRAM_BOT_USERNAME`.
2. A capsule is created with that person as recipient.
3. 5,000,000 bytes are uploaded through the web server, and the answer gives their size.

The run passed. CI runs it too.

## Measurements for ADR 0005, check 1

A spike test wrote and read 50,000,029 bytes in PostgreSQL 18 in several ways and measured the memory allocated by the thread:

| Way | Allocated | Time |
|---|---|---|
| Write from a stream (`setBinaryStream` with the length) | 0.0 MiB | 756 ms |
| Write from an array (`setBytes`) | 47.7 MiB | 436 ms |
| Read with `getBinaryStream` | 143.2 MiB | 1133 ms |
| Read with `substring` in slices of 1 MiB | 57.7 MiB in total, 1 MiB at a time | 376 ms |
| Rows of 1 MiB, write | 51.1 MiB | 1369 ms |
| Rows of 1 MiB, read | 143.1 MiB | 683 ms |

The driver reads a whole `bytea` value into memory even through `getBinaryStream`. So the backend writes from a stream and reads in slices of 1 MiB, each in its own short query. The column is stored outside the row without compression, so a slice fetches only its own chunks.

## Found and fixed

**Deleting an account with a capsule gave 500 (found by API testing on the stand, 20.12).** Deleting the owner deletes persons and capsules by cascade in one statement. The key from `capsule_recipient` to `person` was checked as soon as a person was deleted, before the cascade from the capsule had deleted the recipient rows, so `DELETE /account` failed and nothing was deleted. The key is now checked at commit (`deferrable initially deferred`, V3). When the owner is deleted, the recipient rows are gone by then; a listed recipient deleted on its own is still refused by the database, and by the code first (`RECIPIENT_IN_USE`).

**Names with control characters were stored (API testing, 20.12).** A person's name such as `a\nb` or one with the right-to-left override U+202E was accepted. The name goes into messages to the person, where a new line or a change of direction can make the text say something else. A name with a control character (Unicode category Cc) or a bidirectional control (U+202A to U+202E, U+2066 to U+2069) anywhere in it, also at its ends before the spaces are removed, now gets 422 `INVALID` (`shared.text.Names`). The owner's name (DIP-41) already allowed only letters and a few signs.

**Repeated values in arrays were merged (API testing, 20.12).** `roles: ["RECIPIENT", "RECIPIENT"]` and the same recipient twice in `recipientIds` were accepted as one value, and three roles passed `maxItems: 2` the same way. The generator turns arrays with `uniqueItems` into a Java `Set`, which drops a repeated value before the validation sees the array. Every JSON array read into a `Set` is now counted first, and a set smaller than the array gets 422 `INVALID` (`shared.web.UniqueItems`); the same UUID in upper and lower case counts as a repeat. `channels` is a list in the generated model, so the controller refuses a repeated channel itself.

**A person who declined could be chosen as a recipient and held a place in the limits (testing on the stand, 22.12).** The capsule could then never be armed, and the owner could invite only 4 working trusted persons after one decline. Such a person is now refused as a new recipient, is not counted, and can be removed from a capsule that has them.

**`null` in an array gave 500 or was dropped (final review, 22.12).** `shares: [null]` and `channels: [null]` ended in 500, while `roles: ["RECIPIENT", null]` and `channels: ["SMS", null]` were accepted without the `null`. All of them are now 422 `INVALID` (`StrictJson`, DIP-38), and nothing is stored.

**Uploads without `Content-Type` were stored, and a bad `X-DL-Key-Version` named a Java parameter (API testing, 20.12).** Spring takes a body without a type for `application/octet-stream`, so an upload without the header got 201. It now gets 415 `UNSUPPORTED_MEDIA_TYPE` with `Accept: application/octet-stream`. `X-DL-Key-Version: 0` gave the detail `Invalid value: xDLKeyVersion.`, the name of the parameter in the generated interface. A failed check of a header, path variable or query parameter is now named as the client sends it: `Invalid value: X-DL-Key-Version.`

## Decisions made in the code

- **The owner lock.** Every change of an owner's configuration first locks the owner's row (`select ... for update`). Limits, the check of recipients and the commit of shares therefore see a stable state, and two tabs cannot pass a limit or mix two share sets.
- **The upload goes to a temporary file first.** The server checks the capsule and the version before it reads the body. It counts the bytes while it writes the file, then writes the file to the database in one short transaction. A slow client keeps no database connection, and a body above the limit is refused before anything is written to the database.
- **The download keeps no connection either.** Each slice of 1 MiB is its own query. If the content is replaced during a download, the next slice is missing and the download breaks off. The client sees fewer bytes than `Content-Length` and does not take the content.
- **Shares follow the verified keys.** A commit gives one share to each trusted person whose key is verified, with the owner's current k. `sharesReady` is computed on every read from the stored set, the settings and the keys, so nothing has to be reset when a person or a key changes.
- **The default k is fixed by the first commit of shares.** Until then it follows the number of trusted persons (1 with one, otherwise 2). The commit saves the settings in force in its own transaction, under the owner lock. A k larger than the number of trusted persons after a removal stays; it is the owner's to change.
- **Storage of content behind an interface.** `FileStorage` has one implementation, `DatabaseFileStorage`. Moving content to files or object storage would change only that class.
- **The bot's name is required.** The backend does not start without `DL_TELEGRAM_BOT_USERNAME`, so an invitation never links to a wrong bot. The stand scripts warn when it is not the name of the bot whose token is in `TELEGRAM_BOT_TOKEN`.
- **Module dependencies.** `capsules` uses `trust`, `shares` and `activation`; `activation` uses `trust`; `trust` uses `shares`. To refuse the deletion of a person who is a recipient, `trust` reads the table `capsule_recipient` directly instead of calling `capsules`, which would make a cycle.

## Known limits

- **No SMS yet.** `smsSent` is always false. The owner passes the link on by hand until the SMS emulator comes with DIP-41.
- **No activation yet.** The codes `ACTIVATION_IN_PROGRESS` and `RELEASED` are in the contract but never returned until DIP-43 adds the activation process.
- **Content in PostgreSQL.** 20 capsules of 50 MB are 1 GB per owner. That is enough for the prototype, but not for many owners on one free machine.
- **Counters of invitations** are kept in the database, so they survive a restart. The rate limits of DIP-38 are still in memory.

## Not checked yet

- **The web application.** Creating a capsule, uploading and committing shares from the cabinet of PR #46 are not checked. #46 still chooses trusted persons per capsule, while the contract and FR-ACT-14 define them per owner.
- **Real invitations.** Accepting an invitation in the bot and the Mini App, and the key check by the safety code from both sides, come with DIP-41 and DIP-42.
- **50 MB on a phone.** The upload of 50 MB was checked from a test on the same machine, not from a phone through a tunnel.
