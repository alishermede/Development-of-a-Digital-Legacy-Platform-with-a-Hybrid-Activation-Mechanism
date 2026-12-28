import { beforeEach, afterEach, it, expect } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  OwnerApi,
  registerOwner,
  loginOwner,
  fromBase64,
  toBase64,
  type UnlockedOwner,
} from "./owner-api";
import { CabinetApi, IncompleteSave } from "./cabinet-api";
import {
  decodeEnvelope,
  generateIdentity,
  openSealed,
  reconstructKey,
  decryptContent,
  decryptField,
  fromUtf8,
} from "../../crypto-core/src/index";

let mock: MockServer, api: OwnerApi, owner: UnlockedOwner, client: CabinetApi;
const password = "only a local test password";
beforeEach(async () => {
  mock = await new MockServer().init();
  const jar = new Map<string, string>();
  const transport: typeof fetch = async (input, init = {}) => {
    const headers = new Headers(init.headers);
    headers.set("Cookie", [...jar].map(([k, v]) => `${k}=${v}`).join("; "));
    const response = await mock.fetch(input, { ...init, headers });
    for (const cookie of response.headers.getSetCookie()) {
      const [k, ...v] = cookie.split(";")[0].split("=");
      jar.set(k, v.join("="));
    }
    return response;
  };
  api = new OwnerApi(transport, () =>
    [...jar].map(([k, v]) => `${k}=${v}`).join("; "),
  );
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  client = new CabinetApi(api, owner);
}, 15000);
afterEach(() => owner?.lock());
async function compareAll() {
  const codes = mock.fixtures();
  for (const p of mock.persons) await client.comparePerson(p, codes[p.id]);
}
it("retains the first person's comparison when a second person is compared and data refreshes", async () => {
  const codes = mock.fixtures();
  const [first, second] = mock.persons;
  await client.comparePerson(first, codes[first.id]);
  await client.load();
  await client.comparePerson(second, codes[second.id]);
  const view = await client.load();
  expect(client.isCompared(view.persons.find((p) => p.id === first.id)!)).toBe(
    true,
  );
  expect(client.isCompared(view.persons.find((p) => p.id === second.id)!)).toBe(
    true,
  );
  const reopened = new CabinetApi(api, owner);
  expect(view.persons.filter((p) => p.keyStatus === "VERIFIED")).toHaveLength(
    2,
  );
  expect(reopened.isCompared(first)).toBe(false);
});
it("invalidates only the changed person's local comparison", async () => {
  await compareAll();
  const [first, second] = mock.persons;
  second.keyStatus = "LOST";
  expect(client.isCompared(first)).toBe(true);
  expect(client.isCompared(second)).toBe(false);
});
const draft = () => ({
  title: "Private title CANARY_TITLE",
  text: "Private note CANARY_TEXT",
  files: [
    new File(["CANARY_FILE_BYTES"], "private-file-name.txt", {
      type: "text/plain",
    }),
  ],
  recipientIds: [mock.persons[0].id],
  releaseDelayDays: 3,
});

it("saves encrypted bytes atomically, reads back locally and gives actual trustee shares", async () => {
  await compareAll();
  const progress: string[] = [];
  const id = await client.create(draft(), (stage) => progress.push(stage));
  expect(progress).toEqual([
    "encrypting",
    "creating",
    "uploading",
    "committing",
  ]);
  const stored = mock.capsules.get(id);
  expect(stored.meta.keyVersion).toBe(1);
  expect(stored.meta.uploadPending).toBe(false);
  const wire = mock.calls
    .map((c) =>
      typeof c.body === "object" && c.body instanceof Uint8Array
        ? new TextDecoder().decode(c.body)
        : JSON.stringify(c.body),
    )
    .join("\n");
  for (const canary of [
    "CANARY_TITLE",
    "CANARY_TEXT",
    "CANARY_FILE_BYTES",
    "private-file-name.txt",
    password,
  ])
    expect(wire).not.toContain(canary);
  const opened = await client.open(id);
  expect(opened.bundle.text).toBe(draft().text);
  expect(opened.bundle.files[0].name).toBe("private-file-name.txt");
  expect(new TextDecoder().decode(opened.bundle.files[0].data)).toBe(
    "CANARY_FILE_BYTES",
  );
  const shares = await Promise.all(
    stored.shares.shares.map(async (s: any) => {
      const keys = mock.identities.get(s.trustedPersonId)!;
      const opened = await openSealed(
        { publicKey: keys.publicKey, secretKey: keys.privateKey },
        fromBase64(s.sealedShare),
      );
      return decodeEnvelope(opened).share;
    }),
  );
  // The same crypto core reconstructs the key from the committed trustee packages.
  const result = await reconstructKey(shares, async (key) => {
    try {
      await decryptField(
        key,
        id,
        "title",
        fromBase64(stored.meta.encryptedTitle),
      );
      return true;
    } catch {
      return false;
    }
  });
  expect(
    fromUtf8(
      await decryptField(
        result.key,
        id,
        "title",
        fromBase64(stored.meta.encryptedTitle),
      ),
    ),
  ).toBe(draft().title);
  expect((await decryptContent(result.key, id, stored.content)).text).toBe(
    draft().text,
  );
  result.key.fill(0);
  shares.forEach((s: Uint8Array) => s.fill(0));
  const writes = mock.calls.filter(
    (c) => c.method !== "GET" && c.path.startsWith("/capsules"),
  );
  expect(writes).toHaveLength(3);
  writes.forEach((c) => expect(c.headers["x-dl-csrf"]).toBeTruthy());
});

it("does not trust server VERIFIED without an owner-side code comparison", async () => {
  mock.persons.forEach((p) => (p.keyStatus = "VERIFIED"));
  await expect(client.create(draft())).rejects.toMatchObject({
    code: "KEY_NOT_COMPARED",
  });
  expect(mock.capsules.size).toBe(0);
  await expect(
    client.comparePerson(mock.persons[0], "0000 0000 0000"),
  ).rejects.toMatchObject({ code: "CODE_MISMATCH" });
});

it("does not name a recipient whom only the server calls verified", async () => {
  const codes = mock.fixtures();
  for (const p of mock.persons.slice(1))
    await client.comparePerson(p, codes[p.id]);
  mock.persons[0].keyStatus = "VERIFIED";
  await expect(client.create(draft())).rejects.toMatchObject({
    code: "KEY_NOT_COMPARED",
  });
  expect(mock.capsules.size).toBe(0);
});

it("rejects a public key replaced after comparison before sending a share", async () => {
  await compareAll();
  const replacement = await generateIdentity();
  mock.persons[1].publicKey = toBase64(replacement.publicKey);
  await expect(client.create(draft())).rejects.toMatchObject({
    code: "KEY_NOT_COMPARED",
  });
  expect(mock.capsules.size).toBe(0);
  replacement.secretKey.fill(0);
});

it("does not claim save success or auto-retry when the upload fails", async () => {
  await compareAll();
  mock.failNext = "upload";
  await expect(client.create(draft())).rejects.toBeInstanceOf(IncompleteSave);
  const stored = [...mock.capsules.values()][0];
  expect(stored.meta.keyVersion).toBe(0);
  expect(stored.shares).toBeUndefined();
  expect(
    mock.calls.filter((c) => c.path.endsWith("/content") && c.method === "PUT"),
  ).toHaveLength(1);
});

it("reconciles a successful commit whose response was lost by reading, not resending", async () => {
  await compareAll();
  mock.failNext = "commit-response";
  await expect(client.create(draft())).rejects.toBeInstanceOf(IncompleteSave);
  const workspace = await client.load();
  expect(workspace.capsules[0].keyVersion).toBe(1);
  expect(workspace.capsules[0].title).toBe(draft().title);
  expect(
    mock.calls.filter((c) => c.path.endsWith("/shares") && c.method === "PUT"),
  ).toHaveLength(1);
});

it("rejects mixed metadata/content versions and tampered ciphertext", async () => {
  await compareAll();
  const id = await client.create(draft());
  mock.wrongContentVersion = true;
  await expect(client.open(id)).rejects.toMatchObject({
    code: "VERSION_CHANGED",
  });
  mock.wrongContentVersion = false;
  const stored = mock.capsules.get(id);
  stored.content[20] ^= 1;
  await expect(client.open(id)).rejects.toThrow();
});

it("ends access after session expiration and after a local lock", async () => {
  let expired = 0;
  api.onSessionExpired = () => {
    expired++;
    owner.lock();
  };
  mock.expire();
  await expect(client.load()).rejects.toMatchObject({ status: 401 });
  expect(expired).toBeGreaterThan(0);
  await expect(
    owner.withAccountKey(async (key) => key.slice()),
  ).rejects.toThrow("ACCOUNT_LOCKED");
});

it("uses the complete bundle size, not only a per-file limit", async () => {
  await compareAll();
  const tooLarge = { ...draft(), files: [], text: "a".repeat(50_000_000) };
  await expect(client.create(tooLarge)).rejects.toThrow();
  expect(mock.capsules.size).toBe(0);
}, 15000);

it("uses the complete owner-wide verified trustee set, ignoring a per-capsule subset", async () => {
  await compareAll();
  const value = { ...draft(), trustedIds: [mock.persons[1].id] };
  const id = await client.create(value);
  expect(
    mock.capsules
      .get(id)
      .shares.shares.map((s: any) => s.trustedPersonId)
      .sort(),
  ).toEqual(
    mock.persons
      .slice(1)
      .map((p) => p.id)
      .sort(),
  );
});

it("retries an unfinished save under the same ID, whatever the first attempt left", async () => {
  await compareAll();
  for (const failure of ["upload", "commit", "commit-response"]) {
    mock.capsules.clear();
    mock.failNext = failure;
    const error = await client.create(draft()).catch((e) => e);
    expect(error).toBeInstanceOf(IncompleteSave);
    const changed = { ...draft(), text: "second version" };
    const retried = await client.create(changed, undefined, {
      capsuleId: error.capsuleId,
      unchanged: false,
    });
    expect(retried).toBe(error.capsuleId);
    expect(mock.capsules.size).toBe(1);
    expect((await client.open(retried)).bundle.text).toBe("second version");
  }
});
it("does not write again when the lost answer was a success and nothing changed", async () => {
  await compareAll();
  mock.failNext = "commit-response";
  const error = await client.create(draft()).catch((e) => e);
  const before = mock.calls.length;
  await client.create(draft(), undefined, {
    capsuleId: error.capsuleId,
    unchanged: true,
  });
  expect(mock.calls.slice(before).some((c) => c.method !== "GET")).toBe(false);
  expect(mock.capsules.size).toBe(1);
});
it("reports a refused creation as a refusal, not as an unfinished save", async () => {
  await compareAll();
  mock.activation.state = "AWAITING_CONFIRMATION";
  await expect(client.create(draft())).rejects.toMatchObject({
    code: "ACTIVATION_IN_PROGRESS",
  });
  expect(mock.capsules.size).toBe(0);
});
it("refuses a recipient who declined", async () => {
  await compareAll();
  mock.persons[0].invitation = "DECLINED";
  await expect(client.create(draft())).rejects.toMatchObject({
    code: "INVALID_PEOPLE",
  });
});
