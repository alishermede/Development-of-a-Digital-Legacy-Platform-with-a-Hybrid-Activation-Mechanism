# API contract (v0.12.0)

Specification: [`openapi.yaml`](openapi.yaml) (OpenAPI 3.0.3, 51 paths, 65 operations, each with an `operationId`; validated with `openapi-spec-validator` and Redocly CLI; TypeScript types generated with `openapi-typescript` without errors). Open it in [Swagger Editor](https://editor.swagger.io) to browse the endpoints, schemas and examples.

Version 0.12.0 (report of a trusted person, 26.12.2026, on top of v0.11.0 for delivery attempts, v0.10.0 for retention, key checks and invalid shares, v0.9.0 for the owner's clock on a test stand, v0.8.0 for activation rules and the owner's channels, v0.7.0 for the person's key, v0.6.0 for invitations, v0.5.0 for capsules and persons, v0.4.0 for owner authentication and v0.3.1 after Aibyn's review of 10.12.2026) replaces the pre-defense draft (DIP-20) and is the **working contract** between the backend (DIP-31) and both clients (owner web application, Telegram Mini App). Any change to the API starts with a pull request that edits `openapi.yaml`; the backend and the generated TypeScript client follow it.

The server receives only ciphertext, sealed shares, public keys, signatures and the authentication key (NFR-SEC-01). Byte formats (ciphertext, share packages, safety codes, signatures) are defined in [`src/crypto-core/README.md`](../../src/crypto-core/README.md).

## Conventions

| Topic | Rule |
|---|---|
| Base path | `/api/v1`, same origin as the web application |
| Binary values | Standard Base64 with padding (`format: byte`); capsule content as raw `application/octet-stream` |
| Identifiers | UUID; owner and capsule IDs are generated in the browser because encrypted values are bound to them (FR-CRY-13). `personId` is the owner–person link, never a Telegram user ID |
| Examples | Base64 values are short placeholders; test fixtures come from the crypto core vectors |
| Time | ISO 8601 with offset; stored in UTC |
| Email | Schema `Email`: ASCII, exactly one `@`, at most 254 characters. The server removes spaces around the address and lower-cases the domain; the part before `@` keeps its case, so `Owner@` and `owner@` are two accounts |
| Two clocks | Business clock (accelerated in the demo): check-ins, answer windows, waiting period, release delay. Real clock (never accelerated): `auth_date`, sessions, CSRF, invitations, challenges, `issuedAt`, uploads, rate limits |
| Errors | `application/problem+json` (RFC 9457) with a `code` field. Codes any operation can return: `UNAUTHENTICATED` (401), `FORBIDDEN` (403), `NOT_FOUND` (404, also for another owner's object), `NOT_ACCEPTABLE` (406), `TOO_LARGE` (413), `UNSUPPORTED_MEDIA_TYPE` (415), `INVALID` (422, never 400), `RATE_LIMITED` (429), `INTERNAL` (500). Conflicts with the activation process: `ACTIVATION_IN_PROGRESS` and `RELEASED` (409). Codes of one operation are named in its description; `detail` never contains submitted values |
| Unknown paths and methods | A path under `/api/v1` that the contract does not define, or a method other than HEAD and OPTIONS that it does not define for a path, answers `404 NOT_FOUND` (problem+json), with or without a session; never `405`. The checks of a request come first: a change (POST, PUT, PATCH, DELETE) with a session but without its CSRF token gets `403 CSRF` (not under `/mini/` and `/checkins/`, which ignore the session), and a POST under `/checkins/` without the right `Origin` gets `403 FORBIDDEN`. HEAD (like GET without a body) and OPTIONS (with `Allow`) are answered by the framework and need the authentication of the path. The paths answered in another way are in "Known limits" of the description |
| Strict values | In request bodies defined by the contract (not the Telegram webhook, whose body is Telegram's): a value of another JSON type is `422 INVALID`, never converted; so is an explicit `null`, also inside an array; a repeated value in an array with `uniqueItems`, or more items than `maxItems`, is `422 INVALID`. No string may contain NUL (U+0000); names sent to other people (the owner's and persons' names) also may not contain control characters or bidirectional controls |
| Limits | Per owner: 20 capsules, 20 persons, 5 of them trusted persons; beyond them `409 LIMIT_REACHED`. At most 20 invitations (new or resent) per owner in 24 hours |
| Rate limits | `429` with `Retry-After` on registration, login, recovery, check-in and confirmation endpoints (NFR-SEC-05); key loss reports and new keys: 5 in 24 hours per Telegram user, because each notifies owners; the owner's Telegram links and phone codes: each at most one a minute and 10 in 24 hours, because a code costs an SMS; reports of the event: 5 an hour per Telegram user |
| Logging | Request bodies of these endpoints are never logged (NFR-SEC-07) |

## Authentication

| Client | Scheme | Requirements |
|---|---|---|
| Owner web application | `DL_SESSION` cookie (HttpOnly, Secure, SameSite=Strict) after login with the authentication key. CSRF: random `DL_CSRF` cookie bound to the session (server keeps its hash), sent back in `X-DL-CSRF` on every state-changing request; the auth endpoints without a session check `Origin`. A session ends after 30 minutes without requests and at most 12 hours after login | FR-CRY-12, FR-OWN-01, NFR-SEC-12 |
| Telegram Mini App | Raw `initData` in `X-Telegram-Init-Data`; signature, freshness (`auth_date` ≤ 1 hour) checked on the server; `initDataUnsafe` never used | FR-INV-01, NFR-SEC-09 |
| SMS check-in page, invitations | Single-use 256-bit token in the path; the server stores only its SHA-256. The answer of the check-in page also needs the `Origin` of the web application | FR-ACT-16, FR-INV-06 |
| Telegram bot | Long polling; the webhook with the secret header is planned for deployment and answers `404` until then | CON-01 |
| Demo clock | `X-DL-Demo-Token`; endpoints exist only in the `demo` profile, listen on localhost and are never routed through the tunnel | — |

## Endpoints

| Group | Endpoints | Requirements |
|---|---|---|
| Auth | `POST /auth/prelogin`, `/auth/register`, `/auth/confirm-email`, `/auth/confirm-email/resend`, `/auth/login`, `/auth/logout`; `GET /auth/session`; `PUT /auth/password`; `POST /auth/recovery/start`, `/auth/recovery/complete`; `PATCH/DELETE /account`; `POST/DELETE /account/telegram-link`; `PUT/DELETE /account/phone`, `POST /account/phone/verify` | FR-OWN-01, FR-OWN-11, FR-INV-04, FR-CRY-02, 03, 09, 12, 14, NFR-SEC-06, 11, 12, 13 |
| Capsules | `GET/POST /capsules`; `GET/PATCH/DELETE /capsules/{id}`; `GET/PUT /capsules/{id}/content`; `PUT /capsules/{id}/shares` | FR-OWN-02…05, FR-ACT-15, FR-CRY-04, 05, 08, 13, 17, 18, NFR-CAP-01 |
| Persons | `GET/POST /persons`; `PATCH/DELETE /persons/{id}`; `POST /persons/{id}/resend`, `/persons/{id}/verify-key` | FR-OWN-06, FR-OWN-13, FR-INV-02, 03, 06, 07, FR-CRY-11, 17 |
| Activation | `GET/PUT /activation/settings`; `GET /activation`; `POST /activation/arm`, `/activation/check-in`, `/activation/cancel`; `GET /activation/history` | FR-ACT-01…06, 10, 13, 14, FR-OWN-07…10, FR-NOT-09, 13, 14, FR-CRY-18 |
| Check-in page | `GET /checkins/{token}`; `POST /checkins/{token}/answer` | FR-ACT-16, FR-NOT-02, FR-NOT-03 |
| Mini App | `GET /mini/me`; `GET /mini/invitations/{token}`; `POST …/accept`, `…/decline`; `POST /mini/owners/{id}/decline-role`; `GET/POST /mini/key-check`; `POST /mini/key/lost`; `PUT /mini/key`; `POST /mini/owners/{ownerId}/report-event`; `GET/POST/DELETE /mini/confirmations/{ownerId}`; `GET /mini/capsules`, `/mini/capsules/{id}`, `/mini/capsules/{id}/content` | FR-INV-04, 05, 08, FR-TRU-01…09, FR-CRY-03a, 06, 07, 10, 15, 16, FR-ACT-08, 12, 17 |
| Telegram | `POST /telegram/webhook` | FR-INV-04, FR-INV-05 |
| System | `GET /health` | — |
| Dev (demo profile only) | `GET/PUT /dev/clock`, `POST /dev/clock/advance` (localhost); `GET /dev/owner-clock`, `POST /dev/owner-clock/advance`, `POST /dev/owner-clock/next-event` (owner session) | — |

## Changes in v0.12.0 (report of a trusted person, 26.12.2026)

| # | Problem | Decision |
|---|---|---|
| 1 | The trusted persons were asked only after three unanswered check-ins, so a release needed silence, *k* confirmations and the waiting period one after another, also when the trusted persons knew that something had happened | `POST /mini/owners/{ownerId}/report-event` (FR-ACT-17): the process goes from ACTIVE or CHECK_IN_PENDING to AWAITING_CONFIRMATION at once, the owner is notified on every channel, and the other trusted persons are asked. *k* counted confirmations start the waiting period, as before |
| 2 | The owner and the history must show what started the process | `ActivationState.startedBy`: `SILENCE` or `REPORT`; history type `REPORTED` with the `personId` |
| 3 | One person could hold the process in AWAITING_CONFIRMATION | A report without a confirmation ends after 24 hours: back to ACTIVE with the same `activationId`, and the check-ins go on. `OwnerClockEvent.type` got `REPORT_EXPIRED` for the demo |
| 4 | Who may report | A trusted person whose confirmation would count (`409 CANNOT_CONFIRM` or `KEY_LOST` otherwise); not between a cancellation and the new keys (`409 REKEY_REQUIRED`). At most 5 reports an hour per Telegram user |

## Changes in v0.11.0 (delivery attempts, 23.12.2026)

| # | Problem | Decision |
|---|---|---|
| 1 | A message that a channel did not take was not repeated, and the history did not show attempts (FR-NOT-12, NFR-REL-02) | Section "Delivery": three retries 1, 5 and 15 minutes after the first attempt, for each channel on its own; a final refusal is not repeated. `AuditEvent.attempt` is the number of the attempt |
| 2 | A check-in whose channels all failed waited for the next day | A retry that succeeds starts the full answer window at that moment; `deliveryFault` is true until then |
| 3 | After a reload the owner did not see that the SMS of an invitation had failed (13.1) | `Person.invitationSms`: `ACCEPTED`, `RETRYING` or `FAILED`, only while `invitation` is `SENT` |

## Changes in v0.10.0 (retention, key checks and invalid shares, 23.12.2026)

| # | Problem | Decision |
|---|---|---|
| 1 | The contract mentioned expired invitations "with the name and phone already deleted" but not when that happens or what stays | Within 24 hours after the 14 days of the last link (FR-INV-08); the entry stays with its roles and `EXPIRED`, without `name` and `phoneMasked`, is not counted in the limit of 20 persons, and a resend answers `INVITATION_CLOSED`. No new operations |
| 2 | Nothing said when the bot asks for the key check of FR-CRY-10, or what the button opens | 180 days after the last proof of the key, one message per Telegram user; one reminder after 7 days; the owners are told once after 7 more days. The button opens `/mini?key-check=1`, and the Mini App runs the check at once. No new operations |
| 3 | The Mini App could find invalid shares, but nothing asked the remaining trusted persons (FR-CRY-15) | `POST /mini/capsules/{capsuleId}/invalid-shares` when no k shares open the capsule. The trusted persons who can add a share get the existing confirmation task after the release (`afterRelease: true`, role status `SHARE_REQUESTED`) and answer with the same signed `Confirmation`. Honest answer `NOT_ENOUGH_PERSONS` when k cannot be reached. One request in 24 hours and 5 in 30 days for a capsule and recipient; one message in 24 hours to a trusted person for an owner. Design: [`invalid-shares.md`](../../docs/verification/dip43/invalid-shares.md) |

## Changes in v0.9.0 (the owner's clock, 18.12.2026)

Decided before the code of DIP-40. Testers of one stand must be able to run a whole activation by themselves, without the shared clock, which stays on localhost, and without moving each other's processes.

| # | Problem | Decision |
|---|---|---|
| 1 | Only the shared business clock could move time, and only on the stand's machine; a jump moved every owner's process at once | `GET /dev/owner-clock`, `POST /dev/owner-clock/advance` (whole days, 1 to 60) and `POST /dev/owner-clock/next-event`, demo profile only, with the owner session and CSRF through the public address. A move shifts the stored business times of this owner's process back; events within the move are processed one by one at their own moments, up to 100 per call |
| 2 | What a tester sees | `OwnerClock`: the shared business time and speed, the total move of this process, and its next event with its business time. `409` `NOTHING_SCHEDULED` from both `advance` and `next-event` when nothing is scheduled; a refused `advance` records no move, so `movedBy` does not grow while nothing happens |
| 3 | What never moves | Real-clock values: sessions, invitations, challenges, `issuedAt` of confirmations, uploads. The shared `/dev/clock` keeps its rules |

Corrections of 21.12.2026, after the API tests of the stand (no new operations):

| # | Problem | Decision |
|---|---|---|
| 4 | A wrong method or an unknown path answered `403` with a session | `404 NOT_FOUND` for every path under `/api/v1` or method (other than HEAD and OPTIONS) the contract does not define, with or without a session; `405` `METHOD_NOT_ALLOWED` is removed from the generic codes |
| 5 | Numbers were accepted for strings and strings for integers; repeated roles and recipients were merged; NUL and bidirectional controls were stored in names | In request bodies of the contract (not the Telegram webhook) types are strict (`422 INVALID`, nothing converted); `422` is declared on every operation with a JSON body of the contract; `uniqueItems` and `maxItems` refuse with `422`; NUL is refused in every string, control and bidirectional characters in names (a `pattern` on the name schemas); `channels` at most 2, each once |
| 6 | The upload did not say what a wrong `Content-Type` or `X-DL-Key-Version` gives | `415` for a missing or other `Content-Type`; `422 INVALID` naming the header for a bad key version |
| 7 | `activationId` changed on every read in NOT_ARMED | It is the same on every read in every state and changes only with a cancellation |
| 8 | Phone codes and Telegram links: 5 of each in 24 hours, so a few typos locked the owner out for a day | One code a minute and 10 in 24 hours per owner (also for Telegram links), because each code is a paid SMS; stated in "The owner's channels" and `PUT /account/phone` |
| 9 | `NOT_READY` reasons about persons were not explained | `INVITATION_NOT_ACCEPTED`, `KEY_NOT_VERIFIED` and `KEY_LOST` are reported for recipients only; trusted persons are counted in `NOT_ENOUGH_TRUSTED_PERSONS` |
| 10 | Behaviour that stays as it is was not written down | "Known limits" in the API description: name lengths in UTF-16 code units, global capsule IDs (`CAPSULE_EXISTS` for another owner's ID), a recovery key that stays valid, the servlet container's own HTML `400` page for `%00` in a path |

Corrections of 22.12.2026, after the final review of the backend (no new operations):

| # | Problem | Decision |
|---|---|---|
| 11 | The code returned errors that the operations did not declare, for example `409` from `DELETE /capsules/{id}` and `429` from `PUT /auth/password` and `DELETE /account` | All 63 operations were compared with the code, and 52 of them got the missing responses: `401` for every operation with authentication, `403` `CSRF` for every change with a session, `403` `FORBIDDEN` for every POST without one, `422` for path and query parameters, and the codes above. `resendInvitation` and `verifyPersonKey` now name `ACTIVATION_IN_PROGRESS` and `RELEASED`. Only `406`, `415` for JSON bodies and `500` are not repeated per operation |
| 12 | "Never `401` or `403`" for unknown paths was not true for a change without the CSRF token; authentication of HEAD and OPTIONS was not stated | The CSRF exception is written down, and HEAD and OPTIONS need the authentication of the path |
| 13 | `POST /checkins/{token}/answer` was missing from the operations that need `Origin` | Added |
| 14 | `updatePerson` said that a role change always sends the process back to NOT_ARMED | As in "Activation": ACTIVE returns to NOT_ARMED only when fewer than k trusted persons with VERIFIED keys remain; other readiness issues are only shown |
| 15 | Paths that the firewall refuses, a slash at the end, undefined paths under `/dev/clock` and the webhook without a controller answer in their own way | "Known limits" |

Corrections of 22.12.2026, after testing the cabinet on a stand (no new operations, fields or codes):

| # | Problem | Decision |
|---|---|---|
| 16 | A smaller k counted at once, while the stored shares still needed the larger one: two confirmations started a release that nobody could open | `ActivationState.k` is the number of confirmations needed: the largest of the owner's k and the k of the stored shares of every capsule. It may differ from `ActivationSettings.k`, which stays the value to split new shares with |
| 17 | ACTIVE counted every trusted person with a VERIFIED key, also one whose share was sealed to an older key or missing | Only persons who hold a current share of every capsule with shares count. `NOT_ENOUGH_TRUSTED_PERSONS` follows the same rule, so it can appear together with `SHARES_OUTDATED` when only new shares are missing |
| 18 | The default k moved with every invitation and removal | The first commit of shares saves the k in force |
| 19 | A re-split while `rekeyRequired` was set was accepted | `409` `REKEY_REQUIRED`, as the operation already declared |
| 20 | A person who declined could be chosen as a recipient and took a place in the limits | `422` for a new recipient who declined; not counted in the limits of 5 and 20 nor in the default k; at most 100 entries in the list |
| 21 | A confirmation from a person without current shares of every capsule counted like the others, so another capsule could end with too few shares and stay closed | Only a person with a VERIFIED key and a current share of every capsule counts, at the moment of confirming. Other valid confirmations are accepted with `202` and stored, but are not in `ActivationState.confirmations` |
| 22 | A withdrawal was refused only in WAITING_PERIOD, so after the release it deleted shares that the recipients need | `409` `WAITING_PERIOD` after the release too |
| 23 | The confirmation task offered shares sealed to an earlier key, which the phone cannot open | Only shares sealed to the person's current key are listed; without any, `404` |

## Changes in v0.8.0 (activation, 17.12.2026)

Decided before the code of DIP-43. Three paths and five operations are added for the owner's channels; the rules of the activation engine are in the new "The owner's channels" and "Activation" parts of the description.

| # | Problem | Decision |
|---|---|---|
| 1 | Check-ins go by Telegram and SMS (FR-ACT-02), but the owner had neither a linked Telegram account nor a number | `POST/DELETE /account/telegram-link`: a single-use bot link `start=own_<token>`, 15 minutes, one Telegram account per owner. `PUT/DELETE /account/phone` and `POST /account/phone/verify`: a 6-digit SMS code, 10 minutes, 5 attempts. `OwnerSession.telegramLinked` and `phoneMasked`. A chosen channel without its link is the readiness issue `CHANNEL_NOT_LINKED` |
| 2 | When check-ins are due and when a step is missed was not written down | Scheduled check-in `checkInIntervalDays` after the last answer at `checkInTime`; sending it starts CHECK_IN_PENDING (SCHEDULED); REPEATED 2 days later, FINAL 1 day after that; AWAITING_CONFIRMATION 1 hour after FINAL (FR-ACT-03). At least 15 seconds of real time per window in the demo |
| 3 | Which answers count where | The Telegram button of the linked account, the SMS link with its button, or `POST /activation/check-in`, only in ACTIVE and CHECK_IN_PENDING. Later the owner must cancel (`CANCEL_REQUIRED`). Every step has new tokens; a used or old SMS link gets `410`, so `answerCheckIn` no longer needs `409` |
| 4 | Where a cancellation is possible | In AWAITING_CONFIRMATION and WAITING_PERIOD, as in section 7.5; earlier states get `409` `NOTHING_TO_CANCEL` (answer the check-in instead). FR-OWN-09 says the button is available before RELEASED; its acceptance test names exactly these two states. A cancellation sets `rekeyRequired` and gives a new `activationId` |
| 5 | What happens in ACTIVE when the configuration changes | ACTIVE needs at least k trusted persons with VERIFIED keys; otherwise NOT_ARMED and the owner is notified (section 7.5). Other readiness issues are warnings outside NOT_ARMED. `arm` in ACTIVE changes nothing; arming counts as an answer |
| 6 | FR-NOT-13 and FR-NOT-14 were only in section 13 | A step counts as sent only with a confirmed transport on a chosen channel; otherwise `deliveryFault`, a new attempt at the next `checkInTime`, and the window starts after a confirmed send. A waiting period without any confirmed owner notice pauses and starts again in full |
| 7 | Codes of the confirmation operations | `404` without an accepted trusted role; `409` `NOT_AWAITING_CONFIRMATION`, `STALE_ACTIVATION`, `KEY_LOST`; `422` `SIGNATURE_INVALID`, `ITEMS_MISMATCH`, `ISSUED_AT_OUT_OF_RANGE`. A second confirmation replaces the first; a withdrawal without a confirmation is `204` |
| 8 | Open question of DIP-42: a recipient whose key is not VERIFIED during the activation (`blockedRecipients`) | Left out of the confirmation and gets nothing from this activation: after the owner is gone nobody can verify a new key, and an unverified key could be the server's. The owner is warned as soon as such a key appears |
| 9 | Recipient capsules | Listed only after the owner's release and only with shares for this recipient; SCHEDULED without a title. `403` `NOT_AVAILABLE` before the date, `404` for another recipient's capsule |
| 10 | The history had no list of event types | `STATE_CHANGED`, `CHECK_IN_SENT`, `NOTICE_SENT` (with `result`), `CHECK_IN_ANSWERED`, `CONFIRMED`, `WITHDRAWN`, `CANCELLED`, `CAPSULE_AVAILABLE` (with `capsuleId`) |
| 11 | The SMS check-in link was not defined | `<web origin>/checkin#<token>`: the token stays in the fragment, so it reaches no server log when the page opens |
| 12 | `Confirmation.issuedAt` had `format: date-time`, so generated servers parse it and lose the exact string that was signed | A string with an RFC 3339 pattern; the server checks the signature over the string as sent |

## Changes in v0.7.0 (the person's key, 15.12.2026)

Decided before the code of DIP-42. No operation is added; the answers of four Mini App operations are completed, and the rules are in the new "The person's key" part of the description.

| # | Problem | Decision |
|---|---|---|
| 1 | Nothing said what a key check does with no key, or how often a failed check notifies owners | `409` `NO_KEY` without a registered key or after a loss report. A new challenge replaces the previous one; any answer uses it up. A failed signature gives `422` `KEY_CHECK_FAILED` and notifies the owners at most once in 24 hours per person, so a broken phone does not flood them. The time of the last success is kept for the 180-day check of FR-CRY-10 |
| 2 | A loss report without a key, and a repeated report, had no answer | `409` `NO_KEY` without a key; a second report changes nothing and notifies nobody |
| 3 | `PUT /mini/key` could register the lost key again | The lost key gives `422`; any other state than `LOST` gives `409` `KEY_NOT_LOST` |
| 4 | What declining a role does was one line | Like a declined invitation: `DECLINED`, name and phone deleted (FR-INV-08), the owner notified (FR-TRU-06); `404` without an accepted role with that owner |
| 5 | Each loss report and new key notifies every owner, so a Telegram user could flood them | `429` after 5 reports and new keys in 24 hours per Telegram user |
| 6 | The channel of owner notifications was not named | Email until the owner's Telegram channel exists; no notification names a capsule (FR-NOT-07) |

## Changes in v0.6.0 (invitations, 15.12.2026)

Decided before the code of DIP-41. One operation is added (`PATCH /account`); the generated TypeScript types get `OwnerName`, `AccountUpdate` and `OwnerSession.name`.

| # | Problem | Decision |
|---|---|---|
| 1 | The welcome message and the Mini App must say who invited the person (FR-INV-04), but the owner had no name | `OwnerSession.name`, set with `PATCH /account`. Letters, spaces, dots, hyphens and apostrophes, 1 to 60 characters, no digits or links, because the name goes into messages to strangers. Without a name, `createPerson` and `resendInvitation` answer `409` `NAME_REQUIRED` |
| 2 | How the token gets from the bot into the Mini App was not written down | The bot opens the Mini App with an inline button at `<web origin>/mini?invitation=<token>`; the Mini App removes the token from the address bar. Never a reply keyboard button: Telegram gives that Mini App empty `initData` |
| 3 | Which contact counts | `contact.user_id` equals the sender, and the digits equal the invited number (with or without `+`). The invitation is then bound to that Telegram user; others get `410` |
| 4 | The owner could see a key before the person accepted, if the same Telegram user had a key for another owner | `keyStatus` `NONE` and no key until acceptance |
| 5 | Answers of the Mini App invitation operations were incomplete | `401` everywhere; accept: `403` `PHONE_NOT_VERIFIED`, `409` `KEY_MISMATCH` (also for a key reported lost), `422`; decline needs no contact |
| 6 | `MiniMe.keyStatus` had no meaning for the person | `VERIFIED` when every owner who accepted the person compared the code, otherwise `UNVERIFIED`; `NONE` and `LOST` as before |

## Changes in v0.5.0 (capsules and persons, 15.12.2026)

Decided before the code of DIP-39. Paths and operations stay the same; the generated TypeScript types change a little (`Person.name` optional, the unused `Conflict` response removed), so the frontend regenerates `api.generated.d.ts`.

| # | Problem | Decision |
|---|---|---|
| 1 | Most `409` answers had no code, so a client could not tell them apart | Each `409` names its codes: `CAPSULE_EXISTS`, `STALE_VERSION`, `UPLOAD_PENDING`, `SHARES_MISMATCH`, `PERSON_EXISTS`, `RECIPIENT_IN_USE`, `INVITATION_ACCEPTED`, `INVITATION_CLOSED`, `KEY_CHANGED`, `LIMIT_REACHED`; the process states give `ACTIVATION_IN_PROGRESS` and `RELEASED` |
| 2 | "Shares match the trusted persons" did not say which ones | Shares go exactly to the trusted persons whose keys are VERIFIED, with the owner's k; persons who have not accepted get no share. This follows FR-INV-07: at least k trusted persons are enough to arm |
| 3 | No limits: storage of a free stand and SMS cost | 20 capsules and 20 persons per owner, 5 trusted persons (FR-ACT-04), 20 invitations in 24 hours; sizes of titles, wrapped keys, shares and content in Conventions |
| 4 | A recipient could be removed while a capsule lists them, leaving a capsule without recipients | `RECIPIENT_IN_USE`: the owner changes the capsule's recipients first |
| 5 | One person could be added twice | One entry per person and owner; the same phone gives `PERSON_EXISTS`; both roles fit in one entry |
| 6 | The contract required a name that FR-INV-08 deletes after a decline or expiry | `Person.name` is optional; resend after a decline or after the deletion gives `INVITATION_CLOSED` |
| 7 | Some answers were not declared (`404` of content, shares, resend and verify-key; `422` of uploads; `413` without a body) | Declared, so the backend tests can check them against the contract |
| 8 | `totalSilenceDays` and the default k were not exact | `checkInIntervalDays + 3` (FR-ACT-03); before the first save the default k is 1 with one trusted person, otherwise 2 (FR-ACT-04) |

## Changes in v0.4.0 (owner authentication, 14.12.2026)

Decided before the code of DIP-38. The generated TypeScript types change: the frontend regenerates `api.generated.d.ts`.

| # | Problem | Decision |
|---|---|---|
| 1 | `409 EMAIL_TAKEN` told anyone whether an address has an account | `register` always answers `201`. It creates a pending registration for 24 hours; `confirm-email` creates the account. If the address has an account, the owner gets an email that someone tried to register (NFR-SEC-13) |
| 2 | A lost or expired confirmation email | `POST /auth/confirm-email/resend`: a new link, the old one stops working, always `204` |
| 3 | An unconfirmed account could log in or answer `403` | Unconfirmed registrations are not accounts: login answers the same `401` as for a wrong key or unknown address |
| 4 | Email rules not written down | Schema `Email` and the rule in Conventions |
| 5 | Session lifetime not written down | 30 minutes without requests, at most 12 hours (NFR-SEC-12) |
| 6 | TOTP (NFR-SEC-06) without a way to enable it | Postponed until after the demonstration; login's `403` stays for later |
| 7 | A late withdrawal could hit a confirmation of a new activation | `DELETE /mini/confirmations/{ownerId}` needs `activationId`; another episode gives `409 STALE_ACTIVATION` |
| 8 | `Health.version` not described | Short commit ID of the build, or the project version outside git |
| 9 | `410` had no code, and the confirmation link no format | Generic code `GONE`; the link is `<origin>/#confirm-email=<token>`, the token stays out of server logs. A session-less auth request without the right `Origin` gets `403 FORBIDDEN` |

Known limitation: `recovery/start` returns the real `ownerId` of an existing address. Someone who registers with that `ownerId` and an address they control learns from `confirm-email` (`410` instead of `204`) that the first address has an account. This costs one email per try and is rate-limited; the timing limits of `recovery/start` stay as well.

## Changes in v0.3.1 (review of 10.12.2026)

| # | Problem | Decision |
|---|---|---|
| 1 | The browser needs `ownerId` before wrapping keys | `ownerId` generated in the browser and sent in `RegisterRequest`; `409 OWNER_ID_TAKEN` on collision |
| 2 | Recovery in a clean browser does not know `ownerId` | `RecoveryStartResponse` returns `ownerId` with the wrapped account key; fake response of the same shape for unknown emails |
| 3 | Title not switched with the key version; concurrent uploads | `encryptedTitle` and `uploadId` in `ShareSet`; content, title, wrapped key and shares switch in one transaction; a newer upload invalidates the older `uploadId`; pending uploads expire after 24 hours |
| 4 | Responses without schemas | Schemas for every JSON response; `kdf` in `OwnerSession`; `operationId` everywhere; `required` set on real fields |
| 5 | Signature did not bind capsule, recipient and key version | Confirmation format v2: `items` of `{capsuleId, keyVersion, recipientId, sealedShare}` signed as `dl/v2/confirmation` (crypto core); exact coverage of the task checked |
| 6 | Demo clock mixed with security time | Two clocks (see Conventions); `issuedAt` and `auth_date` against the real clock |
| 7 | No path for a lost Mini App key | `POST /mini/key/lost` and `PUT /mini/key`; key status `LOST`; new key starts `UNVERIFIED` for every owner; re-split required; no silent replacement |
| 8 | File format not defined | One encrypted content container per capsule (text and files), at most 50,000,000 bytes of plaintext |
| 12 | Demo endpoints public | `/dev/clock` only on localhost, not in the tunnel; own tag `dev`, so the server maps these endpoints only in the demo profile; deterministic processing of due events; only positive durations |
| 15 | CSRF, contacts, readiness, recipients' keys, IDs | CSRF rules above; contact counts only if `contact.user_id` = sender; role, k and recipient changes invalidate readiness and are refused during an activation; recipients' keys must be `VERIFIED` before arm; `readinessIssues` in the state |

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

1. **Owner registers.** The browser derives the encryption and authentication keys from the master password (Argon2id + HKDF), generates `ownerId`, creates the account key, the Ed25519 key pair and the recovery key, wraps them with `ownerId` in the associated data, and sends only `authKey`, `recoveryAuthKey`, the public key and the encrypted keys (`POST /auth/register`). The account exists after the owner opens the link from the email (`POST /auth/confirm-email`).
2. **Owner adds a trusted person** (`POST /persons`) and gets a single-use bot link. The person opens the bot, shares the phone number, gives consent; the Mini App creates an Ed25519 key pair in SecureStorage and sends only the public key (`POST /mini/invitations/{token}/accept`).
3. **Owner compares safety codes** by phone and marks the key as verified (`POST /persons/{id}/verify-key`).
4. **Owner creates a capsule** (`POST /capsules`), uploads the encrypted content container (`PUT /capsules/{id}/content`, key version 1, returns `uploadId`), splits the capsule key and seals each share to a verified key, and commits content, title and shares together (`PUT /capsules/{id}/shares` with the `uploadId`), then arms the process (`POST /activation/arm`).
5. **The process starts.** Either the owner stops answering and the final check-in expires, or a trusted person reports the event (`POST /mini/owners/{ownerId}/report-event`). In both cases the state becomes AWAITING_CONFIRMATION and trusted persons are notified.
6. **A trusted person confirms.** The Mini App gets its sealed shares (`GET /mini/confirmations/{ownerId}`), opens them, seals them again for each recipient and signs the confirmation (`POST /mini/confirmations/{ownerId}`):
   ```json
   { "activationId": "…", "issuedAt": "2026-12-01T12:00:00Z",
     "items": [ { "capsuleId": "…", "keyVersion": 1, "recipientId": "…", "sealedShare": "Qm9yX1…" } ],
     "signature": "3vQx…" }
   ```
   The response does not show how many others have confirmed (FR-TRU-02).
7. **Release.** After *k* signed confirmations and the waiting period, the recipient's Mini App gets the shares sealed for the recipient and the encrypted title (`GET /mini/capsules/{id}`), rebuilds and checks the key (FR-CRY-15), downloads the ciphertext (`GET /mini/capsules/{id}/content`) and decrypts it on the phone. When no *k* shares rebuild the key, it reports them (`POST /mini/capsules/{id}/invalid-shares`) and the server asks the trusted persons for new ones.

## What the server sees at each step

| Step | Server receives | Server never receives |
|---|---|---|
| Registration and login | Email, Argon2id parameters and salt, authentication key, recovery authentication key, public key, encrypted account key (twice), encrypted private key | Master password, encryption key, account key, recovery key, private key |
| Capsule creation | Encrypted title, encrypted capsule key, ciphertext, sealed shares | Content, title, capsule key, plain shares |
| Invitation | Name, phone number (deleted after decline, FR-INV-08), public key of the invited person | Private key of the invited person |
| Confirmation | Shares sealed for recipients, signature | Plain shares, private key |
| Release | Nothing new; only delivers sealed shares and ciphertext | Capsule key, content |

## Not yet fixed

- Pagination exists only for the history; other lists are small (at most 20 persons and 20 capsules per owner).
- `totalSilenceDays` depends on the reminder stages defined in DIP-27 (section 13).
