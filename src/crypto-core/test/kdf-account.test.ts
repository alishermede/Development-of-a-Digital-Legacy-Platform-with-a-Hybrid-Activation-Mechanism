import { describe, expect, it } from "vitest";
import {
  formatRecoveryKey,
  generateAccountKey,
  generateRecoveryKey,
  parseRecoveryKey,
  unwrapAccountKeyWithPassword,
  unwrapAccountKeyWithRecovery,
  unwrapPrivateKey,
  wrapAccountKeyWithPassword,
  wrapAccountKeyWithRecovery,
  wrapPrivateKey,
} from "../src/account.js";
import { decrypt, encrypt } from "../src/aead.js";
import { constantTimeEqual, toHex, utf8 } from "../src/encoding.js";
import { DecryptionError, WeakKdfParametersError } from "../src/errors.js";
import { generateIdentity } from "../src/identity.js";
import {
  assertKdfParams,
  deriveOwnerKeys,
  generateSalt,
  hkdfSha256,
  INFO_AUTHENTICATION,
  INFO_ENCRYPTION,
  MIN_KDF_PARAMS,
  argon2id,
} from "../src/kdf.js";

const MiB = 1024 * 1024;
const FAST = MIN_KDF_PARAMS; // keeps tests quick; still at the enforced minimum

describe("owner key derivation (FR-CRY-02, FR-CRY-12, FR-CRY-14)", () => {
  it("rejects server-supplied parameters below the minimum (T-05)", async () => {
    for (const weak of [
      { opsLimit: 1, memLimitBytes: 64 * MiB },
      { opsLimit: 3, memLimitBytes: 8 * MiB },
      { opsLimit: 2.5, memLimitBytes: 64 * MiB },
    ]) {
      expect(() => assertKdfParams(weak)).toThrow(WeakKdfParametersError);
      await expect(deriveOwnerKeys("pw", generateSalt(), weak)).rejects.toBeInstanceOf(WeakKdfParametersError);
    }
  });

  it("is deterministic for the same password, salt and parameters", async () => {
    const salt = generateSalt();
    const a = await deriveOwnerKeys("correct horse", salt, FAST);
    const b = await deriveOwnerKeys("correct horse", salt, FAST);
    expect(toHex(a.authenticationKey)).toBe(toHex(b.authenticationKey));
    const ct = await encrypt(a.encryptionKey, utf8("x"), { purpose: "key-check", objectId: "o", field: "f" });
    await expect(decrypt(b.encryptionKey, ct, { purpose: "key-check", objectId: "o", field: "f" })).resolves.toBeDefined();
  });

  it("normalises the password (NFKC) so composed and decomposed forms match", async () => {
    const salt = generateSalt();
    const composed = await deriveOwnerKeys("Ä", salt, FAST);
    const decomposed = await deriveOwnerKeys("Ä", salt, FAST);
    expect(toHex(composed.authenticationKey)).toBe(toHex(decomposed.authenticationKey));
  });

  it("the authentication key differs from the encryption key and from the master key", async () => {
    const salt = generateSalt();
    const master = await argon2id(utf8("pw"), salt, FAST);
    const { authenticationKey } = await deriveOwnerKeys("pw", salt, FAST);
    const enc = await hkdfSha256(master, new Uint8Array(0), utf8(INFO_ENCRYPTION), 32);
    const auth = await hkdfSha256(master, new Uint8Array(0), utf8(INFO_AUTHENTICATION), 32);
    expect(toHex(authenticationKey)).toBe(toHex(auth));
    expect(constantTimeEqual(auth, enc)).toBe(false);
    expect(constantTimeEqual(auth, master)).toBe(false);
  });

  it("the encryption key is not extractable", async () => {
    const { encryptionKey } = await deriveOwnerKeys("pw", generateSalt(), FAST);
    expect(encryptionKey.extractable).toBe(false);
  });

  it("a different password or salt gives a different authentication key", async () => {
    const salt = generateSalt();
    const a = await deriveOwnerKeys("pw1", salt, FAST);
    const b = await deriveOwnerKeys("pw2", salt, FAST);
    const c = await deriveOwnerKeys("pw1", generateSalt(), FAST);
    expect(toHex(a.authenticationKey)).not.toBe(toHex(b.authenticationKey));
    expect(toHex(a.authenticationKey)).not.toBe(toHex(c.authenticationKey));
  });
});

describe("account key hierarchy (FR-CRY-03, FR-CRY-09)", () => {
  it("unwraps the account key with the password or the recovery key", async () => {
    const owner = "owner-1";
    const accountKey = generateAccountKey();
    const salt = generateSalt();
    const { encryptionKey } = await deriveOwnerKeys("pw", salt, FAST);
    const recovery = generateRecoveryKey();
    const byPassword = await wrapAccountKeyWithPassword(accountKey, encryptionKey, owner);
    const byRecovery = await wrapAccountKeyWithRecovery(accountKey, recovery.bytes, owner);

    expect(await unwrapAccountKeyWithPassword(byPassword, encryptionKey, owner)).toEqual(accountKey);
    expect(await unwrapAccountKeyWithRecovery(byRecovery, parseRecoveryKey(recovery.display), owner)).toEqual(accountKey);
  });

  it("changing the password re-wraps only the account key; the private key stays readable", async () => {
    const owner = "owner-1";
    const accountKey = generateAccountKey();
    const identity = await generateIdentity();
    const wrappedPrivate = await wrapPrivateKey(identity.secretKey, accountKey, owner);
    const newKeys = await deriveOwnerKeys("new password", generateSalt(), FAST);
    const rewrapped = await wrapAccountKeyWithPassword(accountKey, newKeys.encryptionKey, owner);
    const unwrapped = await unwrapAccountKeyWithPassword(rewrapped, newKeys.encryptionKey, owner);
    expect(await unwrapPrivateKey(wrappedPrivate, unwrapped, owner)).toEqual(identity.secretKey);
  });

  it("a wrong password, wrong recovery key or another owner ID fails", async () => {
    const accountKey = generateAccountKey();
    const salt = generateSalt();
    const right = await deriveOwnerKeys("right", salt, FAST);
    const wrong = await deriveOwnerKeys("wrong", salt, FAST);
    const wrapped = await wrapAccountKeyWithPassword(accountKey, right.encryptionKey, "o1");
    await expect(unwrapAccountKeyWithPassword(wrapped, wrong.encryptionKey, "o1")).rejects.toBeInstanceOf(DecryptionError);
    await expect(unwrapAccountKeyWithPassword(wrapped, right.encryptionKey, "o2")).rejects.toBeInstanceOf(DecryptionError);
    const byRecovery = await wrapAccountKeyWithRecovery(accountKey, generateRecoveryKey().bytes, "o1");
    await expect(
      unwrapAccountKeyWithRecovery(byRecovery, generateRecoveryKey().bytes, "o1"),
    ).rejects.toBeInstanceOf(DecryptionError);
  });

  it("the recovery key prints as 13 groups and parses back regardless of case and spacing", () => {
    const r = generateRecoveryKey();
    expect(r.display).toMatch(/^([A-Z2-7]{4}-){12}[A-Z2-7]{4}$/);
    expect(parseRecoveryKey(r.display.toLowerCase().replaceAll("-", " "))).toEqual(r.bytes);
    expect(formatRecoveryKey(r.bytes)).toBe(r.display);
    expect(() => parseRecoveryKey("ABCD-EFGH")).toThrow();
  });
});
