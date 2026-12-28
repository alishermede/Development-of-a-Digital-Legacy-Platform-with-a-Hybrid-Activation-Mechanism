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

/** A sealed share from before the approved recipients travelled with it; the owner has to make new ones (FR-CRY-19). */
export class OutdatedShareError extends SharingError {}

/** The server gave a recipient or a key that the owner did not approve for this share (FR-CRY-19, T-04). */
export class RecipientNotApprovedError extends CryptoCoreError {}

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
