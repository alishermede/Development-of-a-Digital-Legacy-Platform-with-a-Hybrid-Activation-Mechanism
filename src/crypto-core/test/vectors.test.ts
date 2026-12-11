/**
 * Known-answer tests from published standards. They check that the libraries
 * are wired correctly, not the primitives themselves (section 9.1).
 * Every expected value was also cross-checked with independent Python
 * implementations (argon2-cffi, pyca/cryptography, PyNaCl, hashlib).
 */
import { describe, expect, it } from "vitest";
import { importAesKey } from "../src/aead.js";
import { fromHex, toHex, utf8 } from "../src/encoding.js";
import { deriveRecoveryAuthKey } from "../src/account.js";
import { encodeConfirmation, identityFromSecretKey, signConfirmation, signKeyCheck } from "../src/identity.js";
import { argon2id, hkdfSha256 } from "../src/kdf.js";
import { sodium } from "../src/sodium.js";

describe("known-answer vectors", () => {
  it("Argon2id v1.3, cross-implementation known answer (reference C implementation)", async () => {
    // libsodium accepts only 16-byte salts and parallelism 1, so the RFC 9106 vector (p=4, secret, AD)
    // and the 8-byte-salt reference vector cannot be passed through its API. These values were
    // computed with the reference C implementation (phc-winner-argon2 via argon2-cffi).
    const salt = utf8("somesaltsomesalt");
    const a = await argon2id(utf8("password"), salt, { opsLimit: 2, memLimitBytes: 64 * 1024 * 1024 });
    expect(toHex(a)).toBe("fc33b78139231d34b71626bd6245c1d72efa190ad605c3d8166a72adcedfa2c2");
    const b = await argon2id(utf8("password"), salt, { opsLimit: 3, memLimitBytes: 19 * 1024 * 1024 });
    expect(toHex(b)).toBe("ad076cfc1bba7680e5017d6afb1e614f8c4dfeb060d4fc7cd59d270be0084755");
  });

  it("HKDF-SHA-256, RFC 5869 test case 1", async () => {
    const okm = await hkdfSha256(
      fromHex("0b".repeat(22)),
      fromHex("000102030405060708090a0b0c"),
      fromHex("f0f1f2f3f4f5f6f7f8f9"),
      42,
    );
    expect(toHex(okm)).toBe(
      "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
    );
  });

  it("AES-256-GCM, GCM specification test cases 13 and 14 (McGrew and Viega)", async () => {
    // Raw WebCrypto is used here because these vectors have no version byte or associated data.
    const key = await importAesKey(new Uint8Array(32));
    const iv = new Uint8Array(12);
    const tc13 = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, new Uint8Array(0)));
    expect(toHex(tc13)).toBe("530f8afbc74536b9a963b4f1c4cb738b");
    const tc14 = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, new Uint8Array(16)));
    expect(toHex(tc14)).toBe("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919");
  });

  it("BLAKE2b-512, RFC 7693 appendix A", async () => {
    const s = await sodium();
    expect(toHex(s.crypto_generichash(64, utf8("abc"), null))).toBe(
      "ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d1" +
        "7d87c5392aab792dc252d5de4533cc9518d38aa8dbf1925ab92386edd4009923",
    );
  });

  it("Ed25519, RFC 8032 section 7.1 test 1", async () => {
    const s = await sodium();
    const kp = s.crypto_sign_seed_keypair(fromHex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"));
    expect(toHex(kp.publicKey)).toBe("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a");
    expect(toHex(s.crypto_sign_detached(new Uint8Array(0), kp.privateKey))).toBe(
      "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
        "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
    );
  });

  // Project formats. Expected values computed independently in Python (struct, PyNaCl,
  // pyca/cryptography). The Java backend tests use the same inputs and outputs (DIP-37).
  it("confirmation v2: canonical encoding and Ed25519 signature (RFC 8032 test key)", async () => {
    const s = await sodium();
    const kp = s.crypto_sign_seed_keypair(fromHex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"));
    const id = await identityFromSecretKey(kp.privateKey);
    const c = {
      ownerId: "owner-1",
      trustedPersonId: "person-1",
      activationId: "activation-1",
      issuedAt: "2026-12-10T10:00:00Z",
      items: [
        { capsuleId: "capsule-1", keyVersion: 1, recipientId: "recipient-1", sealedShare: new Uint8Array([1, 2, 3]) },
        { capsuleId: "capsule-2", keyVersion: 3, recipientId: "recipient-1", sealedShare: new Uint8Array([4, 5]) },
      ],
    };
    const encoded = encodeConfirmation(c);
    expect(encoded.length).toBe(163);
    expect(toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", encoded)))).toBe(
      "2fb4a495c9eb4cfe45adb85b860979177c0c208d5df65e9952750229cdfc50cf",
    );
    expect(toHex(await signConfirmation(id, c))).toBe(
      "b4e0a4cea30660dce60d8248c7e78c899de838eac7d4f61ac405dd79769ef532" +
        "f3b90516ed1b43a3c2cf334d2bb7dd6c03b939ef96c45f05e66e363ca31d8207",
    );
  });

  it("key check signature over 'dl/v1/key-check' 0x00 challenge", async () => {
    const s = await sodium();
    const kp = s.crypto_sign_seed_keypair(fromHex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"));
    const challenge = Uint8Array.from({ length: 32 }, (_, i) => i);
    expect(toHex(await signKeyCheck(await identityFromSecretKey(kp.privateKey), challenge))).toBe(
      "f17c9082ef3a88a0ecb0f91a8d79faba587952a23f48b54f07b17c8880ee9204" +
        "cfffbd859a77fce7e9da50dc44f80a727f1d79ac058b84f3429be30810779d0f",
    );
  });

  it("recovery authentication key: HKDF-SHA-256 'dl/v1/recovery-authentication-key'", async () => {
    const out = await deriveRecoveryAuthKey(Uint8Array.from({ length: 32 }, (_, i) => i));
    expect(toHex(out)).toBe("7c5a980249a110031be66993f77ad173d2c5eec9344401ee503c37180c9d8420");
  });
});
