import {
  generateCapsuleKey, encryptField, decryptField, encodeBundle, decodeBundle, wipe,
  type CapsuleBundle,
} from "../../crypto-core/src/index";
import { fromBase64, toBase64 } from "./owner-api";
import { downloadName } from "./file-transfer";

export type ExportTicket = { token: string; expiresAt: string };
export type PreparedExport = ExportTicket & { url: string };
const tokenPattern = /^[A-Za-z0-9_-]{43}$/;
const idPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const base64url = (bytes: Uint8Array) => toBase64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

/** A fresh key for this selected file only. Neither capsule nor device keys leave the Mini App. */
export async function prepareFileExport(
  file: CapsuleBundle["files"][number],
  upload: (ciphertext: Uint8Array) => Promise<ExportTicket>,
  origin: string,
  language = "ru",
): Promise<PreparedExport> {
  const key = generateCapsuleKey();
  const id = crypto.randomUUID();
  const plain = encodeBundle({ text: "", files: [{ ...file, name: downloadName(file.name) }] });
  try {
    const ciphertext = await encryptField(key, id, "download", plain);
    wipe(plain);
    const ticket = await upload(ciphertext);
    if (!tokenPattern.test(ticket.token) || !Number.isFinite(Date.parse(ticket.expiresAt)))
      throw new Error("INVALID_EXPORT_TICKET");
    const url = new URL("/save-file.html", origin);
    if (language.startsWith("kk")) url.searchParams.set("lang", "kk");
    if (url.protocol !== "https:" && url.hostname !== "127.0.0.1" && url.hostname !== "localhost")
      throw new Error("HTTPS_REQUIRED");
    url.hash = new URLSearchParams({ token: ticket.token, id, key: base64url(key) }).toString();
    return { ...ticket, url: url.href };
  } finally {
    wipe(plain);
    wipe(key);
  }
}

/** Call synchronously on page startup, before any request. The fragment never reaches HTTP. */
export function takeExportFragment(location: Pick<Location, "hash" | "pathname" | "search">,
  history: Pick<History, "replaceState">) {
  const fragment = location.hash;
  history.replaceState(null, "", location.pathname + location.search);
  const params = new URLSearchParams(fragment.slice(1));
  const token = params.get("token") ?? "";
  const id = params.get("id") ?? "";
  const encodedKey = params.get("key") ?? "";
  if (!tokenPattern.test(token) || !tokenPattern.test(encodedKey) || !idPattern.test(id))
    throw new Error("INVALID_EXPORT_LINK");
  const key = fromBase64(encodedKey.replace(/-/g, "+").replace(/_/g, "/") + "=");
  if (key.length !== 32) throw new Error("INVALID_EXPORT_LINK");
  return { token, id, key };
}

export async function openFileExport(
  link: { token: string; id: string; key: Uint8Array },
  transport: typeof fetch = fetch,
): Promise<File> {
  let plain: Uint8Array | undefined;
  try {
    const response = await transport("/api/v1/mini/file-exports/" + encodeURIComponent(link.token), {
      credentials: "omit", cache: "no-store", redirect: "error",
      headers: { Accept: "application/octet-stream" }, signal: AbortSignal.timeout(300000),
    });
    if (!response.ok) throw new Error(response.status === 404 ? "EXPORT_EXPIRED" : "EXPORT_DOWNLOAD_FAILED");
    plain = await decryptField(link.key, link.id, "download", new Uint8Array(await response.arrayBuffer()));
    const bundle = decodeBundle(plain);
    if (bundle.files.length !== 1 || bundle.text) throw new Error("INVALID_EXPORT_CONTENT");
    const file = bundle.files[0];
    // File copies the data before the decrypted container is wiped. Never render file HTML.
    return new File([file.data], downloadName(file.name), { type: "application/octet-stream" });
  } finally {
    wipe(link.key);
    if (plain) wipe(plain);
  }
}
