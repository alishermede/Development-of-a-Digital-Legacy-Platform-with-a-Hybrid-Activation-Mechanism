# Frontend

Owner: Aibyn Samat. React 18 + TypeScript + Vite; owner cabinet `/`, Telegram Mini App `/mini.html`.

```sh
npm ci
npm test
npm run build
npm run dev
```

## Implemented foundation

- Owner-level activation settings: interval 30 days by default, waiting, channels and k/n. FR-ACT-04 permits 1 <= k <= n <= 5. Demo roster selection uses the first n listed people; adding real contacts awaits the invitation API.
- One demo activation process for the account. Settings changes apply to all capsules. Capsules retain only their own release delay (0-365 days), not separate activation policies.
- Four-step capsule draft flow, search/filter, event list and cancellable account-process demonstration. All changes are in memory and reset on reload.
- Shared react-i18next resources and Russian/Kazakh language picker. Names, authored capsule contents and historical demo event data are not translated. Kazakh wording requires native-speaker review before the usability round.
- Mini App SDK initialization through `@tma.js/sdk-react`, TelegramUI AppRoot/Button and a separate callback adapter for the official bridge's SecureStorage. React 18 is retained because TelegramUI 2.1.13 declares React 18 peer support. Server identity validation remains unimplemented.
- Android and iOS capability-gated harmless storage probe. No key shares, contacts or sessions are written; there is no browser-storage fallback.

Components are split into Dialog, Settings, PolicyFields and Wizard; static demo people and translations are separate modules. Fonts use the local system stack; no Google Fonts request is made. The Mini App intentionally loads Telegram's bridge script and requires it in a future CSP; zero-knowledge describes access to plaintext, not absence of every network request.

## Evidence limits and next integration

No backend login, real encryption/upload, invitation dispatch, timers, actual release or Android/iPhone pass is claimed. The cancellation phrase is a UI confirmation, not authentication. The backend remains the authority for account state, authorization, n/k, invitation acceptance and delivery guards. Replace demo roster/state with reviewed contracts, integrate DIP-29 crypto, then test the key lifecycle and all devices. See docs/verification/dip33/mini-app.md.
