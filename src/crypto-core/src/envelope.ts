/**
 * What the owner's browser seals to a trusted person: the share together with the recipients the
 * owner approved for it (FR-CRY-19). The server passes the recipients' public keys to the Mini App
 * of the trusted person, and without this list a compromised server could pass its own key (T-04).
 *
 * Envelope: version (1) = 2 | count (1) | count × approval (32) | share package (sharing.ts)
 *
 * An approval is BLAKE2b-256 over
 *   "dl/v1/share-recipient" 0x00 str(capsuleId) u32(keyVersion) str(recipientId) bytes(publicKey)
 * with str and bytes as in identity.ts, so an envelope is of no use for another capsule, key version
 * or recipient. A server can seal an envelope of its own, because sealed boxes are anonymous, but it
 * does not know the share to put into it.
 */
import { concat, constantTimeEqual, utf8 } from "./encoding.js";
import { OutdatedShareError, RecipientNotApprovedError, SharingError } from "./errors.js";
import { field, text, u32 } from "./identity.js";
import { SHARE_FORMAT_VERSION } from "./sharing.js";
import { sodium } from "./sodium.js";

export const ENVELOPE_FORMAT_VERSION = 2;
export const APPROVAL_DOMAIN = "dl/v1/share-recipient";
const APPROVAL_BYTES = 32;
const PUBLIC_KEY_BYTES = 32;

/** A recipient with the Ed25519 public key that the owner verified. */
export interface ApprovedRecipient {
  recipientId: string;
  publicKey: Uint8Array;
}

/** The capsule key that a share belongs to. */
export interface ShareScope {
  capsuleId: string;
  keyVersion: number;
}

export interface ShareEnvelope {
  approvals: Uint8Array[];
  /** The encoded share package; a view of the envelope's bytes. */
  share: Uint8Array;
}

export async function approvalOf(scope: ShareScope, recipient: ApprovedRecipient): Promise<Uint8Array> {
  if (recipient.publicKey.length !== PUBLIC_KEY_BYTES) throw new SharingError("Invalid recipient key");
  const s = await sodium();
  return s.crypto_generichash(
    APPROVAL_BYTES,
    concat(
      utf8(APPROVAL_DOMAIN),
      new Uint8Array([0]),
      text(scope.capsuleId),
      u32(scope.keyVersion),
      text(recipient.recipientId),
      field(recipient.publicKey),
    ),
    null,
  );
}

export async function encodeEnvelope(
  share: Uint8Array,
  { recipients, ...scope }: ShareScope & { recipients: ApprovedRecipient[] },
): Promise<Uint8Array> {
  if (recipients.length > 255) throw new SharingError("Too many recipients");
  const approvals = await Promise.all(recipients.map((r) => approvalOf(scope, r)));
  return concat(new Uint8Array([ENVELOPE_FORMAT_VERSION, approvals.length]), ...approvals, share);
}

export function decodeEnvelope(bytes: Uint8Array): ShareEnvelope {
  if (bytes.length > 0 && bytes[0] === SHARE_FORMAT_VERSION)
    throw new OutdatedShareError("The share names no recipients");
  if (bytes.length < 2) throw new SharingError("Envelope is too short");
  if (bytes[0] !== ENVELOPE_FORMAT_VERSION) throw new SharingError(`Unsupported envelope version ${bytes[0]}`);
  const end = 2 + bytes[1] * APPROVAL_BYTES;
  if (bytes.length <= end) throw new SharingError("Envelope is too short");
  const approvals: Uint8Array[] = [];
  for (let at = 2; at < end; at += APPROVAL_BYTES) approvals.push(bytes.subarray(at, at + APPROVAL_BYTES));
  return { approvals, share: bytes.subarray(end) };
}

/** Throws unless the owner approved every one of these recipients with exactly this key. */
export async function assertApproved(
  envelope: ShareEnvelope,
  scope: ShareScope,
  recipients: ApprovedRecipient[],
): Promise<void> {
  for (const recipient of recipients) {
    const approval = await approvalOf(scope, recipient);
    if (!envelope.approvals.some((known) => constantTimeEqual(known, approval)))
      throw new RecipientNotApprovedError("The owner did not approve this key of the recipient");
  }
}
