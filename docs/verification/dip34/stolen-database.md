# DIP-34: stolen database (E6, M2, M5)

Checked on 26.12.2026 in CI (workflow "End to end") on commit `517936c` merged with `main` at `ec57c59`. An earlier version of the test, with fewer checks, gave the same zeros on 23.12.2026. Environment:
- the Ubuntu runner of GitHub Actions, Docker, Node.js 22, Chrome 159.0.8154.58;
- PostgreSQL 18.7, the backend and the web server built from the same commit;
- invented data only, no internet, a fake Telegram ([the stand](../../../tests/e2e/README.md)).

Question: what does a person learn who steals the database and the logs of the server? Can they read a capsule?

## Results

| Metric | Target | Result | Verdict |
|---|---|---|---|
| M2, part 1: every combination of *k* − 1 shares, 2 ≤ *k* ≤ *n* ≤ 5 | 0 successful attempts | 0. All 10 pairs (*k*, *n*), every combination | Met |
| M2, part 2: decryption with the stolen files only | 0 successful attempts | 0 of 6 ciphertexts and 0 of 3 to 5 sealed shares, at each of 3 moments | Met |
| M5: canaries in the database, logs and HTTP traffic | 0 occurrences | 0 in 29 files, among them logs with errors of this cycle. Also 0 in the emails and bot messages | Met |

This is the proposed system's column of scenario E6. The baseline column was not run: its content encryption is the same, but its direct envelopes for the recipients are not part of this stand.

## How it was run

`bash tests/e2e/stolen/run.sh` starts an empty stand and drives the real pages in Chrome. An owner registers, links Telegram and a phone, invites three trusted persons and one recipient, and saves a capsule with a title, a text and a file. *k* = 2 of *n* = 3. Then the test provokes refusals and errors, so that the logs have lines written while secrets were at hand ([below](#errors-before-the-theft)). The owner stays silent, two persons confirm, the waiting period passes, and the recipient reads the capsule.

The files are taken at three moments:

| Moment | Why |
|---|---|
| Armed: checks are running | The usual state of the server for years. It holds one sealed share per trusted person |
| Waiting period | The two confirmed shares are on the server a second time, sealed to the recipient |
| Released | The recipient has opened the capsule |

Then the stand is deleted. [`stolen-database.test.mjs`](../../../tests/e2e/stolen/stolen-database.test.mjs) works on the files only.

### Places and sizes

| Place | Bytes: armed / waiting / released |
|---|---|
| SQL dump | 64,696 / 68,638 / 69,937 |
| Data files with the WAL | 68,310,528 / 68,457,984 / 68,532,224 |
| Log of the backend | 481,582 / 481,582 / 481,582 |
| Log of the web server | 1,795 / 1,795 / 1,795 |
| Log of PostgreSQL | 6,022 / 6,415 / 6,807 |
| Log of Mailpit | 440 / 440 / 440 |
| Log of the fake Telegram | 0 / 0 / 0 |
| Log of the gateway | 0 / 0 / 0 |
| Temporary files of the backend | 40,960 / 40,960 / 40,960 |

| For the whole run | Bytes |
|---|---|
| HTTP traffic as the pages sent and got it | 647,633 |
| The same traffic at the gateway, byte by byte | 5,991,424 |
| Emails | 6,751 |
| Bot and SMS messages | 16,928 |

The logs are complete: the containers were new. The gateway and the fake Telegram stand for the tunnel and for Telegram; Mailpit stands for the mail server.

### Errors before the theft

A log that only says that a service started proves nothing about what the service writes when something goes wrong. So before the silence the test:
- logs in with a wrong password and sends an upload for a wrong key version. Later it sends a confirmation with an invalid signature. Refusals leave no line, by design;
- stops the database and sends 30 requests of the pages again, with their cookies, tokens and bodies: 29 fail;
- stops the backend and sends the same 30 requests: all fail.

The errors are why the log of the backend is long.

## M5: the search

**What was searched for:**
- capsule title, text, file name and 64 bytes of the file;
- master password; recovery key as shown, without dashes, in lower case, and as 32 bytes;
- private keys of the four phones.

The controls below give keys that nobody sees during a run. They were searched for too: the account key, the capsule key, the owner's private key, three opened shares, the output of Argon2id, and the two keys derived for wrapping.

**In which forms:** raw bytes, hex in both cases, base64 and base64url at all three positions; for texts also URL encoding, form encoding, UTF-16 and JSON escapes.

**Result:** none was found anywhere.

The two authentication keys are sent at registration and login by design (FR-CRY-12). They were found in the HTTP traffic and nowhere else: not in the database, its files or the logs.

**Tokens in the logs:** none either. The logs were also searched for the session and CSRF tokens, the token of the confirmation email, `initData`, the tokens in the links of invitations and check-ins, and the secrets of the server: its passwords, bot tokens and the demo token.

**Controls:**
- The owner's name, email and phone, a trusted person's name, and the recipient's name, phone and Telegram ID are stored openly. The search found them in every dump and in all data files; the owner's name also in both records of the traffic and in the bot messages, and the email address in the emails.
- The log of the backend has errors of this cycle, written while the secrets were in the requests.
- A planted value is found in every form.
- The traffic is complete. Chrome does not show the body of the capsule upload, because the page sends a Blob. The gateway records every byte inside TLS, and the uploaded ciphertext is there exactly as the database holds it.

## M2, part 2: the attack

[`attack.mjs`](../../../tests/e2e/stolen/attack.mjs) is a separate program. It gets a directory with the stolen files and uses the public source code. It tries:
- every 32-byte sequence of the dump (all binary columns; hex, base64, base32 and UUIDs in texts) and of the logs, and every one of 16 and 24 bytes, as an AES key for every ciphertext;
- every 32-byte sequence with at least 22 different bytes of the data files and the WAL. A random key has fewer different bytes with a probability of 7 in 100 million;
- the same values through the four HKDF derivations of the crypto core. Values of the data files only through the two that make a decryption key;
- the same values as Ed25519 seeds and as X25519 private keys of the sealed shares. A sealed box opens only with the private key of its public key, so the public key is computed and compared with all public keys of the dump;
- every *k* of the stored sealed shares as if they were open, with the share read at every place of the box;
- everything that opens, again from the start.

| | Armed | Waiting | Released |
|---|---|---|---|
| Ciphertexts of the capsule and of the account keys | 6 | 6 | 6 |
| Sealed shares | 3 | 5 | 5 |
| Different values of 32 bytes | 509,829 | 518,571 | 525,627 |
| Values of 16 and 24 bytes | 47,597 | 51,793 | 51,729 |
| Decryptions tried | 5,641,754 | 5,875,498 | 5,929,366 |
| Keys derived | 1,222,338 | 1,260,054 | 1,273,850 |
| Private keys tried | 1,019,658 | 1,037,142 | 1,051,254 |
| Keys rebuilt from shares and tried | 158 | 529 | 529 |
| **Opened** | **0** | **0** | **0** |

**Controls: the same program on the same files, with one thing more.** Without them the zeros would prove nothing.

| Given in addition | Files | Result |
|---|---|---|
| Recovery key | Armed | Title, text and file read |
| Phones of *k* = 2 trusted persons, two different pairs | Armed | Title, text and file read |
| Phone of the recipient | Waiting | Title, text and file read |
| Phone of the recipient | Released | Title, text and file read |
| The right master password, as the only guess | Armed | Title, text and file read |
| Recovery key hidden in a log line: hex, base64, in lower case without dashes, or as a Java byte array | Armed | Found and used; all read |
| The 32 bytes of the recovery key in the middle of the data files | Armed | Found and used; all read |
| Capsule key as text in the data files, hex or base64 | Armed | Found and used; all read |
| Two opened shares lying open: in a log, in a column of the dump, or raw in the data files | Armed | Found and combined; all read |
| One opened share in a log, and the phone of another trusted person | Armed | Combined; all read |
| Phone of *k* − 1 = 1 trusted person | Armed | One share opened, nothing read |

## M2, part 1: fewer than *k* shares

The old test in `sharing.test.ts` tried one random combination per key and did not decrypt anything. The new test takes every combination of *k* − 1 shares for all 10 pairs. The recipient's code refuses them. An attacker who skips this check and uses the combined shares, or a single share, as the key opens neither the title nor the content. As a control, any one more share opens the capsule.

## What the thief does learn

Read from the dump taken after the release:

| Readable | Columns |
|---|---|
| Who the owner is | Name, email, phone, Telegram ID, language, time zone, time of registration |
| Who trusts whom | Name, phone and Telegram ID of every person, whether they are a trusted person or a recipient, which capsule goes to whom |
| The state of the process | Settings, *k* and *n*, state, last answer, end of the waiting period, who confirmed and when, the history with times and channels |
| About the capsules | Number, times, delay, exact size of the content, and length of the title: a ciphertext is 29 bytes longer than the plaintext |
| Sessions | Times only. Session, CSRF, invitation and check-in tokens are stored as SHA-256 |

The number of files and their names are inside the encrypted content. The logs held none of the names, phones, addresses and Telegram IDs searched for.

This matches T-26 and RR-7 of the [threat model](../../14-threat-model.md), which named the server, Telegram and the SMS gateway as those who see metadata. RR-7 now also names a stolen database.

## Limits

- **A weak master password can be guessed offline.** The dump has the salt, the Argon2id parameters and the wrapped account key, so a guess can be checked without the server. One guess costs one Argon2id (64 MiB, 3 iterations), 553 ms in WebAssembly on a laptop (run of 23.12.2026); special hardware is faster. This is T-02. The test shows that a right guess opens everything, not how long guessing takes.
- **During the waiting period and after it the recipient's phone key is enough.** The server holds *k* shares sealed to the recipient. A recipient who also has a stolen copy from the waiting period reads the capsule before the release, and a later cancellation does not take that copy back. The threat model said this only for a compromised server (RR-1); a stolen copy is now added there.
- **The server's own secrets were not stolen.** `DL_SERVER_SECRET` and the bot token are in the environment, not in the database or logs. They protect no capsule key, but were not given to the program.
- The attack is a search for keys lying around and for wrong use of the cryptography. It does not test AES, X25519, Argon2id or Shamir's scheme themselves.
- The program reads ciphertexts and sealed shares from the dump. Older versions of them that remain in the WAL are searched for keys but not attacked one by one.
- Compressed copies are not searched. The web server compresses only pages and scripts sent to the browser.
- One owner, one capsule, a small file, one run of a few minutes. The backend ran with its normal log level.
