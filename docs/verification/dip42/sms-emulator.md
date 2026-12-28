# DIP-42: verification of the SMS emulator

Checked on 17.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0, TelegramBots 10.4.0;
- PostgreSQL 18 in Testcontainers;
- CI: Ubuntu with Temurin 21.

Real SMS cost money and need a registered sender name in Kazakhstan, so the prototype replaces them with a second Telegram bot, the SMS emulator (stage plan, 3.2). The code:
- `notifications` module: the interface `SmsGateway`. A real provider later replaces only its implementation;
- `telegram` module: the emulator (`SmsEmulator`), the polling of its bot (`SmsEmulatorBot`), the sending (`SmsEmulatorBotApi`) and the table of subscribed numbers (`SmsEmulatorNumbers`);
- `trust` module: the invitation SMS (`InvitationSms`), sent by `POST /persons` and `POST /persons/{id}/resend`;
- migration `V6__sms_emulator.sql`: table `sms_emulator_number`.

## How it works

1. A test phone starts the emulator bot once and shares its own contact with the button. The number is subscribed: one number per Telegram user, and a new contact replaces the old one. `/stop` removes it.
2. When the system sends an SMS to a number, the message goes from the emulator bot to the Telegram user who subscribed that number. It is marked "SMS", and its text is the one a real SMS would have.
3. A number that never subscribed gets nothing, as a phone that is off, and the gateway answers with a permanent failure. `SMS_EMULATOR_DROP_RATE` drops that share of messages on purpose, as a transient failure, for the tests of FR-NOT-13 in the activation. Since DIP-27 every attempt is recorded and a transient failure is repeated ([`delivery-attempts.md`](../dip27/delivery-attempts.md)).
4. The invitation SMS (FR-INV-02) is in the owner's language, because the person's language is known only after they start the bot. It says who invites and in which roles, that taking part is voluntary, and has the bot link. It names no capsule (FR-NOT-07). It is sent after the transaction that created the link, and `smsSent` in the answer says whether the gateway accepted the first attempt; `invitationSms` of the person shows how the retries went.

## Rules and their tests

The tests are in [`SmsEmulatorTests`](../../../src/backend/src/test/java/kz/dlp/telegram/SmsEmulatorTests.java) and [`SmsEmulatorSettingsTests`](../../../src/backend/src/test/java/kz/dlp/telegram/SmsEmulatorSettingsTests.java). The emulator bot gets updates as Telegram's JSON; its messages are recorded instead of sent.

| Rule | Source | Tests |
|---|---|---|
| After Start the emulator explains itself and asks for the own contact with a button. A forwarded contact (another `user_id`, or none) and a number that is not `+7` are refused. The own number, with or without `+`, is subscribed; the bot shows only its last four digits. A new number replaces the old one; `/stop` removes it | Stage plan 3.2 | `theEmulatorSubscribesOnlyTheSendersOwnKazakhNumber` |
| A Telegram app in Kazakh gets Kazakh texts | NFR-L10N-03 | `aKazakhTelegramGetsKazakhTexts` |
| The invitation of a subscribed number arrives as "SMS" with the owner's name, the roles, the voluntary notice and the bot link; `smsSent` is true. A resend sends the new link | FR-INV-02, FR-NOT-07 | `anInvitationGoesAsAnEmulatedSmsToASubscribedNumber` |
| A number that never subscribed gets nothing; `smsSent` is false | Contract (`smsSent`) | `aNumberThatNeverSubscribedGetsNoSms` |
| A Kazakh owner's invitation SMS is in Kazakh | NFR-L10N-03 | `aKazakhOwnerSendsTheSmsInKazakh` |
| A drop rate of 1 drops every message and sends none; 0 drops none. A rate outside 0 to 1 stops the start-up | FR-NOT-13 (tests) | `aDropRateOfOneDropsEveryMessageAndZeroNone`, `theDropRateIsAShareFromZeroToOne` |
| The emulator never uses the main bot's token: only one process may poll a bot | ADR 0004 | `theEmulatorNeverPollsTheMainBot` |

### Do the tests catch mistakes?

| Change | Tests that failed |
|---|---|
| The emulator accepts a forwarded contact | `theEmulatorSubscribesOnlyTheSendersOwnKazakhNumber` |

## Decisions made in the code

- **The SMS goes after the commit.** The controller sends it when the transaction of the invitation has ended, so the link in the SMS always exists. Telegram gets at most 5 seconds; a slower answer counts as not accepted.
- **Only own contacts.** As in the main bot (FR-INV-05), a number counts only when `contact.user_id` is the sender, so nobody can receive the SMS of someone else's number.
- **The owner's language.** The person's language is known only after Start.

## Known limits

- **Not an independent channel.** Both bots go through Telegram. When Telegram fails, both fail, so the emulator proves nothing about SMS as a backup channel.
- **No delivery report.** "Accepted" is Telegram's acknowledgement, not the delivery report a real provider gives (section 13.2). Real SMS, their reports and cost are checked only when there is a budget.
- **Kazakh texts** are written by the developer and need a native speaker's reading.

## Not checked yet

- **Real bots and phones.** The emulator bot needs its own token (`SMS_EMULATOR_BOT_TOKEN`) and a phone that subscribed.
