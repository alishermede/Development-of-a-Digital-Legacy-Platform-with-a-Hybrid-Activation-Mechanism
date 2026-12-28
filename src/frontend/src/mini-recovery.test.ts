import { expect, it } from "vitest";
import { MiniApi, MiniClient, MiniKeyStore, type MiniMe } from "./mini-api";
import { fromBase64, toBase64 } from "./owner-api";
import { generateIdentity, wipe } from "../../crypto-core/src/index";

function fixture() {
  const records = new Map<string, string>();
  const restorable = new Set<string>();
  const store = {
    async getItem(k: string) {
      return { value: records.get(k) ?? null, canRestore: restorable.has(k) };
    },
    async setItem(k: string, v: string) {
      records.set(k, v);
    },
    async deleteItem(k: string) {
      records.delete(k);
      restorable.delete(k);
    },
  };
  let profile: MiniMe = { keyStatus: "LOST", roles: [] };
  let puts = 0,
    ambiguous = false;
  const paths: string[] = [];
  const api = new MiniApi("synthetic", async (url, init = {}) => {
    const path = String(url);
    paths.push(path);
    if (path.endsWith("/me")) return Response.json(profile);
    if (path.endsWith("/key") && init.method === "PUT") {
      puts++;
      const key = JSON.parse(String(init.body)).publicKey;
      expect(records.has("mura_identity_v1_pending")).toBe(true);
      expect(fromBase64(key).length).toBe(32);
      profile = { keyStatus: "UNVERIFIED", publicKey: key, roles: [] };
      if (ambiguous) throw new Error("connection interrupted after commit");
      return Response.json(profile);
    }
    if (path.endsWith("/key/lost")) {
      profile = { keyStatus: "LOST", roles: [] };
      return new Response(null, { status: 204 });
    }
    if (path.endsWith("/decline-role"))
      return new Response(null, { status: 204 });
    throw new Error("Unexpected route");
  });
  const keys = new MiniKeyStore(store);
  return {
    records,
    restorable,
    keys,
    api,
    client: new MiniClient(api, keys),
    profile: (p: MiniMe) => (profile = p),
    ambiguous: () => (ambiguous = true),
    puts: () => puts,
    paths,
  };
}
it("persists replacement before registering only the public key", async () => {
  const f = fixture();
  await f.client.replaceLostKey();
  const key = await f.keys.read();
  expect(key).toBeDefined();
  expect(f.records.has("mura_identity_v1_pending")).toBe(false);
  expect(f.puts()).toBe(1);
  wipe(key!.secretKey);
});
it("reconciles an ambiguous replacement with the staged key without a second PUT", async () => {
  const f = fixture();
  f.ambiguous();
  await expect(f.client.replaceLostKey()).rejects.toThrow("interrupted");
  const staged = JSON.parse(
    f.records.get("mura_identity_v1_pending")!,
  ).publicKey;
  const reloaded = new MiniClient(f.api, f.keys);
  expect(await reloaded.reconcileKey(await f.api.me())).toBe(true);
  const key = await f.keys.read();
  expect(toBase64(key!.publicKey)).toBe(staged);
  expect(f.puts()).toBe(1);
  wipe(key!.secretKey);
});
it("does not replace a live key or create a staged key without LOST", async () => {
  const f = fixture();
  const key = await generateIdentity();
  f.profile({
    keyStatus: "VERIFIED",
    roles: [],
    publicKey: toBase64(key.publicKey),
  });
  await expect(f.client.replaceLostKey()).rejects.toThrow("KEY_NOT_LOST");
  expect(f.records.size).toBe(0);
  expect(f.puts()).toBe(0);
  wipe(key.secretKey);
});
it("replaces a corrupt staged key once the server has recorded the loss", async () => {
  const f = fixture();
  f.records.set("mura_identity_v1_pending", "corrupt");
  expect(await f.client.reconcileKey(await f.api.me())).toBe(false);
  expect(f.records.get("mura_identity_v1_pending")).toBe("corrupt");
  await f.client.replaceLostKey();
  expect(f.puts()).toBe(1);
  expect(f.records.has("mura_identity_v1_pending")).toBe(false);
  const key = await f.keys.read();
  expect(toBase64(key!.publicKey)).toBe((await f.api.me()).publicKey);
  wipe(key!.secretKey);
});
it("does not replace a staged key that Telegram can restore", async () => {
  const f = fixture();
  f.restorable.add("mura_identity_v1_pending");
  await expect(f.client.replaceLostKey()).rejects.toThrow(
    "KEY_RESTORE_REQUIRED",
  );
  expect(f.records.size).toBe(0);
  expect(f.puts()).toBe(0);
});
it("does not overwrite a corrupt staged replacement while the server has a key", async () => {
  const f = fixture();
  f.profile({
    keyStatus: "UNVERIFIED",
    roles: [],
    publicKey: toBase64(new Uint8Array(32)),
  });
  f.records.set("mura_identity_v1_pending", "corrupt");
  await expect(f.client.replaceLostKey()).rejects.toThrow("KEY_CORRUPT");
  expect(f.records.get("mura_identity_v1_pending")).toBe("corrupt");
  expect(f.puts()).toBe(0);
});
it("uses explicit loss and owner-scoped decline operations", async () => {
  const f = fixture();
  await f.client.reportLost();
  await f.client.declineRole("owner-id");
  expect(f.paths).toContain("/api/v1/mini/key/lost");
  expect(f.paths).toContain("/api/v1/mini/owners/owner-id/decline-role");
});
