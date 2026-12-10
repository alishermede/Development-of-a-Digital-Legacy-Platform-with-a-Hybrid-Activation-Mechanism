/**
 * Owner key hierarchy (FR-CRY-02, FR-CRY-03, FR-CRY-09).
 *
 *   master password ──Argon2id+HKDF──► encryption key ─┐
 *                                                      ├─ wraps ─► account key ─ wraps ─► owner private key
 *   recovery key ─────────HKDF───────► recovery key  ──┘                       └ wraps ─► capsule keys
 *
 * The account key is random. Changing the password re-wraps only the account key.
 * The recovery key is generated in the browser and never sent to the server (T-27).
 */
import { decrypt, encrypt, importAesKey } from "./aead.js";
import { fromBase32, randomBytes, toBase32, utf8, wipe } from "./encoding.js";
import { hkdfSha256 } from "./kdf.js";

export const ACCOUNT_KEY_BYTES = 32;
export const RECOVERY_KEY_BYTES = 32;
export const INFO_RECOVERY = "dl/v1/recovery-wrapping-key";
export const INFO_RECOVERY_AUTH = "dl/v1/recovery-authentication-key";

export function generateAccountKey(): Uint8Array {
  return randomBytes(ACCOUNT_KEY_BYTES);
}

/** Encrypts the account key with the key derived from the master password. */
export function wrapAccountKeyWithPassword(accountKey: Uint8Array, encryptionKey: CryptoKey, ownerId: string) {
  return encrypt(encryptionKey, accountKey, { purpose: "account-key", objectId: ownerId, field: "password" });
}

export function unwrapAccountKeyWithPassword(wrapped: Uint8Array, encryptionKey: CryptoKey, ownerId: string) {
  return decrypt(encryptionKey, wrapped, { purpose: "account-key", objectId: ownerId, field: "password" });
}

/** A recovery key: 32 random bytes shown once to the owner as base32 in groups of four characters. */
export interface RecoveryKey {
  bytes: Uint8Array;
  /** For example "ABCD-EFGH-…" (52 characters in 13 groups). */
  display: string;
}

export function generateRecoveryKey(): RecoveryKey {
  const bytes = randomBytes(RECOVERY_KEY_BYTES);
  return { bytes, display: formatRecoveryKey(bytes) };
}

export function formatRecoveryKey(bytes: Uint8Array): string {
  return toBase32(bytes).match(/.{1,4}/g)!.join("-");
}

/** Accepts the printed form with any case, spaces or dashes. */
export function parseRecoveryKey(display: string): Uint8Array {
  const bytes = fromBase32(display);
  if (bytes.length !== RECOVERY_KEY_BYTES) throw new Error("Recovery key has the wrong length");
  return bytes;
}

/** The recovery key has full entropy, so HKDF is enough; no Argon2id is needed. */
async function recoveryWrappingKey(recoveryKey: Uint8Array): Promise<CryptoKey> {
  const raw = await hkdfSha256(recoveryKey, new Uint8Array(0), utf8(INFO_RECOVERY), 32);
  try {
    return await importAesKey(raw);
  } finally {
    wipe(raw);
  }
}

/**
 * Proves possession of the recovery key to the server during recovery (FR-CRY-09).
 * Independent of the wrapping key, so the server cannot derive one from the other.
 * The server stores only a slow hash of it.
 */
export async function deriveRecoveryAuthKey(recoveryKey: Uint8Array): Promise<Uint8Array> {
  if (recoveryKey.length !== RECOVERY_KEY_BYTES) throw new Error("Recovery key must be 32 bytes");
  return hkdfSha256(recoveryKey, new Uint8Array(0), utf8(INFO_RECOVERY_AUTH), 32);
}

export async function wrapAccountKeyWithRecovery(accountKey: Uint8Array, recoveryKey: Uint8Array, ownerId: string) {
  return encrypt(await recoveryWrappingKey(recoveryKey), accountKey, {
    purpose: "account-key",
    objectId: ownerId,
    field: "recovery",
  });
}

export async function unwrapAccountKeyWithRecovery(wrapped: Uint8Array, recoveryKey: Uint8Array, ownerId: string) {
  return decrypt(await recoveryWrappingKey(recoveryKey), wrapped, {
    purpose: "account-key",
    objectId: ownerId,
    field: "recovery",
  });
}

/** Encrypts the owner's Ed25519 secret key with the account key (FR-CRY-03). */
export async function wrapPrivateKey(secretKey: Uint8Array, accountKey: Uint8Array, ownerId: string) {
  return encrypt(await importAesKey(accountKey), secretKey, {
    purpose: "private-key",
    objectId: ownerId,
    field: "ed25519",
  });
}

export async function unwrapPrivateKey(wrapped: Uint8Array, accountKey: Uint8Array, ownerId: string) {
  return decrypt(await importAesKey(accountKey), wrapped, {
    purpose: "private-key",
    objectId: ownerId,
    field: "ed25519",
  });
}
