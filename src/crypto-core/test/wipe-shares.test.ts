/** Plain shares must not stay in memory after they are sealed; with k = 1 each one is the capsule key. */
import { afterEach, describe, expect, it, vi } from "vitest";
import { generateCapsuleKey, splitAndSeal } from "../src/capsule.js";
import { decodeEnvelope } from "../src/envelope.js";
import { generateIdentity, openSealed } from "../src/identity.js";
import { decodeShare } from "../src/sharing.js";
import { sodium } from "../src/sodium.js";

afterEach(() => vi.restoreAllMocks());

describe("splitAndSeal wipes the plain shares", () => {
  async function sealWithSpy(k: number, fail = false) {
    const s = await sodium();
    const people = await Promise.all([generateIdentity(), generateIdentity(), generateIdentity()]);
    const plain: Uint8Array[] = [];
    const original = s.crypto_box_seal.bind(s);
    vi.spyOn(s, "crypto_box_seal").mockImplementation(((data: Uint8Array, key: Uint8Array) => {
      plain.push(data);
      if (fail && plain.length === 2) throw new Error("sealing failed");
      return original(data, key);
    }) as typeof s.crypto_box_seal);
    const key = generateCapsuleKey();
    const result = await splitAndSeal(key, k, people.map((p) => p.publicKey), {
      capsuleId: "c-1",
      keyVersion: 1,
      recipients: [],
    }).catch((e: Error) => e);
    return { people, plain, key, result };
  }

  it.each([1, 2])("k = %i", async (k) => {
    const { people, plain, key, result } = await sealWithSpy(k);
    expect(plain).toHaveLength(3);
    for (const share of plain) expect(share.every((b) => b === 0)).toBe(true);
    // The caller's key and the sealed shares are untouched.
    expect(key.some((b) => b !== 0)).toBe(true);
    if (result instanceof Error) throw result;
    const opened = decodeShare(decodeEnvelope(await openSealed(people[1], result[1].sealedShare)).share);
    expect(opened).toMatchObject({ k, n: 3 });
    if (k === 1) expect(opened.data).toEqual(key);
  });

  it("also when sealing fails", async () => {
    const { plain, result } = await sealWithSpy(1, true);
    expect(result).toBeInstanceOf(Error);
    for (const share of plain) expect(share.every((b) => b === 0)).toBe(true);
  });
});
