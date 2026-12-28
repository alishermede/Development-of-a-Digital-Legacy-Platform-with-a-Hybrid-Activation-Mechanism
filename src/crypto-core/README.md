# Crypto Core

Client-side cryptography for the owner's web application and the Telegram Mini App (DIP-29). The server never runs this code and receives only ciphertext, sealed shares, public keys and the authentication key.

Responsible: Alisher Medebaev. Requirements: FR-CRY-01…17, NFR-SEC-01, NFR-SEC-02. Threats: section 14.

## Libraries

| Library | Used for |
|---|---|
| WebCrypto API | AES-256-GCM, HKDF-SHA-256 |
| `libsodium-wrappers-sumo` | Argon2id (`crypto_pwhash`), Ed25519 signatures, X25519 sealed boxes (`crypto_box_seal`), BLAKE2b |
| `shamir-secret-sharing` | Shamir's Secret Sharing over GF(2^8), audited by Cure53 and Zellic |

No cryptographic primitive is implemented here (NFR-SEC-02).

## Key hierarchy

```
master password ──Argon2id──► master key ──HKDF──► encryption key (stays in the browser)
                                         └─HKDF──► authentication key (sent at login; server stores a slow hash)

encryption key ──wraps──► account key (random)  ◄──wraps── recovery key (random, shown once, never sent)
account key    ──wraps──► owner's Ed25519 secret key
account key    ──wraps──► capsule keys (owner's copy, for editing and re-splitting)

capsule key ──AES-256-GCM──► capsule title, content, files
capsule key ──Shamir k-of-n (or copies if k = 1)──► shares ──sealed box──► one per trusted person
```

Every person (owner, trusted person, recipient) has one Ed25519 key pair; the X25519 key for sealed boxes is derived from it, so a phone needs a single SecureStorage item (CON-02).

## Formats

| Object | Format |
|---|---|
| Ciphertext (FR-CRY-13) | `version (1) ‖ IV (12) ‖ ciphertext ‖ tag (16)`; associated data binds version, purpose, object ID and field |
| Share package | `version (1) ‖ scheme (1: 0 copy, 1 Shamir) ‖ k (1) ‖ n (1) ‖ share` |
| Sealed share for a trusted person (FR-CRY-19) | Sealed box over the envelope `2 (1) ‖ count (1) ‖ count × approval (32) ‖ share package`. An approval is BLAKE2b-256 over `"dl/v1/share-recipient" 0x00 ‖ str(capsule) ‖ u32(key version) ‖ str(recipient) ‖ bytes(Ed25519 public key)`. The Mini App seals the share only to approved recipients, and refuses shares without the list (version 1). A recipient gets the share package alone |
| Recovery key | 32 random bytes, base32 in 13 groups of four characters |
| Safety code (FR-CRY-11) | 12 digits from BLAKE2b-256 of the Ed25519 public key, in groups of four |
| Capsule content | One container per capsule: `version (1) ‖ u32 manifest length ‖ manifest JSON (text, file names, types, sizes) ‖ file bytes`, encrypted as the field `content`; at most 50,000,000 bytes of plaintext (ciphertext is 29 bytes larger) |
| Confirmation signature (FR-CRY-16) | Ed25519 over the canonical binary encoding `"dl/v2/confirmation" 0x00 ‖ str(owner) ‖ str(trusted person) ‖ str(activation) ‖ str(issuedAt) ‖ u32(count) ‖ for each item: str(capsule) ‖ u32(key version) ‖ str(recipient) ‖ bytes(sealed share)`; str/bytes are u32 big-endian length + data. At least one item, no duplicate (capsule, recipient). `issuedAt` uses the real clock |
| Key check (FR-CRY-10) | Ed25519 over `"dl/v1/key-check" 0x00 ‖ challenge` (challenge ≥ 16 bytes) |

HKDF labels: `dl/v1/owner-encryption-key`, `dl/v1/owner-authentication-key`, `dl/v1/recovery-wrapping-key`, `dl/v1/recovery-authentication-key` (proves the recovery key to the server; the server stores only a slow hash).

## Argon2id parameters

| | Iterations | Memory | Source |
|---|---|---|---|
| Client minimum (FR-CRY-14) | 2 | 19 MiB | OWASP Password Storage Cheat Sheet |
| Default for new accounts | 3 | 64 MiB | Starting value; replaced by the result of the device benchmark (M11, ≤ 2 s) |

Parallelism is 1 (libsodium). The client refuses parameters below the minimum, whatever the server sends.

## Modules

| File | Contents | Requirements |
|---|---|---|
| `src/aead.ts` | Versioned AES-256-GCM with context binding | FR-CRY-01, 13 |
| `src/kdf.ts` | Argon2id, HKDF, owner keys, parameter minimum | FR-CRY-02, 12, 14 |
| `src/account.ts` | Account key, recovery key and recovery authentication key, owner private key | FR-CRY-03, 09 |
| `src/bundle.ts` | Capsule content container (text and files), 50 MB limit | FR-CRY-01, NFR-CAP-01 |
| `src/identity.ts` | Ed25519 identities, sealed boxes, signed confirmations (format v2), key-check signatures, safety codes | FR-CRY-03a, 05, 06, 10, 11, 16 |
| `src/sharing.ts` | Split, share packages, reconstruction with key check and detection of invalid shares | FR-CRY-04, 07, 15 |
| `src/envelope.ts` | The approved recipients inside a sealed share, and their check before re-sealing | FR-CRY-19 |
| `src/capsule.ts` | Capsule encryption, owner copy of the key, split-and-seal, re-seal, opening on release | FR-CRY-01, 04…08, 15 |

## Run

Node.js 22 or later:

```sh
cd src/crypto-core
npm ci
npm test            # 110 tests
npm run typecheck
npm run bench       # benchmark page at http://127.0.0.1:5173 (laptop only, see below)
```

## Tests

| File | What it checks |
|---|---|
| `test/vectors.test.ts` | Known answers: HKDF (RFC 5869 test case 1), AES-256-GCM (GCM specification test cases 13 and 14), BLAKE2b (RFC 7693 appendix A), Ed25519 (RFC 8032 test 1), Argon2id (see note); project formats: confirmation v2 encoding and signature, key-check signature, recovery authentication key (computed independently in Python; the same inputs are used by the Java tests) |
| `test/aead.test.ts` | Round trip, fresh IV, modified bits, moved or swapped ciphertexts, retired versions, non-extractable keys |
| `test/kdf-account.test.ts` | Parameter minimum, determinism, NFKC normalisation, key separation, password change, recovery key |
| `test/identity.test.ts` | Sealed boxes; confirmation v2: every field and item metadata covered, swapped shares, unambiguous boundaries, empty or duplicate items; key check and domain separation; safety codes |
| `test/bundle.test.ts` | Content container round trip, binding to the capsule, size limit, malformed input; recovery authentication key |
| `test/sharing.test.ts` | M4: every (k, n) with 2 ≤ k ≤ n ≤ 5, k − 1 shares do not give the key, 1,000 random reconstructions for every (k, n); corrupted shares; k = 1 |
| `test/shared-vectors.test.ts` | Writes and checks [`test-vectors/crypto.json`](../../test-vectors/crypto.json), the vectors that the Java backend checks too (DIP-37, [report](../../docs/verification/dip37/hashing.md)): confirmation v2, key check, safety code, Argon2id, owner and recovery authentication keys, token hashes. `WRITE_VECTORS=1` rewrites the file |
| `test/flow.test.ts` | Owner → 2 of 3 trusted persons → recipient; canary string absent from everything the server stores (M5) |
| `test/share-envelope.test.ts` | Re-sealing for approved recipients only: a key of the server, swapped recipients, another capsule or key version, a share without the list; the format with a value computed separately in Python |

**Argon2id vector.** libsodium accepts only 16-byte salts and parallelism 1, so the RFC 9106 vector (parallelism 4, secret and associated data) and the 8-byte-salt reference vector cannot be passed through its API. The test uses values computed with the reference C implementation (phc-winner-argon2 via argon2-cffi). All other vectors were also cross-checked with independent Python implementations.

## Benchmark (M10, M11)

`bench/index.html` measures, as the median of 10 runs after a warm-up:

- Argon2id with four parameter sets (target ≤ 2 s on a mid-range phone, M11);
- encryption of a 10 MB capsule (10,000,000 bytes, decimal megabytes as in M10), a 2-of-3 split and sealing (target ≤ 3 s on a mid-range laptop, M10).

**Where to open it.** WebCrypto works only in a secure context, so a phone cannot use the page over plain HTTP on a local network (the page detects this and disables the buttons). After this module is merged into `main`, the workflow `.github/workflows/crypto-core.yml` publishes the page to GitHub Pages over HTTPS; the same link also opens inside Telegram. One-time setup: repository Settings → Pages → Source: GitHub Actions. On a laptop, `npm run bench` serves it at `http://127.0.0.1:5173` (localhost counts as a secure context).

**Opening in Telegram.** The page reads only `tgWebAppPlatform` and `tgWebAppVersion` from the launch URL that Telegram opens; it never reads `tgWebAppData` (initData) and removes the whole launch fragment from the address bar. No Telegram script is loaded (NFR-SEC-08). Set the link as the test bot's menu button in BotFather (Bot Settings → Menu Button).

**Self-check.** Before any timing, the page checks Argon2id and AES-256-GCM against known answers and enables the buttons only if both are correct, so a fast time cannot come from a broken computation.

**What is exported.** "Скопировать результаты" copies JSON with the date, the build commit, the self-check result, user agent, CPU count, device memory, the Telegram platform and Bot API version (only when launched from Telegram), the capsule size and every run. Nothing else from the launch parameters is exported. The page sends nothing to the network.

Results from three phones (one iPhone) and one laptop are recorded in the verification report, and the default Argon2id parameters are set from them.

## Not covered here

The server side (slow hash of the authentication key, signature verification in Java, release rules) belongs to the backend (DIP-31). Key storage in Telegram SecureStorage is the Mini App adapter (DIP-33).

## Recorded device measurements

The [9 December 2026 device report](../../docs/verification/dip29/device-benchmark-report.md) records three phones and one laptop, all 250 samples and verification limitations. The current-default Argon2id browser medians were 267 ms (POCO F6), 92 ms (iPhone 15 Pro) and 648 ms (Redmi 10C). The laptop capsule median was 28 ms in both Chrome and Firefox; Mini App checks remain pending.
