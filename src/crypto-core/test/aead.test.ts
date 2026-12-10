import { describe, expect, it } from "vitest";
import { decrypt, encrypt, FORMAT_VERSION, importAesKey, type AeadContext } from "../src/aead.js";
import { fromUtf8, randomBytes, utf8 } from "../src/encoding.js";
import { DecryptionError, UnsupportedVersionError } from "../src/errors.js";

const ctx: AeadContext = { purpose: "capsule", objectId: "c-1", field: "content" };

describe("AES-256-GCM with versioned, context-bound format (FR-CRY-01, FR-CRY-13)", () => {
  it("round-trips and starts with the version byte", async () => {
    const key = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("инструкции"), ctx);
    expect(ct[0]).toBe(FORMAT_VERSION);
    expect(ct.length).toBe(1 + 12 + utf8("инструкции").length + 16);
    expect(fromUtf8(await decrypt(key, ct, ctx))).toBe("инструкции");
  });

  it("uses a fresh IV for every encryption", async () => {
    const key = await importAesKey(randomBytes(32));
    const a = await encrypt(key, utf8("x"), ctx);
    const b = await encrypt(key, utf8("x"), ctx);
    expect(a.subarray(1, 13)).not.toEqual(b.subarray(1, 13));
  });

  it("rejects a modified ciphertext (any bit)", async () => {
    const key = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("secret"), ctx);
    for (const pos of [1, 13, ct.length - 1]) {
      const bad = ct.slice();
      bad[pos] ^= 1;
      await expect(decrypt(key, bad, ctx)).rejects.toBeInstanceOf(DecryptionError);
    }
  });

  it("rejects a ciphertext moved to another capsule (T-06)", async () => {
    const key = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("secret"), ctx);
    await expect(decrypt(key, ct, { ...ctx, objectId: "c-2" })).rejects.toBeInstanceOf(DecryptionError);
  });

  it("rejects a title swapped with content (T-06)", async () => {
    const key = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("title"), { ...ctx, field: "title" });
    await expect(decrypt(key, ct, ctx)).rejects.toBeInstanceOf(DecryptionError);
  });

  it("rejects the same bytes under another purpose", async () => {
    const key = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("k"), ctx);
    await expect(decrypt(key, ct, { ...ctx, purpose: "capsule-key" })).rejects.toBeInstanceOf(DecryptionError);
  });

  it("rejects unknown or retired versions (T-07)", async () => {
    const key = await importAesKey(randomBytes(32));
    for (const version of [0, 2, 255]) {
      const ct = await encrypt(key, utf8("secret"), ctx);
      ct[0] = version;
      await expect(decrypt(key, ct, ctx)).rejects.toBeInstanceOf(UnsupportedVersionError);
    }
  });

  it("rejects the wrong key and truncated input", async () => {
    const key = await importAesKey(randomBytes(32));
    const other = await importAesKey(randomBytes(32));
    const ct = await encrypt(key, utf8("secret"), ctx);
    await expect(decrypt(other, ct, ctx)).rejects.toBeInstanceOf(DecryptionError);
    await expect(decrypt(key, ct.subarray(0, 20), ctx)).rejects.toBeInstanceOf(DecryptionError);
  });

  it("imported keys are not extractable", async () => {
    const key = await importAesKey(randomBytes(32));
    expect(key.extractable).toBe(false);
    await expect(crypto.subtle.exportKey("raw", key)).rejects.toThrow();
  });
});
