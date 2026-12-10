import { describe, expect, it } from "vitest";
import { toHex, utf8 } from "../src/encoding.js";
import { CryptoCoreError } from "../src/errors.js";
import {
  generateIdentity,
  identityFromSecretKey,
  openSealed,
  safetyCode,
  sealTo,
  encodeConfirmation,
  signConfirmation,
  signKeyCheck,
  verifyConfirmation,
  verifyKeyCheck,
  type Confirmation,
} from "../src/identity.js";

describe("sealed boxes with X25519 derived from Ed25519 (FR-CRY-05, FR-CRY-06)", () => {
  it("only the addressed identity can open a sealed share", async () => {
    const alice = await generateIdentity();
    const bob = await generateIdentity();
    const sealed = await sealTo(alice.publicKey, utf8("share"));
    expect(await openSealed(alice, sealed)).toEqual(utf8("share"));
    await expect(openSealed(bob, sealed)).rejects.toThrow();
  });

  it("restores the identity from the stored secret key alone (one SecureStorage item, CON-02)", async () => {
    const id = await generateIdentity();
    const restored = await identityFromSecretKey(id.secretKey);
    expect(restored.publicKey).toEqual(id.publicKey);
    const sealed = await sealTo(id.publicKey, utf8("x"));
    expect(await openSealed(restored, sealed)).toEqual(utf8("x"));
  });
});

describe("signed confirmations, format v2 (FR-CRY-16, T-13, T-19)", () => {
  const share = (n: number) => new Uint8Array([n, n + 1, n + 2]);
  const base = (): Confirmation => ({
    ownerId: "o1",
    trustedPersonId: "p1",
    activationId: "a1",
    issuedAt: "2026-12-01T12:00:00Z",
    items: [
      { capsuleId: "c1", keyVersion: 1, recipientId: "r1", sealedShare: share(1) },
      { capsuleId: "c2", keyVersion: 2, recipientId: "r1", sealedShare: share(5) },
    ],
  });

  it("verifies with the registered key", async () => {
    const id = await generateIdentity();
    const c = base();
    expect(await verifyConfirmation(id.publicKey, c, await signConfirmation(id, c))).toBe(true);
  });

  it("fails if any signed field or any item metadata changes", async () => {
    const id = await generateIdentity();
    const sig = await signConfirmation(id, base());
    const variants: ((c: Confirmation) => void)[] = [
      (c) => (c.ownerId = "o2"),
      (c) => (c.trustedPersonId = "p2"),
      (c) => (c.activationId = "a2"),
      (c) => (c.issuedAt = "2026-12-02T12:00:00Z"),
      (c) => (c.items[0].capsuleId = "c9"),
      (c) => (c.items[0].keyVersion = 2),
      (c) => (c.items[0].recipientId = "r9"),
      (c) => (c.items[0].sealedShare = share(9)),
      (c) => c.items.reverse(),
      (c) => c.items.pop(),
    ];
    for (const change of variants) {
      const c = base();
      change(c);
      expect(await verifyConfirmation(id.publicKey, c, sig)).toBe(false);
    }
  });

  it("swapping shares between recipients or capsules breaks the signature", async () => {
    const id = await generateIdentity();
    const c = base();
    const sig = await signConfirmation(id, c);
    const swapped = base();
    [swapped.items[0].sealedShare, swapped.items[1].sealedShare] = [swapped.items[1].sealedShare, swapped.items[0].sealedShare];
    expect(await verifyConfirmation(id.publicKey, swapped, sig)).toBe(false);
  });

  it("field boundaries are unambiguous (length prefixes)", () => {
    const a = { ...base(), ownerId: "ab", trustedPersonId: "c" };
    const b = { ...base(), ownerId: "a", trustedPersonId: "bc" };
    expect(toHex(encodeConfirmation(a))).not.toBe(toHex(encodeConfirmation(b)));
  });

  it("rejects empty, duplicated or malformed items", () => {
    expect(() => encodeConfirmation({ ...base(), items: [] })).toThrow(CryptoCoreError);
    const dup = base();
    dup.items[1] = { ...dup.items[0], sealedShare: share(7) };
    expect(() => encodeConfirmation(dup)).toThrow(CryptoCoreError);
    const v0 = base();
    v0.items[0].keyVersion = 0;
    expect(() => encodeConfirmation(v0)).toThrow(CryptoCoreError);
    const empty = base();
    empty.items[0].sealedShare = new Uint8Array(0);
    expect(() => encodeConfirmation(empty)).toThrow(CryptoCoreError);
    expect(() => encodeConfirmation({ ...base(), activationId: "" })).toThrow(CryptoCoreError);
  });

  it("a hijacked account on a new device cannot produce a valid signature (T-13)", async () => {
    const registered = await generateIdentity();
    const attackerDevice = await generateIdentity();
    const c = base();
    expect(await verifyConfirmation(registered.publicKey, c, await signConfirmation(attackerDevice, c))).toBe(false);
  });

  it("rejects malformed signatures without throwing", async () => {
    const id = await generateIdentity();
    expect(await verifyConfirmation(id.publicKey, base(), new Uint8Array(10))).toBe(false);
  });
});

describe("key check (FR-CRY-10)", () => {
  it("a signed challenge verifies only with the same key and challenge", async () => {
    const id = await generateIdentity();
    const other = await generateIdentity();
    const challenge = crypto.getRandomValues(new Uint8Array(32));
    const sig = await signKeyCheck(id, challenge);
    expect(await verifyKeyCheck(id.publicKey, challenge, sig)).toBe(true);
    expect(await verifyKeyCheck(other.publicKey, challenge, sig)).toBe(false);
    expect(await verifyKeyCheck(id.publicKey, crypto.getRandomValues(new Uint8Array(32)), sig)).toBe(false);
  });

  it("a key-check signature is not a valid confirmation and vice versa (domain separation)", async () => {
    const id = await generateIdentity();
    const challenge = crypto.getRandomValues(new Uint8Array(32));
    await expect(signKeyCheck(id, new Uint8Array(8))).rejects.toThrow();
    const sig = await signKeyCheck(id, challenge);
    const c: Confirmation = {
      ownerId: "o", trustedPersonId: "p", activationId: "a", issuedAt: "t",
      items: [{ capsuleId: "c", keyVersion: 1, recipientId: "r", sealedShare: challenge }],
    };
    expect(await verifyConfirmation(id.publicKey, c, sig)).toBe(false);
  });
});

describe("safety codes (FR-CRY-11, FR-CRY-17, T-03)", () => {
  it("has 12 digits in groups of four and is stable for a key", async () => {
    const id = await generateIdentity();
    const code = await safetyCode(id.publicKey);
    expect(code).toMatch(/^\d{4} \d{4} \d{4}$/);
    expect(await safetyCode(id.publicKey)).toBe(code);
  });

  it("a substituted key gives a different code", async () => {
    const real = await generateIdentity();
    const substituted = await generateIdentity();
    expect(await safetyCode(substituted.publicKey)).not.toBe(await safetyCode(real.publicKey));
  });

  it("no collisions among 1,000 random keys", async () => {
    const codes = new Set<string>();
    for (let i = 0; i < 1000; i++) codes.add(await safetyCode((await generateIdentity()).publicKey));
    expect(codes.size).toBe(1000);
  });

  it("rejects input that is not a 32-byte public key", async () => {
    await expect(safetyCode(new Uint8Array(31))).rejects.toThrow();
  });
});
