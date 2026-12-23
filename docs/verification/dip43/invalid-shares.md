# DIP-43: invalid shares after the release (FR-CRY-15, T-18)

Design of 23.12.2026, contract v0.10.0.

**The problem.** A capsule is released to a recipient who has at least k shares. The server stores them but cannot read them. If a trusted person sealed a damaged or false share, fewer than k good shares may be left, and the capsule does not open although other trusted persons still hold good shares.

**Who reports.** The recipient's Mini App. It tries every k-subset and checks the rebuilt key against the encrypted title. If one subset works, the capsule opens, the Mini App shows how many shares are invalid, and nothing is reported. If none works, it calls `POST /mini/capsules/{capsuleId}/invalid-shares` with the shares it could not use, exactly as it received them. When no subset works, nobody can tell a good share from a bad one, so these are all shares, or, if the shares that open are fewer than k, only the ones that do not open.

**What the server does.** Under the owner lock it finds the trusted persons it may ask about this capsule and recipient. Such a person has a VERIFIED key, holds a share of the current key version sealed to exactly this key, and either has not sent a share for this recipient or sent one that was just reported. If nobody can be asked, or these persons and the usable shares are together fewer than k, the answer is `NOT_ENOUGH_PERSONS`: nobody is asked, and the Mini App tells the recipient that the capsule cannot be opened. Usable are the shares left out of the report; when the report names every share, the good ones among them are unknown, so each still counts as possibly good. Otherwise each of these persons gets an open request and a message, the owner is told on every channel, and the answer is `REQUESTED`. That is a request, not a promise: the persons may not answer, and a share that was not reported can still be bad.

**How a trusted person answers.** With the operations of a confirmation. `GET /mini/confirmations/{ownerId}` gives, after the release, a task with `afterRelease: true` and only the requested capsules and recipients. `POST` takes the same signed `dl/v2/confirmation`: it covers the owner, the person, the `activationId` of the release and every item, so no crypto format changes. The new share takes the place of the reported one of the same person, or is added. The bot tells the recipient about every new share, because each one can complete a subset that works, also together with a share that was reported although it is good.

| State of a request (capsule, recipient, trusted person) | Next |
|---|---|
| none | a report opens it |
| open: the person sees `SHARE_REQUESTED` | a valid answer closes it; a new report sends the message again |
| closed: the recipient gets the new share | a report of this share opens it again |

**What the server can check:** that the reporter is a recipient the available capsule was released to, that the reported values are shares they have now, that their key is VERIFIED, and the signature, the pairs and the time of an answer. **What it cannot check:** that a share is really bad, before or after.

**What a dishonest party gains**

| Who | Can do | Limit |
|---|---|---|
| Recipient | Report good shares: collect more shares of a key they can rebuild anyway, and trouble the trusted persons | Learns no names and not how many persons were asked. One request in 24 hours and 5 in total for each capsule and recipient. No share is deleted by a report |
| Trusted person | Send a bad share again, or not answer | The same as at the confirmation; the others can still be asked. A share nobody reported cannot be replaced |
| Someone with the recipient's Telegram account but not the key | Ask for shares sealed to a new key | Refused with 409 `KEY_NOT_VERIFIED`: a new key is not VERIFIED, and after the release the owner cannot verify one |
| Server | Invent a report, or hide one | No new power: it can already ask for confirmations at any time, and the shares are sealed to the key shown in the task (T-03, FR-CRY-11). It learns nothing from the shares |

**What never changes:** k, the release, the capsule's date, the recipients, and who counted as confirming. A report never cancels anything.

**Not covered.** Two reports of all shares in a row do not say who cheated; with fewer than k good shares nobody can know. A recipient who lost the key gets nothing (section "Known limits" of [`activation.md`](activation.md)).

A message that neither Telegram nor the SMS gateway accepted is not tried again; the person still sees `SHARE_REQUESTED` in the Mini App, and a new report after 24 hours sends the message again. The frontend does not report or answer yet.

## Rules and their tests

The code is `InvalidShares` in the `activation` module, with migration `V13__invalid_shares.sql`. The tests are in [`ConfirmationReleaseTests`](../../../src/backend/src/test/java/kz/dlp/telegram/ConfirmationReleaseTests.java).

| Rule | Test |
|---|---|
| Every share is reported: all who can send one are asked, the owner is told, nobody is named. An answer needs a valid signature and exactly the pairs of the task. It replaces the person's earlier share or adds one, the recipient is told, and the request closes. The process stays RELEASED with the same number of confirmations | `afterAReportOfEveryShareThePersonsWhoCanSendANewOneAreAskedAndTheirSharesReachTheRecipient` |
| The sender of a share nobody reported is not asked | `aShareNobodyReportedIsNotAskedForAgain` |
| Only the recipient who reported gets new shares and a message | `onlyTheRecipientWhoReportedGetsNewShares` |
| Too few persons: `NOT_ENOUGH_PERSONS`, nobody is told, the report is not counted. A lost or replaced key cannot be asked | `theRecipientLearnsWhenTooFewPersonsAreLeft`, `aPersonWhoseShareIsSealedToAnEarlierKeyIsNotAsked`, `theGoodSharesAndThePersonsToAskMustReachK` |
| One request in 24 hours (429 with `Retry-After`), five in total (409 `REPORT_LIMIT`) | `aReportIsLimitedToOneADayAndFiveInTotal` |
| Refused: a value that is not a share of now, an empty list, another person, a key that is not VERIFIED, a capsule before its date | `aReportNeedsTheRecipientsOwnCurrentSharesAndAVerifiedKey`, `aScheduledCapsuleCannotBeReported` |

Deliberate faults, each caught by at least one of these tests:
- a person whose share nobody reported is asked; a person with a lost key, or whose share is sealed to an earlier key, is asked;
- with every share reported, none counts as possibly good; with some reported, all count; the comparison with k is left out;
- no limit in total or in 24 hours; an unknown value or a key that is not VERIFIED is accepted;
- the task after the release lists every capsule and recipient; an answer leaves the request open; a new share goes to every recipient of the capsule.
