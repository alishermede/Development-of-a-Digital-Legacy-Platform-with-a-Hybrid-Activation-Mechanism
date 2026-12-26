import { combine } from "shamir-secret-sharing";
import { describe, expect, it } from "vitest";
import { canDecrypt, importAesKey } from "../src/aead.js";
import { decryptContent, encryptContent, encryptField } from "../src/capsule.js";
import { constantTimeEqual, randomBytes, utf8 } from "../src/encoding.js";
import { DecryptionError, ReconstructionError, SharingError } from "../src/errors.js";
import { decodeShare, reconstructKey, Scheme, splitKey, type KeyCheck } from "../src/sharing.js";

const exact = (key: Uint8Array): KeyCheck => async (c) => constantTimeEqual(c, key);

function randomSubset(n: number, size: number): number[] {
  const idx = Array.from({ length: n }, (_, i) => i);
  for (let i = n - 1; i > 0; i--) {
    const j = crypto.getRandomValues(new Uint32Array(1))[0] % (i + 1);
    [idx[i], idx[j]] = [idx[j], idx[i]];
  }
  return idx.slice(0, size);
}

describe("threshold validation (FR-CRY-04, FR-ACT-04)", () => {
  it("accepts 1 <= k <= n <= 5 and rejects everything else", async () => {
    const key = randomBytes(32);
    for (const [k, n] of [[0, 3], [4, 3], [2, 6], [1.5, 3], [-1, 2]]) {
      await expect(splitKey(key, k, n)).rejects.toBeInstanceOf(SharingError);
    }
    await expect(splitKey(randomBytes(16), 2, 3)).rejects.toBeInstanceOf(SharingError);
  });

  it("uses copies for k = 1 and Shamir for k >= 2", async () => {
    const key = randomBytes(32);
    const copies = (await splitKey(key, 1, 3)).map(decodeShare);
    expect(copies.every((p) => p.scheme === Scheme.Copy && constantTimeEqual(p.data, key))).toBe(true);
    const shamir = (await splitKey(key, 2, 3)).map(decodeShare);
    expect(shamir.every((p) => p.scheme === Scheme.Shamir && p.k === 2 && p.n === 3)).toBe(true);
  });
});

describe("M4: key reconstruction for every (k, n) with 2 <= k <= n <= 5", () => {
  const pairs: [number, number][] = [];
  for (let n = 2; n <= 5; n++) for (let k = 2; k <= n; k++) pairs.push([k, n]);

  it.each(pairs)("k=%i, n=%i: every k-subset rebuilds the key (100 random keys)", async (k, n) => {
    for (let run = 0; run < 100; run++) {
      const key = randomBytes(32);
      const shares = (await splitKey(key, k, n)).map((s) => decodeShare(s).data);
      // all k-subsets for small n; random subsets otherwise
      const subsets = run === 0 ? allSubsets(n, k) : [randomSubset(n, k)];
      for (const subset of subsets) {
        expect(constantTimeEqual(await combine(subset.map((i) => shares[i])), key)).toBe(true);
      }
    }
  });

  it.each(pairs)("k=%i, n=%i: k-1 shares do not give the key (100 random keys)", async (k, n) => {
    for (let run = 0; run < 100; run++) {
      const key = randomBytes(32);
      const shares = (await splitKey(key, k, n)).map((s) => decodeShare(s).data);
      if (k - 1 < 2) {
        // A single Shamir share is a random-looking value of the same length; it is not the key.
        expect(constantTimeEqual(shares[0].subarray(0, 32), key)).toBe(false);
        continue;
      }
      const partial = await combine(randomSubset(n, k - 1).map((i) => shares[i]));
      expect(constantTimeEqual(partial, key)).toBe(false);
    }
  });

  it.each(pairs)("k=%i, n=%i: 1,000 random runs of reconstructKey with a random k-subset (M4 target)", async (k, n) => {
    for (let run = 0; run < 1000; run++) {
      const key = randomBytes(32);
      const all = await splitKey(key, k, n);
      const subset = randomSubset(n, k).map((i) => all[i]);
      const result = await reconstructKey(subset, exact(key));
      expect(constantTimeEqual(result.key, key)).toBe(true);
    }
  });
});

function allSubsets(n: number, k: number): number[][] {
  const out: number[][] = [];
  const walk = (start: number, acc: number[]) => {
    if (acc.length === k) return void out.push(acc);
    for (let i = start; i < n; i++) walk(i + 1, [...acc, i]);
  };
  walk(0, []);
  return out;
}

describe("M2: every combination of k - 1 shares with 2 <= k <= n <= 5 opens nothing", () => {
  const pairs: [number, number][] = [];
  for (let n = 2; n <= 5; n++) for (let k = 2; k <= n; k++) pairs.push([k, n]);
  const capsuleId = "5f0c7b7e-2f0b-4d0f-9a53-6f6f0c1d2e3a";
  const text = "Letter to the family";

  it.each(pairs)("k=%i, n=%i", async (k, n) => {
    const key = randomBytes(32);
    const title = await encryptField(key, capsuleId, "title", utf8("Title"));
    const content = await encryptContent(key, capsuleId, { text, files: [] });
    const opensTitle: KeyCheck = async (candidate) =>
      canDecrypt(await importAesKey(candidate), title, { purpose: "capsule", objectId: capsuleId, field: "title" });
    const shares = await splitKey(key, k, n);

    for (const subset of allSubsets(n, k - 1)) {
      const available = subset.map((i) => shares[i]);
      // As the recipient's Mini App does it: refused, there are too few shares.
      await expect(reconstructKey(available, opensTitle)).rejects.toBeInstanceOf(ReconstructionError);

      // As an attacker does it, past that check: whatever k - 1 shares give is used as the key.
      const data = available.map((share) => decodeShare(share).data);
      const candidates = data.flatMap((share) => [share.slice(0, 32), share.slice(1)]);
      if (data.length > 1) candidates.push(await combine(data));
      for (const candidate of candidates) {
        expect(constantTimeEqual(candidate, key)).toBe(false);
        expect(await opensTitle(candidate)).toBe(false);
        await expect(decryptContent(candidate, capsuleId, content)).rejects.toBeInstanceOf(DecryptionError);
      }

      // Control: with any one more share the same steps open the capsule.
      for (let extra = 0; extra < n; extra++) {
        if (subset.includes(extra)) continue;
        const { key: rebuilt } = await reconstructKey([...available, shares[extra]], opensTitle);
        expect((await decryptContent(rebuilt, capsuleId, content)).text).toBe(text);
      }
    }
  });
});

describe("corrupted shares (FR-CRY-15, T-18)", () => {
  it("finds the key and names the corrupted share when k + 1 shares are available", async () => {
    const key = randomBytes(32);
    const shares = await splitKey(key, 2, 3);
    shares[0][10] ^= 0xff; // corrupt share 0 (inside the share data)
    const result = await reconstructKey(shares, exact(key));
    expect(constantTimeEqual(result.key, key)).toBe(true);
    expect(result.used).toEqual([1, 2]);
    expect(result.invalid).toEqual([0]);
  });

  it("identifies a corrupted share that is not in the first working subset", async () => {
    const key = randomBytes(32);
    const shares = await splitKey(key, 2, 4);
    shares[3][7] ^= 0x01;
    const result = await reconstructKey(shares, exact(key));
    expect(result.invalid).toEqual([3]);
  });

  it("fails clearly when only k shares exist and one is corrupted", async () => {
    const key = randomBytes(32);
    const shares = (await splitKey(key, 3, 5)).slice(0, 3);
    shares[1][5] ^= 0x01;
    await expect(reconstructKey(shares, exact(key))).rejects.toBeInstanceOf(ReconstructionError);
  });

  it("fails clearly with fewer than k shares", async () => {
    const key = randomBytes(32);
    const shares = (await splitKey(key, 3, 5)).slice(0, 2);
    await expect(reconstructKey(shares, exact(key))).rejects.toBeInstanceOf(ReconstructionError);
  });

  it("k = 1: skips a corrupted copy and reports it", async () => {
    const key = randomBytes(32);
    const copies = await splitKey(key, 1, 3);
    copies[0][6] ^= 0x01;
    const result = await reconstructKey(copies, exact(key));
    expect(constantTimeEqual(result.key, key)).toBe(true);
    expect(result.invalid).toEqual([0]);
  });

  it("rejects shares from different splits and malformed headers", async () => {
    const a = await splitKey(randomBytes(32), 2, 3);
    const b = await splitKey(randomBytes(32), 3, 3);
    await expect(reconstructKey([a[0], b[0]], async () => true)).rejects.toBeInstanceOf(SharingError);
    const bad = a[0].slice();
    bad[0] = 9;
    expect(() => decodeShare(bad)).toThrow(SharingError);
  });
});
