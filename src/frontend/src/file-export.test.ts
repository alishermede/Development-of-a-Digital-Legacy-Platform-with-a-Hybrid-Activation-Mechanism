import { expect, it, vi } from "vitest";
import { openFileExport, prepareFileExport, takeExportFragment } from "./file-export";
import { MiniApi } from "./mini-api";

const file = { name: "../письмо.txt", type: "text/plain", data: new TextEncoder().encode("Русский / Қазақша / \u0000\u00ff") };
const token = "A".repeat(43);
const ticket = () => ({ token, expiresAt: new Date(Date.now() + 300000).toISOString() });

it("carries only the non-secret UI language outside the private fragment", async () => {
  const prepared = await prepareFileExport(file, async () => ticket(), "https://stand.example", "kk-KZ");
  const url = new URL(prepared.url);
  expect(url.search).toBe("?lang=kk");
  const replaceState = vi.fn();
  takeExportFragment(url, { replaceState });
  expect(replaceState).toHaveBeenCalledWith(null, "", "/save-file.html?lang=kk");
});

it("hands off only an encrypted selected file, removes URL secrets, preserves bytes and wipes the export key", async () => {
  let ciphertext!: Uint8Array;
  const prepared = await prepareFileExport(file, async (bytes) => {
    ciphertext = bytes.slice(); return ticket();
  }, "https://stand.example");
  const url = new URL(prepared.url);
  expect(url.pathname).toBe("/save-file.html");
  expect(url.search).toBe("");
  expect(prepared.url).not.toContain(file.name);
  const replaceState = vi.fn();
  const link = takeExportFragment(url, { replaceState });
  expect(replaceState).toHaveBeenCalledWith(null, "", "/save-file.html");
  const transport = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    expect(input).toBe("/api/v1/mini/file-exports/" + token);
    expect(init?.credentials).toBe("omit");
    expect(JSON.stringify(init)).not.toContain(new URLSearchParams(url.hash.slice(1)).get("key"));
    return new Response(ciphertext);
  });
  const opened = await openFileExport(link, transport as typeof fetch);
  expect(opened.name).toBe(".._письмо.txt");
  expect(new Uint8Array(await opened.arrayBuffer())).toEqual(file.data);
  expect(file.data.some((byte) => byte !== 0)).toBe(true);
  expect(link.key.every((byte) => byte === 0)).toBe(true);
  expect(transport).toHaveBeenCalledTimes(1);
});

it("clears malformed fragments too, before any network request", () => {
  const replaceState = vi.fn();
  expect(() => takeExportFragment({ hash: "#key=bad", pathname: "/save-file.html", search: "" }, { replaceState }))
    .toThrow("INVALID_EXPORT_LINK");
  expect(replaceState).toHaveBeenCalledWith(null, "", "/save-file.html");
});

it("wipes the key on expiry or a failed download", async () => {
  const prepared = await prepareFileExport(file, async () => ticket(), "https://stand.example");
  const link = takeExportFragment(new URL(prepared.url), { replaceState() {} });
  await expect(openFileExport(link, async () => new Response(null, { status: 404 }))).rejects.toThrow("EXPORT_EXPIRED");
  expect(link.key.every((byte) => byte === 0)).toBe(true);
});

it("does not pass initData or user cookies to the browser; only the encrypted upload is authenticated", async () => {
  const transport = vi.fn(async (_url: RequestInfo | URL, init?: RequestInit) => {
    expect(init?.method).toBe("POST");
    expect(init?.credentials).toBe("omit");
    expect(new Headers(init?.headers).get("X-Telegram-Init-Data")).toBe("opaque credential");
    expect(new Headers(init?.headers).get("Content-Type")).toBe("application/octet-stream");
    expect(init?.body).toBeInstanceOf(Blob);
    return Response.json(ticket());
  });
  const api = new MiniApi("opaque credential", transport as typeof fetch);
  const prepared = await prepareFileExport(file, (bytes) => api.exportFile(bytes), "https://stand.example");
  expect(prepared.url).not.toContain("opaque");
  expect(transport).toHaveBeenCalledTimes(1);
});
