# Connecting the existing frontend

DIP-45 / DIP-47. Updated 18 December 2026.

Aibyn owns src/frontend: the owner cabinet, Mini App, client cryptography through crypto-core, SecureStorage, copy, accessibility and phone checks. Alisher owns the bot server, message delivery, initData verification, /mini/\* authorization, invitations and the activation engine. First end-to-end checks are joint work. Client fixtures do not close backend tasks.

## Integration points

- DIP-47-mini-api (#57) is based on DIP-45-cabinet-api (#46). Respect the frontend branch dependencies when merging.
- connected.html is the API-backed cabinet. Production index.html uses that same entry; the design demo remains in development/mock mode. A fixture session is not a registered backend account.
- The bot opens /mini?invitation=<token> with an inline Web App button. The Mini App reads and removes the query parameter before React mounts. The production static server must route /mini to mini.html. start_param is not required for this launch.
- The Mini App calls same-origin /api/v1/mini/\* with raw X-Telegram-Init-Data. The backend validates it independently. Owner cookies do not replace Telegram authorization.
- The owner cabinet uses same-origin credentials and the API's CSRF protection.
- npm run dev proxies /api to http://127.0.0.1:8080. npm run dev:mock uses the local fixture, not Alisher's backend.
- npm run build produces dist. Production routing must send /api to the backend; Vite's development proxy is not part of dist.

The API has evolved to v0.8.0 through #49, #53, #55, #58 and #61. Bot invitation and initData code is in #56, person-key operations in #59, owner check-ins in #62 and confirmation/release in #63. These are open PRs, not missing implementations. The follow-up client branch implements the newer screens; joint validation remains necessary.

Before phone checks, record the HTTPS origin, Mini App route, bot username, launch method, frontend/backend commits and API version. Never put bot tokens, initData or private keys in issues or reports. Connect the existing frontend; a separate frontend is unnecessary.

## Remaining integration work

The current Mini App fixes query-token handling, confirms available pairs despite blocked recipients, sends the exact signed issuedAt string, lets the server decide challenge expiry, and distinguishes operation error codes. A content download has a five-minute request timeout rather than the default fifteen seconds. The frontend migration to the newer owner and key-management operations is tracked separately; these fixes alone are not completion of that migration.

Lost-key replacement must use the agreed POST /mini/key/lost then PUT /mini/key procedure and repeat owner comparison. A recipient blocked during activation receives no data from that activation, as decided in v0.8.0. Do not describe this as unresolved or silently generate a replacement key.

Run mini-device-protocol.md with distinct Telegram accounts after integration. Native-speaker review and TalkBack/VoiceOver remain pending. Keep DIP-47 in development until its actual acceptance criteria have been checked.

## Client failure checks

Service tests verify that unavailable storage or a read timeout stops acceptance before key registration. A network timeout does not automatically repeat a write. Arbitrary internal exception text is not shown to users. Error copy exists in Russian and Kazakh. These tests use injected transport/storage and do not establish real-device Telegram behavior or server correctness.
