/** Errors are typed so that callers can show a precise message without parsing text. */

export class CryptoCoreError extends Error {
  constructor(message: string) {
    super(message);
    this.name = new.target.name;
  }
}

/** Ciphertext was modified, moved to another object or field, or the key is wrong (FR-CRY-01, FR-CRY-13). */
export class DecryptionError extends CryptoCoreError {}

/** Format version is unknown or retired (FR-CRY-13). */
export class UnsupportedVersionError extends CryptoCoreError {}

/** Server supplied Argon2id parameters below the client minimum (FR-CRY-14). */
export class WeakKdfParametersError extends CryptoCoreError {}

/** Invalid k, n or share set (FR-CRY-04). */
export class SharingError extends CryptoCoreError {}

/** No combination of the available shares rebuilds a key that passes the AES-GCM check (FR-CRY-15). */
export class ReconstructionError extends CryptoCoreError {
  constructor(
    message: string,
    readonly available: number,
    readonly threshold: number,
  ) {
    super(message);
  }
}
