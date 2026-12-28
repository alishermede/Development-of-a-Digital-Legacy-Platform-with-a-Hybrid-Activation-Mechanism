import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  cancelActivation,
  fromBase64,
  loginOwner,
  registerOwner,
  toBase64,
  type OwnerApi,
  type UnlockedOwner,
} from "./owner-api";
import { CabinetApi, splitToken, type Person } from "./cabinet-api";
import { currentNote, processKey } from "./process-note";
import {
  KeyUpdater,
  mountKeyUpdater,
  planKeyUpdate,
  stoppedBySystem,
  type KeySnapshot,
  type KeyUpdateState,
} from "./key-update";
import { keyUpdateText } from "./key-update-messages";
import { SplitMemory } from "./split-memory";
import { testBrowser, testStorage } from "./test-client";
import {
  decryptContent,
  decodeEnvelope,
  decryptField,
  fromUtf8,
  generateIdentity,
  openSealed,
  openShares,
  reconstructKey,
  reseal,
} from "../../crypto-core/src/index";

const email = "owner@example.test";
const password = "only a local test password";
const text = "Private note CANARY_TEXT";
let mock: MockServer,
  browser: ReturnType<typeof testBrowser>,
  api: OwnerApi,
  owner: UnlockedOwner,
  client: CabinetApi,
  updater: KeyUpdater,
  phases: KeyUpdateState[],
  storage: ReturnType<typeof testStorage>;

beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  api = browser.tab();
  await registerOwner(api, email, password);
  owner = await loginOwner(api, email, password);
  mock.owners.get(email).telegramLinked = true;
  storage = testStorage();
  client = openCabinet();
  await compareAll();
  useUpdater(client);
}, 15000);
afterEach(async () => {
  browser.hook = undefined;
  await updater.dispose();
  owner.lock();
});

/** The cabinet after an unlock in this browser: same storage, nothing in memory. */
const openCabinet = (from = api, kept = storage) =>
  new CabinetApi(from, owner, new SplitMemory(owner.session.ownerId, kept));
async function unlockAgain(kept = storage) {
  await updater.dispose();
  client = openCabinet(api, kept);
  useUpdater(client);
}
function useUpdater(value: CabinetApi) {
  phases = [];
  updater = new KeyUpdater(value, owner);
  const own = updater;
  own.subscribe(() => {
    if (phases.at(-1) !== own.getState()) phases.push(own.getState());
  });
}
async function compareAll(target = client) {
  const codes = mock.fixtures();
  for (const p of mock.persons)
    if (p.publicKey && !target.isCompared(p))
      await target.comparePerson(p, codes[p.id]);
}
const create = (title: string) =>
  client.create({
    title,
    text: `${text} ${title}`,
    files: [new File(["CANARY_FILE"], "private.txt")],
    recipientIds: [mock.persons[0].id],
    releaseDelayDays: 0,
  });
const finished = (u = updater) =>
  new Promise<void>((resolve) => {
    if (!u.isRunning()) return resolve();
    const stop = u.subscribe(() => {
      if (!u.isRunning()) {
        stop();
        resolve();
      }
    });
  });
/** One load of the page and whatever the cabinet does with it. */
async function refresh() {
  updater.consider(await client.load());
  await finished();
}
const arm = () => api.request("/activation/arm", "POST", undefined, true);
async function cancelled() {
  await arm();
  mock.moveTo("WAITING_PERIOD");
  await cancelActivation(api, owner, password);
}
const writes = (since = 0) =>
  mock.calls
    .slice(since)
    .filter((c) => c.method !== "GET")
    .map((c) => `${c.method} ${c.path.replace(/[0-9a-f-]{36}/, "*")}`);
const versions = () =>
  [...mock.capsules.values()].map((c: any) => c.meta.keyVersion);
/** The owner invites a trusted person in this session, and the person accepts with a new key. */
async function addTrustee(name: string) {
  mock.owners.get(email).name = "Алия";
  const { personId } = await client.invite({
    name,
    phone: `+7701${String(++phones).padStart(7, "0")}`,
    roles: ["TRUSTED_PERSON"],
  });
  mock.acceptAll();
  return mock.persons.find((p) => p.id === personId);
}
let phones = 0;
const identityOf = (id: string) => {
  const keys = mock.identities.get(id)!;
  return { publicKey: keys.publicKey, secretKey: keys.privateKey };
};
/** What k trusted persons and a recipient can do with one share set and one ciphertext. */
async function openWith(set: any, count: number, title: string, id: string) {
  const shares = await Promise.all(
    set.shares.slice(0, count).map(async (s: any) => {
      const opened = await openSealed(
        identityOf(s.trustedPersonId),
        fromBase64(s.sealedShare),
      );
      return decodeEnvelope(opened).share;
    }),
  );
  const { key } = await reconstructKey(shares, (candidate) =>
    decryptField(candidate, id, "title", fromBase64(title)).then(
      () => true,
      () => false,
    ),
  );
  return key;
}

describe("rotation after a cancelled activation", () => {
  it("gives every capsule a new key that the old shares do not open", async () => {
    const ids = [await create("A"), await create("B"), await create("C")];
    await cancelled();
    const before = ids.map((id) => ({ ...mock.capsules.get(id) }));
    const start = mock.calls.length;
    await refresh();
    expect(updater.getState()).toEqual({
      phase: "done",
      updated: 3,
      mode: "rotate",
      rearmed: false,
      split: { k: 2, names: ["Доверенное лицо 1", "Доверенное лицо 2"] },
    });
    expect(
      phases.filter((p) => p.phase === "running").map((p: any) => p.current),
    ).toEqual([1, 2, 3]);
    expect(writes(start)).toEqual(
      ids.flatMap(() => ["PUT /capsules/*/content", "PUT /capsules/*/shares"]),
    );
    const { activation } = await client.load();
    expect(activation).toMatchObject({
      state: "ACTIVE",
      rekeyRequired: false,
      readinessIssues: [],
    });
    for (const [i, id] of ids.entries()) {
      const now = mock.capsules.get(id);
      const old = before[i];
      expect(now.meta.keyVersion).toBe(2);
      expect(now.shares.uploadId).toBeTruthy();
      expect(now.meta.ownerWrappedKey).not.toBe(old.meta.ownerWrappedKey);
      // k new shares open the new version.
      const key = await openWith(now.shares, 2, now.meta.encryptedTitle, id);
      expect((await decryptContent(key, id, now.content)).text).toContain(text);
      expect(
        fromUtf8(
          await decryptField(
            key,
            id,
            "title",
            fromBase64(now.meta.encryptedTitle),
          ),
        ),
      ).toBe(["A", "B", "C"][i]);
      // The old shares still give the old key, and that key does not open the new version.
      const oldKey = await openWith(old.shares, 2, old.meta.encryptedTitle, id);
      await expect(decryptContent(oldKey, id, now.content)).rejects.toThrow();
      await expect(
        openWith(old.shares, 2, now.meta.encryptedTitle, id),
      ).rejects.toThrow();
      const opened = await client.open(id);
      expect(new TextDecoder().decode(opened.bundle.files[0].data)).toBe(
        "CANARY_FILE",
      );
    }
  }, 30000);

  it("sends no plaintext and no key", async () => {
    const id = await create("CANARY_TITLE");
    await cancelled();
    await refresh();
    const wire = mock.calls
      .map((c) =>
        c.body instanceof Uint8Array
          ? new TextDecoder().decode(c.body)
          : JSON.stringify(c.body),
      )
      .join("\n");
    const now = mock.capsules.get(id);
    const key = await openWith(now.shares, 2, now.meta.encryptedTitle, id);
    for (const secret of ["CANARY", "private.txt", toBase64(key), password])
      expect(wire).not.toContain(secret);
  }, 30000);

  it("resumes after a failure without repeating what is done, and only on request", async () => {
    const ids = [await create("A"), await create("B"), await create("C")];
    await cancelled();
    let commits = 0;
    browser.hook = (path, method, when) => {
      if (when === "before" && method === "PUT" && path.endsWith("/shares"))
        if (++commits === 2) return new Response("", { status: 503 });
    };
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "failed",
      reason: "server",
      updated: 1,
      total: 3,
    });
    expect(versions()).toEqual([2, 1, 1]);
    // The capsule that failed still opens with its old version.
    expect((await client.open(ids[1])).bundle.text).toContain(text);
    const start = mock.calls.length;
    await refresh();
    await refresh();
    expect(writes(start)).toEqual([]);
    expect(updater.getState().phase).toBe("failed");
    updater.retry();
    await finished();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 2 });
    expect(versions()).toEqual([2, 2, 2]);
    expect((await client.load()).activation.readinessIssues).toEqual([]);
  }, 30000);

  it("starts with the capsules without a new key after an interrupted run and a new unlock", async () => {
    await create("A");
    await create("B");
    await cancelled();
    let uploads = 0;
    browser.hook = (path, method, when) => {
      if (when === "before" && method === "PUT" && path.endsWith("/content"))
        if (++uploads === 2) throw new TypeError("offline");
    };
    await refresh();
    expect(updater.getState()).toMatchObject({ reason: "connection" });
    browser.hook = undefined;
    await unlockAgain();
    await compareAll();
    await refresh();
    // Only the second one: the requirement is over before the first would be rotated again.
    expect(versions()).toEqual([2, 2]);
    expect((await client.load()).activation.readinessIssues).toEqual([]);
  }, 30000);

  it("reads the state after a lost answer to the commit and does not repeat it", async () => {
    await create("A");
    await create("B");
    await cancelled();
    let commits = 0;
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "PUT" && path.endsWith("/shares"))
        if (++commits === 1) throw new DOMException("t", "TimeoutError");
    };
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 2 });
    expect(commits).toBe(2);
    expect(versions()).toEqual([2, 2]);
  }, 30000);

  it("goes on with the other capsules when one does not decrypt", async () => {
    const bad = await create("Повреждённая");
    await create("B");
    await cancelled();
    mock.capsules.get(bad).content[40] ^= 1;
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "failed",
      reason: "capsule",
      updated: 1,
      total: 2,
      capsules: ["Повреждённая"],
    });
    expect(versions()).toEqual([1, 2]);
  }, 30000);

  it("ends cleanly when two tabs rotate at the same time", async () => {
    const ids = [await create("A"), await create("B")];
    await cancelled();
    const otherApi = browser.tab();
    const other = openCabinet(otherApi);
    await compareAll(other);
    const second = new KeyUpdater(other, owner);
    const snapshot = await client.load();
    updater.consider(snapshot);
    second.consider(snapshot);
    await Promise.all([finished(), finished(second)]);
    // A tab that lost a race may ask for a retry, never more.
    for (const u of [updater, second])
      expect(["done", "idle", "failed"]).toContain(u.getState().phase);
    if ((await client.load()).activation.rekeyRequired) {
      updater.retry();
      await finished();
    }
    const now = await client.load();
    expect(now.activation.rekeyRequired).toBe(false);
    expect(now.capsules.every((c) => c.sharesReady)).toBe(true);
    for (const id of ids) {
      expect((await client.open(id)).bundle.text).toContain(text);
      const c = mock.capsules.get(id);
      await openWith(c.shares, 2, c.meta.encryptedTitle, id);
    }
    await second.dispose();
  }, 30000);
});

describe("new shares after a change of trusted persons or k", () => {
  it("splits the current key again without an upload", async () => {
    const id = await create("A");
    const old = { ...mock.capsules.get(id) };
    const start = mock.calls.length;
    const third = await addTrustee("Доверенное лицо 3");
    await compareAll();
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "done",
      updated: 1,
      mode: "resplit",
    });
    expect(writes(start)).toEqual([
      "POST /persons",
      "POST /persons/*/verify-key",
      "PUT /capsules/*/shares",
    ]);
    const now = mock.capsules.get(id);
    expect(now.meta).toMatchObject({
      keyVersion: 1,
      ownerWrappedKey: old.meta.ownerWrappedKey,
      encryptedTitle: old.meta.encryptedTitle,
    });
    expect(now.shares).toMatchObject({ k: 2, n: 3, scheme: "shamir" });
    expect(now.shares.uploadId).toBeUndefined();
    expect(now.shares.shares.at(-1).trustedPersonId).toBe(third.id);
    const pair = { shares: now.shares.shares.slice(1) };
    await openWith(pair, 2, now.meta.encryptedTitle, id);
  }, 30000);

  it("uses the copy scheme for k = 1 and leaves an unfinished first save alone", async () => {
    await create("A");
    mock.failNext = "upload";
    await create("Черновик").catch(() => {});
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    await refresh();
    const [first, draft] = [...mock.capsules.values()];
    expect(first.shares).toMatchObject({ k: 1, n: 2, scheme: "copy" });
    expect(draft.meta.keyVersion).toBe(0);
    expect(draft.shares).toBeUndefined();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
  }, 30000);

  it.each<[string, () => Promise<unknown>]>([
    [
      "set",
      async () => {
        const { settings } = await client.load();
        await client.updateSettings({ ...settings, k: 1 });
      },
    ],
    [
      "approved",
      async () => {
        mock.settings.k = 1;
        const { persons } = await client.load();
        client.approveSplit(splitToken(persons, 1));
      },
    ],
  ])(
    "asks again about a lower k that was %s before an update with the other k",
    async (_, choose) => {
      await create("A");
      await addTrustee("Новый");
      await compareAll();
      await choose();
      const shown = await client.load();
      // Only the update reads the other k, the page does not.
      mock.settings.k = 2;
      updater.consider(shown);
      await finished();
      expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
      expect([...mock.capsules.values()][0].shares.k).toBe(2);
      mock.settings.k = 1;
      const now = await client.load();
      expect(client.isApproved(now.persons, 1)).toBe(false);
    },
    30000,
  );

  it("gives no share to a person without a VERIFIED key and is not blocked by them", async () => {
    await create("A");
    const { settings } = await client.load();
    const waiting = await addTrustee("Ещё не сверен");
    await client.updateSettings({ ...settings, k: 1 });
    await refresh();
    const [c] = [...mock.capsules.values()];
    expect(updater.getState().phase).toBe("done");
    expect(c.shares.shares.map((s: any) => s.trustedPersonId)).not.toContain(
      waiting.id,
    );
  }, 30000);
});

describe("the recipients inside the shares (FR-CRY-19)", () => {
  /** What the Mini Apps of the trusted persons do with the keys that the server gives them. */
  const resealFor = (id: string, recipientId: string, publicKey: Uint8Array) => {
    const { meta, shares } = mock.capsules.get(id);
    return Promise.all(
      shares.shares.map(async (s: any) => {
        const [sealed] = await reseal(
          identityOf(s.trustedPersonId),
          fromBase64(s.sealedShare),
          {
            capsuleId: id,
            keyVersion: meta.keyVersion,
            recipients: [{ recipientId, publicKey }],
          },
        );
        return sealed;
      }),
    );
  };
  async function newKeyOf(person: any) {
    const { publicKey, secretKey } = await generateIdentity();
    mock.identities.set(person.id, { publicKey, privateKey: secretKey });
    person.publicKey = toBase64(publicKey);
    person.keyStatus = "UNVERIFIED";
    return { publicKey, secretKey };
  }

  it("lets trusted persons seal to the compared key of a recipient and to no other", async () => {
    const id = await create("A");
    const [recipient] = mock.persons;
    const resealed = await resealFor(
      id,
      recipient.id,
      identityOf(recipient.id).publicKey,
    );
    const title = fromBase64(mock.capsules.get(id).meta.encryptedTitle);
    await openShares(identityOf(recipient.id), resealed, id, title);
    const server = await generateIdentity();
    await expect(
      resealFor(id, recipient.id, server.publicKey),
    ).rejects.toThrow("did not approve");
  }, 30000);

  it("makes new shares without an upload after the owner compared a recipient's new key", async () => {
    const id = await create("A");
    const [recipient] = mock.persons;
    const { publicKey } = await newKeyOf(recipient);
    const start = mock.calls.length;
    await compareAll();
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "done",
      updated: 1,
      mode: "resplit",
    });
    expect(writes(start)).toEqual([
      "POST /persons/*/verify-key",
      "PUT /capsules/*/shares",
    ]);
    await resealFor(id, recipient.id, publicKey);
  }, 30000);

  it("asks for the code of a recipient before it makes new shares after a new unlock", async () => {
    await create("A");
    await addTrustee("Доверенное лицо 3");
    await compareAll();
    await unlockAgain();
    const codes = mock.fixtures();
    for (const p of mock.persons.slice(1))
      await client.comparePerson(p, codes[p.id]);
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "waiting",
      reason: "compare",
      people: [{ name: "Получатель 1" }],
    });
    await client.comparePerson(mock.persons[0], codes[mock.persons[0].id]);
    await refresh();
    updater.approve((updater.getState() as any).split?.token);
    await finished();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
  }, 30000);

  it("does not ask for a recipient of no capsule that needs new shares", async () => {
    await create("A");
    mock.owners.get(email).name = "Алия";
    await client.invite({
      name: "Получатель 2",
      phone: "+77010009999",
      roles: ["RECIPIENT"],
    });
    mock.acceptAll();
    await compareAll();
    await addTrustee("Доверенное лицо 3");
    await compareAll();
    await unlockAgain();
    const codes = mock.fixtures();
    for (const p of mock.persons)
      if (p.name !== "Получатель 2") await client.comparePerson(p, codes[p.id]);
    await refresh();
    expect((updater.getState() as any).people ?? []).toEqual([]);
  }, 30000);

  it("saves a capsule for a recipient who has no key yet and names them later", async () => {
    mock.owners.get(email).name = "Алия";
    const { personId } = await client.invite({
      name: "Получатель 2",
      phone: "+77010009998",
      roles: ["RECIPIENT"],
    });
    const id = await client.create({
      title: "A",
      text,
      files: [],
      recipientIds: [personId],
      releaseDelayDays: 0,
    });
    expect(mock.capsules.get(id).shares.recipients).toEqual([]);
    mock.acceptAll();
    await compareAll();
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "resplit" });
    await resealFor(id, personId, identityOf(personId).publicKey);
  }, 30000);
});

describe("comparison of safety codes", () => {
  it("does nothing until every share holder is compared, then goes on by itself", async () => {
    await create("A");
    await cancelled();
    await unlockAgain();
    const all = mock.fixtures();
    await client.comparePerson(mock.persons[0], all[mock.persons[0].id]);
    const start = mock.calls.length;
    await refresh();
    const state = updater.getState();
    expect(state).toMatchObject({ phase: "waiting", reason: "compare" });
    expect((state as any).people.map((p: Person) => p.name)).toEqual([
      "Доверенное лицо 1",
      "Доверенное лицо 2",
    ]);
    expect(keyUpdateText(state)!.text).toContain("Доверенное лицо 1");
    const codes = mock.fixtures();
    await client.comparePerson(mock.persons[1], codes[mock.persons[1].id]);
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "waiting",
      people: [{ name: "Доверенное лицо 2" }],
    });
    expect(writes(start)).toEqual(["POST /persons/*/verify-key"]);
    await client.comparePerson(mock.persons[2], codes[mock.persons[2].id]);
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
  }, 30000);

  it("seals nothing to a key that was replaced during the upload", async () => {
    await create("A");
    await cancelled();
    const replacement = await generateIdentity();
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "PUT" && path.endsWith("/content"))
        mock.persons[1].publicKey = toBase64(replacement.publicKey);
    };
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "waiting",
      reason: "compare",
      people: [{ name: "Доверенное лицо 1" }],
    });
    expect(writes().filter((w) => w.endsWith("/shares"))).toHaveLength(1);
    expect(versions()).toEqual([1]);
  }, 30000);
});

describe("one run at a time", () => {
  it("ignores refreshes and blocks other writes, but not reading, during the run", async () => {
    const id = await create("A");
    await cancelled();
    let blocked: unknown, reopened: unknown;
    browser.hook = async (path, method, when) => {
      if (when !== "before" || method !== "PUT" || !path.endsWith("/content"))
        return;
      const seen = await client.load();
      updater.consider(seen);
      updater.retry();
      blocked = await client.checkIn().catch((e) => e);
      reopened = (await client.open(id)).bundle.text;
    };
    await refresh();
    expect(blocked).toMatchObject({ code: "KEY_UPDATE_RUNNING" });
    expect(reopened).toContain(text);
    expect(writes().filter((w) => w === "PUT /capsules/*/shares")).toHaveLength(
      2,
    );
    expect(versions()).toEqual([2]);
    // The block ends with the run.
    await client.checkIn();
  }, 30000);

  it("sends nothing after a lock during the run", async () => {
    await create("A");
    await create("B");
    await cancelled();
    const start = mock.calls.length;
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "PUT" && path.endsWith("/content"))
        owner.lock();
    };
    await refresh();
    expect(writes(start)).toEqual(["PUT /capsules/*/content"]);
    expect(mock.calls.at(-1)!.path).toMatch(/\/content$/);
    expect(versions()).toEqual([1, 1]);
    expect(api.keyUpdateRunning).toBe(false);
  }, 30000);

  it("does not commit shares when the lock comes while they are sealed", async () => {
    await create("A");
    await cancelled();
    const start = mock.calls.length;
    const original = client.trusteesForShares.bind(client);
    client.trusteesForShares = (persons, k) => {
      const trustees = original(persons, k);
      owner.lock();
      return trustees;
    };
    await refresh();
    expect(writes(start)).toEqual(["PUT /capsules/*/content"]);
  }, 30000);

  it("stops for an account deletion and can be continued by the owner", async () => {
    await create("A");
    await cancelled();
    let stopped: Promise<void> | undefined;
    browser.hook = (path, method, when) => {
      if (when === "before" && method === "GET" && path.endsWith("/content"))
        stopped ??= updater.stop();
    };
    await refresh();
    await stopped;
    expect(updater.getState()).toMatchObject({
      phase: "failed",
      reason: "stopped",
    });
    expect(versions()).toEqual([1]);
    updater.retry();
    await finished();
    expect(versions()).toEqual([2]);
  }, 30000);
});

describe("starting the checks again", () => {
  const armCalls = () => writes().filter((w) => w === "POST /activation/arm");
  /** Adds a third person, then removes two: one of them is replaced later. */
  async function stopBySystem() {
    await arm();
    await client.deletePerson(mock.persons[2].id);
    expect(mock.activation.state).toBe("NOT_ARMED");
  }
  it("arms when the system had stopped the checks and nothing is missing", async () => {
    await create("A");
    await stopBySystem();
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "waiting",
      reason: "not-enough",
    });
    await addTrustee("Новое доверенное лицо");
    await compareAll();
    await refresh();
    expect(updater.getState()).toMatchObject({ updated: 1, rearmed: true });
    expect(keyUpdateText(updater.getState())!.title).toBe(
      "Ключи капсул обновлены, проверки связи снова включены",
    );
    expect(mock.activation.state).toBe("ACTIVE");
    expect(armCalls()).toHaveLength(2);
  }, 30000);

  it("never arms for the first time", async () => {
    await create("A");
    await addTrustee("Доверенное лицо 3");
    await compareAll();
    await refresh();
    await refresh();
    expect((await client.load()).activation.readinessIssues).toEqual([]);
    expect(updater.getState()).toMatchObject({ phase: "done", rearmed: false });
    expect(mock.activation.state).toBe("NOT_ARMED");
    expect(armCalls()).toHaveLength(0);
  }, 30000);

  it("does not arm while another condition is missing, and arms once it is met", async () => {
    await create("A");
    await stopBySystem();
    await addTrustee("Новое доверенное лицо");
    await compareAll();
    mock.owners.get(email).telegramLinked = false;
    await refresh();
    expect(updater.getState()).toMatchObject({ updated: 1, rearmed: false });
    expect(armCalls()).toHaveLength(1);
    mock.owners.get(email).telegramLinked = true;
    await refresh();
    expect(updater.getState().phase).toBe("offer-arm");
    updater.armAgain();
    await finished();
    expect(mock.activation.state).toBe("ACTIVE");
  }, 30000);

  it("offers the start instead of starting when this run updated nothing", async () => {
    // The owner stopped the checks on purpose with a high k, and only later lowers it.
    await create("A");
    await arm();
    const { settings } = await client.load();
    mock.settings.k = 3;
    mock.trustChanged();
    mock.settings.k = settings.k;
    await refresh();
    await refresh();
    expect(updater.getState()).toEqual({ phase: "offer-arm" });
    expect(mock.activation.state).toBe("NOT_ARMED");
    expect(armCalls()).toHaveLength(1);
    updater.armAgain();
    await finished();
    expect(updater.getState()).toMatchObject({ phase: "done", rearmed: true });
    expect(mock.activation.state).toBe("ACTIVE");
  }, 30000);

  it("offers the start again after NOT_READY, when nothing is missing any more", async () => {
    await create("A");
    await stopBySystem();
    await addTrustee("Новое доверенное лицо");
    await compareAll();
    browser.hook = (path, method, when) => {
      if (when === "before" && path === "/activation/arm")
        return Response.json({ code: "NOT_READY" }, { status: 409 });
    };
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", rearmed: false });
    browser.hook = undefined;
    await refresh();
    expect(updater.getState().phase).toBe("offer-arm");
  }, 30000);

  it("settles a lost answer to the start by reading the state", async () => {
    await create("A");
    await stopBySystem();
    await addTrustee("Новое доверенное лицо");
    await compareAll();
    mock.failNext = "arm-response";
    await refresh();
    expect(updater.getState()).toMatchObject({ rearmed: true });
    expect(armCalls()).toHaveLength(2);
  }, 30000);

  it("reads the last transition only", () => {
    const at = "2026-12-22T00:00:00Z";
    const stop = { at, type: "STATE_CHANGED", from: "ACTIVE", to: "NOT_ARMED" };
    const start = { ...stop, from: "NOT_ARMED", to: "ACTIVE" };
    expect(stoppedBySystem([])).toBe(false);
    expect(stoppedBySystem([{ at, type: "NOTICE_SENT" }, stop, start])).toBe(
      true,
    );
    expect(stoppedBySystem([start, stop])).toBe(false);
  });
});

const revoked = async (
  old: any,
  personIndex: number,
  id: string,
): Promise<void> => {
  // Everything the removed person could have kept: with k = 1 the share is the whole key.
  const share = old.shares.shares.find(
    (x: any) => x.trustedPersonId === removedId(old, personIndex),
  );
  const now = mock.capsules.get(id);
  await expect(
    openWith({ shares: [share] }, 1, now.meta.encryptedTitle, id),
  ).rejects.toThrow();
};
const removedId = (old: any, index: number) =>
  old.shares.shares[index].trustedPersonId;

describe("a new key instead of new shares (FR-CRY-08)", () => {
  async function withK1() {
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    return create("A");
  }
  it("rotates after a removal, so the old share opens nothing new", async () => {
    const id = await withK1();
    const old = { ...mock.capsules.get(id) };
    await client.load();
    await client.deletePerson(removedId(old, 1));
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "rotate" });
    expect(versions()).toEqual([2]);
    await revoked(old, 1, id);
    expect((await client.open(id)).bundle.text).toContain(text);
  }, 30000);

  it("makes a new key when a holder leaves between the plan and the new shares", async () => {
    const id = await withK1();
    const old = { ...mock.capsules.get(id) };
    const gone = removedId(old, 1);
    await addTrustee("Доверенное лицо 3");
    await compareAll();
    const loaded = await client.load();
    // A third holder needs only new shares, until the second one leaves.
    let reads = 0;
    browser.hook = (path, method, when) => {
      if (path === "/persons" && method === "GET" && when === "before") reads++;
      if (reads === 2)
        mock.persons.splice(
          0,
          mock.persons.length,
          ...mock.persons.filter((p) => p.id !== gone),
        );
    };
    updater.consider(loaded);
    await finished();
    expect(versions()).toEqual([2]);
    await revoked(old, 1, id);
  }, 30000);

  it("rotates when k is higher and when a holder has another key", async () => {
    const id = await withK1();
    const old = { ...mock.capsules.get(id) };
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 2 });
    await refresh();
    expect(versions()).toEqual([2]);
    await revoked(old, 0, id);

    const identity = await generateIdentity();
    mock.persons[1].publicKey = toBase64(identity.publicKey);
    await compareAll();
    await refresh();
    updater.approve((updater.getState() as any).split.token);
    await finished();
    expect(versions()).toEqual([3]);
  }, 30000);

  it("rotates when this browser does not remember the shares", async () => {
    await create("A");
    await unlockAgain(testStorage());
    await compareAll();
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    await refresh();
    expect(updater.getState()).toMatchObject({ reason: "compare", people: [] });
    updater.approve((updater.getState() as any).split.token);
    await finished();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "rotate" });
    expect(versions()).toEqual([2]);
  }, 30000);

  it("rotates when another device stored other shares meanwhile", async () => {
    await create("A");
    // The other device adds a person and re-splits; this browser knows only the first shares.
    const here = client;
    const elsewhere = testStorage();
    elsewhere.values = new Map(storage.values);
    elsewhere.getItem = (key) => elsewhere.values.get(key) ?? null;
    elsewhere.setItem = (key, v) => void elsewhere.values.set(key, v);
    await unlockAgain(elsewhere);
    const third = await addTrustee("Доверенное лицо 3");
    await compareAll();
    await refresh();
    expect(versions()).toEqual([1]);
    const [c] = [...mock.capsules.values()];
    expect(c.shares.n).toBe(3);

    await updater.dispose();
    client = here;
    useUpdater(client);
    await client.load();
    await client.deletePerson(third.id);
    await refresh();
    expect(versions()).toEqual([2]);
  }, 30000);

  it("records the holders that were sealed, also when one is removed while the state is read", async () => {
    const id = await withK1();
    // The owner adds a person: the present holders stay, so new shares are enough.
    const third = await addTrustee("Доверенное лицо 3");
    await compareAll();
    const otherTab = browser.tab();
    let committed = false;
    browser.hook = async (path, method, when) => {
      if (when === "after" && method === "PUT" && path.endsWith("/shares"))
        committed = true;
      if (!committed || when !== "before" || path !== "/persons") return;
      committed = false;
      // The capsules were already answered with sharesReady.
      await new Promise((done) => setTimeout(done, 20));
      await otherTab.request(`/persons/${third.id}`, "DELETE", undefined, true);
    };
    await refresh();
    browser.hook = undefined;
    const old = { ...mock.capsules.get(id) };
    expect(old.shares.n).toBe(3);
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "rotate" });
    await revoked(old, 2, id);
  }, 30000);

  it("rotates a capsule that failed before, although another one was saved meanwhile", async () => {
    const id = await withK1();
    const old = { ...mock.capsules.get(id) };
    await client.load();
    await client.deletePerson(removedId(old, 1));
    mock.failNext = "upload";
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "failed" });
    await create("B");
    updater.retry();
    await finished();
    expect(versions()).toEqual([2, 1]);
    await revoked(old, 1, id);
  }, 30000);
});

describe("the owner approves who can open the capsules", () => {
  const sealed = (since: number) =>
    writes(since).filter((w) => w.startsWith("PUT /capsules"));
  const waitingSplit = () => {
    const state = updater.getState();
    return state.phase === "waiting" && state.reason === "compare"
      ? (state.split as any)
      : undefined;
  };

  it("does not hand the key to a compared recipient whom only the server calls trusted", async () => {
    const id = await create("A");
    await unlockAgain();
    await compareAll();
    // The dishonest answers of the review: k = 1, the recipient as a trusted person.
    mock.settings.k = 1;
    mock.persons[0].roles = ["RECIPIENT", "TRUSTED_PERSON"];
    const start = mock.calls.length;
    await refresh();
    expect(sealed(start)).toEqual([]);
    expect(updater.getState()).toMatchObject({
      phase: "waiting",
      reason: "compare",
      people: [],
      split: {
        k: 1,
        names: ["Получатель 1", "Доверенное лицо 1", "Доверенное лицо 2"],
      },
    });
    expect(keyUpdateText(updater.getState())!.text).toContain(
      "1 из 3: Получатель 1, Доверенное лицо 1, Доверенное лицо 2",
    );
    // Refreshes and "Повторить" are not an approval.
    await refresh();
    updater.retry();
    await finished();
    expect(sealed(start)).toEqual([]);
    updater.approve(waitingSplit().token);
    await finished();
    expect(mock.capsules.get(id).shares).toMatchObject({ k: 1, n: 3 });
  }, 30000);

  it.each([
    ["a lower k", () => (mock.settings.k = 1)],
    [
      "a new holder",
      () => (mock.persons[0].roles = ["RECIPIENT", "TRUSTED_PERSON"]),
    ],
  ])(
    "asks for %s alone",
    async (_, change) => {
      await create("A");
      change();
      const start = mock.calls.length;
      await refresh();
      expect(waitingSplit()).toBeTruthy();
      expect(sealed(start)).toEqual([]);
    },
    30000,
  );

  it("does not take another setting of the owner for a decision about k", async () => {
    await create("A");
    mock.settings.k = 1;
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, waitingPeriodDays: 9 });
    await refresh();
    expect(waitingSplit()).toMatchObject({ k: 1 });
  }, 30000);

  it("does not take a new link's answer for a role of somebody else", async () => {
    await create("A");
    await client.load();
    const [recipient] = mock.persons;
    browser.hook = (path, method, when) => {
      if (when === "before" && path === "/persons" && method === "POST")
        return Response.json({ personId: recipient.id, botLink: "x" });
    };
    await client.invite({
      name: recipient.name,
      phone: "+77010000999",
      roles: ["TRUSTED_PERSON"],
    });
    browser.hook = undefined;
    recipient.roles = ["RECIPIENT", "TRUSTED_PERSON"];
    await refresh();
    expect(waitingSplit()).toBeTruthy();
  }, 30000);

  it("does not ask for the owner's own changes of k and roles in this session", async () => {
    await create("A");
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    await client.updatePerson(mock.persons[0].id, {
      roles: ["RECIPIENT", "TRUSTED_PERSON"],
    });
    await refresh();
    expect(updater.getState()).toMatchObject({
      phase: "done",
      split: { k: 1, names: { length: 3 } },
    });
    expect(keyUpdateText(updater.getState())!.text).toContain(
      "1 из 3: Получатель 1",
    );
    // Approved now, so another unlock does not ask either.
    await unlockAgain();
    await compareAll();
    await client.load();
    await client.deletePerson(mock.persons[2].id);
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "rotate" });
  }, 30000);

  it("asks when the server shows another name for the person whom the owner made trusted", async () => {
    await create("A");
    await client.load();
    await client.updatePerson(mock.persons[0].id, {
      roles: ["RECIPIENT", "TRUSTED_PERSON"],
    });
    mock.persons[0].name = "Кто-то другой";
    const start = mock.calls.length;
    await refresh();
    expect(waitingSplit()).toMatchObject({ names: { length: 3 } });
    expect(sealed(start)).toEqual([]);
  }, 30000);

  it("keeps asking after an answer to an older question", async () => {
    await create("A");
    await cancelled();
    await unlockAgain(testStorage());
    await refresh();
    const { token } = waitingSplit();
    mock.settings.k = 1;
    await refresh();
    updater.approve(token);
    expect(waitingSplit()).toMatchObject({ k: 1 });
  }, 30000);

  it("asks together with the codes when nothing is remembered, in any order", async () => {
    await create("A");
    await cancelled();
    await unlockAgain(testStorage());
    await refresh();
    const state = updater.getState();
    expect(state).toMatchObject({ people: { length: 3 }, split: { k: 2 } });
    const { text: shown } = keyUpdateText(state)!;
    expect(shown).toContain("2 из 2: Доверенное лицо 1, Доверенное лицо 2");
    updater.approve(waitingSplit().token);
    expect(waitingSplit()).toBeUndefined();
    await refresh();
    expect(updater.getState()).toMatchObject({ people: { length: 3 } });
    expect(waitingSplit()).toBeUndefined();
    await compareAll();
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
  }, 30000);

  it.each([
    [
      "removed",
      () => client.deletePerson(mock.persons[2].id),
      (p: Person) => mock.persons.push(p),
    ],
    [
      "without the role",
      () => client.updatePerson(mock.persons[2].id, { roles: ["RECIPIENT"] }),
      (p: Person) => (p.roles = ["TRUSTED_PERSON"]),
    ],
  ])(
    "asks when the server ignores that a person was %s",
    async (_, remove, restore) => {
      const { settings } = await client.load();
      await client.updateSettings({ ...settings, k: 1 });
      await create("A");
      await client.load();
      const [, , person] = mock.persons;
      await remove();
      restore(person);
      const start = mock.calls.length;
      await refresh();
      expect(waitingSplit()).toMatchObject({ k: 1, names: { length: 2 } });
      expect(sealed(start)).toEqual([]);
    },
    30000,
  );

  it("keeps the approval when the removal was refused", async () => {
    await create("A");
    await client.load();
    browser.hook = (path, method, when) => {
      if (when === "before" && method === "DELETE")
        return Response.json(
          { status: 409, code: "RECIPIENT_IN_USE" },
          { status: 409 },
        );
    };
    await client.deletePerson(mock.persons[2].id).catch(() => {});
    expect(client.memory.approved()!.holders).toHaveLength(2);
  }, 30000);

  it("approves only what the notice showed", async () => {
    await create("A");
    mock.settings.k = 1;
    await refresh();
    const { token } = waitingSplit();
    mock.persons[0].roles = ["RECIPIENT", "TRUSTED_PERSON"];
    const start = mock.calls.length;
    updater.approve(token);
    await finished();
    expect(sealed(start)).toEqual([]);
    expect(waitingSplit()).toMatchObject({ names: { length: 3 } });
  }, 30000);

  it("checks k and the holders again right before the split", async () => {
    await create("A");
    await cancelled();
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "PUT" && path.endsWith("/content"))
        mock.settings.k = 1;
    };
    await refresh();
    expect(writes().filter((w) => w.endsWith("/shares"))).toHaveLength(1);
    expect(waitingSplit()).toMatchObject({ k: 1 });
  }, 30000);

  it("does not save a capsule for other holders than the form showed", async () => {
    const { persons } = await client.load();
    const form = {
      title: "A",
      text,
      files: [],
      recipientIds: [persons[0].id],
      releaseDelayDays: 0,
      split: splitToken(persons, 2),
    };
    mock.settings.k = 1;
    mock.settingsSaved = true;
    await expect(client.create(form)).rejects.toMatchObject({
      code: "SPLIT_CHANGED",
    });
    expect(mock.capsules.size).toBe(0);
    await client.create({ ...form, split: splitToken(persons, 1) });
  }, 30000);

  it("remembers the shares of a save whose answer was lost", async () => {
    const { persons } = await client.load();
    const form = {
      title: "A",
      text,
      files: [],
      recipientIds: [persons[0].id],
      releaseDelayDays: 0,
      split: splitToken(persons, 2),
    };
    mock.failNext = "commit-response";
    const error = await client.create(form).catch((e) => e);
    const kept = () => new SplitMemory(owner.session.ownerId, storage);
    expect(kept().approved()).toBeUndefined();
    const id = await client.create(form, undefined, {
      capsuleId: error.capsuleId,
      unchanged: true,
    });
    expect(kept().approved()?.k).toBe(2);
    expect(kept().sharesOf(id, mock.capsules.get(id).meta)?.k).toBe(2);
  }, 30000);

  it("keeps no name, title, password or key in the storage, and nothing after the account", async () => {
    const id = await create("CANARY_TITLE");
    await cancelled();
    await refresh();
    const kept = [...storage.values.values()].join();
    const now = mock.capsules.get(id);
    const key = await openWith(now.shares, 2, now.meta.encryptedTitle, id);
    expect(kept).toContain(mock.persons[1].publicKey);
    for (const secret of [
      "CANARY",
      "Доверенное",
      password,
      toBase64(key),
      now.meta.ownerWrappedKey,
      email,
    ])
      expect(kept).not.toContain(secret);
    new SplitMemory(owner.session.ownerId, storage).clear();
    expect(storage.values.size).toBe(0);
  }, 30000);

  it("works without a storage and with a damaged record", async () => {
    const broken = {
      getItem: () => "null",
      setItem: () => {
        throw new DOMException("full", "QuotaExceededError");
      },
      removeItem: () => {},
    };
    const memory = new SplitMemory("o", broken);
    expect(memory.approved()).toBeUndefined();
    memory.approve({ k: 2, holders: [["p", "k"]] });
    expect(memory.approved()).toEqual({ k: 2, holders: [["p", "k"]] });
    storage.setItem(
      `mura-key-shares:${owner.session.ownerId}`,
      '{"approved":{"k":1}}',
    );
    expect(client.memory.approved()).toBeUndefined();
  });
});

describe("one capsule that cannot be updated", () => {
  it("is named with the consequence, and the others are not rotated again", async () => {
    const bad = await create("Повреждённая");
    await create("B");
    await create("C");
    await cancelled();
    mock.capsules.get(bad).content[40] ^= 1;
    await refresh();
    const { text: shown } = keyUpdateText(updater.getState())!;
    expect(shown).toContain("Не обновлена: Повреждённая.");
    expect(shown).toContain("передача не начнётся");
    expect(shown).toContain("на другом устройстве");
    expect(shown).toContain("удалите эту капсулу");
    for (let i = 0; i < 2; i++) {
      await unlockAgain();
      await compareAll();
      await refresh();
      expect(updater.getState()).toMatchObject({ total: 1, updated: 0 });
      expect(versions()).toEqual([1, 2, 2]);
    }
    // Deleting it ends the requirement and the notice.
    await client.remove(bad);
    await refresh();
    expect(updater.getState().phase).toBe("idle");
    expect((await client.load()).activation.rekeyRequired).toBe(false);
  }, 30000);

  it("rotates everything again after the next cancellation", async () => {
    await create("A");
    await cancelled();
    await refresh();
    mock.moveTo("WAITING_PERIOD");
    await cancelActivation(api, owner, password);
    await unlockAgain();
    await compareAll();
    await refresh();
    expect(versions()).toEqual([3]);
  }, 30000);
});

describe("the new version is checked before the commit", () => {
  it("keeps the old version when the new wrapped key does not open", async () => {
    const id = await create("A");
    await cancelled();
    const original = owner.withAccountKey.bind(owner);
    let calls = 0;
    // Uses of the account key in this run: the old key is unwrapped, then the new one is wrapped.
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "GET" && path.endsWith("/content"))
        owner.withAccountKey = (work) =>
          ++calls === 2 ? work(new Uint8Array(32)) : original(work);
    };
    await refresh();
    owner.withAccountKey = original;
    browser.hook = undefined;
    expect(updater.getState()).toMatchObject({
      phase: "failed",
      reason: "capsule",
    });
    expect(versions()).toEqual([1]);
    expect((await client.open(id)).bundle.text).toContain(text);
  }, 30000);
});

describe("an unfinished upload of a saved capsule", () => {
  it("is replaced when it blocks the start of the checks", async () => {
    const id = await create("A");
    await api.raw(
      `/capsules/${id}/content`,
      "PUT",
      new Blob([new Uint8Array(40)]),
      true,
      { "X-DL-Key-Version": "2" },
    );
    expect((await client.load()).activation.readinessIssues).toEqual([
      { code: "UPLOAD_PENDING", capsuleId: id },
    ]);
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", mode: "rotate" });
    expect((await client.load()).activation.readinessIssues).toEqual([]);
    expect((await client.open(id)).bundle.text).toContain(text);
  }, 30000);
});

describe("results of an earlier state", () => {
  it("go away with the next state and with the close button", async () => {
    await create("A");
    await cancelled();
    await refresh();
    await refresh();
    expect(updater.getState().phase).toBe("done");
    mock.moveTo("CHECK_IN_PENDING");
    await refresh();
    expect(updater.getState().phase).toBe("idle");
    const process = processKey({ state: "ACTIVE", rekeyRequired: false });
    const note = { text: "Проверки запущены.", process };
    expect(currentNote(note, process)).toBe(note);
    for (const state of ["WAITING_PERIOD", "CHECK_IN_PENDING"] as const)
      expect(
        currentNote(note, processKey({ state, rekeyRequired: false })),
      ).toBeUndefined();
    // "Передача отменена, нужны новые ключи" ends with the update, in the same state.
    expect(
      currentNote(
        { ...note, process: "ACTIVE true" },
        processKey({ state: "ACTIVE", rekeyRequired: false }),
      ),
    ).toBeUndefined();
  }, 30000);
  it("can be closed", async () => {
    await create("A");
    await cancelled();
    await refresh();
    updater.dismiss();
    expect(updater.getState().phase).toBe("idle");
    await refresh();
    expect(updater.getState().phase).toBe("idle");
  }, 30000);
});

describe("texts say what happens until the update is finished", () => {
  const people: Person[] = [];
  const wait = { phase: "waiting", reason: "compare", people } as const;
  const failed = {
    phase: "failed",
    reason: "connection",
    updated: 0,
    total: 1,
    capsules: [] as string[],
  } as const;
  it.each([
    ["cancelled", true, "передача не начнётся, даже если вы перестанете"],
    ["shares", true, "проверки связи могут остановиться"],
    ["shares", false, "проверки связи нельзя запустить"],
    ["upload", false, "проверки связи нельзя запустить"],
  ] as const)("%s, running: %s", (cause, running, expected) => {
    const pending = { cause, running };
    expect(keyUpdateText({ ...wait, ...pending })!.text).toContain(expected);
    expect(
      keyUpdateText({ phase: "waiting", ...pending, reason: "check-in" })!.text,
    ).toContain(expected);
    expect(
      keyUpdateText({
        ...wait,
        ...pending,
        reason: "not-enough",
        k: 2,
        holders: 1,
      })!.text,
    ).toContain(expected);
    expect(keyUpdateText({ ...failed, pending })!.text).toContain(expected);
  });
});

it("a second mount gets a working updater", async () => {
  await create("A");
  await cancelled();
  let used: KeyUpdater | undefined;
  const mount = () =>
    mountKeyUpdater(
      () => new KeyUpdater(client, owner),
      (value) => (used = value),
    );
  // React.StrictMode: mount, cleanup, mount.
  mount()();
  const unmount = mount();
  used!.consider(await client.load());
  await finished(used);
  expect(versions()).toEqual([2]);
  unmount();
}, 30000);

describe("states in which nothing may change", () => {
  const snapshot = (state: string, rekeyRequired = true) =>
    ({
      capsules: [
        { id: "a", keyVersion: 1, sharesReady: false, uploadPending: false },
      ],
      persons: [],
      settings: { k: 1 },
      activation: { state, rekeyRequired, readinessIssues: [] },
    }) as unknown as KeySnapshot;
  const agreed = {
    isCompared: () => true,
    isApproved: () => true,
    canResplit: () => true,
  };
  it.each(["AWAITING_CONFIRMATION", "WAITING_PERIOD", "RELEASED"])(
    "%s: no work",
    (state) => {
      for (const rekey of [true, false])
        expect(planKeyUpdate(snapshot(state, rekey), agreed)).toEqual({
          kind: "idle",
        });
    },
  );
  it("replaces an unfinished upload first, then takes the lowest versions", () => {
    const value = snapshot("ACTIVE");
    value.capsules = [
      { id: "a", keyVersion: 2, uploadPending: false },
      { id: "b", keyVersion: 1, uploadPending: false },
      { id: "c", keyVersion: 3, uploadPending: true },
      { id: "draft", keyVersion: 0, uploadPending: true },
    ] as KeySnapshot["capsules"];
    value.persons = [
      {
        id: "p",
        roles: ["TRUSTED_PERSON"],
        invitation: "ACCEPTED",
        keyStatus: "VERIFIED",
        publicKey: "AAAA",
      },
    ];
    const plan = planKeyUpdate(value, agreed, new Map([["a", 1]]));
    expect(plan).toMatchObject({
      kind: "work",
      cause: "cancelled",
      capsules: [{ mode: "rotate" }, { mode: "rotate" }],
    });
    // "a" got its new version after this cabinet first saw the requirement.
    expect((plan as any).capsules.map((x: any) => x.meta.id)).toEqual([
      "c",
      "b",
    ]);
  });
  it("waits for the answer to a check-in, because the server refuses changes", async () => {
    expect(planKeyUpdate(snapshot("CHECK_IN_PENDING"), agreed)).toMatchObject({
      kind: "wait",
      reason: "check-in",
    });
    await create("A");
    await cancelled();
    mock.moveTo("CHECK_IN_PENDING");
    const start = mock.calls.length;
    await refresh();
    expect(writes(start)).toEqual([]);
    await client.checkIn();
    await refresh();
    expect(updater.getState()).toMatchObject({ phase: "done", updated: 1 });
  }, 30000);
});
