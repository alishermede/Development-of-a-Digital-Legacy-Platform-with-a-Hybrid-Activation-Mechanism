# 14. Threat Model

Task: DIP-28. Responsible: Alisher Medebaev. Reviewer: Aibyn Samat. Requirement: NFR-SEC-03.

## 14.1 Scope and assumptions

**Assets.**

| ID | Asset | Why it matters |
|---|---|---|
| A1 | Capsule content and files | The main secret; must stay unreadable to everyone except recipients after release |
| A2 | Capsule keys and their shares | Whoever holds a capsule key or *k* shares can read A1 |
| A3 | Owner's master password, account key, recovery key and private key | Give full access to all of the owner's capsules |
| A4 | Private keys of trusted persons and recipients | Needed to confirm the event and to open released capsules |
| A5 | Activation state and timers | Decide when shares are released |
| A6 | Personal data: names, phone numbers, Telegram IDs, relationships | Protected by the Kazakhstan personal data law (section 12) |

**Adversary model.**

| Adversary | Capabilities |
|---|---|
| Malicious server | Full control of the backend, database and responses to clients. Can read stored data, change responses and substitute keys. **Cannot** break the cryptography or read the owner's or a trusted person's device. |
| Malicious trusted person | Holds their own key and can confirm or withhold. Collusion of up to *k* − 1 trusted persons and collusion of *k* (one when *k* = 1) are analysed separately; *k* colluding trusted persons are outside the confidentiality guarantee (see trust decisions). |
| Malicious recipient | Wants access earlier than allowed. |
| External attacker | Network attacker, phishing, SIM swap, theft of a phone, stolen database dump or leaked secrets. |
| Person holding the owner's phone | Can answer check-ins after the owner's death. |

**Trust decisions.**

- **Confidentiality:** the server is treated as malicious. It must not be able to read A1–A4 or substitute keys unnoticed. One gap is known: the recipients' keys that the Mini App of a trusted person gets for a confirmation (RR-9).
- **Confidentiality boundary for trusted persons:** the cryptography protects capsules against the server and against fewer than *k* trusted persons. *k* trusted persons (one when *k* = 1) together hold the capsule key by design: once they have opened their sealed shares, they can rebuild the key outside the application, and with the capsule ciphertext they can decrypt it. The waiting period and the owner's cancellation do not prevent this; they only stop the server from releasing data. Against *k* colluding trusted persons the platform relies on server-mediated controls only: an honest server returns a trusted person's sealed share only in AWAITING CONFIRMATION (after all check-ins are missed or a trusted person has reported the event, FR-ACT-17) and, after the release, while a recipient's request for a new share is open (FR-CRY-15), and the ciphertext only to recipients after release (FR-ACT-11). These controls do not hold when a trusted person is also a recipient after release, when the server is compromised, or when *k* trusted persons get a stolen copy of the database (residual risk RR-6).
- **Timing:** the server is trusted. A compromised server can ignore the waiting period and the capsule delay after *k* trusted persons have confirmed. This is accepted as residual risk RR-1, because enforcing time cryptographically requires several independent servers or time-lock encryption, which is outside the scope of the project.

**Out of scope:** malware on the owner's or a trusted person's device, compromise of Telegram's infrastructure, and physical coercion.

## 14.2 Method

- **Threat identification:** STRIDE per element [1] applied to the data flow diagram in section 14.3.
- **Risk rating:** OWASP Risk Rating Methodology [2]. Likelihood and impact are each rated Low, Medium or High, the same scale as the risk register (section 10). The severity in section 14.4 is the inherent risk before mitigation:

| Impact \ Likelihood | Low | Medium | High |
|---|---|---|---|
| **High** | Medium | High | Critical |
| **Medium** | Low | Medium | High |
| **Low** | Note | Low | Medium |

- **Attack trees** for the two main attacker goals (section 14.5).
- DREAD is not used: its ratings are inconsistent between assessors, and Microsoft replaced it with a bug bar [3].
- **Handling rule:** a threat with an inexpensive countermeasure gets a requirement. A threat whose countermeasure needs resources beyond the project (money, an external audit, several independent servers or standards that are not yet available) is recorded as residual risk with a justification.

## 14.3 System model

![Data flow diagram with trust boundaries](../diagrams/export/05-threat-model-dfd.png)

Source: [`diagrams/src/05-threat-model-dfd.puml`](../diagrams/src/05-threat-model-dfd.puml)

| ID | Element | Zone |
|---|---|---|
| D1 | Owner web application and Crypto Core | Owner's browser (trusted) |
| D2 | Telegram Mini App and Crypto Core with SecureStorage | Phone of a trusted person or recipient (trusted) |
| D3 | REST API and Identity & Auth | Server (untrusted for confidentiality) |
| D4 | Activation Engine and timers | Server (trusted for timing) |
| D5 | PostgreSQL, including backups | Server |
| D6 | Telegram platform and Bot API | External |
| D7 | SMS gateway | External |
| D8 | Static asset hosting (application code) | Server |

**Trust boundaries:** TB1 between the owner's browser and the internet; TB2 between the phone of a trusted person or recipient and Telegram or the server; TB3 between the server and external providers (Telegram, SMS).

## 14.4 Threat catalogue

L = likelihood, I = impact. "New" marks a requirement added in section 14.6. Tests marked DIP-34 are implemented in the attack test suite.

| ID | STRIDE | Element | Threat | L / I → Risk | Countermeasure | Requirements | Verification |
|---|---|---|---|---|---|---|---|
| T-01 | I | D5 | Database or backup is stolen | M / H → High | Only ciphertext, sealed shares and encrypted keys are stored | NFR-SEC-01, FR-CRY-01, 03, 05 | E6, M2, M5 |
| T-02 | I | D5 | Offline guessing of the master password from the stored authentication hash or the encrypted account key | M / H → High | Argon2id with a minimum enforced by the client; only a slow hash of the authentication key is stored | FR-CRY-02, FR-CRY-12, FR-CRY-14 (new) | M11; DIP-34 |
| T-03 | T | D3 | Server substitutes a trusted person's public key | M / H → High | Safety code comparison | FR-CRY-11 | E7, M3 |
| T-04 | T | D3 | Server replaces a key after it was verified | M / H → High | Any key change resets the status to unverified and warns the owner; no new shares are sealed to an unverified key | FR-CRY-17 (new) | DIP-34 |
| T-05 | T | D3 | Server sends weakened Argon2id parameters at login (KDF downgrade) [4] | M / H → High | Client refuses parameters below the built-in minimum | FR-CRY-14 (new) | Crypto Core unit test |
| T-06 | T | D3, D5 | Server swaps ciphertexts between capsules or between fields, such as title and content [4] | M / M → Medium | Capsule ID, field name and format version are bound as AES-GCM associated data | FR-CRY-13 (new) | Crypto Core unit test |
| T-07 | T | D3 | Downgrade to an older or weaker data format [4] | L / H → Medium | Version byte; unknown and retired versions are rejected | FR-CRY-13 (new) | Crypto Core unit test |
| T-08 | E | D3, D4 | Compromised server releases shares before the waiting period or capsule delay ends (possible only after *k* confirmations) | L / H → Medium | Audit log; owner notifications. No cryptographic countermeasure | FR-ACT-13 | **Residual RR-1** |
| T-09 | T | D8 | Server delivers modified JavaScript that steals the master password [5] | L / H → Medium | Strict CSP, Subresource Integrity, static assets served by a separate static file server on the same origin, never by the backend application, no third-party scripts or fonts, published build hashes | NFR-SEC-08 (new) | DIP-34 (header check); **residual RR-2** |
| T-10 | S | D2 | One trusted person falsely confirms death | M / H → High | *k* ≥ 2 by default; owner notified at the report and at every confirmation; waiting period. With *k* = 1 this person alone starts the waiting period at any time, and only the cancellation stops the release | FR-ACT-04, 05, 10, 17 | E4, M1 |
| T-11 | I | D2 | Fewer than *k* trusted persons collude to read capsules | M / H → High | Shamir's Secret Sharing: *k* − 1 shares reveal nothing | FR-CRY-04 | M2, M4 |
| T-12 | I, S | D2 | *k* trusted persons (one when *k* = 1) collude while the owner is alive to read capsules | M / H → High (was L / H before FR-ACT-17: they no longer need the owner to miss check-ins) | **Not prevented cryptographically.** Server-mediated controls only: sealed shares are returned to trusted persons only in AWAITING CONFIRMATION and, after the release, while a request for a new share is open (FR-CRY-15), and the ciphertext only to recipients after release; the waiting period with notifications on all channels and the owner's cancellation stop the server's release, not decryption of shares already opened; after a cancelled activation the owner's client rotates the capsule keys | FR-ACT-05, 10, 11, 17, FR-NOT-01…10, FR-CRY-18 (new) | E5, M1; **residual RR-6** |
| T-13 | S | D6, D2 | A trusted person's Telegram account is hijacked (SIM swap) and used from a new device | M / H → High | The private key stays in SecureStorage on the original device [6]; a confirmation counts only if signed with the device key | FR-CRY-03a, FR-CRY-16 (new), CON-02 | DIP-34 |
| T-14 | S | D2 | A trusted person's unlocked phone is stolen | L / M → Low | Counts as one confirmation; *k* are needed | FR-ACT-04 | E4 |
| T-15 | S | D3 | Replay of captured Mini App initData | M / M → Medium | Hash validated with constant-time comparison; stale `auth_date` rejected; `initDataUnsafe` never used [6] | NFR-SEC-09 (new) | DIP-34 |
| T-16 | S | D3, D6 | Bot token leaks, so initData of any user can be forged | L / H → Medium | Token only in server secrets, rotated on suspicion; a forged identity cannot sign confirmations without the device key | NFR-SEC-09 (new), FR-CRY-16 (new) | DIP-34 |
| T-17 | S | D7, D6 | Invitation link is forwarded to someone else | M / M → Medium | Single-use token; phone number shared in Telegram must match the invited number | FR-INV-04, 05 | DIP-34 |
| T-18 | T | D2 | A trusted person submits a corrupted share, and recipients cannot rebuild the key without knowing who cheated [7] | L / H → Medium | The AES-GCM tag verifies the rebuilt key; on failure the Mini App tries other *k*-subsets, identifies the invalid share, and the system asks the remaining trusted persons | FR-CRY-15 (new) | Crypto Core unit test; [`invalid-shares.md`](verification/dip43/invalid-shares.md) |
| T-19 | R | D3 | A trusted person denies having confirmed | L / M → Low | Confirmations are signed with the device key and recorded in the audit log | FR-ACT-13, FR-CRY-16 (new) | DIP-34 |
| T-20 | D | D7, D6 | A person holding the owner's phone keeps answering check-ins after death | L / H → Medium | None technical | NFR-SEC-03 | E9; **residual RR-5** |
| T-21 | D | D6, D7 | A delivery outage causes a false escalation | M / H → High | An undelivered check-in is never counted as missed; release paused during total outage | FR-NOT-13, FR-NOT-14 | E10, E11, M12 |
| T-22 | S | D7 | An SMS link preview or a reused link answers a check-in | M / M → Medium | Single-use token, answer only on a button press, link invalid during WAITING PERIOD | FR-ACT-16 | M9 |
| T-23 | D | D2 | Trusted persons lose phones, so fewer than *k* shares remain | M / H → High | Key check every 180 days; owner prompted to re-split; *n* > *k* recommended | FR-CRY-08, FR-CRY-10, CON-04 | R-04; DIP-34 |
| T-24 | D | D3 | Brute force or flooding of login, check-in and confirmation endpoints | M / M → Medium | Rate limiting | NFR-SEC-05 | DIP-34 (OWASP ZAP) |
| T-25 | I | D1 | A phishing site captures the master password | M / H → High | TOTP protects login but not the key | NFR-SEC-06 | **Residual RR-4** |
| T-26 | I | D3, D6, D7 | Metadata leakage: who trusts whom, phone numbers, timing | H / M → High | Minimal message content; data deleted after a decline or an unanswered invitation; storage in Kazakhstan | FR-NOT-07, FR-INV-08, NFR-LAW-01 | **Residual RR-7** |
| T-27 | I | D3 | The recovery mechanism leaks the account key to the server (key escrow) [4] | L / H → Medium | Recovery key generated on the client, never sent; it only encrypts the account key | FR-CRY-09 (amended) | Crypto Core unit test; M5 |
| T-28 | E | D3 | A recipient or trusted person accesses another owner's objects through the API (IDOR) | M / H → High | Object-level authorization on every endpoint | NFR-SEC-10 (new) | DIP-34 (OWASP ZAP and API tests) |
| T-29 | I | D3, D5 | Logs contain secrets | L / H → Medium | No content, keys, shares or passwords in logs; the web server logs a failed request without its headers, address and response headers. Found in DIP-34 by a probe with a stand-in backend: when an answer broke off, the web server wrote the whole request, with the initData of the Mini App and the CSRF token. Fixed in the same task and checked by `tests/docker/web-log.sh` | NFR-SEC-07 | M5 |
| T-30 | D | D4 | Timers are lost or fire twice after a restart | M / H → High | Persistent Quartz jobs in PostgreSQL | NFR-REL-01 | E8, M6 |
| T-31 | T, I | TB1, TB2 | Network interception or modification | L / H → Medium | HTTPS with TLS 1.2+ and HSTS | NFR-SEC-04 | DIP-34 |
| T-32 | D | All | The service shuts down, and recipients never get the data [8] | L / H → Medium | None within scope (offline paper shares were removed from scope) | — | **Residual RR-3** |
| T-33 | D, S | D2 | One trusted person reports the event falsely again and again: the owner is alarmed or has to cancel, and the check-ins are delayed | M / M → Medium | Only a person who can confirm may report; at most 5 reports an hour; a report without a confirmation ends after 24 hours; after a cancellation no report is accepted before the new capsule keys; the history names the person, and the owner can remove them | FR-ACT-17, NFR-SEC-05 | E4; `ConfirmationReleaseTests` |

## 14.5 Attack trees

**Goal A: read the capsules of a living owner.**

- A1. Obtain *k* shares:
  - A1.1. *k* trusted persons collude (one when *k* = 1) → **not prevented by the cryptography** (T-12):
    - honest server: they receive their sealed shares only in AWAITING CONFIRMATION, which they can reach themselves with a report (FR-ACT-17), and the ciphertext only if one of them is a recipient after release. The waiting period and cancellation stop the server's release but not decryption by trusted persons who already opened their shares and obtain the ciphertext. After a cancellation the capsule keys are rotated (FR-CRY-18), so shares opened during the cancelled activation do not open the new ciphertext → residual RR-6;
    - compromised server (A3) cooperating with them: shares and ciphertext can be handed over at any time → residual RR-6 combined with RR-1;
    - stolen copy of the database: it holds the sealed shares and the ciphertext, so *k* trusted persons who have it read a living owner's capsule at any time, although no check-in was missed. A later key rotation does not change the copy → residual RR-6.
  - A1.2. Hijack *k* Telegram accounts → no keys on new devices; unsigned confirmations are rejected (T-13).
  - A1.3. Fewer than *k* collude → Shamir's scheme reveals nothing (T-11).
- A2. Obtain the owner's keys:
  - A2.1. Phishing → residual RR-4 (T-25).
  - A2.2. Modified JavaScript → partly mitigated, residual RR-2 (T-09).
  - A2.3. Guess the password from a database dump → Argon2id with enforced minimum parameters (T-02, T-05).
- A3. Compromised server:
  - A3.1. Substitute keys → safety codes (T-03, T-04); a recipient's key in a trusted person's Mini App → open, RR-9.
  - A3.2. Release early → possible only after *k* confirmations, residual RR-1 (T-08).

**Goal B: prevent recipients from getting the data after the owner's death.**

- B1. Answer check-ins with the owner's phone → residual RR-5 (T-20).
- B2. Make more than *n* − *k* trusted persons unavailable, keyless or withholding → key checks, re-split, *n* > *k* (T-23); with stolen Telegram accounts or the bot token → residual RR-10.
- B3. Submit a corrupted share → subset search identifies it (T-18).
- B4. The service shuts down → residual RR-3 (T-32).

## 14.6 New and amended requirements

These requirements are added to section 6.

| ID | Requirement | Priority | Threats |
|---|---|---|---|
| FR-CRY-13 | Every ciphertext shall start with a format version byte and bind the capsule ID, field name and version as AES-GCM associated data. Unknown or retired versions are rejected. | Must | T-06, T-07 |
| FR-CRY-14 | The client shall refuse to derive keys with Argon2id parameters below the minimum built into the client, whatever the server sends. | Must | T-02, T-05 |
| FR-CRY-15 | If the rebuilt capsule key fails the AES-GCM check, the recipient's Mini App shall try other *k*-subsets of the available shares and report which share is invalid; the system then requests confirmations from the remaining trusted persons. | Should | T-18 |
| FR-CRY-16 | Each trusted person's and recipient's device shall hold an Ed25519 key pair in SecureStorage; the X25519 key for sealed boxes is derived from it. A confirmation is counted only if it is signed with this key and the signature verifies against the registered public key. | Must | T-13, T-16, T-19 |
| FR-CRY-17 | Any change of a trusted person's or recipient's public key shall reset its status to unverified and warn the owner. No new shares are sealed to an unverified key. | Must | T-04 |
| FR-CRY-18 | After an activation is cancelled, the owner's client shall generate new capsule keys, re-encrypt the capsules and re-split the new keys, so that shares opened during the cancelled activation cannot decrypt the new ciphertext. | Must | T-12 |
| FR-CRY-09 (amended) | The recovery key shall be generated in the browser and never sent to the server; it only encrypts the account key. | Should | T-27 |
| NFR-SEC-08 | The web application shall be served with a strict Content Security Policy and Subresource Integrity for all scripts, without third-party scripts or fonts, as static files that the backend application neither serves nor can change, on the same origin as the API; the hashes of each release build are published in the repository. | Must | T-09 |
| NFR-SEC-09 | The server shall validate Mini App initData with a constant-time hash comparison, reject data whose `auth_date` is older than 1 hour, and never use `initDataUnsafe`. The bot token is stored only in server secrets and rotated on suspicion of leakage. | Must | T-15, T-16 |
| NFR-SEC-10 | Every API endpoint shall check that the caller may access the requested object (its owner, or a trusted person or recipient of this owner). | Must | T-28 |

The existing constraint CON-02 (at most 10 SecureStorage items per user and bot, restorable only on the same device) is satisfied: each trusted person or recipient keeps a single key pair for all owners. The safety code (FR-CRY-11) is computed from the Ed25519 public key. The 1-hour limit for `auth_date` is a project choice; Telegram recommends checking freshness but sets no value.

## 14.7 Residual risks

| ID | Risk | Why it is accepted | Related |
|---|---|---|---|
| RR-1 | A compromised server can skip the waiting period and capsule delay after *k* confirmations | Enforcing time cryptographically needs several independent servers or time-lock encryption, beyond the project's resources. After *k* confirmations the server holds *k* shares sealed to the recipient. So a recipient who has a stolen copy of the database from that time can also read the capsule early, without the server's help, and a cancellation does not take the copy back ([test](verification/dip34/stolen-database.md)) | T-01, T-08, section 7.4 |
| RR-2 | A compromised server can deliver modified code to the browser | No browser standard exists yet; WAICT is an early prototype in Firefox Nightly [5]. Partly reduced by NFR-SEC-08: a compromised backend application cannot change the code, but whoever controls the machine or the proxy in front of both still can. A separate host would add protection only against someone who controls the backend machine but not the static host; on the free stands it would be another site and need cross-site cookies, so the stand uses one origin | T-09 |
| RR-3 | If the service shuts down, recipients get nothing | Offline paper shares were removed from scope | T-32 |
| RR-4 | Phishing of the master password | Needs hardware security keys or passkeys bound to key derivation, beyond scope | T-25 |
| RR-5 | A person holding the owner's phone can delay activation indefinitely, but cannot read the data | Inherent to check-in based activation | T-20, E9 |
| RR-6 | *k* colluding trusted persons (one when *k* = 1) can rebuild capsule keys and, with access to the ciphertext, decrypt capsules regardless of the waiting period and cancellation. With an honest server and no stolen copy of its database this requires a colluding recipient after release, so the waiting period must end without a cancellation; missed check-ins are not needed (FR-ACT-17); with a compromised server it is possible at any time. A stolen copy of the database is enough too: *k* colluding trusted persons who have it can read a living owner's capsule at any time, and a later key rotation does not take the copy back ([test](verification/dip34/stolen-database.md)) | Inherent to *k*-of-*n* threshold trust: by choosing *k* and *n* the owner decides which group is trusted with the key. Preventing it would require trusted hardware or several independent servers, beyond the project's resources. The setup wizard tells the owner this | T-12, A1.1, E5 |
| RR-7 | The server, Telegram and the SMS gateway see metadata. So does a thief of the database: names, phone numbers, the email address and Telegram IDs, who trusts whom, the history of the process, the size of the content and the length of each title | Needed to deliver messages and to run the process; what a stolen database shows is listed in the [test report](verification/dip34/stolen-database.md) | T-01, T-26, section 12 |
| RR-8 | A person holding the owner's unlocked phone can read in the owner's email which trusted person confirmed or withdrew, and can put pressure on them | The owner needs the name to judge the confirmation and to call the person. The Telegram message and the SMS leave the name out, because their previews show on a locked screen; an email preview on the same phone can still show it | FR-NOT-05, FR-NOT-07 |
| RR-9 | A compromised server can give its own key as a recipient's key to the Mini Apps of the trusted persons. If *k* of them then confirm, it opens their shares and reads the capsules, without a recipient who helps it. The trusted persons' own keys are checked by the owner (T-03, T-04), the recipients' keys are not checked at this step | **Open, not accepted for real use.** Found by reading the code for DIP-34. Possible fix: the owner's browser puts the verified recipient keys, or their hashes, next to each share before it seals it, and the Mini App seals only to these; see the [test report](verification/dip34/attack-tests.md#open-points) | T-04, FR-CRY-11, FR-CRY-17 |
| RR-10 | A thief of trusted persons' Telegram accounts, or of the bot token, cannot confirm, but can report keys lost, give up the role, or report the event without a signature (T-33). When the owner is dead and fewer than *k* usable keys remain, the capsules are never released | Confidentiality is chosen over availability. A living owner is told and can repair it with new shares. *n* > *k* makes it harder for a thief of single accounts, but not for a thief of the token; see the [test report](verification/dip34/attack-tests.md#open-points) | T-13, T-16, T-23, B2 |
| RR-11 | A stranger who knows the owner's email address can keep the owner from logging in with ten wrong logins a minute, also in the waiting period | The limit protects against guessing. An open session still works and can cancel; see the [test report](verification/dip34/attack-tests.md#open-points) | T-24, NFR-SEC-05 |
| RR-12 | A withdrawal, a cancellation and the deletion of a person or an account delete the signature of a confirmation, so the person can deny it afterwards. The history still says who confirmed | The signature belongs to the confirmation that is deleted with its shares; see the [test report](verification/dip34/attack-tests.md#open-points) | T-19 |

## 14.8 Coverage of NFR-SEC-03

| Item required by NFR-SEC-03 | Threat IDs |
|---|---|
| Compromised server | T-01 to T-09, T-27 |
| Single malicious trusted person | T-10, T-18, T-33 |
| Collusion of fewer than *k* trusted persons | T-11 |
| Collusion of *k* trusted persons | T-12 |
| False triggering | T-10, T-21, T-22 |
| Lost phone or hijacked Telegram account | T-13, T-14, T-23 |
| Forwarded invitation link | T-17 |
| Suppression by a person holding the owner's phone | T-20 |
| Server-enforced capsule release delay | T-08 |
| Key substitution and token replay | T-03, T-04, T-15, T-22 |

## References

1. A. Shostack, *Threat Modeling: Designing for Security*. Wiley, 2014.
2. OWASP Foundation, "OWASP Risk Rating Methodology." https://owasp.org/www-community/OWASP_Risk_Rating_Methodology
3. A. Shostack, "The DREAD Pirates." https://shostack.org/blog/tmt-the-dread-pirates/
4. M. Scarlata et al., "Zero Knowledge (About) Encryption: A Comparative Security Analysis of Three Cloud-based Password Managers," USENIX Security 2026. https://www.usenix.org/conference/usenixsecurity26/presentation/scarlata
5. Mozilla, "Trustworthy JavaScript for the Open Web," 2026. https://hacks.mozilla.org/2026/05/trustworthy-javascript-for-the-open-web/
6. Telegram, "Telegram Mini Apps" (SecureStorage; validating data received via the Mini App). https://core.telegram.org/bots/webapps
7. M. Tompa and H. Woll, "How to Share a Secret with Cheaters," CRYPTO '86. https://link.springer.com/chapter/10.1007/0-387-34799-2_40
8. Hackaday, "Ask Hackaday: Do You Have A Dead Man's Switch?", 2026. https://hackaday.com/2026/02/20/ask-hackaday-do-you-have-a-dead-mans-switch
