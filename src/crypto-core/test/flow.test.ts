/**
 * End-to-end protocol flow from section 8.2, without the server:
 * owner creates a capsule → trusted persons confirm and re-seal →
 * recipient rebuilds the key and opens the capsule.
 * Also checks what a database dump would contain (M2, M5 canary).
 */
import { describe, expect, it } from "vitest";
import {
  decryptField,
  encryptField,
  generateCapsuleKey,
  openShares,
  reseal,
  splitAndSeal,
  unwrapCapsuleKey,
  wrapCapsuleKey,
} from "../src/capsule.js";
import { generateAccountKey } from "../src/account.js";
import { concat, fromUtf8, toHex, utf8 } from "../src/encoding.js";
import { generateIdentity, sealTo, signConfirmation, verifyConfirmation, type Confirmation } from "../src/identity.js";
import { splitKey } from "../src/sharing.js";

const CANARY = "CANARY-7f3a9c-do-not-leak";

describe("protocol flow (FR-CRY-01…08, FR-CRY-15, FR-CRY-16)", () => {
  it("owner → 2 of 3 trusted persons → recipient", async () => {
    const capsuleId = "c-19a2";
    const accountKey = generateAccountKey();
    const trusted = await Promise.all([generateIdentity(), generateIdentity(), generateIdentity()]);
    const recipient = await generateIdentity();

    // Owner's browser
    const capsuleKey = generateCapsuleKey();
    const title = await encryptField(capsuleKey, capsuleId, "title", utf8(`Title ${CANARY}`));
    const content = await encryptField(capsuleKey, capsuleId, "content", utf8(`Passwords ${CANARY}`));
    const ownerCopy = await wrapCapsuleKey(capsuleKey, accountKey, capsuleId);
    const sealed = await splitAndSeal(capsuleKey, 2, trusted.map((t) => t.publicKey), {
      capsuleId,
      keyVersion: 1,
      recipients: [{ recipientId: "r1", publicKey: recipient.publicKey }],
    });

    // What the server stores: no canary, no capsule key, no plain share
    const dump = concat(title, content, ownerCopy, ...sealed.map((s) => s.sealedShare));
    expect(toHex(dump)).not.toContain(toHex(utf8(CANARY)));
    expect(toHex(dump)).not.toContain(toHex(capsuleKey));

    // Owner can still edit (FR-CRY-08)
    expect(await unwrapCapsuleKey(ownerCopy, accountKey, capsuleId)).toEqual(capsuleKey);

    // Two trusted persons confirm: re-seal for the recipient and sign
    const confirmations = await Promise.all(
      [0, 2].map(async (i) => {
        const [resealed] = await reseal(trusted[i], sealed[i].sealedShare, {
          capsuleId,
          keyVersion: 1,
          recipients: [{ recipientId: "r1", publicKey: recipient.publicKey }],
        });
        const c: Confirmation = {
          ownerId: "o1",
          trustedPersonId: `p${i}`,
          activationId: "a1",
          issuedAt: "2026-12-01T12:00:00Z",
          items: [{ capsuleId, keyVersion: 1, recipientId: "r1", sealedShare: resealed }],
        };
        const signature = await signConfirmation(trusted[i], c);
        return { resealed, c, signature, publicKey: trusted[i].publicKey };
      }),
    );
    for (const { c, signature, publicKey } of confirmations) {
      expect(await verifyConfirmation(publicKey, c, signature)).toBe(true);
    }

    // Recipient opens the capsule on the phone
    const result = await openShares(recipient, confirmations.map((x) => x.resealed), capsuleId, title);
    expect(result.invalid).toEqual([]);
    expect(fromUtf8(await decryptField(result.key, capsuleId, "content", content))).toBe(`Passwords ${CANARY}`);
  });

  it("a share sealed to another person is reported as invalid, the rest still opens", async () => {
    const capsuleId = "c-2";
    const recipient = await generateIdentity();
    const outsider = await generateIdentity();
    const capsuleKey = generateCapsuleKey();
    const title = await encryptField(capsuleKey, capsuleId, "title", utf8("t"));
    const shares = await splitKey(capsuleKey, 2, 3);
    const forRecipient = await Promise.all(
      shares.map((share, i) => sealTo(i === 1 ? outsider.publicKey : recipient.publicKey, share)),
    );
    const result = await openShares(recipient, forRecipient, capsuleId, title);
    expect(result.key).toEqual(capsuleKey);
    expect(result.invalid).toEqual([1]);
  });

  it("a trusted person cannot open a share sealed to someone else", async () => {
    const [a, b] = await Promise.all([generateIdentity(), generateIdentity()]);
    const scope = {
      capsuleId: "c-3",
      keyVersion: 1,
      recipients: [{ recipientId: "r1", publicKey: a.publicKey }],
    };
    const sealed = await splitAndSeal(generateCapsuleKey(), 2, [a.publicKey, b.publicKey], scope);
    await expect(reseal(a, sealed[1].sealedShare, scope)).rejects.toThrow();
  });
});
