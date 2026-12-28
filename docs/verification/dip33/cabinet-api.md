# Owner cabinet API integration

Historical checkpoint below. Updated client status (18 December): types target v0.8.0, trustees are owner-wide, and account/channel/activation screens are in #64. Backend code exists in #52/#54/#56/#59/#62/#63 and is under review, not absent. See mini-api-checkpoint.md and frontend-backend-handoff.md for current integration work.

Date: 11 December 2026. Owner: Aibyn Samat. Contract: OpenAPI v0.3.1, client snapshot from PR #40. This work builds on the account integration (#43) and interface work (#44).

## Implemented

`src/frontend/connected.html` opens registration/login and then an API-backed cabinet using the existing styles and components. Capsules, people, activation state and settings are fetched from `/api/v1`. No demo data is substituted when a request fails. Empty, loading, error and expired-session states are explicit.

Creation reads actual selected files, checks the encoded bundle limit, encrypts content and title locally, wraps the capsule key and seals threshold shares to compared trustee keys. The write sequence is metadata POST, binary content PUT, atomic shares/version commit PUT. Reads check `X-DL-Key-Version` before authenticated decryption. Writes use the cookie-bound CSRF token. Ambiguous upload/commit failures are not retried automatically; the list is reloaded for reconciliation. Incomplete drafts can be inspected in the list or deleted; resuming an interrupted upload is not implemented.

Recipient/trustee selection requires acceptance, server verification and an exact public-key pin established by a safety-code comparison in the current unlocked session. Server VERIFIED alone does not establish client trust. Pins are deliberately forgotten on logout/reload: the contract has no owner-authenticated persistent key registry yet. This adds repeated comparison work; a signed or encrypted persistent registry needs a separately agreed protocol.

Settings, invitations and check-in use the contract. Invitation links are shown for manual copying; creating a link is not acceptance or delivery. Check-in is enabled only in CHECK_IN_PENDING. There is no activation-arm, cancellation/key rotation or recipient-release UI in this change. These remain integration work, not completed end-to-end features.

## Local contract fixture

From the repository root install dependencies in `src/crypto-core` and `src/frontend` with `npm ci`. Then in `src/frontend` run:

```sh
npm run dev:mock -- --port 5176 --strictPort
```

Open `http://127.0.0.1:5176/connected.html`. Register a disposable address ending in `.test` and a separate test password of at least 12 characters. Registration is automatically confirmed only in this fixture. Save/dismiss the generated test recovery key, then log in. In People, expand test-server checks to see the three synthetic device codes, compare them, then create and reopen a capsule. Settings can be saved. The session-expiry control returns the user to login.

This is a dev-only in-memory contract fixture, not the production backend or evidence of server security. It sends no email, SMS or Telegram messages and has no activation engine. Synthetic people/settings are shared by fixture accounts; it must not be used for multi-account authorization testing. Data disappears on restart. It runs only on loopback; do not expose or deploy it. Default `npm run dev` proxies `/api` to `http://127.0.0.1:8080`; normal production builds omit fixture controls and middleware. Production must use one HTTPS origin.

## Verification

Automated cabinet tests cover actual text/file encryption and readback, trustee-share reconstruction, no plaintext canaries in requests, CSRF, unpinned VERIFIED keys, key replacement, interrupted upload, an acknowledged-lost commit, version mismatch, ciphertext tampering, session expiry and total bundle size including the manifest. A browser-fetch binding regression test complements the transport-injected tests.

Manual browser check on 11 December: registration, login, comparison of all three synthetic keys, creation and decryption of a text capsule, and settings save succeeded. Browser testing found and fixed an illegal native-fetch receiver; mobile navigation visibility and settings resynchronization were also corrected.

## Historical integration plan (superseded by the 24 December checkpoint)

1. Alisher implements account/capsule/person/settings endpoints against this frontend and agrees any contract changes before regenerating types. Confirm email normalization and session lifetime rules with the new backend branch.
2. Run the same workflow against the real server with separate owner/trustee/recipient phones. Verify authorization, pending upload commit semantics, restart persistence and session/CSRF expiry.
3. Connect actual Telegram invitation and confirmation links, validate initData server-side and measure real Telegram/SMS delivery and delay. Current fixture codes are not cross-phone evidence.
4. Implement activation readiness/arming, cancellation with mandatory rotation, interrupted rotation recovery and recipient release before claiming a stable end-to-end prototype.
5. Compare actual backend clock/timer behavior with the Monte Carlo delay report. Model results and physical browser crypto timings remain distinct evidence.
