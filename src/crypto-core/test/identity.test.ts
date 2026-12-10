import { describe, expect, it } from "vitest";
import { utf8 } from "../src/encoding.js";
import {
  generateIdentity,
  identityFromSecretKey,
  openSealed,
  safetyCode,
  sealTo,
  sharesDigest,
  signConfirmation,
  verifyConfirmation,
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

describe("signed confirmations (FR-CRY-16, T-13, T-19)", () => {
  const base: Omit<Confirmation, "sharesDigest"> = {
    ownerId: "o1",
    trustedPersonId: "p1",
    activationId: "a1",
    issuedAt: "2026-12-01T12:00:00Z",
  };

  it("verifies with the registered key and fails for any change", async () => {
    const id = await generateIdentity();
    const c: Confirmation = { ...base, sharesDigest: await sharesDigest([utf8("s1"), utf8("s2")]) };
    const sig = await signConfirmation(id, c);
    expect(await verifyConfirmation(id.publicKey, c, sig)).toBe(true);

    for (const changed of [
      { ...c, ownerId: "o2" },
      { ...c, trustedPersonId: "p2" },
      { ...c, activationId: "a2" },
      { ...c, issuedAt: "2026-12-02T12:00:00Z" },
      { ...c, sharesDigest: await sharesDigest([utf8("s1"), utf8("evil")]) },
    ]) {
      expect(await verifyConfirmation(id.publicKey, changed, sig)).toBe(false);
    }
  });

  it("a hijacked account on a new device cannot produce a valid signature (T-13)", async () => {
    const registered = await generateIdentity();
    const attackerDevice = await generateIdentity();
    const c: Confirmation = { ...base, sharesDigest: await sharesDigest([]) };
    const forged = await signConfirmation(attackerDevice, c);
    expect(await verifyConfirmation(registered.publicKey, c, forged)).toBe(false);
  });

  it("the shares digest depends on order and on share boundaries", async () => {
    const ab = await sharesDigest([utf8("a"), utf8("b")]);
    expect(await sharesDigest([utf8("b"), utf8("a")])).not.toBe(ab);
    expect(await sharesDigest([utf8("ab")])).not.toBe(ab);
  });

  it("rejects malformed signatures without throwing", async () => {
    const id = await generateIdentity();
    const c: Confirmation = { ...base, sharesDigest: await sharesDigest([]) };
    expect(await verifyConfirmation(id.publicKey, c, new Uint8Array(10))).toBe(false);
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
