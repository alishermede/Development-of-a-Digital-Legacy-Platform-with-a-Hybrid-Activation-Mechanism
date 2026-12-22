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
import { CabinetApi, type Person } from "./cabinet-api";
import {
  KeyUpdater,
  planKeyUpdate,
  stoppedBySystem,
  type KeySnapshot,
  type KeyUpdateState,
} from "./key-update";
import { keyUpdateText } from "./key-update-messages";
import { testBrowser } from "./test-client";
import {
  decryptContent,
  decryptField,
  fromUtf8,
  generateIdentity,
  openSealed,
  reconstructKey,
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
  phases: KeyUpdateState[];

beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  api = browser.tab();
  await registerOwner(api, email, password);
  owner = await loginOwner(api, email, password);
  mock.owners.get(email).telegramLinked = true;
  client = new CabinetApi(api, owner);
  await compareAll();
  useUpdater(client);
}, 15000);
afterEach(async () => {
  browser.hook = undefined;
  await updater.dispose();
  owner.lock();
});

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
const addTrustee = async (name: string, keyStatus = "UNVERIFIED") => {
  const identity = await generateIdentity();
  const person = {
    id: crypto.randomUUID(),
    name,
    roles: ["TRUSTED_PERSON"],
    invitation: "ACCEPTED",
    keyStatus,
    publicKey: toBase64(identity.publicKey),
  };
  mock.persons.push(person);
  mock.identities.set(person.id, {
    publicKey: identity.publicKey,
    privateKey: identity.secretKey,
  });
  return person;
};
/** What k trusted persons and a recipient can do with one share set and one ciphertext. */
async function openWith(set: any, count: number, title: string, id: string) {
  const shares = await Promise.all(
    set.shares.slice(0, count).map((s: any) => {
      const keys = mock.identities.get(s.trustedPersonId)!;
      return openSealed(
        { publicKey: keys.publicKey, secretKey: keys.privateKey },
        fromBase64(s.sealedShare),
      );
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
    await updater.dispose();
    client = new CabinetApi(api, owner);
    useUpdater(client);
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
    const other = new CabinetApi(otherApi, owner);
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

describe("comparison of safety codes", () => {
  it("does nothing until every share holder is compared, then goes on by itself", async () => {
    await create("A");
    await cancelled();
    await updater.dispose();
    client = new CabinetApi(api, owner);
    useUpdater(client);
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
      "Доли обновлены, проверки связи снова включены",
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
    expect(mock.activation.state).toBe("ACTIVE");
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
  it.each(["AWAITING_CONFIRMATION", "WAITING_PERIOD", "RELEASED"])(
    "%s: no work",
    (state) => {
      for (const rekey of [true, false])
        expect(planKeyUpdate(snapshot(state, rekey), () => true)).toEqual({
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
    const plan = planKeyUpdate(value, () => true, new Map([["a", 1]]));
    expect(plan).toMatchObject({ kind: "work", mode: "rotate" });
    // "a" got its new version after this cabinet first saw the requirement.
    expect((plan as any).capsules.map((x: any) => x.id)).toEqual(["c", "b"]);
  });
  it("waits for the answer to a check-in, because the server refuses changes", async () => {
    expect(
      planKeyUpdate(snapshot("CHECK_IN_PENDING"), () => true),
    ).toMatchObject({ kind: "wait", reason: "check-in" });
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
