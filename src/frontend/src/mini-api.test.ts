import { beforeEach, it, expect } from "vitest";
import {
  MiniApi,
  MiniClient,
  MiniKeyStore,
  miniMessage,
  type MiniMe,
  type Task,
} from "./mini-api";
import { toBase64, fromBase64 } from "./owner-api";
import {
  generateIdentity,
  generateCapsuleKey,
  splitKey,
  sealTo,
  encodeEnvelope,
  openSealed,
  encryptField,
  encryptContent,
  utf8,
  verifyConfirmation,
  verifyKeyCheck,
  wipe,
} from "../../crypto-core/src/index";
import type { SdkStorage } from "./telegram-sdk";
let memory: Map<string, string>,
  storage: SdkStorage,
  vault: MiniKeyStore,
  me: MiniMe;
let calls: Array<{ path: string; method: string; body: any; headers: Headers }>;
let route: (path: string, method: string, body: any) => Promise<Response>;
let api: MiniApi, client: MiniClient;
const ownerId = "a3073587-5d12-4b96-94c8-1bfc7ea77879";
const trustedPersonId = "24e4be0a-81ba-43ee-b34e-7bb98d1e48e0";
const activationId = "96455e76-2343-408e-bf2a-4ce179e407a8";
const capsuleId = "2ba163ad-5363-4594-8770-9644485d001e";
const recipientId = "98f06d6e-aa10-4d5f-82c6-573b7fc5ab67";
beforeEach(() => {
  memory = new Map();
  calls = [];
  storage = {
    async getItem(k) {
      return { value: memory.get(k) ?? null };
    },
    async setItem(k, v) {
      memory.set(k, v);
    },
    async deleteItem(k) {
      memory.delete(k);
    },
  };
  vault = new MiniKeyStore(storage);
  me = { keyStatus: "NONE", roles: [] };
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : path === "/invitations/token"
        ? Response.json({
            ownerName: "Test owner",
            roles: ["RECIPIENT"],
            phoneVerified: true,
            expiresAt: "2027-01-01T00:00:00Z",
          })
        : new Response(null, { status: 204 });
  api = new MiniApi("synthetic-launch-data", async (url, init = {}) => {
    const path = String(url).replace("/api/v1/mini", ""),
      method = init.method ?? "GET",
      body = init.body ? JSON.parse(String(init.body)) : undefined;
    expect(init.credentials).toBe("omit");
    expect(new Headers(init.headers).get("X-Telegram-Init-Data")).toBe(
      "synthetic-launch-data",
    );
    calls.push({ path, method, body, headers: new Headers(init.headers) });
    return route(path, method, body);
  });
  client = new MiniClient(api, vault);
});
async function registerLocal() {
  const key = await vault.create();
  me = { ...me, keyStatus: "VERIFIED", publicKey: toBase64(key.publicKey) };
  return key;
}
it("persists one identity, verifies readback and reuses it after reload", async () => {
  const key = await vault.create(),
    publicKey = toBase64(key.publicKey);
  wipe(key.secretKey);
  const restored = await new MiniKeyStore(storage).read();
  expect(toBase64(restored!.publicKey)).toBe(publicKey);
  const again = await vault.create();
  expect(toBase64(again.publicKey)).toBe(publicKey);
  expect(memory.size).toBe(1);
  wipe(restored!.secretKey);
  wipe(again.secretKey);
});
it("preserves corrupt storage and never silently creates a replacement", async () => {
  memory.set("mura_identity_v1", "bad");
  await expect(vault.create()).rejects.toThrow("KEY_CORRUPT");
  expect(memory.get("mura_identity_v1")).toBe("bad");
});
it("loads a fresh launch when native SecureStorage omits the pending-key value", async () => {
  storage.getItem = async (key) => ({
    value: memory.get(key),
    canRestore: false,
  });
  expect(await client.reconcileKey(me)).toBe(false);
  expect(await vault.read()).toBeUndefined();
  await client.accept("token", true, "ru");
  expect(memory.has("mura_identity_v1")).toBe(true);
  expect(calls.filter((call) => call.path.endsWith("/accept"))).toHaveLength(1);
  const saved = await vault.read();
  expect(saved).toBeDefined();
  if (saved) wipe(saved.secretKey);
});
it("does not replace an absent but restorable native key", async () => {
  storage.getItem = async () => ({ canRestore: true });
  await expect(vault.create()).rejects.toThrow("KEY_RESTORE_REQUIRED");
  expect(memory.size).toBe(0);
  expect(calls).toHaveLength(0);
});
it("accepts a fresh launch with empty native strings for unset keys", async () => {
  storage.getItem = async (key) => ({
    value: memory.get(key) ?? "",
    canRestore: false,
  });
  expect(await client.reconcileKey(me)).toBe(false);
  await client.accept("token", true, "ru");
  expect(calls.filter((call) => call.path.endsWith("/accept"))).toHaveLength(1);
  expect(memory.has("mura_identity_v1")).toBe(true);
});
it("does not recreate a server-registered identity when native storage is empty", async () => {
  me = {
    ...me,
    keyStatus: "VERIFIED",
    publicKey: toBase64(new Uint8Array(32)),
  };
  storage.getItem = async () => ({ value: "", canRestore: false });
  await expect(client.accept("token", true, "ru")).rejects.toThrow(
    "KEY_MISSING",
  );
  expect(memory.size).toBe(0);
  expect(calls.some((call) => call.path.endsWith("/accept"))).toBe(false);
});
it("keeps corrupt pending data with a non-secret diagnostic", async () => {
  memory.set("mura_identity_v1_pending", "not-json");
  await expect(client.reconcileKey(me)).rejects.toMatchObject({
    message: "KEY_CORRUPT",
    diagnostic: "PENDING_JSON",
  });
  expect(memory.get("mura_identity_v1_pending")).toBe("not-json");
});
it("does not accept an invitation if SecureStorage cannot confirm the key", async () => {
  storage.setItem = async () => {};
  await expect(client.accept("token", true, "ru")).rejects.toThrow(
    "STORAGE_NOT_CONFIRMED",
  );
  expect(calls.some((c) => c.path.endsWith("/accept"))).toBe(false);
});
it("requires consent and own-contact verification before key generation", async () => {
  await expect(client.accept("token", false, "ru")).rejects.toThrow(
    "CONSENT_REQUIRED",
  );
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : Response.json({ phoneVerified: false });
  await expect(client.accept("token", true, "ru")).rejects.toThrow(
    "CONTACT_REQUIRED",
  );
  expect(memory.size).toBe(0);
});
it("accepts using a durable key and sends only the public key", async () => {
  await client.accept("token", true, "ru");
  const saved = JSON.parse([...memory.values()][0]);
  const sent = calls.find((c) => c.path.endsWith("/accept"))!;
  expect(sent.body).toEqual({
    consent: true,
    language: "ru",
    publicKey: saved.publicKey,
  });
  expect(JSON.stringify(calls)).not.toContain(saved.secretKey);
});
it("retains the same stored key after a lost acceptance response", async () => {
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : path.endsWith("/accept")
        ? new Response(null, { status: 503 })
        : Response.json({ phoneVerified: true });
  await expect(client.accept("token", true, "ru")).rejects.toMatchObject({
    status: 503,
  });
  const saved = [...memory.values()][0];
  await expect(client.accept("token", true, "ru")).rejects.toMatchObject({
    status: 503,
  });
  expect([...memory.values()][0]).toBe(saved);
  expect(calls.filter((c) => c.path.endsWith("/accept"))).toHaveLength(2);
});
it("does not regenerate a registered key absent on this device", async () => {
  const remote = await generateIdentity();
  me = { ...me, keyStatus: "VERIFIED", publicKey: toBase64(remote.publicKey) };
  await expect(client.accept("token", true, "ru")).rejects.toThrow(
    "KEY_MISSING",
  );
  expect(memory.size).toBe(0);
  wipe(remote.secretKey);
});
it("rejects a different or lost registered identity", async () => {
  const local = await registerLocal(),
    other = await generateIdentity();
  me.publicKey = toBase64(other.publicKey);
  await expect(client.code()).rejects.toThrow("KEY_MISMATCH");
  me.keyStatus = "LOST";
  await expect(client.code()).rejects.toThrow("KEY_LOST");
  wipe(local.secretKey);
  wipe(other.secretKey);
});
it("proves possession by signing the actual challenge", async () => {
  const key = await registerLocal(),
    challenge = crypto.getRandomValues(new Uint8Array(32));
  let valid = false;
  route = async (path, method, body) => {
    if (path === "/me") return Response.json(me);
    if (method === "GET")
      return Response.json({
        challenge: toBase64(challenge),
        expiresAt: new Date(Date.now() + 60000).toISOString(),
      });
    valid = await verifyKeyCheck(
      key.publicKey,
      challenge,
      fromBase64(body.signature),
    );
    return new Response(null, { status: 204 });
  };
  await client.checkKey();
  expect(valid).toBe(true);
  wipe(key.secretKey);
});
it("lets the server decide challenge expiry despite phone clock skew", async () => {
  const key = await registerLocal();
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : Response.json({
          challenge: toBase64(new Uint8Array(32)),
          expiresAt: "2020-01-01T00:00:00Z",
        });
  await client.checkKey();
  expect(calls.some((c) => c.method === "POST")).toBe(true);
  wipe(key.secretKey);
});
it.each([
  ["a key of the server instead of the approved one", "RECIPIENT_NOT_APPROVED"],
  ["a share that names no recipients", "SHARE_OUTDATED"],
])("sends nothing for %s", async (_, code) => {
  const key = await registerLocal(),
    recipient = await generateIdentity(),
    server = await generateIdentity(),
    capsuleKey = generateCapsuleKey();
  const [share] = await splitKey(capsuleKey, 1, 1);
  const named = await encodeEnvelope(share, {
    capsuleId,
    keyVersion: 1,
    recipients: [{ recipientId, publicKey: recipient.publicKey }],
  });
  const outdated = code === "SHARE_OUTDATED";
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : Response.json({
          ownerId,
          trustedPersonId,
          activationId,
          blockedRecipients: [],
          capsules: [
            {
              capsuleId,
              keyVersion: 1,
              sealedShare: toBase64(
                await sealTo(key.publicKey, outdated ? share : named),
              ),
              recipients: [
                {
                  recipientId,
                  publicKey: toBase64((outdated ? recipient : server).publicKey),
                },
              ],
            },
          ],
        });
  const refused = await client.confirm(ownerId).catch((e) => e);
  expect(refused.message).toBe(code);
  expect(miniMessage(refused)).toContain("Ничего не отправлено");
  expect(calls.some((c) => c.method === "POST")).toBe(false);
});
it("confirms available pairs despite a blocked recipient and preserves signed issuedAt", async () => {
  const key = await registerLocal(),
    recipient = await generateIdentity(),
    capsuleKey = generateCapsuleKey();
  const share = (await splitKey(capsuleKey, 2, 3))[0];
  let valid = false;
  const task: Task = {
    ownerId,
    trustedPersonId,
    activationId,
    blockedRecipients: [{ capsuleId, recipientId: crypto.randomUUID() }],
    capsules: [
      {
        capsuleId,
        keyVersion: 2,
        sealedShare: toBase64(
          await sealTo(
            key.publicKey,
            await encodeEnvelope(share, {
              capsuleId,
              keyVersion: 2,
              recipients: [{ recipientId, publicKey: recipient.publicKey }],
            }),
          ),
        ),
        recipients: [{ recipientId, publicKey: toBase64(recipient.publicKey) }],
      },
    ],
  };
  route = async (path, method, body) => {
    if (path === "/me") return Response.json(me);
    if (method === "GET") return Response.json(task);
    const confirmation = {
      ownerId,
      trustedPersonId,
      activationId,
      issuedAt: body.issuedAt,
      items: body.items.map((i: any) => ({
        ...i,
        sealedShare: fromBase64(i.sealedShare),
      })),
    };
    valid = await verifyConfirmation(
      key.publicKey,
      confirmation,
      fromBase64(body.signature),
    );
    expect(Math.abs(Date.now() - Date.parse(body.issuedAt))).toBeLessThan(
      10000,
    );
    expect(
      await openSealed(recipient, fromBase64(body.items[0].sealedShare)),
    ).toEqual(share);
    expect(
      await verifyConfirmation(
        key.publicKey,
        { ...confirmation, activationId: crypto.randomUUID() },
        fromBase64(body.signature),
      ),
    ).toBe(false);
    return new Response(null, { status: 202 });
  };
  await client.confirm(ownerId);
  expect(valid).toBe(true);
  wipe(key.secretKey);
  wipe(recipient.secretKey);
  wipe(capsuleKey);
  wipe(share);
});
it("refuses an empty task even when blocked recipients are listed", async () => {
  const key = await registerLocal();
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : Response.json({
          ownerId,
          trustedPersonId,
          activationId,
          capsules: [],
          blockedRecipients: [{ capsuleId, recipientId }],
        });
  await expect(client.confirm(ownerId)).rejects.toThrow("EMPTY_TASK");
  expect(calls.some((c) => c.method === "POST")).toBe(false);
  wipe(key.secretKey);
});
let report: () => Response;
beforeEach(() => {
  report = () => Response.json({ outcome: "REQUESTED" });
});
async function recipientFixture(
  version = "1",
  tamper = false,
  badShare = false,
) {
  const key = await registerLocal(),
    capsuleKey = generateCapsuleKey(),
    shares = await splitKey(capsuleKey, 2, 3);
  const sealedShares = await Promise.all(
    shares.map((s) => sealTo(key.publicKey, s).then(toBase64)),
  );
  if (badShare) sealedShares[2] = toBase64(new Uint8Array(50));
  const encryptedTitle = toBase64(
    await encryptField(capsuleKey, capsuleId, "title", utf8("Private title")),
  );
  const content = await encryptContent(capsuleKey, capsuleId, {
    text: "Private message",
    files: [
      { name: "letter.txt", type: "text/plain", data: utf8("Private file") },
    ],
  });
  if (tamper) content[content.length - 1] ^= 1;
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : path.endsWith("/content")
        ? new Response(content, { headers: { "X-DL-Key-Version": version } })
        : path.endsWith("/invalid-shares")
          ? report()
          : Response.json({
              id: capsuleId,
              keyVersion: 1,
              encryptedTitle,
              sealedShares,
            });
  wipe(key.secretKey);
  wipe(capsuleKey);
  shares.forEach(wipe);
}
it("reconstructs and decrypts real text and files with one unopened share", async () => {
  await recipientFixture("1", false, true);
  const opened = await client.open(capsuleId);
  expect(opened.title).toBe("Private title");
  expect(opened.bundle.text).toBe("Private message");
  expect(new TextDecoder().decode(opened.bundle.files[0].data)).toBe(
    "Private file",
  );
  expect(opened.invalidShares).toBe(1);
  expect(JSON.stringify(calls)).not.toContain("Private message");
  opened.bundle.files.forEach((f) => wipe(f.data));
});
it("rejects a content version mismatch before decryption", async () => {
  await recipientFixture("2");
  await expect(client.open(capsuleId)).rejects.toThrow("VERSION_CHANGED");
});
it("rejects authenticated ciphertext tampering", async () => {
  await recipientFixture("1", true);
  expect(await failure(client.open(capsuleId))).toContain("повреждены");
});
const failure = (work: Promise<unknown>) =>
  work.then(() => "no failure", miniMessage);
const change = (edit: (keys: any) => void) => {
  const before = route;
  route = async (path, method, body) => {
    const response = await before(path, method, body);
    if (path !== "/capsules/" + capsuleId) return response;
    const keys = await response.json();
    edit(keys);
    return Response.json(keys);
  };
};
const flipped = (sealed: string) => {
  const bytes = fromBase64(sealed);
  bytes[bytes.length - 1] ^= 1;
  return toBase64(bytes);
};
it("says that a capsule was handed over for the key before the replacement", async () => {
  await recipientFixture();
  memory.clear();
  await registerLocal();
  report = () =>
    Response.json({ status: 409, code: "KEY_NOT_VERIFIED" }, { status: 409 });
  const message = await failure(client.open(capsuleId));
  expect(message).toContain("для прежнего ключа");
  expect(message).not.toContain("соединение");
  expect(calls.some((c) => c.path.endsWith("/content"))).toBe(false);
});
it.each<[string, (keys: any) => void]>([
  [
    "two of three shares are damaged",
    (keys) =>
      (keys.sealedShares = keys.sealedShares.map((s: string, i: number) =>
        i ? flipped(s) : s,
      )),
  ],
  [
    "every share is cut",
    (keys) => (keys.sealedShares = keys.sealedShares.map(() => "AAAA")),
  ],
  [
    "the title is damaged",
    (keys) => (keys.encryptedTitle = flipped(keys.encryptedTitle)),
  ],
])("does not blame the key when %s", async (_, edit) => {
  await recipientFixture();
  change(edit);
  const message = await failure(client.open(capsuleId));
  expect(message).toContain("части ключа не подошли");
  expect(message).not.toContain("прежнего");
});
it("blames the connection only when the connection failed", async () => {
  await recipientFixture();
  const before = route;
  route = async (path, method, body) => {
    if (path.endsWith("/content")) throw new TypeError("Failed to fetch");
    return before(path, method, body);
  };
  expect(await failure(client.open(capsuleId))).toContain(
    "Проверьте соединение",
  );
});
it("says that there are no shares for the present key when the task is 404", async () => {
  const key = await registerLocal();
  let answer = async () => Response.json({ status: 404 }, { status: 404 });
  route = async (path) => (path === "/me" ? Response.json(me) : answer());
  expect(await failure(client.confirm(ownerId))).toContain(
    "ни у одного получателя нет сверенного ключа, у вас нет долей для нынешнего ключа или вы больше не доверенное лицо",
  );
  answer = async () => {
    throw new TypeError("Failed to fetch");
  };
  expect(await failure(client.confirm(ownerId))).toContain(
    "Проверьте соединение",
  );
  wipe(key.secretKey);
});
it("says the same when the task is gone at the moment of the confirmation", async () => {
  route = async () => Response.json({ status: 404 }, { status: 404 });
  const confirmation = { activationId, issuedAt: "", items: [], signature: "" };
  expect(await failure(api.submit(ownerId, confirmation))).toContain(
    "ни у одного получателя нет сверенного ключа",
  );
});
it.each<[string, () => Promise<unknown>]>([
  ["a withdrawal", () => api.withdraw(ownerId, activationId)],
  ["the keys of a capsule", () => client.open(capsuleId)],
  ["an invitation", () => api.invitation("gone")],
])("does not blame the connection for a 404 of %s", async (_, work) => {
  const key = await registerLocal();
  route = async (path) =>
    path === "/me"
      ? Response.json(me)
      : Response.json({ status: 404 }, { status: 404 });
  expect(await failure(work())).toContain("Сервер не нашёл этих данных");
  wipe(key.secretKey);
});
it("locks the transport after 401 without retrying requests", async () => {
  let expired = 0;
  api.onExpired = () => expired++;
  route = async () => new Response(null, { status: 401 });
  await expect(api.me()).rejects.toMatchObject({ status: 401 });
  await expect(api.me()).rejects.toThrow("SESSION_EXPIRED");
  expect(calls).toHaveLength(1);
  expect(expired).toBe(1);
});
it("refuses an ordinary browser with no initData", async () => {
  const browser = new MiniApi("", async () => {
    throw Error("must not fetch");
  });
  await expect(browser.me()).rejects.toThrow("OPEN_IN_TELEGRAM");
});
