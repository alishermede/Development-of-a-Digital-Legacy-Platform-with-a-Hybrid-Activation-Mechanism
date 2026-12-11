import { describe, expect, it } from "vitest";
import { decodeBundle, encodeBundle, MAX_CAPSULE_PLAINTEXT_BYTES } from "../src/bundle.js";
import { decryptContent, encryptContent, generateCapsuleKey } from "../src/capsule.js";
import { utf8 } from "../src/encoding.js";
import { CryptoCoreError, DecryptionError } from "../src/errors.js";
import { deriveRecoveryAuthKey, generateRecoveryKey, INFO_RECOVERY, INFO_RECOVERY_AUTH } from "../src/account.js";
import { hkdfSha256 } from "../src/kdf.js";

describe("capsule content container", () => {
  const bundle = {
    text: "Пароли и инструкции",
    files: [
      { name: "письмо.pdf", type: "application/pdf", data: new Uint8Array([1, 2, 3, 4]) },
      { name: "photo.jpg", type: "image/jpeg", data: new Uint8Array(0) },
    ],
  };

  it("round-trips text, names, types and bytes", () => {
    expect(decodeBundle(encodeBundle(bundle))).toEqual(bundle);
  });

  it("encrypts as one field bound to the capsule", async () => {
    const key = generateCapsuleKey();
    const ct = await encryptContent(key, "c1", bundle);
    expect(await decryptContent(key, "c1", ct)).toEqual(bundle);
    await expect(decryptContent(key, "c2", ct)).rejects.toBeInstanceOf(DecryptionError);
  });

  it("enforces the 50 MB plaintext limit", () => {
    const big = { text: "", files: [{ name: "a", type: "x", data: new Uint8Array(MAX_CAPSULE_PLAINTEXT_BYTES) }] };
    expect(() => encodeBundle(big)).toThrow(CryptoCoreError);
  });

  it("rejects malformed containers", () => {
    const ok = encodeBundle(bundle);
    const wrongVersion = ok.slice();
    wrongVersion[0] = 2;
    expect(() => decodeBundle(wrongVersion)).toThrow(CryptoCoreError);
    expect(() => decodeBundle(ok.subarray(0, ok.length - 1))).toThrow(CryptoCoreError);
    expect(() => decodeBundle(new Uint8Array([...ok, 0]))).toThrow(CryptoCoreError);
    expect(() => decodeBundle(utf8("x"))).toThrow(CryptoCoreError);
  });
});

describe("recovery authentication key (FR-CRY-09)", () => {
  it("differs from the recovery wrapping key", async () => {
    const r = generateRecoveryKey();
    const auth = await deriveRecoveryAuthKey(r.bytes);
    const wrap = await hkdfSha256(r.bytes, new Uint8Array(0), utf8(INFO_RECOVERY), 32);
    expect(INFO_RECOVERY_AUTH).not.toBe(INFO_RECOVERY);
    expect(auth).not.toEqual(wrap);
  });
});
