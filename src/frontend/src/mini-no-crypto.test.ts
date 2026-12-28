import { expect, it, vi } from "vitest";
import { MiniApi, MiniClient, MiniKeyStore, miniMessage } from "./mini-api";
import { keyFault } from "./MiniKeyCheck";
import { toBase64 } from "./owner-api";

/** A phone where libsodium cannot start, for example without WebAssembly. */
vi.mock("../../crypto-core/src/sodium", () => ({
  sodium: () => Promise.reject(new Error("no WebAssembly")),
}));
const store = (value: string) =>
  new MiniKeyStore({
    getItem: async () => ({ value }),
    setItem: async () => {},
    deleteItem: async () => {},
  });
const failure = (value: string) =>
  store(value)
    .read()
    .then(
      () => undefined,
      (error) => error,
    );

const record = (publicKey: Uint8Array, secretKey: Uint8Array) =>
  JSON.stringify({
    version: 1,
    publicKey: toBase64(publicKey),
    secretKey: toBase64(secretKey),
  });
async function goodRecord() {
  const { sodium } = await vi.importActual<
    typeof import("../../crypto-core/src/sodium")
  >("../../crypto-core/src/sodium");
  const pair = (await sodium()).crypto_sign_keypair();
  return record(pair.publicKey, pair.privateKey);
}

it("does not call a good key damaged when the phone cannot run the cryptography", async () => {
  const good = await failure(await goodRecord());
  expect(good.message).toBe("CRYPTO_UNAVAILABLE");
  expect(keyFault(good)).toBe("");
  expect(miniMessage(good)).toContain("не значит, что ключ потерян");
  // A short key is damaged on every phone.
  const short = await failure(record(new Uint8Array(32), new Uint8Array(32)));
  expect(short.message).toBe("KEY_CORRUPT");
  expect(keyFault(short)).toContain("повреждён");
});

it("does not delete a staged key that this phone cannot check", async () => {
  const deleted = vi.fn(),
    requests: string[] = [];
  const value = await goodRecord();
  const client = new MiniClient(
    new MiniApi("synthetic", async (url, init) => {
      requests.push(init!.method + " " + url);
      return Response.json({ keyStatus: "LOST", roles: [] });
    }),
    new MiniKeyStore({
      getItem: async () => ({ value }),
      setItem: async () => {},
      deleteItem: async (key) => deleted(key),
    }),
  );
  await expect(client.replaceLostKey()).rejects.toThrow("CRYPTO_UNAVAILABLE");
  expect(deleted).not.toHaveBeenCalled();
  expect(requests).toEqual(["GET /api/v1/mini/me"]);
});
