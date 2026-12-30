import { combine } from "shamir-secret-sharing";
import { afterEach, expect, it, vi } from "vitest";
import { deriveOwnerKeys, generateSalt, MIN_KDF_PARAMS } from "../src/kdf.js";
import { reconstructKey, splitKey } from "../src/sharing.js";
import { sodium } from "../src/sodium.js";

vi.mock("shamir-secret-sharing", async importOriginal => {
  const actual = await importOriginal();
  return { ...actual, combine: vi.fn(actual.combine) };
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.mocked(combine).mockClear();
});
const zeroed = bytes => bytes.every(b => b === 0);
const originalKey = () => new Uint8Array(32).fill(7);
const combineOutputs = () => Promise.all(vi.mocked(combine).mock.results
  .filter(result => result.type === "return").map(result => result.value));

it("clears successful candidate and probe outputs, retaining only the returned key copy", async () => {
  const key = originalKey();
  const shares = await splitKey(key, 2, 3);
  const before = shares.map(share => share.slice());
  const result = await reconstructKey(shares, async candidate => candidate.every((b, i) => b === key[i]));
  const outputs = await combineOutputs();
  expect(outputs).toHaveLength(2); // selected candidate, then the remaining share's probe
  expect(outputs.every(zeroed)).toBe(true);
  expect(result.key).toEqual(key);
  expect(outputs.every(bytes => bytes.buffer !== result.key.buffer)).toBe(true);
  expect(shares).toEqual(before);
});

it("clears a malformed-size combine output before trying the next subset", async () => {
  const malformed = new Uint8Array(16).fill(3);
  vi.mocked(combine).mockResolvedValueOnce(malformed);
  const key = originalKey();
  const shares = await splitKey(key, 2, 3);
  const result = await reconstructKey(shares, async candidate => candidate.every((b, i) => b === key[i]));
  expect(zeroed(malformed)).toBe(true);
  expect((await combineOutputs()).every(zeroed)).toBe(true);
  expect(result.key).toEqual(key);
});

it("clears every candidate when none is accepted", async () => {
  const shares = await splitKey(originalKey(), 2, 3);
  await expect(reconstructKey(shares, async () => false)).rejects.toThrow();
  const outputs = await combineOutputs();
  expect(outputs).toHaveLength(3);
  expect(outputs.every(zeroed)).toBe(true);
});

it("preserves the caller's copy shares while returning an independent key for k=1", async () => {
  const key = originalKey();
  const shares = await splitKey(key, 1, 2);
  const before = shares.map(share => share.slice());
  const result = await reconstructKey(shares, async () => true);
  expect(shares).toEqual(before);
  expect(result.key).toEqual(key);
  expect(shares.every(share => share.buffer !== result.key.buffer)).toBe(true);
});

async function watchDerivation(failAt) {
  const s = await sodium();
  const pwhash = s.crypto_pwhash.bind(s);
  const deriveBits = crypto.subtle.deriveBits.bind(crypto.subtle);
  const importKey = crypto.subtle.importKey.bind(crypto.subtle);
  let password, master;
  const derived = [];
  let derivations = 0;
  vi.spyOn(s, "crypto_pwhash").mockImplementation((...args) => {
    password = args[1];
    master = pwhash(...args);
    return master;
  });
  vi.spyOn(crypto.subtle, "deriveBits").mockImplementation(async (...args) => {
    if (++derivations === 2 && failAt === "authentication") throw new Error("injected HKDF failure");
    const bits = await deriveBits(...args);
    derived.push(new Uint8Array(bits));
    return bits;
  });
  vi.spyOn(crypto.subtle, "importKey").mockImplementation((...args) => {
    const algorithm = args[2];
    if (failAt === "import" && (typeof algorithm === "string" ? algorithm : algorithm.name) === "AES-GCM")
      return Promise.reject(new Error("injected AES import failure"));
    return importKey(...args);
  });
  const result = await deriveOwnerKeys("review-only-password", generateSalt(), MIN_KDF_PARAMS)
    .catch(error => error);
  return { password, master, derived, result };
}

it("clears password, master and raw wrapping key but keeps the returned authentication key", async () => {
  const { password, master, derived, result } = await watchDerivation();
  expect(result).not.toBeInstanceOf(Error);
  expect(zeroed(password)).toBe(true);
  expect(zeroed(master)).toBe(true);
  expect(derived).toHaveLength(2);
  expect(zeroed(derived[0])).toBe(true);
  expect(zeroed(derived[1])).toBe(false);
  expect(result.authenticationKey.buffer).toBe(derived[1].buffer);
  expect(result.encryptionKey.extractable).toBe(false);
});

it.each(["authentication", "import"])("clears all derived buffers when %s fails", async failAt => {
  const { password, master, derived, result } = await watchDerivation(failAt);
  expect(result).toBeInstanceOf(Error);
  expect(result.message).toMatch(/injected/);
  expect(derived).toHaveLength(failAt === "authentication" ? 1 : 2);
  expect([password, master, ...derived].every(zeroed)).toBe(true);
});
