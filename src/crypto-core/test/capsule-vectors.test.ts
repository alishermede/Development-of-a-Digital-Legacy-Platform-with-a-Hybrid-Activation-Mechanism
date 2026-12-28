/**
 * One capsule from the owner to the recipient, for the Java test helper of the evaluation scenarios (DIP-43):
 * test-vectors/capsule.json. The backend tests open every ciphertext of this file (CapsuleCryptoTests).
 *
 * Sealed boxes, IVs and shares are random, so the file is not computed again: a normal run opens it with the crypto
 * core. WRITE_VECTORS=1 npx vitest run test/capsule-vectors.test.ts writes a new one.
 */
import { readFileSync, writeFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { decryptContent, encryptContent, encryptField, openShares, reseal, splitAndSeal } from "../src/capsule.js";
import { fromHex, toHex, utf8 } from "../src/encoding.js";
import { identityFromSecretKey, openSealed, sealTo } from "../src/identity.js";
import { sodium } from "../src/sodium.js";

const FILE = new URL("../../../test-vectors/capsule.json", import.meta.url);
const CAPSULE_ID = "6f1c2a7e-8b0d-4c55-9e2f-1d3a4b5c6d7e";
const bytes = (start: number) => Uint8Array.from({ length: 32 }, (_, i) => (start + i) % 256);

async function identity(seed: Uint8Array) {
  return identityFromSecretKey((await sodium()).crypto_sign_seed_keypair(seed).privateKey);
}

async function compute() {
  const capsuleKey = bytes(64);
  const trustedSeeds = [bytes(1), bytes(2), bytes(3)];
  const recipientSeed = bytes(4);
  const trusted = await Promise.all(trustedSeeds.map(identity));
  const recipient = await identity(recipientSeed);
  const text = "Письмо для получателя: «код от сейфа» — 1234.\nЕкінші жол.";
  const sealed = (await splitAndSeal(capsuleKey, 2, trusted.map((t) => t.publicKey))).map((s) => s.sealedShare);
  const resealed = [];
  for (const [i, person] of trusted.entries())
    resealed.push((await reseal(person, sealed[i], [recipient.publicKey]))[0]);
  return {
    about:
      "One capsule of the crypto core (TypeScript) for the Java test helper CapsuleCrypto (DIP-43). Bytes are lower-case " +
      "hex. Written by src/crypto-core/test/capsule-vectors.test.ts with WRITE_VECTORS=1; do not edit by hand.",
    capsuleId: CAPSULE_ID,
    capsuleKey: toHex(capsuleKey),
    title: "Сейф",
    encryptedTitle: toHex(await encryptField(capsuleKey, CAPSULE_ID, "title", utf8("Сейф"))),
    text,
    encryptedContent: toHex(await encryptContent(capsuleKey, CAPSULE_ID, { text, files: [] })),
    k: 2,
    n: 3,
    trustedSeeds: trustedSeeds.map(toHex),
    recipientSeed: toHex(recipientSeed),
    recipientPublicKey: toHex(recipient.publicKey),
    sealedShares: sealed.map(toHex),
    resealedShares: resealed.map(toHex),
    keySealedToRecipient: toHex(await sealTo(recipient.publicKey, capsuleKey)),
  };
}

describe("capsule vector (test-vectors/capsule.json)", () => {
  it("the crypto core opens the stored capsule with every pair of shares", async () => {
    if (process.env.WRITE_VECTORS) writeFileSync(FILE, JSON.stringify(await compute(), null, 2) + "\n");
    const v = JSON.parse(readFileSync(FILE, "utf8"));
    const recipient = await identity(fromHex(v.recipientSeed));
    const shares = v.resealedShares.map(fromHex);
    for (const pair of [[0, 1], [0, 2], [1, 2]]) {
      const { key, invalid } = await openShares(recipient, pair.map((i) => shares[i]), v.capsuleId, fromHex(v.encryptedTitle));
      expect(toHex(key)).toBe(v.capsuleKey);
      expect(invalid).toEqual([]);
      expect((await decryptContent(key, v.capsuleId, fromHex(v.encryptedContent))).text).toBe(v.text);
    }
    expect(toHex(await openSealed(recipient, fromHex(v.keySealedToRecipient)))).toBe(v.capsuleKey);
  });
});
