# Mini App cross-device protocol

DIP-33 / DIP-47. Updated 18 December 2026. Status: plan; the physical-device checks below have not been run.

## Setup

Use the HTTPS stand, the existing owner cabinet and the bot's inline Mini App link /mini?invitation=<token>. Record frontend/backend commits, API version, k/n and the waiting period. Record demo clock acceleration separately from the real time used by signatures. The backend, not the phone, decides challenge expiry.

Use test accounts and synthetic content. Exclude bot tokens, initData, private keys, phone numbers and SecureStorage contents from evidence. Do not clear storage before testing persistence.

| Device        | OS reported by the participant        | First role       | Telegram / Mini App API version |
| ------------- | ------------------------------------- | ---------------- | ------------------------------- |
| POCO F6       | Android 16, HyperOS 3.0.303.0         | trusted person A | record                          |
| Redmi 10C     | Android 13, MIUI 14.0.9               | trusted person B | record                          |
| iPhone 15 Pro | iOS 27.2.1 in the supplied screenshot | recipient        | record                          |

The owner uses the laptop cabinet. Start with k=2, n=2. Different people need different Telegram accounts; three phones using one account do not represent independent trustees. Then swap Android/iPhone roles to cover both trustee and recipient paths.

## Cases

| ID    | Action                                                                                   | Expected result                                                                                                            |
| ----- | ---------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| MA-01 | Open the invitation from the bot                                                         | Correct owner and roles; acceptance requires consent; invitation query parameter removed from address bar                  |
| MA-02 | Try before sharing a contact, then share the sender's own contact with the bot button    | Acceptance first blocked, then available after backend verification                                                        |
| MA-03 | Accept and compare the safety code with the owner outside the Mini App                   | Public key registered; both codes equal; owner records comparison                                                          |
| MA-04 | Close and reopen Mini App; check possession                                              | Existing key reused and signature accepted; code unchanged                                                                 |
| MA-05 | Decline a separate invitation and reopen its link                                        | Refusal recorded; used link cannot change participation; existing capsule list still loads                                 |
| MA-06 | Create a capsule with a unique test phrase and file; try recipient access before RELEASE | Plaintext unavailable; hiding a button alone is not proof of server enforcement                                            |
| MA-07 | Start activation; get one confirmation at k=2                                            | No RELEASE                                                                                                                 |
| MA-08 | Withdraw the first confirmation before waiting starts                                    | Correct activationId sent; server removes that episode's confirmation                                                      |
| MA-09 | Get two confirmations and inspect recipient before waiting ends                          | Content still unavailable; waiting start recorded                                                                          |
| MA-10 | Owner cancels before release                                                             | Release stopped; subsequent activation needs key/share rotation; already downloaded data cannot be revoked                 |
| MA-11 | In a separate episode, complete waiting and release                                      | Recipient decrypts the exact phrase and original file                                                                      |
| MA-12 | Open capsule, background Mini App, then return                                           | Plaintext panel closes; a late download must not reopen it                                                                 |
| MA-13 | Interrupt the network during a request and reconnect                                     | Clear error; no automatic confirmation retry; refresh shows server state                                                   |
| MA-14 | Try an ordinary browser link and expired Telegram authorization                          | No Telegram rights from browser navigation; 401 requires relaunch                                                          |
| MA-15 | Report a key lost and replace it through the explicit UI                                 | Lost key not reused; replacement persisted; owners must compare again; blocked recipients get nothing from that activation |
| MA-16 | Task has available recipient pairs and nonempty blockedRecipients                        | UI shows blocked count and confirms exactly the available pairs                                                            |
| MA-17 | Download a decrypted file from Telegram on Android and iPhone                            | File can be saved/opened; record WebView limitations of Blob URLs and a.download rather than assuming support              |
| MA-18 | Use TalkBack/VoiceOver and external keyboard where available                             | Controls have names; focus enters/leaves confirmation and capsule panels; errors announced; no focus trap                  |

Backend integration tests jointly check changed IDs, replayed confirmations, stale activationId and early ciphertext access. UI button states alone do not verify these properties.

## Results and timing

Every MA case is NOT RUN until executed. Record date, device, role, versions, commits, PASS/FAIL/BLOCKED, actual result and a redacted screenshot or test log. File reproducible defects as tasks.

Record server send, approximate phone receipt, button press, server acceptance, waiting start and RELEASE separately. Telegram transport acknowledgement is not a read receipt. Use server timestamps for delay comparisons and identify approximate manual timings. This functional protocol does not replace DIP-27 delivery measurements or DIP-48 Monte Carlo experiments.

Compare SHA-256 of the original and downloaded file. That checks transfer/decryption output; it does not replace Argon2id benchmarks or crypto known-answer tests. Earlier browser benchmarks do not prove Telegram SecureStorage works.

## Demonstration readiness

Run the applicable cases on the real stand and document deviations. Report platform gaps, key-recovery limitations and untested cases explicitly. Until then, describe the result as client preparation rather than a completed end-to-end prototype.
