# DIP-41: verification of invitations through the bot and the Mini App

Checked on 15.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, TelegramBots 10.4.0;
- PostgreSQL 18 in Testcontainers;
- Docker 29.2.1, Docker Compose 5.1.0;
- CI: Ubuntu with Temurin 21.

The code implements the "Invitations" part of contract v0.6.0:
- `telegram` module ([`src/backend/src/main/java/kz/dlp/telegram`](../../../src/backend/src/main/java/kz/dlp/telegram/)): the bot's invitation dialog, the check of the Mini App's `initData`, and 4 operations of `MiniAppApi` (`GET /mini/me`, `GET /mini/invitations/{token}`, `accept`, `decline`);
- `trust` module: binding an invitation to a Telegram user, acceptance and decline (`Invitations`);
- `auth` module: `PATCH /account`, the owner's name;
- migration `V4__invitations.sql`: `owner.name` and `contact.language`.

## The way of an invitation

1. The owner sets a name, then adds a person. The answer has the bot link `https://t.me/<bot>?start=inv_<token>`. Until DIP-42 the owner sends it from their own Telegram (FR-INV-03).
2. The person opens the link. The bot checks the token and sends the welcome message (FR-INV-04, FR-INV-08) with a button that shares the person's own contact.
3. The bot compares the contact with the invitation. It counts only if `contact.user_id` equals the sender and the number equals the invited one; then the invitation is bound to that Telegram user. The bot answers with an inline button that opens `<web origin>/mini?invitation=<token>`.
4. The Mini App shows who invites and the roles (`GET /mini/invitations/{token}`). It accepts with the public key generated on the phone, or declines.
5. The owner sees the person as `ACCEPTED` with the key `UNVERIFIED`, and compares the safety code (`verify-key`).

## Rules and their tests

The tests are in [`InvitationsTests`](../../../src/backend/src/test/java/kz/dlp/telegram/InvitationsTests.java) and [`InitDataVerifierTests`](../../../src/backend/src/test/java/kz/dlp/telegram/InitDataVerifierTests.java). Bot updates are JSON as Telegram sends it, passed straight to the update handler; the bot's messages are recorded instead of sent. Mini App requests carry `initData` signed with the test bot token, the way Telegram signs it ([`TestInitData`](../../../src/backend/src/test/java/kz/dlp/TestInitData.java)), and every answer is checked against the contract.

| Rule | Source | Tests |
|---|---|---|
| After Start the bot names the owner and the roles, says that taking part is voluntary, that a decline deletes the name and phone, and that after 14 days without an answer the link stops working and the name and phone are deleted within the next 24 hours, and asks for the own contact with a button. It never opens the Mini App from a reply keyboard button | FR-INV-04, FR-INV-08, contract | `startShowsTheWelcomeAndAsksForTheOwnContact` |
| A Telegram app in Kazakh gets Kazakh texts | FR-INV-04 | `aKazakhTelegramGetsKazakhTexts` |
| An unknown link, a link replaced by a resend and an expired link are refused in the bot and get 410 in the Mini App | FR-INV-06 | `anUnknownReplacedOrExpiredLinkIsRefused`, `anInvitationIsGoneAfterFourteenDays` |
| A forwarded contact (another `user_id`, or none) and another number do not count; the bot never repeats the invited number. Until the own contact matched, accept gets 403 `PHONE_NOT_VERIFIED` | FR-INV-05 | `aContactCountsOnlyIfItIsTheSendersOwnWithTheInvitedNumber` |
| A contact without a started link asks to open the link | Contract | `aContactWithoutAStartedLinkAsksToOpenTheLink` |
| The own contact binds the invitation; the number may come without `+`. The Mini App button opens the stand's HTTPS address with the token. Accept with consent and a key gives `MiniMe`; the owner then sees `ACCEPTED`, the key, its safety code and `UNVERIFIED`, and after `verify-key` the Mini App sees `VERIFIED`. The used link gets 410 | FR-INV-05, FR-INV-07, FR-CRY-03a, FR-CRY-11 | `theOwnContactBindsTheInvitationAndTheMiniAppAccepts` |
| Once bound, the invitation is gone for every other Telegram user, in the bot and in the Mini App | Contract | `aBoundInvitationIsGoneForAnyOtherTelegramUser` |
| A decline needs no contact and deletes the name and phone; the owner sees `DECLINED` and cannot resend | FR-INV-08 | `aDeclineNeedsNoContactAndDeletesTheNameAndPhone` |
| The owner is told of a declined invitation once, by email, Telegram and SMS; the email and Telegram name the person, the SMS does not | FR-NOT-05 | `aDeclinedInvitationIsToldToTheOwnerOnEveryChannel` |
| An invitation without an answer loses the name and phone when its 14 days are over; the owner sees `EXPIRED` with the roles and no name, a resend gets 409 `INVITATION_CLOSED`, an edit does not bring the name back, and the same phone can be invited again. The test then searches every column of the database for the name and the phone | FR-INV-08 | `anUnansweredInvitationLosesItsNameAndPhoneAfterFourteenDays` |
| A recipient of a capsule who was erased stays in it as `INVITATION_NOT_ACCEPTED`, so the configuration is not ready | FR-INV-07, FR-INV-08 | `anExpiredRecipientStaysInTheCapsuleAsNotAccepted` |
| A resend before the expiry gives a new term; an accepted invitation is never erased | FR-INV-06, FR-INV-08 | `aResendBeforeTheExpiryGivesANewTerm`, `anAnsweredInvitationIsLeftAlone` |
| The Telegram user bound to the invitation is forgotten too, after a decline or an expiry, unless another owner's person uses the contact or it has a key reported lost | FR-INV-08, contract | `theTelegramAccountOfAnUnansweredInvitationIsForgottenUnlessAnotherOwnerNeedsIt`, `aLostKeyIsRememberedAfterTheLastOwnerIsGone` |
| The same when the owner removes the person | Contract | `theOwnersRemovalForgetsTheTelegramAccountUnlessAnotherOwnerNeedsIt` |
| The 14 days are real time, also when the demo runs business time faster; one deletion that fails does not stop the others | FR-INV-08, ADR 0003 | `theFourteenDaysAreRealTimeAlsoWhenTheDemoRunsFaster`, `oneFailedDeletionDoesNotStopTheOthers` |
| The deletion at the same moment as a resend, an edit, a removal and a contact shared for another owner's invitation | Races | `aDeletionThatWaitedForAResendLeavesTheNewTermAlone`, `theDeletionRacesWithAResendAnEditARemovalAndANewBinding` |
| Every column that can hold text or bytes is classified; a new one fails the test until someone decides whether the deletion must empty it | FR-INV-08 | `everyColumnThatCanHoldTextIsClassified` |
| The hourly job runs by itself | FR-INV-08 | `PersonUpkeepJobTests` |
| One Telegram user has one key for every owner. A second owner does not see the key before acceptance; another key gets 409 `KEY_MISMATCH`; `MiniMe` lists both owners | CON-02, FR-CRY-17, contract | `oneTelegramUserHasOneKeyForEveryOwner` |
| Two invitations of different owners accepted at the same moment with two keys: one key is registered, its invitation is accepted, the other gets 409 `KEY_MISMATCH` and stays open; acceptance locks the shared contact after the owner (review of #56) | CON-02 | `twoOwnersAcceptedAtOnceWithTwoKeysRegisterOneAndRefuseTheOther` |
| A key reported lost shows `LOST` without the key, and is not accepted for a new invitation | Contract | `aKeyReportedLostIsNotAcceptedAgain` |
| The Mini App needs `initData`: none, 2 hours old or signed for another bot gets 401. An owner's session cookie does not open it and does not turn a POST into a CSRF refusal | NFR-SEC-09 | `theMiniAppNeedsFreshInitDataSignedForThisBot` |
| An owner without a name gets 409 `NAME_REQUIRED` for an invitation. Names with digits, links, spaces at the ends, a leading hyphen, a colon, more than 60 or no characters get 422, and so do control characters (Cc) and bidirectional controls between letters, with the detail `Invalid value: name.`; Cyrillic, Kazakh and Latin names with spaces, hyphens, apostrophes and dots are kept as typed | FR-INV-04, contract | `theOwnerNeedsANameToInvite` |

### `initData`

| Rule | Tests |
|---|---|
| The HMAC-SHA-256 of all fields except `hash`, sorted by name and joined by a line feed, with the key HMAC-SHA-256("WebAppData", bot token), must equal `hash`; the comparison takes the same time for any difference | `signedInitDataGivesTheUserAndTheLanguage` |
| A changed user or field, a removed `signature`, another bot token or no token are refused | `anyChangedFieldOrAnotherBotTokenIsRefused` |
| No hash, a hash in capitals, a repeated field, a field without `=`, more than 4096 characters are refused | `malformedInitDataIsRefused` |
| `auth_date` at most 1 hour old by the real clock, at most 1 minute ahead | `initDataIsValidForOneHourOfTheRealClock` |
| `user` must be JSON with a positive numeric `id` | `theUserMustHaveANumericId` |

### Do the tests catch mistakes?

| Change | Tests that failed |
|---|---|
| The bot does not compare `contact.user_id` with the sender | `aContactCountsOnlyIfItIsTheSendersOwnWithTheInvitedNumber` |
| The owner sees the contact's key before the person accepted | `oneTelegramUserHasOneKeyForEveryOwner` |
| Acceptance reads the contact without a lock | `twoOwnersAcceptedAtOnceWithTwoKeysRegisterOneAndRefuseTheOther` |
| The deletion does not read the invitation again under the owner lock | `aDeletionThatWaitedForAResendLeavesTheNewTermAlone` |
| The contact is not locked while an invitation is bound to it | `theDeletionRacesWithAResendAnEditARemovalAndANewBinding` |
| The deletion takes a contact that another owner's person uses, or one with a lost key | `theTelegramAccountOfAnUnansweredInvitationIsForgottenUnlessAnotherOwnerNeedsIt`, `aLostKeyIsRememberedAfterTheLastOwnerIsGone` |
| The invitation expires a moment after its 14 days | `anUnansweredInvitationLosesItsNameAndPhoneAfterFourteenDays` and four others |
| `BotSessions.destroy()` returns right after `shutdownNow()`, without waiting | `theShutdownWaitsForAStartInFlight` (the shutdown returned while the start still ran) |

### In Docker, through the web server

[`tests/docker/smoke.sh`](../../../tests/docker/smoke.sh) sets the owner's name before the invitation and checks that `/api/v1/mini/me` without `initData` gets 401 through the web server. The smoke backend runs without a bot token, so it never takes the updates of a stand's bot.

## Found and fixed

**The backend did not start while Telegram was out of reach (found on the stand, 19.12).** The long polling starter registers the bots while the Spring context starts; its first call to `api.telegram.org` failed with `ConnectException`, and the whole backend stopped, the cabinet and the API with it. `BotSessions` now takes the place of the starter's initializer, which the starter creates only when there is none. The bots start on their own thread; a bot that cannot start is tried again after 5, 10, 20 and 40 seconds, then every 60 seconds. The session the library keeps after a failed start is removed before the next try, otherwise the token counts as registered. The log names only the class of the cause, because a Bot API URL holds the token. `BotSessionsTests` checks three failed starts and a fourth that works, the log without the token, and a context that starts with the starter while Telegram never answers. A start that finishes while the backend shuts down is unregistered at once, so no bot keeps polling after the context is closed, and a start that fails then is not announced as "trying again": the retry is scheduled first and logged only when the scheduler took it. `BotSessionsTests` holds a start until `destroy()` has run and checks both cases. Unlike the starter's initializer, `BotSessions` does not read a `TelegramUrl` bean and does not call `@AfterBotRegistration` methods; the project uses neither.

**The bots stayed silent after a lost connection (found on the stand, 23.12).** The laptop of the stand changed its network. Once an outage has lasted 15 minutes, the library waits 15 minutes after every failed request for updates, so the bots did not answer although the connection was back. `BotPollingConfiguration` replaces this pause by 0.5 to 5 seconds, whatever the length of the outage. `BotPollingConfigurationTests` checks the pauses and that a registered session uses them.

**The shutdown did not wait for a start in flight (review of batch 1, 20.12).** `destroy()` stopped the start thread and returned at once. Spring then closed the library's application, which `BotSessions` depends on, while the start thread could still be registering a session, so the close and the registration ran at the same time. `destroy()` now waits up to 5 seconds for the start thread to end after `shutdownNow()`; a start that hangs longer is logged and left to the daemon thread. `theShutdownWaitsForAStartInFlight` holds a start that ignores the interrupt and checks that `destroy()` returns only after the start has ended and undone itself.

**Owner names and control characters (API testing, 20.12).** Testers asked for the owner's name the same rule as for a person's name (DIP-39): no control characters and no bidirectional controls. The letter rule of `OwnerNames` already refused them, so nothing reached a message; `theOwnerNeedsANameToInvite` now checks them, and `OwnerNames` also applies the shared rule (`shared.text.Names`), so a wider letter rule would not let them in.

## Decisions made in the code

- **The data-check-string includes `signature`.** Telegram's text says "all received fields" for the check with the bot token and excludes `signature` only for the check by third parties. The tests sign the same way. If a real phone shows otherwise, only `InitDataVerifier` changes.
- **The started link is kept in memory for 1 hour.** The contact message does not carry the token, so the bot remembers the last valid token per Telegram user. After a restart the person opens the link again. Only valid tokens are kept, so the memory cannot be filled from outside.
- **Binding happens in the bot, acceptance in the Mini App.** The contact binds the invitation (`person.contact_id`) while it is still `SENT`. The owner sees no key and `NONE` until acceptance, because the same Telegram user may already have a key for another owner.
- **A placeholder token counts as none.** A value that cannot be a bot token (such as `changeme` from `config/.env.example`) switches the bot off, and the Mini App gets 401, instead of polling Telegram with a wrong token.
- **One way to forget a person** (FR-INV-08). A declined invitation, a role given up and an expired invitation go through `PersonRepository.erase`. It empties the name, the phone, the token, the Telegram user and the verified key. The history has only person IDs, `invitation_send` only times, and the bot keeps only a token in memory. One copy of the name can stay for a while: the notice to the owner names the person, and while it waits for a retry its text is stored encrypted ([known limits](../dip27/delivery-attempts.md#known-limits)).
- **The deletion runs every hour** (`dl.persons.tick`) and at every start, by the real clock, so the 24 hours of the requirement leave room for a long outage. It works in every state of the activation, because nothing there depends on a person who never accepted. The owner gets no message: the list shows `EXPIRED`.
- **The numbers of the SMS emulator stay.** They do not come from invitations: the holder of a test phone subscribes the number in the emulator bot, and `/stop` deletes it. A real SMS provider has no such table.
- **Owner sessions never apply to Mini App paths.** A browser that has both would otherwise get a CSRF refusal for a Mini App POST.
- **Plain text only.** The bot's messages have no markup, so a name cannot change their form. Names allow no digits or links.

## Known limits

- **No SMS yet.** The emulator comes with DIP-42; until then the owner sends the link.
- **Backups are not covered by the deletion.** The prototype makes none; a deployment must delete the data there too (section 12).
- **A deleted owner account** takes the names and phones of its persons along at once, but their contact rows stay: the Telegram user ID with the public key, without a name or phone. FR-INV-08 does not cover this case. When the owner removes a person, the contact row goes too (since 23.12.2026), except one that another owner's person uses or that has a key reported lost.
- **The Mini App screens** for the welcome, consent and key generation are Aibyn's part (DIP-45); the backend is ready for them.
- **Kazakh texts** of the bot are written by the developer and need a native speaker's reading. The templates of DIP-46 will replace both languages.
- **One process per bot.** Telegram gives the updates of a bot to one poller. A second backend with the same token, for example a local run next to the stand, takes updates away from it.

## Not checked yet

- **A real phone and a real bot.** Not checked with Telegram: that `initData` with `signature` validates, that the Mini App keeps the query string `?invitation=` of the button's address, that the number comes with or without `+`. The tests cover both forms of the number; the other two need the stand with a bot and Aibyn's Mini App screens.
