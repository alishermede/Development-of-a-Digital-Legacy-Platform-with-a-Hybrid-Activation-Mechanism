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

/** What a trusted person signs when confirming the event (FR-CRY-16). */
export interface Confirmation {
  ownerId: string;
  trustedPersonId: string;
  /** Identifies one activation episode, so a signature cannot be reused in a later one. */
  activationId: string;
  /** ISO 8601 time of signing. */
  issuedAt: string;
  /** Hex BLAKE2b-256 digest of the re-sealed shares sent with the confirmation (see sharesDigest). */
  sharesDigest: string;
}

const CONFIRMATION_DOMAIN = "dl/v1/confirmation";

function confirmationMessage(c: Confirmation): Uint8Array {
  const fields: (keyof Confirmation)[] = ["activationId", "issuedAt", "ownerId", "sharesDigest", "trustedPersonId"];
  const canonical = JSON.stringify(fields.map((k) => [k, c[k]]));
  return concat(utf8(CONFIRMATION_DOMAIN), new Uint8Array([0]), utf8(canonical));
}

/** Digest over the re-sealed shares, in the order they are sent, each length-prefixed. */
export async function sharesDigest(sealedShares: Uint8Array[]): Promise<string> {
  const s = await sodium();
  const parts = sealedShares.flatMap((share) => {
    const len = new Uint8Array(4);
    new DataView(len.buffer).setUint32(0, share.length);
    return [len, share];
  });
  return s.to_hex(s.crypto_generichash(32, concat(utf8("dl/v1/shares"), ...parts), null));
}

export async function signConfirmation(identity: Identity, confirmation: Confirmation): Promise<Uint8Array> {
  const s = await sodium();
  return s.crypto_sign_detached(confirmationMessage(confirmation), identity.secretKey);
}

/** Used by the server (same algorithm in Java) and in tests; a confirmation without a valid signature is not counted. */
export async function verifyConfirmation(
  publicKey: Uint8Array,
  confirmation: Confirmation,
  signature: Uint8Array,
): Promise<boolean> {
  const s = await sodium();
  try {
    return s.crypto_sign_verify_detached(signature, confirmationMessage(confirmation), publicKey);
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
