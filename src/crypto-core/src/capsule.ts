/**
 * Capsule operations used by the owner web app and the Mini App
 * (FR-CRY-01, FR-CRY-04…08, FR-CRY-15).
 */
import { canDecrypt, decrypt, encrypt, importAesKey } from "./aead.js";
import { decodeBundle, encodeBundle, type CapsuleBundle } from "./bundle.js";
import { randomBytes, wipe } from "./encoding.js";
import { assertApproved, decodeEnvelope, encodeEnvelope, type ApprovedRecipient, type ShareScope } from "./envelope.js";
import { openSealed, sealTo, type Identity } from "./identity.js";
import { reconstructKey, splitKey, type Reconstruction } from "./sharing.js";

export function generateCapsuleKey(): Uint8Array {
  return randomBytes(32);
}

/** Field names: "title", "content", "file:<fileId>". */
export async function encryptField(capsuleKey: Uint8Array, capsuleId: string, field: string, plaintext: Uint8Array) {
  return encrypt(await importAesKey(capsuleKey), plaintext, { purpose: "capsule", objectId: capsuleId, field });
}

export async function decryptField(capsuleKey: Uint8Array, capsuleId: string, field: string, ciphertext: Uint8Array) {
  return decrypt(await importAesKey(capsuleKey), ciphertext, { purpose: "capsule", objectId: capsuleId, field });
}

/** Encrypts the whole capsule content (text and files) as one container, field "content". */
export async function encryptContent(capsuleKey: Uint8Array, capsuleId: string, bundle: CapsuleBundle) {
  return encryptField(capsuleKey, capsuleId, "content", encodeBundle(bundle));
}

export async function decryptContent(capsuleKey: Uint8Array, capsuleId: string, ciphertext: Uint8Array) {
  return decodeBundle(await decryptField(capsuleKey, capsuleId, "content", ciphertext));
}

/** Keeps the capsule key available to the owner for editing and re-splitting (FR-CRY-08). */
export async function wrapCapsuleKey(capsuleKey: Uint8Array, accountKey: Uint8Array, capsuleId: string) {
  return encrypt(await importAesKey(accountKey), capsuleKey, {
    purpose: "capsule-key",
    objectId: capsuleId,
    field: "owner",
  });
}

export async function unwrapCapsuleKey(wrapped: Uint8Array, accountKey: Uint8Array, capsuleId: string) {
  return decrypt(await importAesKey(accountKey), wrapped, {
    purpose: "capsule-key",
    objectId: capsuleId,
    field: "owner",
  });
}

export interface SealedShare {
  /** Ed25519 public key of the trusted person the share is sealed to. */
  publicKey: Uint8Array;
  sealedShare: Uint8Array;
}

/**
 * Splits the capsule key with threshold k and seals one share to each trusted
 * person's public key before anything leaves the browser (FR-CRY-04, FR-CRY-05).
 * Callers pass only keys whose safety code has been verified (FR-CRY-17), also for the recipients:
 * a trusted person's Mini App seals the share to these and to nobody else (FR-CRY-19).
 * The plain shares are wiped: with k = 1 each of them is the capsule key.
 */
export async function splitAndSeal(
  capsuleKey: Uint8Array,
  k: number,
  trustedKeys: Uint8Array[],
  approved: ShareScope & { recipients: ApprovedRecipient[] },
): Promise<SealedShare[]> {
  const shares = await splitKey(capsuleKey, k, trustedKeys.length);
  try {
    const sealed: SealedShare[] = [];
    // One by one: after an error no other seal still reads a wiped share.
    for (const [i, share] of shares.entries()) {
      const envelope = await encodeEnvelope(share, approved);
      try {
        sealed.push({ publicKey: trustedKeys[i], sealedShare: await sealTo(trustedKeys[i], envelope) });
      } finally {
        wipe(envelope);
      }
    }
    return sealed;
  } finally {
    shares.forEach(wipe);
  }
}

/**
 * Trusted person's Mini App on confirmation: opens its share and seals it again
 * for each recipient (FR-CRY-06). The plain share never leaves the device.
 * Nothing is sealed unless the owner approved every recipient with exactly this key (FR-CRY-19).
 */
export async function reseal(
  identity: Identity,
  sealedShare: Uint8Array,
  { recipients, ...scope }: ShareScope & { recipients: ApprovedRecipient[] },
): Promise<Uint8Array[]> {
  const opened = await openSealed(identity, sealedShare);
  try {
    const envelope = decodeEnvelope(opened);
    await assertApproved(envelope, scope, recipients);
    const sealed: Uint8Array[] = [];
    for (const recipient of recipients) sealed.push(await sealTo(recipient.publicKey, envelope.share));
    return sealed;
  } finally {
    wipe(opened);
  }
}

/**
 * Recipient's Mini App after release: opens the shares, rebuilds the key and
 * checks it against the capsule title before decrypting the content (FR-CRY-07, FR-CRY-15).
 * Shares that cannot be opened are reported as invalid.
 */
export async function openShares(
  identity: Identity,
  sealedShares: Uint8Array[],
  capsuleId: string,
  encryptedTitle: Uint8Array,
): Promise<Reconstruction> {
  const opened: Uint8Array[] = [];
  const index: number[] = [];
  const unopened: number[] = [];
  for (let i = 0; i < sealedShares.length; i++) {
    try {
      opened.push(await openSealed(identity, sealedShares[i]));
      index.push(i);
    } catch {
      unopened.push(i);
    }
  }
  const result = await reconstructKey(opened, async (candidate) =>
    canDecrypt(await importAesKey(candidate), encryptedTitle, { purpose: "capsule", objectId: capsuleId, field: "title" }),
  );
  return {
    key: result.key,
    used: result.used.map((i) => index[i]),
    invalid: [...unopened, ...result.invalid.map((i) => index[i])].sort((a, b) => a - b),
  };
}
