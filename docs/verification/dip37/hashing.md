# DIP-37: verification of hashing and cross-language test vectors

Date: 15.12.2026. Author: Alisher Medebaev. Branch `DIP-37-java-vectors`.

The browser and the Mini App create keys, signatures and codes in TypeScript (`src/crypto-core`); the server checks them in Java (`src/backend`). If the two sides compute different bytes, every signature is refused, or worse, a wrong check passes. This report lists every hash in the system and how each one is checked. TypeScript and Java pass the same vectors.

## Every hash in the system

| # | What | Where | Algorithm and parameters | How it is checked |
|---|---|---|---|---|
| 1 | Master password → master key | Browser, `deriveOwnerKeys` | Argon2id v1.3 (libsodium `crypto_pwhash`), 16-byte salt per account, parallelism 1. Default 64 MiB / 3 iterations; the client refuses less than 19 MiB / 2 (FR-CRY-14) | Known answers from the reference C implementation (argon2-cffi); the same values in Java (Bouncy Castle); the self-check of the benchmark page |
| 2 | Master key → encryption key and authentication key | Browser | HKDF-SHA-256 (WebCrypto), empty salt, labels `dl/v1/owner-encryption-key` and `dl/v1/owner-authentication-key`; the password is NFKC-normalised first | RFC 5869 test case 1; a full vector password → authentication key, recomputed in Java |
| 3 | Recovery key → wrapping key and recovery authentication key | Browser | HKDF-SHA-256, labels `dl/v1/recovery-wrapping-key` and `dl/v1/recovery-authentication-key` | Vector computed in Python before; the same values in Java |
| 4 | Authentication key and recovery authentication key on the server | Backend, `AuthKeyHasher` | Argon2id v1.3, 19 MiB, 2 iterations, parallelism 1, 16-byte random salt, 32-byte hash, stored as a PHC string `$argon2id$v=19$m=19456,t=2,p=1$…` (Spring Security `Argon2PasswordEncoder` on Bouncy Castle). Since DIP-38 at most one hash per processor runs at a time | `AuthKeyHasherTests`; Bouncy Castle Argon2id gives the libsodium values (row 1) |
| 5 | Tokens the server issues: session, CSRF, invitation, check-in link, email confirmation | Backend, `TokenHashes` | SHA-256 of the 32 random bytes; only the hash is stored | Vectors in TypeScript (WebCrypto) and Java (JDK) |
| 6 | Safety code of a public key (FR-CRY-11) | Browser, Mini App and backend (`SafetyCodes`) | BLAKE2b-256 of `"dl/v1/safety-code" ‖ public key`; the first 8 bytes modulo 10^12, 12 digits | RFC 7693 known answer for BLAKE2b; vectors in TypeScript (libsodium) and Java (Bouncy Castle) |
| 7 | Signatures of confirmations v2 and key checks (FR-CRY-10, FR-CRY-16) | Mini App signs, backend checks (`Signatures`) | Ed25519 (SHA-512 inside) over a domain-separated canonical encoding | RFC 8032 test 1; encoding and signatures in TypeScript, Python (before) and Java; changed signature, key version, item order and domain are refused |
| 8 | Fake salt for `prelogin` and fake answer for `recovery/start` of an unknown address | Backend, `FakeAnswers` (DIP-38) | HMAC-SHA-256 with the server secret `DL_SERVER_SECRET` over a label and the normalised address: 16 bytes of salt; a UUID v4; a wrapped key of 61 bytes with version byte 1 | `AuthTests` (DIP-38): the same address gets the same answer, another address another one, and the shape is the shape of a real answer |

The capsule content and titles are protected by AES-256-GCM (its tag is not a hash; tested in `aead.test.ts`). The commit ID in `/health` is not a security value.

## Shared vectors

[`test-vectors/crypto.json`](../../../test-vectors/crypto.json) holds inputs and expected outputs:

- confirmation v2: 2 cases, encoding and signature;
- key check: 2 cases;
- safety code: 2 cases;
- Argon2id: 2 cases;
- owner authentication key: 1 case, a password that changes under NFKC;
- recovery authentication key: 2 cases;
- token hash: 2 cases.

The file is written by [`src/crypto-core/test/shared-vectors.test.ts`](../../../src/crypto-core/test/shared-vectors.test.ts) with `WRITE_VECTORS=1`. In a normal run the test recomputes every value and compares it with the file. A second test pins the values that were computed independently before: in Python, and with the reference Argon2 in C. They cannot change by accident.

[`CryptoVectorsTests`](../../../src/backend/src/test/java/kz/dlp/shared/crypto/CryptoVectorsTests.java) reads the same file. It computes every value with Bouncy Castle 1.87 and the JDK, without libsodium. Each section must have cases, so a renamed section fails instead of passing silently. Both workflows (`crypto-core.yml`, `backend.yml`) run when the file changes.

## Server hash of the authentication key

- **Why a slow hash** of a key that is already the output of Argon2id. Without it, a leaked database would let an attacker check a password guess with one client Argon2id and one fast hash. With it, each guess also costs a server Argon2id (FR-CRY-12, T-02).
- **Parameters** are the OWASP minimum for Argon2id, the same as the client minimum. One hash takes 35 ms (median of 20 runs after 5 warm-up runs, min 30.5 ms, max 42.7 ms). Measured on 15.12.2026: AMD Ryzen 5 5600H, Java 25.0.2, Bouncy Castle 1.87. Login is rate-limited (NFR-SEC-05), so this cost is bounded.
- **Input** is the standard Base64 of the 32 bytes. A key of another length is refused.
- **Unknown address.** For an address without an account, `matches` checks the key against a fixed hash and answers `false`. An unknown address therefore takes as long as a wrong key (NFR-SEC-13).
- **Changing the parameters later.** The PHC string carries its parameters. `needsRehash` shows when a hash was made with weaker parameters; the hash can then be replaced after a successful login.

## Results

| Check | Result (15.12.2026) |
|---|---|
| `src/crypto-core`: `npm test` | 90 tests passed (88 before, plus 2 shared-vector tests); `tsc --noEmit` passed |
| `src/backend`: `CryptoVectorsTests` | 8 tests passed: confirmation v2 (encoding, signature, 3 kinds of tampering, refused input), key check, safety codes, Argon2id, owner authentication key, recovery authentication key, token hashes |
| `src/backend`: `AuthKeyHasherTests` | 5 tests passed: PHC format and parameters, a new salt every time, only the same key matches (one bit changed fails), an unknown account never matches, a weaker hash is marked for rehash, only 32-byte keys |
| Benchmark self-check on devices | Not recorded yet. The phone and laptop runs of 09.12 ([DIP-29 report](../dip29/device-benchmark-report.md)) were made before the self-check was added to the benchmark page (PR #38), and their exports are not changed afterwards. The self-check (Argon2id known answer and AES-GCM test case 13) is recorded with the Mini App runs of M11 |

## Not checked yet

- **Small-order public keys.** Bouncy Castle and libsodium may differ on Ed25519 public keys of small order: libsodium refuses them. The server checks signatures only against keys that were registered and verified by safety code, so such a key does not reach the check in normal use. A test with these keys is open.
- **Self-check on devices**, see the table above.
