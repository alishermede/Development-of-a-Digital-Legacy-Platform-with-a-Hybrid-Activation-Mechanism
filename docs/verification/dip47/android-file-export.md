# Android Mini App file export (issue #85)

Status: **the participant's Android TXT download passed on 24 December**, with matching SHA256 as recorded below. The later authorization/deadline changes still need deployment and a phone regression check; this report does not claim they were already tested on a phone.

## Trigger and behavior

The live recipient opened the edited capsule but Save file did nothing on Android. The same attachment downloaded correctly from the owner cabinet and the bytes matched. The two reported iPhone passes worked. The exact Android client version has not been recorded. The previous path tried Web Share and then a local blob download, which Android Telegram may ignore.

Keep Web Share where available. In the Mini App add an explicit browser fallback. Preparation runs asynchronously; a second, explicit user click opens the external browser via the Telegram SDK (Chrome preferred), so opening the browser does not rely on a user gesture surviving an upload. The separate page offers a normal browser download and visible loading/error states.

## Data flow and scope

1. The Mini App encodes **only the selected attachment** with its filename into the existing crypto-core bundle. It generates a fresh export-only random key and export UUID and encrypts with existing authenticated-encryption functions (`encryptField`, field `download`). No new cryptographic primitive or format is introduced.
2. POST /mini/file-exports is authenticated with the existing signed Telegram initData header. It uploads only opaque ciphertext. No account, device or capsule key is transferred; the selected file’s export key and filename are not uploaded. The backend cannot determine whether a dishonest client submitted ciphertext, but the production client encrypts before upload.
3. The backend stores a temporary ciphertext file, at most 50,000,029 bytes, at most four stored/in-flight exports globally, latest export per Telegram user, six creation attempts per user per real minute. It uses a bounded streaming buffer rather than allocating the whole upload. Tokens are 32 random bytes stored as hashes. No database migration.
4. A link to the same-origin static save-file.html carries only the one-read capability, export UUID and fresh export-only key in its fragment. These are sufficient to open this **one exported attachment**, so the link must be treated as private. This is an explicit data export, not an additional login. The link is never a public capsule link. Telegram/the OS handle the external-navigation URI; no long-term key or initData is put into it.
5. The browser immediately removes the fragment from its current history entry, then fetches ciphertext without cookies or initData. HEAD does not consume; GET consumes once; responses are no-store. Decryption stays on the device. The export key and decrypted byte container are wiped after creating the downloadable File. Filename is rendered as text, content is never inserted as HTML.
6. Unconsumed exports expire after five real minutes and are swept every 30 seconds. Expired reads fail immediately; a consumed file is deleted when its response stream closes. Discard is idempotent. Restart drops capabilities; temporary ciphertext cleanup on abrupt process kill is a known limitation of the local temporary directory.

No plaintext endpoint, plaintext upload or bot sendDocument workaround is added. Existing capsule/private keys and capsule access-control rules are unchanged. The extension originally used v0.9.1; after integration with main it is v0.10.1, on the dedicated file-exports tag (does not add inherited mappings to MiniAppController). The bounded-stream controller maps these endpoints directly.

## Review fixes

Creation requires an accepted recipient who has an already available released capsule, checked through the Release recipient catalogue before reading body bytes. A stranger with valid Telegram initData, a trustee without a recipient role, or a recipient whose release date is still in the future cannot reserve a slot (403). This is eligibility, not proof that the opaque bytes came from a particular capsule: the server cannot inspect their plaintext.

The upload uses servlet nonblocking ReadListener and a two-minute total AsyncContext timeout, independent of demo clocks. It never waits in a blocking network read. Timeout returns 408 UPLOAD_TIMEOUT, deletes partial ciphertext and releases the slot; disconnect uses the same idempotent cleanup. Replacing an existing export reuses its slot even when the relay is full; starting a replacement invalidates the older export. The save page follows Russian/Kazakh from the Mini App, with only the non-secret language in its query string.

Regression tests cover unauthorized users/future availability on real recipient/release tables, a stalled real HTTP upload and a subsequent successful upload by the same user, partial-upload cancellation, and replacement at capacity. The streaming-controller exception is in ADR 0002, and link disclosure in the threat model.

## Failure and retest

A lost upload/download or expired/used link requires preparing a new copy from the still-open Mini App. The source capsule is untouched. Large files still require memory for encryption/decryption on the phone; near-limit phone testing remains required. Browser launch and actual download depend on the installed clients; desktop tests cannot establish that Android works.

Retest after deploying **both backend and frontend from this branch**, preserving the current database and existing capsule. Open the same released capsule on Android; tap Save file, wait for preparation, tap Open browser and save, download the TXT. There is one save action: it uses native sharing when supported, otherwise prepares the browser export. Also recheck iOS native share, an expired/used link, a failed connection, and a non-text attachment. Near-limit files still require phone testing.

### Actual Android phone result, 24 December

The user accepted the invitation on the local real-backend stand, supplied the matching device safety code, and confirmed the demo event. The backend moved from WAITING_PERIOD (1 of 1) to RELEASED through the owner's demo clock. The Android Mini App opened the released capsule; the user exported the TXT through the external browser and returned the downloaded file. Its SHA256 is `6C7A18A0871F4FFB29245583771CEA2352F8815CB972B8E32586933A74B795BB`, exactly matching the original 264-byte attachment. This verifies the selected TXT's actual Android save, not all Android clients or file types. Client version/model was not independently recorded.

The success screenshot also exposed redundant save actions: on this client both went to the browser export. Removed the duplicate secondary action. The remaining Save file button prepares the export and then becomes Open browser and save; the second click is needed to launch the browser with a fresh user gesture. Native file sharing remains available through the same initial button. The regression checks one save action before and after preparation.

![Android Mini App after successful TXT download, before duplicate-action cleanup](android-file-export/android-download-success-before-cleanup.jpg)

## Pending regression on the integrated build

Track the real-phone rerun in [issue #103](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/issues/103), using the deployed backend and frontend commit together. On Android, save a released capsule's TXT through the single save action and compare its SHA-256 with the original. On iPhone, repeat native sharing where supported. Record OS, Telegram version, commit and PASS/FAIL/BLOCKED for each phone; also check a non-text file and an expired/used export link. These checks remain pending and the 24 December result does not validate the later authorization/deadline changes.

## Validation log

Review-fix local checks: 349 frontend tests in 37 files, TypeScript and the production build passed. OpenAPI parsed/generated successfully with openapi-typescript 7.13.0 after merging main and retaining both invalid-shares and file-export paths. Backend/real HTTP tests are run by GitHub CI; Docker and shared bots were not started locally. This is not a new phone check.

Local frontend: 348 tests in 37 files passed, TypeScript passed. GitHub frontend and stand-image builds passed at 0775e41. Backend CI ran 360 tests: one existing contract-negotiation test failed (406 instead of 422 for an invalid export token with Accept JSON). Fixed by allowing error negotiation before returning the explicit binary success response; rerun at 36d301e passed (backend verify, frontend and stand image).

Real Chromium browser against the isolated local fixture: the export page removed its fragment, displayed the filename, and its download action produced `android-export-fixture.txt`. SHA256 matched the original 264-byte TXT: `6C7A18A0871F4FFB29245583771CEA2352F8815CB972B8E32586933A74B795BB`. This establishes browser export bytes, not Android Telegram behavior. The save page drops its downloadable object URL and File state on pagehide, including a browser-history restore; another export is then needed.

Unit and HTTP tests cover relay limits, expiry, replacement, one-use/HEAD, authentication and binary streaming. Frontend tests cover byte roundtrip, URL stripping/key cleanup, authenticated upload vs anonymous read, explicit browser click, preparation error and expired capability. Actual Android TXT save subsequently passed with matching SHA256 as recorded above. Remaining: deployment by Alisher and iPhone/native-share regression check of the new build.
