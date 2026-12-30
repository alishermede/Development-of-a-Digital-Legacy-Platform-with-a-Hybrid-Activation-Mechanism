/**
 * Owner key derivation (FR-CRY-02, FR-CRY-12, FR-CRY-14).
 *
 * master key = Argon2id(password, salt, params)            (libsodium crypto_pwhash)
 * encryption key     = HKDF-SHA-256(master key, info "dl/v1/owner-encryption-key")   — never leaves the browser
 * authentication key = HKDF-SHA-256(master key, info "dl/v1/owner-authentication-key") — sent to the server at login
 *
 * The two HKDF outputs are independent, so the server cannot derive the
 * encryption key from the authentication key.
 */
import { randomBytes, utf8, wipe } from "./encoding.js";
import { WeakKdfParametersError } from "./errors.js";
import { sodium } from "./sodium.js";

export interface KdfParams {
  /** Argon2id iterations (libsodium opslimit). */
  opsLimit: number;
  /** Argon2id memory in bytes (libsodium memlimit). */
  memLimitBytes: number;
}

const MiB = 1024 * 1024;

/**
 * Lowest parameters the client accepts, whatever the server sends (FR-CRY-14).
 * OWASP Password Storage Cheat Sheet minimum for Argon2id: 19 MiB, 2 iterations, parallelism 1.
 */
export const MIN_KDF_PARAMS: Readonly<KdfParams> = { opsLimit: 2, memLimitBytes: 19 * MiB };

/** Starting parameters for new accounts; final values are chosen by the device benchmark (M11). */
export const DEFAULT_KDF_PARAMS: Readonly<KdfParams> = { opsLimit: 3, memLimitBytes: 64 * MiB };

export const SALT_BYTES = 16;

export const INFO_ENCRYPTION = "dl/v1/owner-encryption-key";
export const INFO_AUTHENTICATION = "dl/v1/owner-authentication-key";

export function assertKdfParams(params: KdfParams): void {
  if (
    !Number.isInteger(params.opsLimit) ||
    !Number.isInteger(params.memLimitBytes) ||
    params.opsLimit < MIN_KDF_PARAMS.opsLimit ||
    params.memLimitBytes < MIN_KDF_PARAMS.memLimitBytes
  ) {
    throw new WeakKdfParametersError(
      `Argon2id parameters below the client minimum (${MIN_KDF_PARAMS.opsLimit} iterations, ${MIN_KDF_PARAMS.memLimitBytes / MiB} MiB)`,
    );
  }
}

export function generateSalt(): Uint8Array {
  return randomBytes(SALT_BYTES);
}

/** Raw Argon2id (version 1.3, parallelism 1) as implemented by libsodium. */
export async function argon2id(
  password: Uint8Array,
  salt: Uint8Array,
  params: KdfParams,
  outputBytes = 32,
): Promise<Uint8Array> {
  const s = await sodium();
  if (salt.length !== s.crypto_pwhash_SALTBYTES) throw new Error(`Salt must be ${s.crypto_pwhash_SALTBYTES} bytes`);
  return s.crypto_pwhash(
    outputBytes,
    password,
    salt,
    params.opsLimit,
    params.memLimitBytes,
    s.crypto_pwhash_ALG_ARGON2ID13,
  );
}

/** HKDF-SHA-256 (RFC 5869) through WebCrypto. */
export async function hkdfSha256(
  ikm: Uint8Array,
  salt: Uint8Array,
  info: Uint8Array,
  lengthBytes: number,
): Promise<Uint8Array> {
  const key = await crypto.subtle.importKey("raw", ikm, "HKDF", false, ["deriveBits"]);
  return new Uint8Array(
    await crypto.subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info }, key, lengthBytes * 8),
  );
}

export interface OwnerKeys {
  /** Wraps the account key. Non-extractable, stays in the browser. */
  encryptionKey: CryptoKey;
  /** Sent to the server for login; the server stores only a slow hash of it (FR-CRY-12). */
  authenticationKey: Uint8Array;
}

/**
 * Derives the owner's keys from the master password.
 * The password is normalised (NFKC) so that the same text typed on different devices gives the same key.
 */
export async function deriveOwnerKeys(password: string, salt: Uint8Array, params: KdfParams): Promise<OwnerKeys> {
  assertKdfParams(params);
  const passwordBytes = utf8(password.normalize("NFKC"));
  let master: Uint8Array | undefined;
  let encRaw: Uint8Array | undefined;
  let authenticationKey: Uint8Array | undefined;
  try {
    master = await argon2id(passwordBytes, salt, params);
    const empty = new Uint8Array(0);
    encRaw = await hkdfSha256(master, empty, utf8(INFO_ENCRYPTION), 32);
    authenticationKey = await hkdfSha256(master, empty, utf8(INFO_AUTHENTICATION), 32);
    const encryptionKey = await crypto.subtle.importKey("raw", encRaw, { name: "AES-GCM" }, false, [
      "encrypt",
      "decrypt",
    ]);
    const keys = { encryptionKey, authenticationKey };
    // The authentication key is returned on success; otherwise it is another temporary buffer.
    authenticationKey = undefined;
    return keys;
  } finally {
    if (master) wipe(master);
    if (encRaw) wipe(encRaw);
    if (authenticationKey) wipe(authenticationKey);
    wipe(passwordBytes);
  }
}
