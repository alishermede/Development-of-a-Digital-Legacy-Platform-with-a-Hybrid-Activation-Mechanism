# MURA: manual device verification, 21 December 2026

[Download the five-page PDF](report.pdf). Publication: [frontend and evidence PR #73](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/73); [separate Docker build fix PR #74](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/pull/74).

The session began on the evening of 20 December and continued after midnight. Aibyn Samat performed the owner and trusted-person steps; a second participant used a separate Telegram account as recipient. This report records their manual results, supplied screenshots, selected history excerpts, and local build checks. It is not an independently automated end-to-end test.

## Environment and scope

The local Docker stand ran PostgreSQL, backend, frontend, mail service and an HTTPS tunnel. Backend baseline: `DIP-40-owner-clock` at `b38b8a1`. Frontend assembled the changes in PRs #64, #71 and #72 plus the live fixes in this branch. Email used a test Gmail account. SMS was delivered through a Telegram emulator, not a mobile operator. Bot credentials, invitation tokens and personal contact details are excluded.

| Device | Role and checks | Result |
| --- | --- | --- |
| POCO F6 / Android | Trusted person; invitation, safety-code comparison, confirmation; owner check-in through Telegram | Passed after first-launch storage fix |
| iPhone 15 Pro / iOS | Recipient on a separate Telegram account; invitation, safety-code comparison, released capsule, image preview and save | Passed after file-handling fix |
| Redmi 10C / Android | Same Telegram account as POCO; active key check, close and reopen Mini App | Passed, user reported; not a separate release trial |

OS build and Telegram versions were not recorded again during this session. Earlier device benchmarks are a separate experiment. This session does not measure performance or false-activation rates.

## Scenarios

| ID | Action | Observed outcome and evidence |
| --- | --- | --- |
| LIVE-01 | Register, confirm email, sign in | User completed all steps after the HTTP 406 fix; confirmation email was in spam. |
| LIVE-02 | Save owner name, invite trusted person and recipient, accept and compare safety codes | Both participants accepted and compared codes, user reported. |
| LIVE-03 | Reply to owner check-in in Telegram | History supplied by user contains a TELEGRAM answer and state change at 01:06:00. |
| LIVE-04 | Release one capsule with k = 1, after silence, confirmation and waiting | Recipient opened the capsule on iPhone and saw the message and image. Image preview and saving then worked, user confirmed. Figures 2–3. |
| LIVE-05 | Reconnect SMS emulator and verify owner phone | User received the code and verified the number. This verifies emulator delivery only. |
| LIVE-06 | Cancel a second activation during waiting | History records `Transmission cancelled / WEB` at 01:35:16. Owner returned to “On contact”, with capsule-key renewal required. Figure 4. |
| LIVE-07 | Advance the cancelled owner's process by 30 model days, refresh recipient | User reported that only the first, previously released capsule remained; the cancelled capsule did not appear. No screenshot of the later 30-day state was supplied. |
| LIVE-08 | Check key on Redmi, close and reopen | User reported successful key check and reopening. Figure 5 shows the registered-key screen, not the subsequent check response. |

History timestamps are supplied as evidence of event order. The stand changes model time per owner, so these timestamps are not measurements of real elapsed time. A second owner account was used for the cancellation case; the first account had already reached release.

## Defects corrected during the session

1. **Registration 406 / NOT_ACCEPTABLE.** The client now accepts both `application/json` and `application/problem+json`, and handles an empty successful registration response. A probe with the old Accept header returned 406; the corrected header reached validation (422 for an intentionally empty body). The user then registered successfully.
2. **Invitation error presented as a write conflict.** `NAME_REQUIRED` now asks the owner to save their name. Opening the invitation form without a name routes to settings. Other conflict codes have separate messages. The user saved their name and created invitations.
3. **First Mini App launch reported a corrupt key.** Missing storage values now cover null, omitted and empty responses. Recoverable or nonempty corrupt records still block key creation; they are not erased. Invitation details load before key reconciliation. The actual native storage response was not captured, so the exact device-level cause is unconfirmed. The user accepted invitations after the update. Figure 1 records the earlier failure.
4. **iPhone showed PNG bytes as text.** Decrypted attachments now have raster image previews and a native share/save path when supported, with a download fallback. PNG/JPEG/GIF/WebP are recognised from bytes. HTML/SVG are not previewed. Object URLs live until the decrypted panel closes. The user confirmed preview and saving on iPhone.
5. **Windows linked-worktree Docker build failed.** The separate fix in PR #74 sets aside a `.git` pointer file inside the backend build container when it points outside the context. A normal `.git` directory is retained. Maven uses the existing project-version fallback when commit metadata is unavailable. The backend package and image built successfully; Java tests were not run by this local Docker build.

Validation of the publication branch: **95 frontend tests passed in 16 files; TypeScript and production build passed**. Regression tests cover response negotiation, safe field diagnostics, invitation errors, storage states and attachment identification/names. Existing build warnings about the Telegram SDK client directive and shared chunk size remain. The native iOS save flow was checked manually; these unit tests do not automate the phone interface.

After publication, GitHub Actions passed: PR #73 `frontend`; PR #74 `verify` (Maven verify, including backend tests) and `stand`. Alisher approved both PRs. These remote checks are separate from the local Docker package build, which skips tests. Frontend/code commit: `27422df`; original evidence commit: `17dc57e`; Docker fix: `916a067`. Non-blocking review notes remain for more precise limit copy, demo wording, the translated diagnostic label and attachment memory use.

## Evidence

### Figure 1. Earlier first-launch failure

![Earlier key error](assets/first-launch-error.png)

Crop of the user-supplied POCO screenshot. This is the failure before the successful invitation run.

### Figure 2. Recipient sees the released capsule

![Released capsule](assets/recipient-capsule-list.png)

Crop of the iPhone Mini App. The screenshot establishes availability of one capsule, not completion of saving.

### Figure 3. Decrypted text and attachment controls

![Decrypted content and controls](assets/recipient-content-controls.png)

Crop of the iPhone result after the file-handling update. The personal image itself is omitted. The participant separately confirmed that image preview and saving worked.

### Figure 4. Owner state after cancellation

![Owner state after cancellation](assets/cancelled-owner-state.png)

The interface requires capsule-key renewal before another activation. This does not establish that key renewal was performed.

### Figure 5. Redmi key state

![Redmi Mini App](assets/redmi-key-state.png)

The user subsequently checked the key, closed the Mini App and opened it again successfully. A registered-key label alone would not establish that the active key check passed.

## Remaining checks

- Key renewal / re-encryption after cancellation; key loss and replacement; interrupted recovery.
- Thresholds above k = 1 and multiple trusted people, concurrent confirmations and blocked recipients.
- Real operator SMS, delivery failures and failover; explicit owner answer through an SMS check-in link.
- Full release and file saving on Redmi; another independent run on each device with recorded OS/Telegram versions.
- Rehearsal on the final merged stand, accessibility and Kazakh copy checks with real data states.

One release and one cancellation cannot establish a probability of failure, a cryptographic security guarantee, or statistical reliability. The 30-day check used model time. Evidence assets are cropped copies; the original user screenshots remain local and are not committed. No backend unit/integration suite was rerun locally; the later successful GitHub backend check is recorded above.
