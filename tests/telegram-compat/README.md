# Telegram compatibility check

Evidence for [ADR 0004](../../docs/adr/0004-telegram-integration.md): TelegramBots 10.4.0 with Spring Boot 4.2.0. A separate Maven project, not part of the backend.

The tests run against `FakeBotApi`, a local stand-in for `api.telegram.org` on `127.0.0.1`. No bot token and no network are used; the phone number in the test data is not real.

| Test | What it shows |
|---|---|
| `LongPollingStarterTest` | The long polling starter receives two updates (a shared contact and a check-in button press), and the bot replies with an inline keyboard through `telegrambots-client` |
| `WebhookTest` | The webhook starter answers an update with `sendMessage` as JSON. An endpoint shaped like the generated `TelegramApi` (`Object` body) checks the secret header and converts the body to `Update` |
| `ClientRateLimitTest` | On HTTP 429 the client throws `TelegramApiRequestException` with `retry_after` |

## Run

The project has no Maven Wrapper of its own; use the backend's. From `src/backend`:

```sh
./mvnw -f ../../tests/telegram-compat/pom.xml test
```

Run it again before updating Spring Boot or TelegramBots. Once the `telegram` module has its own tests, they take over this role.
