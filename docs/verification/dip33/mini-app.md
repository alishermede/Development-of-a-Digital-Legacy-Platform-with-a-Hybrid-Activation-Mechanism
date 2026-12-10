# DIP-33: Mini App entry and phone storage probe

Updated 10 December 2026. Owner: Aibyn Samat. Entry: `/mini.html`; owner cabinet: `/`. Both pages are production-build inputs. SDK: @tma.js/sdk-react; UI: TelegramUI; localization: react-i18next, Russian/Kazakh resources. Translation wording requires review before participant sessions.

The SDK reads launch parameters and initializes only in a Telegram launch environment. Browser preview remains unauthenticated. The bundled SDK handles SecureStorage requests through a tested promise-to-callback adapter, with no external telegram-web-app.js script. The probe runs on Android and iOS with API 9.0+ and feature availability. Raw initData is not logged, persisted or trusted as identity; server validation, freshness and replay handling remain pending with Alisher.

Reference contracts: https://core.telegram.org/bots/webapps and https://docs.telegram-mini-apps.com/packages/tma-js-sdk-react. The package was renamed from @telegram-apps/sdk-react to @tma.js/sdk-react. TelegramUI 2.1.13 declares React 18 peers; frontend uses compatible React 18.3.1 rather than forcing an unsupported peer combination.

## Diagnostic

Explicit action writes a random non-secret marker under reserved key `mura_probe`, reads/compares and removes it. No private keys, shares, account identifiers or sessions are used. Callback timeout is five seconds; write/read/removal failures are visible. Cleanup is attempted after errors. A late native callback can race a timed-out cleanup: repeat and inspect on the device, never interpret this probe as key-lifecycle evidence. No localStorage fallback exists.

## Actual device evidence still needed

Configure an HTTPS staging Mini App in the test bot. On each Android/iOS client record phone/OS/Telegram versions, date, API support and write/read/remove outcomes. Exercise unsupported client, error/timeout, close/reopen and account switching with harmless data. Real key lifecycle and backend authorization must be tested separately. Unit tests establish adapter behaviour, not device security. Two Android phones and an iPhone were used for separate browser crypto measurements (PR #37); actual Mini App storage test execution remains pending.

## Integration contract

Real identities must use Ed25519 device keys with derived X25519 encryption keys (FR-CRY-03a/16), and confirmations must use the crypto-core signed protocol. This diagnostic still uses only a harmless marker; real keys, signed confirmations and backend integration are pending. Device benchmark evidence belongs to DIP-29 (PR #37), not this storage probe.
