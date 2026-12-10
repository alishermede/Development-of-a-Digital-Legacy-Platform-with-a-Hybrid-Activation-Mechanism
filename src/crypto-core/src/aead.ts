/**
 * AES-256-GCM through the WebCrypto API (FR-CRY-01) with a versioned format
 * and context binding (FR-CRY-13).
 *
 * Format: version (1 byte) | IV (12 bytes) | ciphertext + tag (16 bytes)
 *
 * Associated data binds the ciphertext to its purpose, object and field, so
 * that a server cannot move a ciphertext to another capsule or swap a title
 * with a content field without the decryption failing.
 */
import { concat, randomBytes, utf8 } from "./encoding.js";
import { DecryptionError, UnsupportedVersionError } from "./errors.js";

export const FORMAT_VERSION = 1;
/** Versions this client can still read. Retired versions are removed from this list. */
export const SUPPORTED_VERSIONS: readonly number[] = [1];

const IV_BYTES = 12;
const TAG_BYTES = 16;
const HEADER_BYTES = 1 + IV_BYTES;

export type Purpose = "capsule" | "capsule-key" | "account-key" | "private-key" | "key-check";

export interface AeadContext {
  purpose: Purpose;
  /** Owner ID, capsule ID or other object identifier. */
  objectId: string;
  /** Field inside the object, for example "title", "content", "file:<id>", "password", "recovery". */
  field: string;
}

function associatedData(version: number, ctx: AeadContext): Uint8Array {
  for (const part of [ctx.objectId, ctx.field]) {
    if (part.length === 0 || part.includes("\u0000")) throw new Error("Invalid AEAD context");
  }
  return concat(
    new Uint8Array([version]),
    utf8(`dl/aead/${ctx.purpose}`),
    new Uint8Array([0]),
    utf8(ctx.objectId),
    new Uint8Array([0]),
    utf8(ctx.field),
  );
}

/** Imports 32 raw bytes as a non-extractable AES-256-GCM key. */
export async function importAesKey(raw: Uint8Array): Promise<CryptoKey> {
  if (raw.length !== 32) throw new Error("AES-256 key must be 32 bytes");
  return crypto.subtle.importKey("raw", raw, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function encrypt(key: CryptoKey, plaintext: Uint8Array, ctx: AeadContext): Promise<Uint8Array> {
  const iv = randomBytes(IV_BYTES);
  const ct = new Uint8Array(
    await crypto.subtle.encrypt(
      { name: "AES-GCM", iv, additionalData: associatedData(FORMAT_VERSION, ctx), tagLength: 128 },
      key,
      plaintext,
    ),
  );
  return concat(new Uint8Array([FORMAT_VERSION]), iv, ct);
}

export async function decrypt(key: CryptoKey, ciphertext: Uint8Array, ctx: AeadContext): Promise<Uint8Array> {
  if (ciphertext.length < HEADER_BYTES + TAG_BYTES) throw new DecryptionError("Ciphertext is too short");
  const version = ciphertext[0];
  if (!SUPPORTED_VERSIONS.includes(version)) {
    throw new UnsupportedVersionError(`Unsupported ciphertext version ${version}`);
  }
  const iv = ciphertext.subarray(1, HEADER_BYTES);
  try {
    return new Uint8Array(
      await crypto.subtle.decrypt(
        { name: "AES-GCM", iv, additionalData: associatedData(version, ctx), tagLength: 128 },
        key,
        ciphertext.subarray(HEADER_BYTES),
      ),
    );
  } catch {
    throw new DecryptionError("Authentication tag check failed");
  }
}

/** Returns true if the ciphertext decrypts with the key and context; used to check a rebuilt key (FR-CRY-15). */
export async function canDecrypt(key: CryptoKey, ciphertext: Uint8Array, ctx: AeadContext): Promise<boolean> {
  try {
    await decrypt(key, ciphertext, ctx);
    return true;
  } catch (e) {
    if (e instanceof DecryptionError) return false;
    throw e;
  }
}
