/**
 * The recipients that the owner approved travel inside each sealed share, so a server cannot
 * make a trusted person seal a share to a key of its own (T-04, FR-CRY-19).
 */
import { describe, expect, it } from "vitest";
import { generateCapsuleKey, openShares, encryptField, reseal, splitAndSeal } from "../src/capsule.js";
import { fromHex, toHex, utf8 } from "../src/encoding.js";
import { OutdatedShareError, RecipientNotApprovedError, SharingError } from "../src/errors.js";
import { approvalOf, decodeEnvelope, encodeEnvelope } from "../src/envelope.js";
import { generateIdentity, openSealed, sealTo, type Identity } from "../src/identity.js";
import { splitKey } from "../src/sharing.js";

const CAPSULE = "c-1";
const scope = { capsuleId: CAPSULE, keyVersion: 3 };
const recipientOf = (id: string, person: Identity) => ({ recipientId: id, publicKey: person.publicKey });

async function setup() {
  const [trusted, second, recipient, other, server] = await Promise.all(Array.from({ length: 5 }, generateIdentity));
  const key = generateCapsuleKey();
  const approved = [recipientOf("r1", recipient), recipientOf("r2", other)];
  const sealed = await splitAndSeal(key, 2, [trusted.publicKey, second.publicKey], { ...scope, recipients: approved });
  return { trusted, second, recipient, other, server, key, approved, sealed };
}

describe("approved recipients in a sealed share", () => {
  it("lets k trusted persons re-seal for an approved recipient, who opens the capsule", async () => {
    const { trusted, second, recipient, key, approved, sealed } = await setup();
    const title = await encryptField(key, CAPSULE, "title", utf8("t"));
    const [first] = await reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [approved[0]] });
    const [next] = await reseal(second, sealed[1].sealedShare, { ...scope, recipients: [approved[0]] });
    expect((await openShares(recipient, [first, next], CAPSULE, title)).key).toEqual(key);
  });

  it("refuses a key that the server put in the place of an approved one", async () => {
    const { trusted, server, sealed } = await setup();
    await expect(
      reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [recipientOf("r1", server)] }),
    ).rejects.toBeInstanceOf(RecipientNotApprovedError);
  });

  it("refuses all recipients when only one of them is not approved", async () => {
    const { trusted, server, approved, sealed } = await setup();
    await expect(
      reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [approved[0], recipientOf("r3", server)] }),
    ).rejects.toBeInstanceOf(RecipientNotApprovedError);
  });

  it("refuses the keys of two approved recipients in each other's place", async () => {
    const { trusted, recipient, sealed } = await setup();
    await expect(
      reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [recipientOf("r2", recipient)] }),
    ).rejects.toBeInstanceOf(RecipientNotApprovedError);
  });

  it.each([
    ["another capsule", { capsuleId: "c-2", keyVersion: 3 }],
    ["another key version", { capsuleId: CAPSULE, keyVersion: 4 }],
  ])("refuses a share that the server moved to %s", async (_, moved) => {
    const { trusted, approved, sealed } = await setup();
    await expect(
      reseal(trusted, sealed[0].sealedShare, { ...moved, recipients: [approved[0]] }),
    ).rejects.toBeInstanceOf(RecipientNotApprovedError);
  });

  it("refuses a share without a list of recipients, made before this format", async () => {
    const { trusted, key, approved } = await setup();
    const [plain] = await splitKey(key, 2, 2);
    const old = await sealTo(trusted.publicKey, plain);
    await expect(reseal(trusted, old, { ...scope, recipients: [approved[0]] })).rejects.toBeInstanceOf(
      OutdatedShareError,
    );
  });

  it("can be made before any recipient has a key, and then allows nobody", async () => {
    const { trusted, second, key, approved } = await setup();
    const sealed = await splitAndSeal(key, 2, [trusted.publicKey, second.publicKey], { ...scope, recipients: [] });
    await expect(
      reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [approved[0]] }),
    ).rejects.toBeInstanceOf(RecipientNotApprovedError);
  });

  it("fits the contract's limit of a sealed share with 20 recipients", async () => {
    const { trusted, recipient } = await setup();
    const recipients = Array.from({ length: 20 }, (_, i) => recipientOf(`r${i}`, recipient));
    const [sealed] = await splitAndSeal(generateCapsuleKey(), 1, [trusted.publicKey], { ...scope, recipients });
    expect(sealed.sealedShare.length).toBeLessThanOrEqual(1024);
  });

  it("gives the recipient the share package alone, without the list", async () => {
    const { trusted, recipient, approved, sealed } = await setup();
    const [forRecipient] = await reseal(trusted, sealed[0].sealedShare, { ...scope, recipients: [approved[0]] });
    expect((await openSealed(recipient, forRecipient))[0]).toBe(1);
  });
});

describe("envelope format", () => {
  it("is version 2, a count, the approvals and the share package", async () => {
    const [share] = await splitKey(new Uint8Array(32).fill(7), 1, 1);
    const publicKey = new Uint8Array(32).fill(9);
    const bytes = await encodeEnvelope(share, { ...scope, recipients: [{ recipientId: "r1", publicKey }] });
    const approval = await approvalOf(scope, { recipientId: "r1", publicKey });
    expect(toHex(bytes)).toBe("0201" + toHex(approval) + toHex(share));
  });

  it("keeps the approval of a known recipient (known answer)", async () => {
    const approval = await approvalOf(
      { capsuleId: "11111111-1111-4111-8111-111111111111", keyVersion: 1 },
      { recipientId: "22222222-2222-4222-8222-222222222222", publicKey: fromHex("09".repeat(32)) },
    );
    expect(toHex(approval)).toBe("46f41a9e73933900c6a83ade83fd03c9673f69ab1964698185f099641102ab15");
  });

  it.each([
    ["nothing", ""],
    ["a header only", "02"],
    ["fewer approvals than counted", "0202" + "aa".repeat(32)],
    ["no share", "0201" + "aa".repeat(32)],
    ["an unknown version", "0300" + "0100010100"],
  ])("refuses %s", (_, hex) => {
    expect(() => decodeEnvelope(fromHex(hex))).toThrow(SharingError);
  });
});
