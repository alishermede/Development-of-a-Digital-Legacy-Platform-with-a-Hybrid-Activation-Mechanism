/**
 * Capsule content container (format version 1). All text and files of a capsule
 * are packed into one plaintext container, which is encrypted as the single
 * field "content" (FR-CRY-01, FR-CRY-13). The server sees one ciphertext and
 * learns neither the number nor the names of the files.
 *
 *   version (1 byte, = 1) | u32 manifest length | manifest (UTF-8 JSON) | file bytes in manifest order
 *
 * The limit applies to the whole plaintext container; the ciphertext is 29 bytes
 * larger (version byte, 12-byte IV, 16-byte tag).
 */
import { concat, fromUtf8, utf8 } from "./encoding.js";
import { CryptoCoreError } from "./errors.js";

export const BUNDLE_VERSION = 1;
/** NFR-CAP-01: 50 MB, decimal megabytes. */
export const MAX_CAPSULE_PLAINTEXT_BYTES = 50_000_000;

export interface BundleFile {
  name: string;
  /** MIME type, for example "application/pdf". */
  type: string;
  data: Uint8Array;
}

export interface CapsuleBundle {
  text: string;
  files: BundleFile[];
}

interface Manifest {
  text: string;
  files: { name: string; type: string; size: number }[];
}

export function encodeBundle(bundle: CapsuleBundle): Uint8Array {
  const manifest: Manifest = {
    text: bundle.text,
    files: bundle.files.map((f) => ({ name: f.name, type: f.type, size: f.data.length })),
  };
  const manifestBytes = utf8(JSON.stringify(manifest));
  const length = new Uint8Array(4);
  new DataView(length.buffer).setUint32(0, manifestBytes.length);
  const out = concat(new Uint8Array([BUNDLE_VERSION]), length, manifestBytes, ...bundle.files.map((f) => f.data));
  if (out.length > MAX_CAPSULE_PLAINTEXT_BYTES) {
    throw new CryptoCoreError(`Capsule content exceeds ${MAX_CAPSULE_PLAINTEXT_BYTES} bytes`);
  }
  return out;
}

export function decodeBundle(bytes: Uint8Array): CapsuleBundle {
  if (bytes.length < 5) throw new CryptoCoreError("Content container is too short");
  if (bytes[0] !== BUNDLE_VERSION) throw new CryptoCoreError(`Unsupported content container version ${bytes[0]}`);
  const manifestLength = new DataView(bytes.buffer, bytes.byteOffset + 1, 4).getUint32(0);
  if (5 + manifestLength > bytes.length) throw new CryptoCoreError("Manifest length exceeds the container");
  let manifest: Manifest;
  try {
    manifest = JSON.parse(fromUtf8(bytes.subarray(5, 5 + manifestLength))) as Manifest;
  } catch {
    throw new CryptoCoreError("Manifest is not valid JSON");
  }
  if (typeof manifest.text !== "string" || !Array.isArray(manifest.files)) {
    throw new CryptoCoreError("Manifest has the wrong shape");
  }
  let offset = 5 + manifestLength;
  const files = manifest.files.map((f) => {
    if (!Number.isInteger(f.size) || f.size < 0 || offset + f.size > bytes.length) {
      throw new CryptoCoreError("File size exceeds the container");
    }
    const data = bytes.slice(offset, offset + f.size);
    offset += f.size;
    return { name: String(f.name), type: String(f.type), data };
  });
  if (offset !== bytes.length) throw new CryptoCoreError("Unexpected bytes after the last file");
  return { text: manifest.text, files };
}
