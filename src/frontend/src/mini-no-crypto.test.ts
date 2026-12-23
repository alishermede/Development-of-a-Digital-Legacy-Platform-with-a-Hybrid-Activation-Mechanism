import { generateKeyPairSync } from "node:crypto";
import { expect, it, vi } from "vitest";
import { MiniKeyStore, miniMessage } from "./mini-api";
import { keyFault } from "./MiniKeyCheck";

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
  // Made without libsodium: seed, then public key.
  const pair = generateKeyPairSync("ed25519");
  const part = (key: typeof pair.privateKey, name: "x" | "d") =>
    Buffer.from(key.export({ format: "jwk" })[name]!, "base64url");
  const publicKey = part(pair.publicKey, "x");
  const record = (secret: Buffer) =>
    JSON.stringify({
      version: 1,
      publicKey: publicKey.toString("base64"),
      secretKey: secret.toString("base64"),
    });
  const good = await failure(
    record(Buffer.concat([part(pair.privateKey, "d"), publicKey])),
  );
  expect(good.message).toBe("CRYPTO_UNAVAILABLE");
  expect(keyFault(good)).toBe("");
  expect(miniMessage(good)).toContain("не значит, что ключ потерян");
  // A short key is damaged on every phone.
  const short = await failure(record(Buffer.alloc(32)));
  expect(short.message).toBe("KEY_CORRUPT");
  expect(keyFault(short)).toContain("повреждён");
});
