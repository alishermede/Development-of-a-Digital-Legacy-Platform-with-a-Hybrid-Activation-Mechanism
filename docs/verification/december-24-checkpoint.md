# Demonstration checkpoint: 24 December 2026

The 10 December meeting requested a working backend and frontend demonstration, tests across phones, cryptographic checks, Monte Carlo delay analysis, and Telegram/link flows. The next checkpoint is 24 December, with rehearsal on 23 December, according to the updated team schedule received on 18 December.

| Demonstration          | Work / evidence available                                                                                                                   | Remaining acceptance evidence                                                                                                                                                                                                                                              |
| ---------------------- | ------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Account                | Frontend `/connected.html`: real crypto registration/login/logout; mock-HTTP integration tests                                              | Account API is in #52 under review; client email/name/channel screens are in #64. Run actual confirmation/login/logout on the stand                                                                                                                                        |
| Capsule lifecycle      | Crypto core and reviewed v0.8.0 API define encrypted content, versioned upload/commit and key verification                                  | Connect capsule frontend and backend; create on one phone, open as owner on another, complete recipient release                                                                                                                                                            |
| Hashing and encryption | Core known-answer/unit tests; browser device measurements in DIP-29 report                                                                  | Record exact running build; test wrong password, changed ciphertext and insufficient shares in integrated flow. Shared Java/TypeScript vectors are in #50; its TypeScript suite passed 90 tests locally. Java execution and deployed hashing still need stand verification |
| Monte Carlo            | Existing false-release study plus separate conditional delay/non-receipt analysis merged into main through #42 (26 simulation tests passed) | Agree capsule delay anchor with backend, then compare deterministic traces to backend clocks. Simulations are not observed human/provider latency                                                                                                                          |
| Telegram and links     | Mini App inline launch, key recovery, role decline and SMS check-in UI are implemented in #57/#64                                           | Create the two test bots; connect reviewed server initData/invitation/activation code; run real links and Android/iPhone SecureStorage checks                                                                                                                              |
| Phones                 | Browser performance measured on POCO F6, Redmi 10C and iPhone 15 Pro                                                                        | End-to-end role flows across different phones; no completed claim until logs and actual outcomes are recorded                                                                                                                                                              |

Aibyn owns frontend, modeling and test reports. Backend/API availability and bot credentials must be coordinated with Alisher. An HTTP substitute is useful for client tests but does not satisfy a working end-to-end demonstration. Do not publish device screenshots containing phone numbers, serials or IMEI.

## Demonstration sequence

1. Pin deployed frontend/backend commits and run health and contract checks.
2. Register and confirm an owner, log in on a second browser, check ciphertext-only server payloads and local key opening.
3. Invite accepted, verified trustees and recipients; reject arming with insufficient accepted trustees.
4. Encrypt a capsule, commit content and shares, verify owner readback on a second phone.
5. Use protected demo business clocks for check-in, quorum and waiting; signatures/tokens continue using real security time. Cancel before release and verify required key rotation.
6. Complete a fresh activation and recipient decryption. Compare exact event timestamps with agreed model fixtures.
7. Collect Telegram launch/link/storage and real notification results separately from simulated timing.

No private bot token, password, unwrapped key or real capsule plaintext belongs in test reports.
