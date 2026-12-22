# ADR 0004. Telegram integration without the webhook starter

- Status: Accepted
- Date: 10.12.2026
- Task: DIP-36

## Context

Section 5.7.3 chose the TelegramBots library with its Spring Boot webhook starter, behind a `TelegramGateway` interface, and named the check of its compatibility with Spring Boot 4 as the first task of the prototype. Contract v0.3.1 defines the webhook as `POST /api/v1/telegram/webhook` with the header `X-Telegram-Bot-Api-Secret-Token`, and long polling for development.

The latest release is 10.4.0 (24.11.2026) [1]. Its core (`telegrambots-meta`) already uses Jackson 3 (built with 3.0.3), but both Spring Boot starters are built against Spring Boot 3.5.5.

## Checked

On 10.12.2026 a separate test project with Spring Boot 4.2.0 and TelegramBots 10.4.0 ran against a local stand-in for the Bot API (no real token, no network). At run time Jackson 3.1.8 from Spring Boot was used. All 4 tests passed:

1. The long polling starter starts, receives two updates (a shared contact and a check-in button press) and the bot replies with an inline keyboard through `telegrambots-client`.
2. The webhook starter receives an update and returns a `sendMessage` reply as JSON.
3. An endpoint shaped like the generated `TelegramApi` (`Object` body) checks the secret header and converts the body to `Update`.
4. On HTTP 429 the client throws `TelegramApiRequestException` with `retry_after`.

The library therefore works with Spring Boot 4.2. The problem is the design of the webhook starter:

- it maps its own controller to `POST /{botPath}` at the root of the server, outside `/api/v1` and outside the contract;
- it does not check `X-Telegram-Bot-Api-Secret-Token`;
- with deny-by-default security a catch-all path at the root would have to be opened.

## Decision

1. Use `telegrambots-meta` for the Bot API types and `telegrambots-client` (OkHttp) for sending, behind `TelegramGateway`.
2. Do not use the webhook starter. The webhook is our controller that implements the generated `TelegramApi`: it compares the secret header in constant time, converts the body to `Update` and passes it to one update handler.
3. In development, long polling with `telegrambots-springboot-longpolling-starter` passes updates to the same handler. It is switched on by configuration, so the deployment runs only the webhook.
4. A 429 answer is retried after `retry_after` by the notification module (NFR-REL-02).
5. The fallback stays as in section 5.7.3: direct Bot API calls behind the same interface if a later release stops working with Spring Boot 4.

## Consequences

- Section 5.7.3 changes: the decision names the core library and client instead of the webhook starter, and the limitation "compatibility not checked" is replaced by this result.
- OkHttp 4.12 and the Kotlin standard library come with the client; Spring Boot sets the Kotlin version (2.4.21).
- The starters are built against Spring Boot 3.5. Each update of Spring Boot or of the library is checked with the tests of the `telegram` module.

## References

1. rubenlagus, TelegramBots, Maven Central `org.telegram:telegrambots-client` 10.4.0 (accessed 10.12.2026). https://repo1.maven.org/maven2/org/telegram/telegrambots-client/10.4.0/
