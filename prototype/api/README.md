# API contract (v0.3)

Specification: [`openapi.yaml`](openapi.yaml) (OpenAPI 3.0.3, 40 paths, 51 operations; validated with `openapi-spec-validator` and Redocly CLI). Open it in [Swagger Editor](https://editor.swagger.io) to browse the endpoints, schemas and examples.

Version 0.3 replaces the pre-defense draft (DIP-20) and is the **working contract** between the backend (DIP-31) and both clients (owner web application, Telegram Mini App). Any change to the API starts with a pull request that edits `openapi.yaml`; the backend and the generated TypeScript client follow it.

The server receives only ciphertext, sealed shares, public keys, signatures and the authentication key (NFR-SEC-01). Byte formats (ciphertext, share packages, safety codes, signatures) are defined in [`src/crypto-core/README.md`](../../src/crypto-core/README.md).

## Conventions

| Topic | Rule |
|---|---|
| Base path | `/api/v1`, same origin as the web application |
| Binary values | Standard Base64 with padding (`format: byte`); capsule content as raw `application/octet-stream` |
| Identifiers | UUID; capsule IDs are generated in the browser because the title is bound to them (FR-CRY-13) |
| Time | ISO 8601 with offset; stored in UTC |
| Errors | `application/problem+json` (RFC 9457) with a `code` field |
| Rate limits | `429` with `Retry-After` on login, recovery, check-in and confirmation endpoints (NFR-SEC-05) |
| Logging | Request bodies of these endpoints are never logged (NFR-SEC-07) |

## Authentication

| Client | Scheme | Requirements |
|---|---|---|
| Owner web application | `DL_SESSION` cookie (HttpOnly, Secure, SameSite=Strict) after login with the authentication key; state-changing requests also send `X-DL-CSRF` | FR-CRY-12, FR-OWN-01 |
| Telegram Mini App | Raw `initData` in `X-Telegram-Init-Data`; signature, freshness (`auth_date` ≤ 1 hour) checked on the server; `initDataUnsafe` never used | FR-INV-01, NFR-SEC-09 |
| SMS check-in page, invitations | Single-use 256-bit token in the path; the server stores only its SHA-256 | FR-ACT-16, FR-INV-06 |
| Telegram bot | Long polling in development; webhook with the secret header in deployment | CON-01 |
| Demo clock | `X-DL-Demo-Token`; endpoints exist only in the `demo` profile | — |

## Endpoints

| Group | Endpoints | Requirements |
|---|---|---|
| Auth | `POST /auth/prelogin`, `/auth/register`, `/auth/confirm-email`, `/auth/login`, `/auth/logout`; `GET /auth/session`; `PUT /auth/password`; `POST /auth/recovery/start`, `/auth/recovery/complete`; `DELETE /account` | FR-OWN-01, FR-OWN-11, FR-CRY-02, 03, 09, 12, 14, NFR-SEC-06 |
| Capsules | `GET/POST /capsules`; `GET/PATCH/DELETE /capsules/{id}`; `GET/PUT /capsules/{id}/content`; `PUT /capsules/{id}/shares` | FR-OWN-02…05, FR-ACT-15, FR-CRY-04, 05, 08, 13, 17, 18, NFR-CAP-01 |
| Persons | `GET/POST /persons`; `PATCH/DELETE /persons/{id}`; `POST /persons/{id}/resend`, `/persons/{id}/verify-key` | FR-OWN-06, FR-OWN-13, FR-INV-02, 03, 06, 07, FR-CRY-11, 17 |
| Activation | `GET/PUT /activation/settings`; `GET /activation`; `POST /activation/arm`, `/activation/check-in`, `/activation/cancel`; `GET /activation/history` | FR-ACT-01…06, 10, 13, 14, FR-OWN-07…10, FR-NOT-09, 13, 14, FR-CRY-18 |
| Check-in page | `GET /checkins/{token}`; `POST /checkins/{token}/answer` | FR-ACT-16, FR-NOT-02, FR-NOT-03 |
| Mini App | `GET /mini/me`; `GET /mini/invitations/{token}`; `POST …/accept`, `…/decline`; `POST /mini/owners/{id}/decline-role`; `GET/POST /mini/key-check`; `GET/POST/DELETE /mini/confirmations/{ownerId}`; `GET /mini/capsules`, `/mini/capsules/{id}`, `/mini/capsules/{id}/content` | FR-INV-04, 05, 08, FR-TRU-01…09, FR-CRY-03a, 06, 07, 10, 15, 16, FR-ACT-08, 12 |
| Telegram | `POST /telegram/webhook` | FR-INV-04, FR-INV-05 |
| System | `GET /health`; demo only: `GET/PUT /dev/clock`, `POST /dev/clock/advance` | — |

## Changes from the draft (v0.1)

- Security schemes defined for every operation; CSRF header for cookie sessions.
- Prelogin is a POST and returns deterministic fake parameters for unknown emails.
- Account key hierarchy: `encryptedAccountKey`, `encryptedAccountKeyByRecoveryKey`, `encryptedPrivateKey`, `recoveryAuthKey`; recovery and password change endpoints.
- Capsules: browser-generated UUID, `ownerWrappedKey`, `keyVersion` so that re-encryption (FR-CRY-18) switches content and shares in one transaction.
- Shares are refused for persons whose key is not verified (FR-CRY-17).
- Persons: several roles per person, masked phone, `keyStatus`.
- Confirmations: `activationId`, `issuedAt` and an Ed25519 `signature` (FR-CRY-16); key check by signing a server challenge (FR-CRY-10).
- Arm, dashboard check-in, check-in page data, invitation details and decline, role decline.
- Problem details, rate-limit responses, health check and demo clock.

## Example flow: from setup to release

1. **Owner registers.** The browser derives the encryption and authentication keys from the master password (Argon2id + HKDF), creates the account key, the Ed25519 key pair and the recovery key, and sends only `authKey`, `recoveryAuthKey`, the public key and the encrypted keys (`POST /auth/register`).
2. **Owner adds a trusted person** (`POST /persons`) and gets a single-use bot link. The person opens the bot, shares the phone number, gives consent; the Mini App creates an Ed25519 key pair in SecureStorage and sends only the public key (`POST /mini/invitations/{token}/accept`).
3. **Owner compares safety codes** by phone and marks the key as verified (`POST /persons/{id}/verify-key`).
4. **Owner creates a capsule** (`POST /capsules`), uploads the ciphertext (`PUT /capsules/{id}/content`, key version 1), splits the capsule key and seals each share to a verified key (`PUT /capsules/{id}/shares`), then arms the process (`POST /activation/arm`).
5. **The owner stops answering.** After the final check-in the state becomes AWAITING_CONFIRMATION and trusted persons are notified.
6. **A trusted person confirms.** The Mini App gets its sealed shares (`GET /mini/confirmations/{ownerId}`), opens them, seals them again for each recipient and signs the confirmation (`POST /mini/confirmations/{ownerId}`):
   ```json
   { "activationId": "…", "issuedAt": "2026-12-01T12:00:00Z",
     "reencryptedShares": [ { "capsuleId": "…", "recipientId": "…", "sealedShare": "Qm9yX1…" } ],
     "signature": "3vQx…" }
   ```
   The response does not show how many others have confirmed (FR-TRU-02).
7. **Release.** After *k* signed confirmations and the waiting period, the recipient's Mini App gets the shares sealed for the recipient and the encrypted title (`GET /mini/capsules/{id}`), rebuilds and checks the key (FR-CRY-15), downloads the ciphertext (`GET /mini/capsules/{id}/content`) and decrypts it on the phone.

## What the server sees at each step

| Step | Server receives | Server never receives |
|---|---|---|
| Registration and login | Email, Argon2id parameters and salt, authentication key, recovery authentication key, public key, encrypted account key (twice), encrypted private key | Master password, encryption key, account key, recovery key, private key |
| Capsule creation | Encrypted title, encrypted capsule key, ciphertext, sealed shares | Content, title, capsule key, plain shares |
| Invitation | Name, phone number (deleted after decline, FR-INV-08), public key of the invited person | Private key of the invited person |
| Confirmation | Shares sealed for recipients, signature | Plain shares, private key |
| Release | Nothing new; only delivers sealed shares and ciphertext | Capsule key, content |

## Not yet fixed

- Error codes are listed per endpoint as they are implemented (DIP-31).
- Pagination exists only for the history; other lists are small (at most 5 persons, a few capsules).
- The recovery authentication key (`dl/v1/recovery-authentication-key`) and the key-check signature (`dl/v1/key-check`) still have to be added to the crypto core (task DIP-37).
