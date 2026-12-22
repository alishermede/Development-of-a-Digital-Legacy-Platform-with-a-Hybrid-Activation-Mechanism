# DIP-47: automatic update of capsule keys in the cabinet

Date: 22 December 2026. Requirements: FR-CRY-08, FR-CRY-17, FR-CRY-18. Contract: v0.9.0.

## What was built

After a cancelled activation the capsules need new keys, and after a change of the trusted persons or of k they need new shares. The unlocked cabinet now does both by itself. The logic is in `src/frontend/src/key-update.ts`; the React component only shows its state.

| Server state | What the cabinet does |
| --- | --- |
| `rekeyRequired` | For each capsule: download, decrypt, encrypt title and content with a new key, upload with the next key version, `PUT /shares` with `uploadId` |
| A committed capsule without current shares (`SHARES_OUTDATED`) | New shares of the current key, no upload |
| `SHARES_MISSING`, an interrupted first save | Nothing |
| `CHECK_IN_PENDING` | Nothing until the owner answers: the server refuses capsule changes with `409 ACTIVATION_IN_PROGRESS` |
| `AWAITING_CONFIRMATION`, `WAITING_PERIOD`, `RELEASED` | Nothing |

Rules:

- **Recipients of shares.** Exactly the trusted persons who accepted and whose keys are VERIFIED, as the server requires. The owner must have compared the code of each of them in this session, with the key that the server returns now. The persons are read again right before the split. If a comparison is missing, the cabinet names the persons and continues after the comparison. Persons without a VERIFIED key get no share and do not block the others while at least k remain.
- **No loss.** The old version stays valid until `PUT /shares` commits. One capsule is processed at a time. Key and plaintext buffers of the update are overwritten after use.
- **Unknown results.** After every capsule the state is read again, and the server's answer decides whether the capsule is done. This covers lost answers, `STALE_VERSION`, `STALE_UPLOAD` and changes in another tab. A second attempt in the same run is made only when the persons or k have changed.
- **Failures.** A connection or server error ends the run. A capsule that does not decrypt is skipped and named. After a failure only the button "Повторить" or the next unlock starts another run.
- **One run.** Refreshes and renders cannot start a second one. Other writes are refused in `OwnerApi` during the run; reading works. A lock, a logout or an account deletion stops the run before its next request.
- **Starting the checks again.** The first start is always the owner's button. The cabinet calls `POST /activation/arm` only when the state is NOT_ARMED, no readiness issue is left, and the last `STATE_CHANGED` in the history goes to NOT_ARMED. The contract has no operation that disarms, so such a transition is always a stop by the system. This also happens at the next unlock, without any capsule to update, if the page was closed before the start.

## How it was checked

- Unit tests, `key-update.test.ts` (26) on the contract fixture: rotation, re-split, missing comparison, all waiting states, partial failure and resume, lost answers, two tabs, a key replaced during the upload, a lock and a stop during the run, blocked writes, restart only after a stop by the system.
- The rotation test opens the new version with k new shares through crypto-core. It also rebuilds the old key from the old shares and shows that this key does not open the new ciphertext.
- Nine deliberate faults in `key-update.ts` (for example no comparison check, the same key reused, no stop after a failure) each made the tests fail.
- Chrome on the fixture at 320 and 1280 px: progress, comparison from the notice, failure and retry, waiting for a check-in, replacement of a trusted person with the automatic restart, no second run in 11 seconds of refreshes, empty browser storage, no horizontal overflow.

The fixture enforces the version, upload, share, readiness and state rules of the contract. It is not the backend.

## Still to be checked on a live backend

- The whole path with PostgreSQL and real bots: cancel, rotation, a second activation, release, and opening in the Mini App.
- A capsule close to 50,000,000 bytes: time and memory on a phone, and the upload through the tunnel.
- A stop caused by a lost key and by a declined role.
- Two real tabs or devices of one owner.

## Known limits

- The server does not say which capsules already have new keys. The page remembers it only until it is closed. After that the capsules with the lowest key version go first, and the run ends as soon as the server no longer asks for new keys; a capsule may still be rotated twice, which is harmless.
- An unfinished upload is replaced only while new keys are required. If one is left afterwards, `UPLOAD_PENDING` blocks the start of the checks until the server deletes it (24 hours).
- Without `AbortSignal.any` (Safari before 17.4) a stop does not interrupt a running request; the next one is not sent.
