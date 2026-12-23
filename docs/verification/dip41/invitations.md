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
| After Start the bot names the owner and the roles, says that taking part is voluntary, that a decline deletes the name and phone, and that after 14 days without an answer the link stops working while the name and phone stay until the owner deletes the invitation, and asks for the own contact with a button. It never opens the Mini App from a reply keyboard button | FR-INV-04, FR-INV-08, contract | `startShowsTheWelcomeAndAsksForTheOwnContact` |
| A Telegram app in Kazakh gets Kazakh texts | FR-INV-04 | `aKazakhTelegramGetsKazakhTexts` |
| An unknown link, a link replaced by a resend and an expired link are refused in the bot and get 410 in the Mini App | FR-INV-06 | `anUnknownReplacedOrExpiredLinkIsRefused`, `anInvitationIsGoneAfterFourteenDays` |
| A forwarded contact (another `user_id`, or none) and another number do not count; the bot never repeats the invited number. Until the own contact matched, accept gets 403 `PHONE_NOT_VERIFIED` | FR-INV-05 | `aContactCountsOnlyIfItIsTheSendersOwnWithTheInvitedNumber` |
| A contact without a started link asks to open the link | Contract | `aContactWithoutAStartedLinkAsksToOpenTheLink` |
| The own contact binds the invitation; the number may come without `+`. The Mini App button opens the stand's HTTPS address with the token. Accept with consent and a key gives `MiniMe`; the owner then sees `ACCEPTED`, the key, its safety code and `UNVERIFIED`, and after `verify-key` the Mini App sees `VERIFIED`. The used link gets 410 | FR-INV-05, FR-INV-07, FR-CRY-03a, FR-CRY-11 | `theOwnContactBindsTheInvitationAndTheMiniAppAccepts` |
| Once bound, the invitation is gone for every other Telegram user, in the bot and in the Mini App | Contract | `aBoundInvitationIsGoneForAnyOtherTelegramUser` |
| A decline needs no contact and deletes the name and phone; the owner sees `DECLINED` and cannot resend | FR-INV-08 | `aDeclineNeedsNoContactAndDeletesTheNameAndPhone` |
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
- **Owner sessions never apply to Mini App paths.** A browser that has both would otherwise get a CSRF refusal for a Mini App POST.
- **Plain text only.** The bot's messages have no markup, so a name cannot change their form. Names allow no digits or links.

## Known limits

- **No SMS yet.** The emulator comes with DIP-42; until then the owner sends the link.
- **Expiry does not delete the name and phone yet.** FR-INV-08 asks for that after 14 days without an answer; it needs a periodic job, which is planned after the defense demo, so FR-INV-08 is still open. The link stops working after 14 days already, and the welcome message of the bot says that the name and phone stay until the owner deletes the invitation.
- **The Mini App screens** for the welcome, consent and key generation are Aibyn's part (DIP-45); the backend is ready for them.
- **Kazakh texts** of the bot are written by the developer and need a native speaker's reading. The templates of DIP-46 will replace both languages.
- **One process per bot.** Telegram gives the updates of a bot to one poller. A second backend with the same token, for example a local run next to the stand, takes updates away from it.

## Not checked yet

- **A real phone and a real bot.** Not checked with Telegram: that `initData` with `signature` validates, that the Mini App keeps the query string `?invitation=` of the button's address, that the number comes with or without `+`. The tests cover both forms of the number; the other two need the stand with a bot and Aibyn's Mini App screens.
