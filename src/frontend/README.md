# Frontend

Interface choices and review criteria are recorded in [DESIGN.md](DESIGN.md). Preserve these choices when adding API-backed screens.

Owner: Aibyn Samat. React 18 + TypeScript + Vite; demo cabinet `/`, Telegram Mini App `/mini.html`, API account integration `/connected.html`.

```sh
npm ci
npm test
npm run build
npm run dev
```

For `/connected.html`, also run `npm ci` in `../crypto-core`. Vite proxies `/api` to `http://127.0.0.1:8080` in development. Production must serve frontend and `/api/v1` on the same HTTPS origin; GitHub Pages alone cannot provide these server methods. Do not deploy an unprotected development backend publicly.

The account page implements registration, prelogin/login with optional TOTP, and logout with `DL_CSRF`. It uses actual crypto-core Argon2id/HKDF and authenticated key wrapping. Password and unwrapped keys are not sent to the server or stored in browser storage. A recovery key is displayed only after successful registration. Email confirmation is performed through the server's email flow; this page does not consume a token from the URL. A reload requires login again. Registration/login endpoints are not yet implemented in the reviewed backend skeleton, so live end-to-end success is pending. Tests use an in-memory HTTP substitute and real cryptography, not a live server.

`src/api.generated.d.ts` is generated with openapi-typescript 7.13.0 from PR #40 commit `9898df2c7de8d7e6127554cfec250f8b95e195f5`, `prototype/api/openapi.yaml` v0.3.1. Regenerate after the contract changes: `npx openapi-typescript ../../prototype/api/openapi.yaml -o src/api.generated.d.ts` (only once that source contains v0.3.1). This branch depends on PR #39's crypto helpers and PR #40's contract.

## Implemented foundation

- Owner-level activation settings: interval 30 days by default, waiting, channels and k/n. FR-ACT-04 permits 1 <= k <= n <= 5. Demo roster selection uses the first n listed people; adding real contacts awaits the invitation API.
- One demo activation process for the account. Settings changes apply to all capsules. Capsules retain only their own release delay (0-365 days), not separate activation policies.
- Four-step capsule draft flow, search/filter, event list and cancellable account-process demonstration. All changes are in memory and reset on reload.
- Shared react-i18next resources and Russian/Kazakh language picker. Names, authored capsule contents and historical demo event data are not translated. Kazakh wording requires native-speaker review before the usability round.
- Mini App SDK initialization through `@tma.js/sdk-react`, TelegramUI AppRoot/Button and a separate callback adapter for the official bridge's SecureStorage. React 18 is retained because TelegramUI 2.1.13 declares React 18 peer support. Server identity validation remains unimplemented.
- Android and iOS capability-gated harmless storage probe. No key shares, contacts or sessions are written; there is no browser-storage fallback.

Components are split into Dialog, Settings, PolicyFields and Wizard; static demo people and translations are separate modules. Cabinet and account pages bundle Golos Text locally; no Google Fonts request is made. The font license is served in `public/licenses/golos-text-OFL.txt`. The Mini App uses the bundled SDK and a storage adapter; no external Telegram bridge script is loaded by the page.

## Evidence limits and next integration

The demo cabinet has no backend login, encrypted upload, invitation dispatch, timers or actual release. The separate account page uses real key wrapping but has not passed live backend integration. No Android/iPhone end-to-end pass is claimed. The cancellation phrase is a UI confirmation, not authentication. The backend remains the authority for account state, authorization, n/k, invitation acceptance and delivery guards. See docs/verification/dip33/mini-app.md and docs/verification/december-25-checkpoint.md.
