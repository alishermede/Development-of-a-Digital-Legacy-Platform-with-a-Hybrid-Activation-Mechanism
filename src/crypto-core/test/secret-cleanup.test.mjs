// Retain references to temporary buffers to check best-effort cleanup on success and failure.
import { afterEach, expect, it, vi } from "vitest";
import { encryptField, openShares } from "../src/capsule.js";
import { generateIdentity, sealTo } from "../src/identity.js";
import { deriveOwnerKeys, generateSalt, MIN_KDF_PARAMS } from "../src/kdf.js";
import { reconstructKey, splitKey } from "../src/sharing.js";
import { sodium } from "../src/sodium.js";

afterEach(() => vi.restoreAllMocks());
const zeroed = bytes => bytes.every(b => b === 0);
const originalKey = () => new Uint8Array(32).fill(7);

async function recipientFixture(k, n) {
  const identity = await generateIdentity();
  const key = originalKey();
  const shares = await splitKey(key, k, n);
  const boxes = await Promise.all(shares.map(share => sealTo(identity.publicKey, share)));
  const title = await encryptField(key, "review-capsule", "title", new TextEncoder().encode("review"));
  const s = await sodium();
  const original = s.crypto_box_seal_open.bind(s);
  const opened = [];
  vi.spyOn(s, "crypto_box_seal_open").mockImplementation((...args) => {
    const result = original(...args);
    opened.push(result);
    return result;
  });
  return { identity, key, boxes, title, opened };
}

it.each([1, 2])("openShares clears its opened shares and returns an independent key for k=%i", async k => {
  const f = await recipientFixture(k, k);
  const result = await openShares(f.identity, f.boxes, "review-capsule", f.title);
  expect(result.key).toEqual(f.key);
  expect(f.opened).toHaveLength(k);
  expect(f.opened.every(zeroed)).toBe(true);
});

it("openShares clears its opened share buffers when reconstruction rejects", async () => {
  const f = await recipientFixture(2, 2);
  await expect(openShares(f.identity, f.boxes.slice(0, 1), "review-capsule", f.title)).rejects.toThrow();
  expect(f.opened).toHaveLength(1);
  expect(f.opened.every(zeroed)).toBe(true);
});

it("reconstructKey clears a rejected candidate before returning the selected key", async () => {
  const key = originalKey();
  const shares = await splitKey(key, 2, 3);
  const candidates = [];
  const result = await reconstructKey(shares, async candidate => {
    candidates.push(candidate);
    // Exercise the retry cleanup path with a controlled callback, not a search.
    return candidates.length > 1;
  });
  expect(result.key).toEqual(key);
  expect(candidates).toHaveLength(2);
  expect(zeroed(candidates[0])).toBe(true);
});

it("reconstructKey clears its candidate when the check callback throws", async () => {
  const shares = await splitKey(originalKey(), 2, 2);
  let candidate;
  await expect(reconstructKey(shares, async value => {
    candidate = value;
    throw new Error("injected check failure");
  })).rejects.toThrow("injected check failure");
  expect(candidate).toBeDefined();
  expect(zeroed(candidate)).toBe(true);
});

it("deriveOwnerKeys clears password bytes if the KDF fails", async () => {
  const s = await sodium();
  let passwordBytes;
  vi.spyOn(s, "crypto_pwhash").mockImplementation((_length, password) => {
    passwordBytes = password;
    throw new Error("injected KDF failure");
  });
  await expect(deriveOwnerKeys("review-only-password", generateSalt(), MIN_KDF_PARAMS)).rejects.toThrow("injected KDF failure");
  expect(passwordBytes).toBeInstanceOf(Uint8Array);
  expect(zeroed(passwordBytes)).toBe(true);
});

it("deriveOwnerKeys clears the raw wrapping key if AES key import fails", async () => {
  const original = crypto.subtle.importKey.bind(crypto.subtle);
  let raw;
  vi.spyOn(crypto.subtle, "importKey").mockImplementation((...args) => {
    const algorithm = args[2];
    if ((typeof algorithm === "string" ? algorithm : algorithm.name) === "AES-GCM") {
      raw = args[1];
      return Promise.reject(new Error("injected import failure"));
    }
    return original(...args);
  });
  await expect(deriveOwnerKeys("review-only-password", generateSalt(), MIN_KDF_PARAMS)).rejects.toThrow("injected import failure");
  expect(raw).toBeInstanceOf(Uint8Array);
  expect(zeroed(raw)).toBe(true);
});
