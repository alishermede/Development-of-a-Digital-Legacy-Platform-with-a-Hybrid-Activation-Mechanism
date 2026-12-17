# Mini App API client checkpoint

Date: 16 December 2026. Task: DIP-47. Frontend owner: Aibyn Samat. Backend owner: Alisher Medebaev.

The Mini App now calls the v0.3.1 contract in `prototype/api/openapi.yaml`. Its API snapshot matches main blob `4b59425fcc1d10e6b6d041e7133bcbf2d80c8f9d`. Calls use the same HTTPS origin and send raw launch data only in `X-Telegram-Init-Data`. The backend validates that credential and authorizes each operation. The client does not use launch parameters as proof of identity.

## Client flows

- Invitation details, consent, accept and decline. Accept requires the bot-confirmed own contact. An Ed25519 identity is stored and read back before its public key is submitted.
- One SecureStorage record, `mura_identity_v1`, contains the public key and 64-byte secret key, encoded as Base64. There is no localStorage or sessionStorage fallback. Existing records survive failed requests. Missing, corrupt, lost and mismatched keys stop the action instead of generating a replacement.
- Key possession check signs the 32-byte challenge through `crypto-core`. The safety code is computed locally.
- Confirmation reloads the current task, opens the trustee's sealed share, seals it to each recipient and signs format v2. The signature binds owner, trustee link, activation episode, capsule, key version, recipient, share and phone real time. Blocked recipients stop confirmation. The client supports withdrawing a confirmation through the contract.
- Recipient list, key reconstruction and authenticated title/content decryption. Content must carry the same key version as metadata. Unopenable shares are skipped; sufficient valid shares must still reconstruct an authenticated key. File contents can be downloaded.
- Expired launch data locks subsequent API requests. Failed writes are not automatically retried.

Temporary byte arrays are wiped after use. JavaScript strings, downloaded files and copies already exposed to a recipient cannot be reliably erased by this page. SecureStorage is a platform facility; these checks do not establish its hardware protection.

## Local verification

`npm run dev:mock -- --port 5177 --strictPort`, then open `http://127.0.0.1:5177/mini.html`.

This mode uses a synthetic invitation, a fixture server and an in-memory storage adapter. No Telegram login, real contact or notification is involved. The banner identifies the fixture. Reloading loses the fixture's local private key. The fixture is available only through the existing Vite mock development plugin and loopback server. Production builds exclude the synthetic launch and storage adapter.

Seventeen service tests exercise persistence, corrupt/unavailable storage, consent, own-contact gating, retry after an ambiguous response, missing/mismatched/lost keys, challenge signatures, confirmation signatures, recipient reconstruction, a broken share, ciphertext tampering, content version mismatch and expired authorization. All 50 frontend tests pass. TypeScript and the production build pass. Existing dependency directive and crypto chunk size warnings remain.

Browser check: synthetic invitation accepted after consent; the key possession signature was accepted by the fixture; 390px layout inspected. Confirmation/release crypto paths were tested with service fixtures, not a real backend or physical Telegram clients.

## Remaining work

1. Alisher connects webhook/message delivery, verifies initData and implements the `/mini/*` endpoints. Coordinate the launch link: this client recognizes `start_param=inv_<token>`; the token is still validated by the backend.
2. Run invitation and contact checks on Android and iPhone through the actual bot. Record app version, API version and build commit.
3. Add explicit key-loss reporting and replacement UI, then verify re-comparison and re-splitting with the owner. This checkpoint blocks lost keys and does not implement their replacement.
4. Have a native speaker review the Kazakh copy. Connected screens, consent language and service errors now follow the language picker.
5. Test the full activation, withdrawal, cancellation/rotation and recipient flow against the real server. Device performance measurements from DIP-29 are separate from these functional checks.
6. Agree handling of recipients whose key is lost during activation. The contract still identifies this as open DIP-42 work.

Use one active Mini App instance while creating the first key. SecureStorage has no compare-and-swap operation here; concurrent first-key creation across windows is not proven safe. Server key mismatch rejection prevents silent substitution but does not provide recovery from a conflicting first registration.


## Language and accessibility checkpoint

Connected Mini App screens and service error messages now have Kazakh translations. The selected language is also sent when accepting consent. A source-based translation coverage test checks the Mini App screens and service messages without Russian fallback; 51 frontend tests pass. TypeScript and the production build pass.

Keyboard focus outlines cover buttons, links, native inputs and selects. Consent has a labelled checkbox and a larger click area. Decorative action icons are hidden from assistive technology. The safety code has an accessible name. Opening a capsule moves focus to its content. The status message is outside the busy refresh control so busy state does not suppress announcements for the whole screen.

Browser check: switched to Kazakh, verified document lang=kk, translated headings and an existing error, opened the key-loss help with aria-expanded=true, and used Tab from the language picker. The local fixture had an already-used invitation, which correctly displayed the translated error. Native-speaker review, VoiceOver/TalkBack, contrast audit and complete keyboard testing across real activation/release screens remain pending. This is not a claim of WCAG conformance.

## 17 December: local client readiness

The following client-only checks were completed without a real backend:

- Diagnostic SecureStorage errors are included in Kazakh translation coverage, not only connected screens and API errors.
- A stable live region announces results. The key-help control always points to an existing element, hidden when collapsed. Consent, key help and language selection have suitable pointer targets.
- A skip link moves keyboard focus to mini-content. After accepting an invitation, focus moves to the key check. Confirmation supports focus entry and Escape/back; closing an opened capsule returns focus to its opener.
- A 410 invitation error no longer prevents loading existing recipient capsules. The obsolete token is removed from the current client state; an explicit refresh can continue without requesting it again. Other errors retain their normal handling.
- Pending key-code/decryption results are invalidated when the page hides, expires or unmounts. This also covers hide then return before a request completes. Discarded file buffers are wiped. JavaScript strings and screenshots are not guaranteed erased.
- Long titles, file names and safety codes can wrap. The muted count text uses a darker existing green. The palette is retained.

Browser fixture evidence: accepted an invitation in Kazakh; key-check button received focus; verified skip-link focus, aria-controls target and expanded help; measured document scroll width 305px at a 320px viewport; reopened an already-used invitation and then refreshed without repeating that error. The fixture's storage is in memory and resets on reload. This is not a Telegram device check.

SecureStorage callback-timeout tests now cover cleanup attempts and cleanup timeout reporting. Full client verification totals 58 tests. Run TypeScript, tests and production build before publishing.

Remaining external checks: native-speaker review, TalkBack/VoiceOver and real invitation/contact, confirmation, withdrawal, cancellation/rotation and recipient flows with Alisher's backend. Key-loss replacement UI depends on an agreed recovery contract; it is not implemented here. Backend ownership is unchanged.
