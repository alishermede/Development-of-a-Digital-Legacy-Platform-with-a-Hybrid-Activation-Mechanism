import { expect, it, vi } from "vitest";
import { MiniKeyStore, miniMessage } from "./mini-api";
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

it("does not call a good key damaged when the phone cannot run the cryptography", async () => {
  const { sodium } = await vi.importActual<
    typeof import("../../crypto-core/src/sodium")
  >("../../crypto-core/src/sodium");
  const pair = (await sodium()).crypto_sign_keypair();
  const record = (secret: Uint8Array) =>
    JSON.stringify({
      version: 1,
      publicKey: toBase64(pair.publicKey),
      secretKey: toBase64(secret),
    });
  const good = await failure(record(pair.privateKey));
  expect(good.message).toBe("CRYPTO_UNAVAILABLE");
  expect(keyFault(good)).toBe("");
  expect(miniMessage(good)).toContain("не значит, что ключ потерян");
  // A short key is damaged on every phone.
  const short = await failure(record(new Uint8Array(32)));
  expect(short.message).toBe("KEY_CORRUPT");
  expect(keyFault(short)).toContain("повреждён");
});
