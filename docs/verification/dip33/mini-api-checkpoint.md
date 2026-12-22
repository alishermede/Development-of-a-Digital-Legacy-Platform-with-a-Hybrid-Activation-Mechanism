# Mini App client integration checkpoint

Updated 18 December 2026. DIP-47. Client: Aibyn Samat. Backend: Alisher Medebaev.

The frontend types are generated with openapi-typescript 7.13.0 from contract v0.8.0, branch DIP-43-contract (#61). These contract PRs are still separate from main. The bot/invitation and initData implementations are in #56; person-key handling in #59; activation/check-ins in #62; confirmation/release in #63. Their presence does not mean a deployed stand has been verified.

## Implemented client behavior

- Inline launch reads invitation from the URL query and immediately removes that parameter with history.replaceState before rendering. Telegram initData remains an opaque credential passed only to same-origin /api/v1/mini/\*; the server authorizes operations.
- Acceptance requires consent and bot-verified own contact. SecureStorage record mura_identity_v1 is written and read back before the public key is submitted. Existing, missing, corrupt, lost and mismatched keys are distinguished; no localStorage fallback or silent replacement is used.
- Key possession uses crypto-core signKeyCheck. The client validates the challenge shape and date syntax; the server decides expiry so phone clock skew cannot reject a valid challenge locally.
- Confirmation reloads the task, opens only this trustee's shares, re-seals to the listed recipients and signs v2. blockedRecipients are shown as a count of distinct recipients; they do not prevent confirming available pairs. issuedAt is sent as exactly the string supplied to signConfirmation. Withdrawal sends activationId.
- Recipient metadata and content versions must match before authenticated reconstruction and decryption. Download requests use a five-minute timeout; small API requests keep fifteen seconds. Temporary key/share/file byte arrays are wiped where possible. JavaScript strings and downloaded copies cannot be reliably erased.
- Missing/expired authorization stops subsequent requests. Writes are not automatically retried. API error codes distinguish NO_KEY, KEY_MISMATCH, KEY_NOT_LOST, stale activation and a waiting period.
- The interface uses the shared leaf wordmark, green palette and Golos font. Russian/Kazakh copy covers connected screens and diagnostic errors. Keyboard focus, skip-link, stable status announcements and narrow-screen wrapping are implemented.

## Local evidence

The mock mode uses a loopback fixture, synthetic launch data and in-memory storage; it is labelled and excluded from production. It sends no real messages. Reloading the page loses its fixture private key.

Tests cover storage persistence/failures, consent/contact gating, challenge signatures, exact confirmation signatures, available pairs with a blocked recipient, recipient reconstruction, ciphertext/version tampering, launch-token cleanup, request timeouts, episode-bound withdrawal, error codes and translation coverage. Run the frontend suite and production build for the current count; PR descriptions are updated after each completed validation.

Browser checks to date used the fixture: invitation acceptance, key possession signature, Kazakh switching, focus/skip-link/help, used invitation refresh and a 320px viewport without horizontal scrolling. These are not physical Telegram tests or evidence of hardware-backed key storage.

## Remaining

- Test explicit loss/replacement and role decline against the real backend. The new screens persist mura_identity_v1_pending before PUT /mini/key and reconcile it against /mini/me after an ambiguous response; they are locally tested, not device-verified.
- Verify the new owner v0.8.0 account/channel/activation screens and SMS check-in page on the stand. Production index.html now uses the API cabinet entry; the design demo remains available in development/mock mode.
- Native-speaker review, TalkBack/VoiceOver, real bot launch, SecureStorage persistence and Blob download behavior on Android/iPhone.
- Full server/client cancellation, key rotation, withdrawal, waiting and release checks using mini-device-protocol.md.

Use one active instance for initial key creation: SecureStorage has no compare-and-swap here, so concurrent first registration across windows is not proven safe. A blocked recipient gets nothing from that activation, as decided in v0.8.0. Do not claim a completed end-to-end demonstration until the stand checks pass.

## Additional client v0.8 screens

The follow-up branch adds email-fragment handling and resend, owner name, Telegram linking, SMS verification, readiness/arming, history, password-authenticated cancellation, the click-only SMS check-in page, role decline and staged key replacement. A wrong reauthentication key triggers a separate session probe rather than immediate logout. No backend source is changed. The local fixture supports only the client scenarios explicitly labelled as mock; it is not the activation engine.

Latest local run before final validation: 82 frontend tests, TypeScript and production build passed. Browser fixture checks covered registration/login, owner-name save, key loss/replacement, recipient-role decline and a single-use SMS answer. Telegram/SMS channel setup, complete activation/rotation and real-device behavior still require the stand.
