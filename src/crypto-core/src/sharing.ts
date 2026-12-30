/**
 * Splitting and rebuilding the capsule key (FR-CRY-04, FR-CRY-07, FR-CRY-15).
 *
 * k ≥ 2: Shamir's Secret Sharing over GF(2^8) from `shamir-secret-sharing` (audited by Cure53 and Zellic).
 * k = 1: no splitting; every trusted person receives a copy of the key.
 *
 * Share package: version (1) | scheme (1) | k (1) | n (1) | share bytes
 *
 * The library does not check the rebuilt secret: corrupted shares silently give
 * a wrong value. Rebuilt keys are therefore checked with an AES-GCM ciphertext,
 * and other k-subsets are tried when the check fails (threat T-18).
 */
import { combine, split } from "shamir-secret-sharing";
import { concat, constantTimeEqual, wipe } from "./encoding.js";
import { ReconstructionError, SharingError } from "./errors.js";

export const SHARE_FORMAT_VERSION = 1;
export const MAX_TRUSTED_PERSONS = 5;

export enum Scheme {
  Copy = 0,
  Shamir = 1,
}

export interface SharePackage {
  version: number;
  scheme: Scheme;
  k: number;
  n: number;
  data: Uint8Array;
}

export function assertThreshold(k: number, n: number): void {
  if (!Number.isInteger(k) || !Number.isInteger(n) || k < 1 || n < 1 || k > n || n > MAX_TRUSTED_PERSONS) {
    throw new SharingError(`Require 1 <= k <= n <= ${MAX_TRUSTED_PERSONS}, got k=${k}, n=${n}`);
  }
}

export function encodeShare(p: SharePackage): Uint8Array {
  return concat(new Uint8Array([p.version, p.scheme, p.k, p.n]), p.data);
}

export function decodeShare(bytes: Uint8Array): SharePackage {
  if (bytes.length < 5) throw new SharingError("Share is too short");
  const [version, scheme, k, n] = bytes;
  if (version !== SHARE_FORMAT_VERSION) throw new SharingError(`Unsupported share version ${version}`);
  if (scheme !== Scheme.Copy && scheme !== Scheme.Shamir) throw new SharingError(`Unknown scheme ${scheme}`);
  assertThreshold(k, n);
  if ((scheme === Scheme.Copy) !== (k === 1)) throw new SharingError("Scheme does not match the threshold");
  return { version, scheme, k, n, data: bytes.subarray(4) };
}

/** Splits a 32-byte capsule key into n encoded share packages with threshold k. */
export async function splitKey(key: Uint8Array, k: number, n: number): Promise<Uint8Array[]> {
  assertThreshold(k, n);
  if (key.length !== 32) throw new SharingError("Capsule key must be 32 bytes");
  if (k === 1) {
    return Array.from({ length: n }, () =>
      encodeShare({ version: SHARE_FORMAT_VERSION, scheme: Scheme.Copy, k, n, data: key }),
    );
  }
  const shares = await split(key, n, k);
  try {
    return shares.map((data) => encodeShare({ version: SHARE_FORMAT_VERSION, scheme: Scheme.Shamir, k, n, data }));
  } finally {
    shares.forEach(wipe);
  }
}

/** Checks a borrowed candidate buffer, normally by decrypting a known ciphertext. It is cleared after use. */
export type KeyCheck = (candidate: Uint8Array) => Promise<boolean>;

export interface Reconstruction {
  key: Uint8Array;
  /** Indices (in the input array) of the shares used for the key that passed the check. */
  used: number[];
  /** Indices of shares shown to be invalid (FR-CRY-15). Shares that could not be tested are in neither list. */
  invalid: number[];
}

function* combinations(count: number, size: number, start = 0, prefix: number[] = []): Generator<number[]> {
  if (prefix.length === size) {
    yield prefix;
    return;
  }
  for (let i = start; i <= count - (size - prefix.length); i++) yield* combinations(count, size, i + 1, [...prefix, i]);
}

/**
 * Rebuilds the capsule key from the available share packages and verifies it.
 * Tries k-subsets in a fixed order until one passes the check, then tests each
 * remaining share against the verified key to identify invalid ones.
 * Temporary combine outputs are cleared; input shares and the returned key belong to the caller.
 */
export async function reconstructKey(encoded: Uint8Array[], check: KeyCheck): Promise<Reconstruction> {
  if (encoded.length === 0) throw new ReconstructionError("No shares available", 0, 0);
  const packages = encoded.map(decodeShare);
  const { k, n, scheme } = packages[0];
  if (packages.some((p) => p.k !== k || p.n !== n || p.scheme !== scheme)) {
    throw new SharingError("Shares belong to different splits");
  }

  if (scheme === Scheme.Copy) {
    const invalid: number[] = [];
    for (let i = 0; i < packages.length; i++) {
      if (packages[i].data.length === 32 && (await check(packages[i].data))) {
        const key = packages[i].data.slice();
        for (let j = i + 1; j < packages.length; j++) {
          if (!constantTimeEqual(packages[j].data, key)) invalid.push(j);
        }
        return { key, used: [i], invalid };
      }
      invalid.push(i);
    }
    throw new ReconstructionError("No copy of the key passes the check", packages.length, k);
  }

  if (packages.length < k) {
    throw new ReconstructionError(`Need ${k} shares, have ${packages.length}`, packages.length, k);
  }

  for (const subset of combinations(packages.length, k)) {
    let candidate: Uint8Array;
    try {
      candidate = await combine(subset.map((i) => packages[i].data));
    } catch {
      continue; // duplicate or malformed shares in this subset
    }
    try {
      if (candidate.length !== 32 || !(await check(candidate))) continue;

      const invalid: number[] = [];
      for (let j = 0; j < packages.length; j++) {
        if (subset.includes(j)) continue;
        let probe: Uint8Array | undefined;
        try {
          probe = await combine([...subset.slice(1).map((i) => packages[i].data), packages[j].data]);
          if (!constantTimeEqual(probe, candidate)) invalid.push(j);
        } catch {
          invalid.push(j);
        } finally {
          if (probe) wipe(probe);
        }
      }
      // Only the returned copy belongs to the caller; all combine outputs stay temporary.
      return { key: candidate.slice(), used: subset, invalid };
    } finally {
      wipe(candidate);
    }
  }
  throw new ReconstructionError(
    `No ${k} of the ${packages.length} available shares rebuild a valid key`,
    packages.length,
    k,
  );
}
