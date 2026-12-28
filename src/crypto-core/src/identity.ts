/**
 * Key pairs, sealed boxes, signed confirmations and safety codes
 * (FR-CRY-03, FR-CRY-03a, FR-CRY-05, FR-CRY-06, FR-CRY-11, FR-CRY-16).
 *
 * Each person has one Ed25519 key pair. The X25519 key used for sealed boxes
 * is derived from it with libsodium, so one SecureStorage item holds both
 * (CON-02). The Ed25519 public key is the person's registered identity.
 */
import { concat, utf8 } from "./encoding.js";
import { CryptoCoreError } from "./errors.js";
import { sodium } from "./sodium.js";

export interface Identity {
  /** Ed25519 public key, 32 bytes. Registered on the server and shown as a safety code. */
  publicKey: Uint8Array;
  /** Ed25519 secret key, 64 bytes. Stays on the device (SecureStorage or wrapped by the account key). */
  secretKey: Uint8Array;
}

export async function generateIdentity(): Promise<Identity> {
  const s = await sodium();
  const kp = s.crypto_sign_keypair();
  return { publicKey: kp.publicKey, secretKey: kp.privateKey };
}

/** Restores the identity from the 64-byte secret key stored on the device. */
export async function identityFromSecretKey(secretKey: Uint8Array): Promise<Identity> {
  const s = await sodium();
  if (secretKey.length !== s.crypto_sign_SECRETKEYBYTES) throw new CryptoCoreError("Invalid Ed25519 secret key");
  return { publicKey: s.crypto_sign_ed25519_sk_to_pk(secretKey), secretKey };
}

/** Encrypts data so that only the holder of the identity can open it (libsodium sealed box). */
export async function sealTo(recipientPublicKey: Uint8Array, data: Uint8Array): Promise<Uint8Array> {
  const s = await sodium();
  const x25519 = s.crypto_sign_ed25519_pk_to_curve25519(recipientPublicKey);
  return s.crypto_box_seal(data, x25519);
}

export async function openSealed(identity: Identity, sealed: Uint8Array): Promise<Uint8Array> {
  const s = await sodium();
  const xPk = s.crypto_sign_ed25519_pk_to_curve25519(identity.publicKey);
  const xSk = s.crypto_sign_ed25519_sk_to_curve25519(identity.secretKey);
  try {
    return s.crypto_box_seal_open(sealed, xPk, xSk);
  } catch {
    throw new CryptoCoreError("Sealed box cannot be opened with this key");
  } finally {
    xSk.fill(0);
  }
}

/**
 * One re-sealed share sent with a confirmation. Every field is covered by the
 * signature, so the server cannot move a share to another capsule, recipient
 * or key version without the signature failing.
 */
export interface ConfirmationItem {
  capsuleId: string;
  /** Key version of the capsule the share belongs to (see the API contract). */
  keyVersion: number;
  recipientId: string;
  /** Share sealed to the recipient's public key. */
  sealedShare: Uint8Array;
}

/** What a trusted person signs when confirming the event (FR-CRY-16), format version 2. */
export interface Confirmation {
  ownerId: string;
  /** The person's ID in the owner's list (not the Telegram user ID). */
  trustedPersonId: string;
  /** Identifies one activation episode, so a signature cannot be reused in a later one. */
  activationId: string;
  /** ISO 8601 time of signing by the phone's real clock (never the accelerated demo clock). */
  issuedAt: string;
  /** At least one item; each (capsuleId, recipientId) pair at most once. */
  items: ConfirmationItem[];
}

export const CONFIRMATION_DOMAIN = "dl/v2/confirmation";
const MAX_U32 = 0xffffffff;

export function u32(value: number): Uint8Array {
  if (!Number.isInteger(value) || value < 0 || value > MAX_U32) throw new CryptoCoreError("Value out of uint32 range");
  const out = new Uint8Array(4);
  new DataView(out.buffer).setUint32(0, value);
  return out;
}

export function field(bytes: Uint8Array): Uint8Array {
  return concat(u32(bytes.length), bytes);
}

export function text(value: string): Uint8Array {
  if (value.length === 0) throw new CryptoCoreError("Empty text field");
  return field(utf8(value));
}

/**
 * Canonical bytes that are signed (FR-CRY-16). Binary, not JSON, so that the
 * Java backend reproduces it exactly:
 *
 *   "dl/v2/confirmation" 0x00
 *   str(ownerId) str(trustedPersonId) str(activationId) str(issuedAt)
 *   u32(item count)
 *   for each item in the order sent: str(capsuleId) u32(keyVersion) str(recipientId) bytes(sealedShare)
 *
 * str = u32 length (big-endian) + UTF-8 bytes; bytes = u32 length + raw bytes.
 */
export function encodeConfirmation(c: Confirmation): Uint8Array {
  if (c.items.length === 0) throw new CryptoCoreError("A confirmation must carry at least one re-sealed share");
  const seen = new Set<string>();
  const items: Uint8Array[] = [];
  for (const item of c.items) {
    const key = `${item.capsuleId}\u0000${item.recipientId}`;
    if (seen.has(key)) throw new CryptoCoreError("Duplicate capsule and recipient in confirmation");
    seen.add(key);
    if (item.keyVersion < 1) throw new CryptoCoreError("Key version must be at least 1");
    if (item.sealedShare.length === 0) throw new CryptoCoreError("Empty sealed share");
    items.push(text(item.capsuleId), u32(item.keyVersion), text(item.recipientId), field(item.sealedShare));
  }
  return concat(
    utf8(CONFIRMATION_DOMAIN),
    new Uint8Array([0]),
    text(c.ownerId),
    text(c.trustedPersonId),
    text(c.activationId),
    text(c.issuedAt),
    u32(c.items.length),
    ...items,
  );
}

export async function signConfirmation(identity: Identity, confirmation: Confirmation): Promise<Uint8Array> {
  const s = await sodium();
  return s.crypto_sign_detached(encodeConfirmation(confirmation), identity.secretKey);
}

/** Used by the server (same encoding in Java) and in tests; a confirmation without a valid signature is not counted. */
export async function verifyConfirmation(
  publicKey: Uint8Array,
  confirmation: Confirmation,
  signature: Uint8Array,
): Promise<boolean> {
  const s = await sodium();
  try {
    return s.crypto_sign_verify_detached(signature, encodeConfirmation(confirmation), publicKey);
  } catch {
    return false;
  }
}

const KEY_CHECK_DOMAIN = "dl/v1/key-check";

function keyCheckMessage(challenge: Uint8Array): Uint8Array {
  if (challenge.length < 16) throw new CryptoCoreError("Challenge is too short");
  return concat(utf8(KEY_CHECK_DOMAIN), new Uint8Array([0]), challenge);
}

/** Proves that the key is still on the device by signing a server challenge (FR-CRY-10). */
export async function signKeyCheck(identity: Identity, challenge: Uint8Array): Promise<Uint8Array> {
  const s = await sodium();
  return s.crypto_sign_detached(keyCheckMessage(challenge), identity.secretKey);
}

export async function verifyKeyCheck(publicKey: Uint8Array, challenge: Uint8Array, signature: Uint8Array) {
  const s = await sodium();
  try {
    return s.crypto_sign_verify_detached(signature, keyCheckMessage(challenge), publicKey);
  } catch {
    return false;
  }
}

const SAFETY_DOMAIN = "dl/v1/safety-code";

/**
 * Safety code (FR-CRY-11): 12 decimal digits in groups of four, derived from
 * BLAKE2b-256 of the Ed25519 public key. The owner's web app and the person's
 * Mini App compute it independently; a substituted key gives a different code.
 * Taking 64 bits modulo 10^12 has a bias below 10^-7, which is negligible here.
 */
export async function safetyCode(publicKey: Uint8Array): Promise<string> {
  const s = await sodium();
  if (publicKey.length !== s.crypto_sign_PUBLICKEYBYTES) throw new CryptoCoreError("Invalid Ed25519 public key");
  const digest = s.crypto_generichash(32, concat(utf8(SAFETY_DOMAIN), publicKey), null);
  const value = new DataView(digest.buffer, digest.byteOffset, 8).getBigUint64(0);
  const digits = (value % 10n ** 12n).toString().padStart(12, "0");
  return `${digits.slice(0, 4)} ${digits.slice(4, 8)} ${digits.slice(8)}`;
}
