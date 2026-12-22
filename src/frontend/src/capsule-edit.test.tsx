// @vitest-environment mura-dom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { CapsuleEditor } from "./CapsuleEditor";
import { CabinetApi, type Workspace } from "./cabinet-api";
import { KeyUpdater } from "./key-update";
import {
  fromBase64,
  loginOwner,
  registerOwner,
  toBase64,
  type OwnerApi,
  type UnlockedOwner,
} from "./owner-api";
import { SplitMemory } from "./split-memory";
import { testBrowser, testStorage } from "./test-client";
import {
  button,
  chooseFiles,
  click,
  field,
  press,
  renderDom,
  settle,
  text,
  type,
  waitFor,
} from "./test-dom";
import {
  decryptContent,
  openShares,
  reseal,
  type Identity,
} from "../../crypto-core/src/index";

/** The real editor with the real client on the contract fixture. */
const password = "only a local test password";
let mock: MockServer,
  browser: ReturnType<typeof testBrowser>,
  api: OwnerApi,
  owner: UnlockedOwner,
  client: CabinetApi,
  data: Workspace,
  storage: ReturnType<typeof testStorage>,
  page: Awaited<ReturnType<typeof renderDom>> | undefined,
  id: string,
  opened: string,
  since: number;
/** The recipients: R1 has the capsule from the start. */
let r1: string, r2: string, r3: string;
const onSaved = vi.fn(async (_result?: string, _newVersion?: boolean) => {});
const onClose = vi.fn((_changed: boolean) => {});

beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  api = browser.tab();
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  storage = testStorage();
  onSaved.mockClear();
  onClose.mockClear();
  client = await unlock();
  for (const n of [2, 3])
    await client.invite({
      name: `Получатель ${n}`,
      phone: `+7701000040${n}`,
      roles: ["RECIPIENT"],
    });
  mock.acceptAll();
  [r1, r2, r3] = mock.persons
    .filter((p) => p.roles.includes("RECIPIENT"))
    .map((p) => p.id);
  id = await create([r1]);
}, 30000);
afterEach(async () => {
  browser.hook = undefined;
  await page?.unmount();
  page = undefined;
  owner.lock();
});

async function unlock(from = api, kept = storage) {
  const fresh = new CabinetApi(
    from,
    owner,
    new SplitMemory(owner.session.ownerId, kept),
  );
  const codes = mock.fixtures();
  for (const p of mock.persons)
    if (p.publicKey) await fresh.comparePerson(p, codes[p.id]);
  return fresh;
}
const create = (recipientIds: string[], releaseDelayDays = 0) =>
  client.create({
    title: "Старое название",
    text: "Старый текст",
    files: [new File(["CANARY_FILE"], "old.txt", { type: "text/plain" })],
    recipientIds,
    releaseDelayDays,
  });
const element = (paused = false) => (
  <CapsuleEditor
    client={client}
    owner={owner}
    capsule={data.capsules.find((c) => c.id === opened)!}
    paused={paused}
    persons={data.persons}
    k={data.settings.k}
    capsules={data.capsules}
    refresh={async () => {
      data = await client.load();
      await page!.rerender(element());
    }}
    onClose={onClose}
    onSaved={onSaved}
  />
);
async function open(capsuleId = id, ready = true) {
  opened = capsuleId;
  data = await client.load();
  page = await renderDom(element());
  if (ready)
    await waitFor("the form", () => document.querySelector("textarea"));
  since = mock.calls.length;
}
/** The writes after the form was opened, with the capsule that they change. */
const writes = () =>
  mock.calls
    .slice(since)
    .filter((c) => c.method !== "GET")
    .map((c) => {
      const [, , capsuleId, part] = c.path.split("/");
      const name = !capsuleId ? "" : capsuleId === id ? "/old" : "/new";
      return `${c.method} ${name}${part ? `/${part}` : ""}`.trim();
    });
const VERSION = ["PUT /old/content", "PUT /old/shares"];
const patches = () =>
  mock.calls
    .slice(since)
    .filter((c) => c.method === "PATCH")
    .map((c) => c.body);
const stored = (capsuleId = id) => mock.capsules.get(capsuleId);
const edit = (value = "Новый текст") => type(field("Сообщение"), value);
const pick = (...names: string[]) =>
  chooseFiles(
    document.querySelector('input[type="file"]')!,
    names.map((n) => new File([n], n, { lastModified: 1 })),
  );
const saveButton = () => button(/^(Сохранить изменения|Повторить сохранение)$/);
const alert = () => document.querySelector('[role="alert"]')?.textContent ?? "";
const question = () =>
  document.querySelector('[role="group"][aria-label="Кто подтверждает"]');
async function saved(result = "saved") {
  await click(saveButton());
  await waitFor("the save", () => onSaved.mock.calls.length || alert());
  expect(alert()).toBe("");
  expect(onSaved.mock.calls.at(-1)![0]).toBe(result);
}
async function fails() {
  await click(saveButton());
  const message = await waitFor(
    "the failure",
    () => !document.querySelector("textarea")!.disabled && alert(),
  );
  expect(onSaved).not.toHaveBeenCalled();
  return message;
}
const outdated = () =>
  document.querySelector("#capsule-save-hint")?.textContent ?? "";
/** The next matching request does not reach the server, or its answer is lost. */
function lose(what: RegExp, when: "before" | "after", times = 1) {
  browser.hook = (path, method, now) => {
    if (now === when && times && what.test(`${method} ${path}`)) {
      times--;
      throw new TypeError("offline");
    }
  };
}
const COMMIT = /^PUT .*\/shares$/;
const UPLOAD = /^PUT .*\/content$/;
const PATCH = /^PATCH \/capsules/;

const identity = (personId: string): Identity => {
  const keys = mock.identities.get(personId)!;
  return { publicKey: keys.publicKey, secretKey: keys.privateKey };
};
/** The whole way after a release: trusted persons seal their shares again, the recipient opens. */
async function keyOfRecipient(capsule: any, recipientId: string) {
  const { publicKey } = identity(recipientId);
  const resealed = await Promise.all(
    capsule.shares.shares
      .slice(0, capsule.shares.k)
      .map(
        async (s: any) =>
          (
            await reseal(
              identity(s.trustedPersonId),
              fromBase64(s.sealedShare),
              [publicKey],
            )
          )[0],
      ),
  );
  const { key } = await openShares(
    identity(recipientId),
    resealed,
    capsule.meta.id,
    fromBase64(capsule.meta.encryptedTitle),
  );
  return key;
}
const snapshot = (capsuleId = id) => ({ ...stored(capsuleId) });
const read = async (capsuleId = id) => (await client.open(capsuleId)).bundle;

describe("every kind of change", () => {
  it("shows the saved values and sends nothing when they stay", async () => {
    await open();
    expect(field("Название").value).toBe("Старое название");
    expect(field("Сообщение").value).toBe("Старый текст");
    expect(text()).toContain("old.txt");
    expect(field("Получатель 1").checked).toBe(true);
    expect(field("Получатель 2").checked).toBe(false);
    // Typed and typed back is no change.
    await edit();
    await edit("Старый текст");
    // Closing asks nothing.
    await press("Escape");
    expect(onClose).toHaveBeenCalledWith(false);
    await saved("unchanged");
    expect(mock.calls).toHaveLength(since);
  }, 30000);

  it.each<[string, () => Promise<unknown>, () => Promise<unknown>]>([
    ["text", edit, async () => expect((await read()).text).toBe("Новый текст")],
    [
      "title",
      () => type(field("Название"), "Новое название"),
      async () =>
        expect((await client.load()).capsules[0].title).toBe("Новое название"),
    ],
    [
      "added file",
      () => pick("new.txt"),
      async () =>
        expect((await read()).files.map((f) => f.name)).toEqual([
          "old.txt",
          "new.txt",
        ]),
    ],
    [
      "removed file",
      () => click(button("Убрать файл old.txt")),
      async () => expect((await read()).files).toEqual([]),
    ],
  ])(
    "gives a new version for the %s",
    async (_, change, check) => {
      await open();
      const old = snapshot();
      await change();
      await saved();
      expect(onSaved.mock.calls[0][1]).toBe(true);
      expect(writes()).toEqual(VERSION);
      expect(stored().meta).toMatchObject({
        keyVersion: 2,
        recipientIds: [r1],
      });
      expect(stored().meta.ownerWrappedKey).not.toBe(old.meta.ownerWrappedKey);
      expect((await client.load()).capsules[0].sharesReady).toBe(true);
      await check();
      if (_ === "added file") {
        const [file] = (await read()).files;
        expect(new TextDecoder().decode(file.data)).toBe("CANARY_FILE");
        expect(file.type).toBe("text/plain");
      }
    },
    30000,
  );

  it.each<[string, () => Promise<unknown>, () => object]>([
    [
      "delay",
      () => type(field("Дополнительная задержка"), "5"),
      () => ({ releaseDelayDays: 5 }),
    ],
    [
      "recipients",
      async () => {
        await click(field("Получатель 1"));
        await click(field("Получатель 2"));
      },
      () => ({ recipientIds: [r2] }),
    ],
  ])(
    "sends only the %s without a new ciphertext, also without compared codes",
    async (_, change, body) => {
      client = new CabinetApi(api, owner, client.memory);
      await open();
      const old = snapshot();
      expect(text()).toContain("Получателей и задержку можно изменить сейчас");
      await change();
      expect(question()).toBeNull();
      await saved();
      expect(onSaved.mock.calls[0][1]).toBe(false);
      expect(patches()).toEqual([body()]);
      expect(writes()).toEqual(["PATCH /old"]);
      expect(stored().meta).toMatchObject({
        ...body(),
        keyVersion: 1,
        ownerWrappedKey: old.meta.ownerWrappedKey,
      });
      expect(stored().content).toBe(old.content);
    },
    30000,
  );

  it("needs a recipient", async () => {
    await open();
    await click(field("Получатель 1"));
    expect(saveButton().disabled).toBe(true);
    expect(outdated()).toContain("Выберите хотя бы одного получателя");
  }, 30000);

  it("keeps a recipient who declined until the owner removes them", async () => {
    await client.updatePerson(r2, { name: "Получатель 2" });
    id = await create([r1, r2]);
    mock.decline(r2);
    await open();
    const declined = () => field("Без имени");
    expect(declined().checked).toBe(true);
    expect(text()).toContain("Отказался(ась)");
    await edit();
    await saved();
    expect(patches()).toEqual([]);
    expect(stored().meta.recipientIds).toEqual([r1, r2]);
  }, 30000);
});

describe("what a recipient opens after the edit", () => {
  it("is the new content, and the old key does not open it", async () => {
    await open();
    const old = snapshot();
    const oldKey = await keyOfRecipient(old, r1);
    await edit();
    await saved();
    const now = stored();
    const key = await keyOfRecipient(now, r1);
    expect((await decryptContent(key, id, now.content)).text).toBe(
      "Новый текст",
    );
    await expect(decryptContent(oldKey, id, now.content)).rejects.toThrow();
    // The old shares do not lead to the new version.
    await expect(
      keyOfRecipient({ ...now, shares: old.shares }, r1),
    ).rejects.toThrow();
  }, 30000);

  it("has another key after every edit", async () => {
    const { CapsuleEdit } = await import("./capsule-edit");
    const keys = [toBase64(await keyOfRecipient(stored(), r1))];
    for (const value of ["Второй", "Третий"]) {
      const next = await CapsuleEdit.open(client, owner, id);
      expect(await next.save({ ...next.saved, text: value })).toBe("saved");
      keys.push(toBase64(await keyOfRecipient(stored(), r1)));
    }
    expect(new Set(keys).size).toBe(3);
  }, 30000);

  it("reaches the server only encrypted, and no storage", async () => {
    await open();
    await edit("CANARY_TEXT");
    await saved();
    const wire = mock.calls
      .map((c) =>
        c.body instanceof Uint8Array
          ? new TextDecoder().decode(c.body)
          : JSON.stringify(c.body),
      )
      .join("\n");
    const key = toBase64(await keyOfRecipient(stored(), r1));
    const kept = [
      ...storage.values.values(),
      ...Object.values({ ...localStorage, ...sessionStorage }),
    ].join("\n");
    for (const secret of ["CANARY", "old.txt", "Старый", key])
      for (const place of [wire, kept]) expect(place).not.toContain(secret);
  }, 30000);
});

describe("content and recipients together", () => {
  /** R1 leaves, R2 stays, R3 is new; the content changes and the delay grows or shrinks. */
  async function mixed(delay: number) {
    id = await create([r1, r2], 3);
    await open();
    await edit();
    await click(field("Получатель 1"));
    await click(field("Получатель 3"));
    await type(field("Дополнительная задержка"), String(delay));
  }
  /** After every request: nobody can get a version that the owner did not choose for them. */
  function watch() {
    const inner = browser.hook;
    browser.hook = async (path, method, when) => {
      const answer = await inner?.(path, method, when);
      if (when === "after") {
        const { keyVersion, recipientIds, releaseDelayDays } = stored().meta;
        expect(recipientIds.includes(keyVersion === 1 ? r3 : r1)).toBe(false);
        // Neither the old nor the new content comes earlier than the owner allowed for it.
        expect(releaseDelayDays).toBeGreaterThanOrEqual(3);
      }
      return answer;
    };
  }
  const narrowed = () => patches()[0];

  it("removes first, then stores the content, then adds", async () => {
    await mixed(5);
    let removed = false;
    browser.hook = (path, method, when) => {
      if (when === "after" && method === "PATCH") {
        if (!removed) watch();
        removed = true;
      }
    };
    await saved();
    expect(writes()).toEqual(["PATCH /old", ...VERSION, "PATCH /old"]);
    expect(patches()).toEqual([
      { recipientIds: [r2], releaseDelayDays: 5 },
      { recipientIds: [r2, r3] },
    ]);
    expect(stored().meta).toMatchObject({
      keyVersion: 2,
      recipientIds: [r2, r3],
      releaseDelayDays: 5,
    });
  }, 30000);

  it("makes the delay longer before the new content, also with the same recipients", async () => {
    await open();
    await edit();
    await type(field("Дополнительная задержка"), "5");
    await saved();
    expect(writes()).toEqual(["PATCH /old", ...VERSION]);
    expect(patches()).toEqual([{ releaseDelayDays: 5 }]);
  }, 30000);

  it("shortens the delay only after the new content", async () => {
    await mixed(1);
    await saved();
    expect(patches()).toEqual([
      { recipientIds: [r2] },
      { recipientIds: [r2, r3], releaseDelayDays: 1 },
    ]);
  }, 30000);

  it("sends no content when the removal fails", async () => {
    await mixed(5);
    browser.hook = (_, method, when) =>
      method === "PATCH" && when === "before"
        ? Response.json({ status: 503 }, { status: 503 })
        : undefined;
    const message = await fails();
    expect(message).toContain("Изменения не сохранены.");
    expect(message).not.toContain("Уже сохранено");
    expect(writes()).toEqual([]);
    expect(stored().meta).toMatchObject({
      keyVersion: 1,
      recipientIds: [r1, r2],
    });
  }, 30000);

  it("names exactly what is saved when the content fails, and goes on from there", async () => {
    await mixed(5);
    mock.failNext = "upload";
    const message = await fails();
    expect(message).toContain(
      "Уже сохранено: удалены из получателей: Получатель 1; дополнительная задержка, дней: 5.",
    );
    expect(message).toContain(
      "Не сохранено: название, сообщение и файлы; добавлены в получатели: Получатель 3.",
    );
    expect(narrowed()).toEqual({ recipientIds: [r2], releaseDelayDays: 5 });
    expect(stored().meta).toMatchObject({ keyVersion: 1, recipientIds: [r2] });
    since = mock.calls.length;
    await saved();
    expect(writes()).toEqual([...VERSION, "PATCH /old"]);
    expect(stored().meta.recipientIds).toEqual([r2, r3]);
  }, 30000);

  it("says that only the new recipient is missing when the last step fails", async () => {
    await mixed(3);
    let patched = 0;
    browser.hook = (_, method, when) => {
      if (method === "PATCH" && when === "before" && ++patched === 2)
        throw new TypeError("offline");
    };
    const message = await fails();
    expect(message).toContain(
      "Уже сохранено: название, сообщение и файлы; удалены из получателей: Получатель 1.",
    );
    expect(message).toContain(
      "Не сохранено: добавлены в получатели: Получатель 3.",
    );
    expect(message).toContain("Сервер не ответил");
    browser.hook = undefined;
    await saved();
    expect(stored().meta).toMatchObject({
      keyVersion: 2,
      recipientIds: [r2, r3],
    });
  }, 30000);

  it("sends nothing when the added person has declined meanwhile", async () => {
    await mixed(3);
    mock.decline(r3);
    expect(await fails()).toContain("больше не участвует");
    expect(writes()).toEqual([]);
    // The form read the persons again.
    expect(text()).not.toContain("Получатель 3");
  }, 30000);
});

describe("new content for new recipients only", () => {
  async function replaced() {
    await open();
    await edit();
    await click(field("Получатель 1"));
    await click(field("Получатель 2"));
  }
  const others = () => [...mock.capsules.keys()].filter((key) => key !== id);

  it("saves a new capsule before it deletes the old one", async () => {
    await replaced();
    await saved();
    expect(onSaved.mock.calls[0][1]).toBe(true);
    expect(writes()).toEqual([
      "POST",
      "PUT /new/content",
      "PUT /new/shares",
      "DELETE /old",
    ]);
    const [next] = others();
    expect(mock.capsules.size).toBe(1);
    expect(stored(next).meta.recipientIds).toEqual([r2]);
    expect((await read(next)).text).toBe("Новый текст");
  }, 30000);

  it("leaves the old capsule when the new one is not saved, and makes no second one", async () => {
    await replaced();
    const old = snapshot();
    // The commit is carried out, but no answer arrives.
    lose(COMMIT, "after");
    expect(await fails()).toContain("Прежняя капсула не изменилась.");
    expect(stored().meta).toEqual(old.meta);
    browser.hook = undefined;
    await saved();
    expect(mock.capsules.size).toBe(1);
    expect(stored()).toBeUndefined();
  }, 30000);

  it("removes the unfinished new capsule when a present recipient is chosen again", async () => {
    await replaced();
    mock.failNext = "commit";
    await fails();
    expect(mock.capsules.size).toBe(2);
    await click(field("Получатель 1"));
    await saved();
    expect([...mock.capsules.keys()]).toEqual([id]);
    expect(stored().meta.keyVersion).toBe(2);
    expect(stored().meta.recipientIds.sort()).toEqual([r1, r2].sort());
  }, 30000);

  it.each<[string, () => void]>([
    ["the deletion fails", () => lose(/^DELETE/, "before")],
    [
      "another device changed it",
      () => {
        browser.hook = (path, method, when) => {
          if (COMMIT.test(`${method} ${path}`) && when === "after")
            stored().meta.updatedAt = "2030-01-01T00:00:00.000Z";
        };
      },
    ],
  ])(
    "tells the owner about the old capsule when %s",
    async (_, prepare) => {
      await replaced();
      prepare();
      await saved("old-left");
      expect(mock.capsules.size).toBe(2);
      expect(stored().meta.recipientIds).toEqual([r1]);
    },
    30000,
  );

  it("counts a lost answer to the deletion as done", async () => {
    await replaced();
    lose(/^DELETE/, "after");
    await saved();
    expect(mock.capsules.size).toBe(1);
  }, 30000);
});

describe("lost answers", () => {
  it.each<[string, () => Promise<unknown>, RegExp]>([
    ["commit", edit, COMMIT],
    ["PATCH", () => type(field("Дополнительная задержка"), "5"), PATCH],
  ])(
    "reads the capsule after a lost answer to the %s",
    async (_, change, what) => {
      await open();
      await change();
      lose(what, "after");
      await saved();
      expect(
        writes().filter((w) => w.startsWith("PUT /old/shares")).length,
      ).toBeLessThan(2);
      expect(patches().length).toBeLessThan(2);
    },
    30000,
  );

  it("saves the last text after two lost answers and an edit between them", async () => {
    await open();
    await edit("Второй текст");
    // The commit is carried out; its answer and the reading after it are lost.
    let committed = false;
    browser.hook = (path, method, when) => {
      if (COMMIT.test(`${method} ${path}`) && when === "after")
        committed = true;
      if (committed) throw new TypeError("offline");
    };
    expect(await fails()).toContain(
      "Неизвестно, сохранилось ли: название, сообщение и файлы.",
    );
    expect(stored().meta.keyVersion).toBe(2);
    // Now closing has to ask, also when the old text is typed again.
    await edit("Старый текст");
    await press("Escape");
    expect(text()).toContain("Неизвестно, сохранила ли капсулу");
    await click(button("Вернуться к форме"));
    await edit("Третий текст");
    committed = false;
    expect(await fails()).toContain("Неизвестно");
    expect(stored().meta.keyVersion).toBe(3);
    browser.hook = undefined;
    await saved();
    expect((await read()).text).toBe("Третий текст");
    // The third attempt found the second commit and sent nothing again.
    expect(stored().meta.keyVersion).toBe(3);
  }, 30000);

  it("restores the old text after a commit without an answer", async () => {
    await open();
    await edit();
    let committed = false;
    browser.hook = (path, method, when) => {
      if (COMMIT.test(`${method} ${path}`) && when === "after")
        committed = true;
      if (committed) throw new TypeError("offline");
    };
    await fails();
    browser.hook = undefined;
    await edit("Старый текст");
    await saved();
    expect(stored().meta.keyVersion).toBe(3);
    expect((await read()).text).toBe("Старый текст");
  }, 30000);

  it("sends no new content while the removal of a recipient is not confirmed", async () => {
    id = await create([r1, r2]);
    await open();
    await edit();
    await click(field("Получатель 1"));
    let patched = false;
    browser.hook = (_, method, when) => {
      if (method === "PATCH" && when === "after") patched = true;
      if (patched) throw new TypeError("offline");
    };
    const message = await fails();
    expect(message).toContain(
      "Неизвестно, сохранилось ли: удалены из получателей: Получатель 1.",
    );
    expect(message).toContain("Не сохранено: название, сообщение и файлы.");
    expect(writes()).toEqual(["PATCH /old"]);
    browser.hook = undefined;
    await saved();
    expect(writes()).toEqual(["PATCH /old", ...VERSION]);
  }, 30000);
});

describe("another tab or device", () => {
  const elsewhere = (change: object) =>
    browser.tab().request(`/capsules/${id}`, "PATCH", change, true);
  const newVersionElsewhere = async () => {
    const tab = await unlock(browser.tab());
    const { CapsuleEdit } = await import("./capsule-edit");
    const other = await CapsuleEdit.open(tab, owner, id);
    await other.save({ ...other.saved, text: "Текст другой вкладки" });
  };

  it.each<[string, () => Promise<unknown>, () => Promise<unknown>]>([
    ["the delay", () => elsewhere({ releaseDelayDays: 9 }), edit],
    ["the content", newVersionElsewhere, edit],
    [
      "the content",
      newVersionElsewhere,
      () => type(field("Дополнительная задержка"), "5"),
    ],
  ])(
    "is not overwritten after it changed %s",
    async (_, other, change) => {
      await open();
      await change();
      await other();
      const theirs = snapshot();
      since = mock.calls.length;
      expect(await fails()).toContain("изменили в другой вкладке");
      expect(writes()).toEqual([]);
      expect(stored().meta).toEqual(theirs.meta);
      expect(stored().content).toBe(theirs.content);
      // The typed text can still be copied, but not saved over the other version.
      expect(saveButton().disabled).toBe(true);
      expect(outdated()).toContain("изменилась после открытия формы");
      expect(document.querySelector("textarea")!.disabled).toBe(false);
      await press("Escape");
      expect(text()).toContain("Закрыть без сохранения?");
    },
    30000,
  );

  it.each<[string, () => Promise<unknown>, () => Promise<unknown>, RegExp]>([
    [
      "the content after a delay without an answer",
      newVersionElsewhere,
      () => type(field("Дополнительная задержка"), "5"),
      PATCH,
    ],
    [
      "the delay after a commit without an answer",
      () => elsewhere({ releaseDelayDays: 9 }),
      edit,
      COMMIT,
    ],
  ])(
    "is not overwritten when it changed %s",
    async (_, other, change, what) => {
      await open();
      await change();
      // The write is lost on the way, and the capsule cannot be read after it.
      let lost = false;
      browser.hook = (path, method, when) => {
        if (what.test(`${method} ${path}`) && when === "before") lost = true;
        if (lost) throw new TypeError("offline");
      };
      expect(await fails()).toContain("Неизвестно");
      browser.hook = undefined;
      await other();
      const theirs = snapshot();
      since = mock.calls.length;
      expect(await fails()).toContain("изменили в другой вкладке");
      expect(writes()).toEqual([]);
      expect(stored().meta).toEqual(theirs.meta);
    },
    30000,
  );

  it("is not overwritten when it adds a recipient during the upload", async () => {
    id = await create([r1, r2]);
    await open();
    await edit();
    await click(field("Получатель 1"));
    browser.hook = async (path, method, when) => {
      if (UPLOAD.test(`${method} ${path}`) && when === "after") {
        browser.hook = undefined;
        await elsewhere({ recipientIds: [r1, r2] });
      }
    };
    const message = await fails();
    expect(message).toContain("Уже сохранено: удалены из получателей");
    expect(message).toContain("изменили в другой вкладке");
    // R1 is back, so the new content did not come.
    expect(stored().meta).toMatchObject({
      keyVersion: 1,
      recipientIds: [r1, r2],
    });
  }, 30000);

  it("is not overwritten when it commits first", async () => {
    await open();
    await edit();
    browser.hook = async (path, method, when) => {
      if (COMMIT.test(`${method} ${path}`) && when === "before") {
        browser.hook = undefined;
        await newVersionElsewhere();
      }
    };
    expect(await fails()).toContain("изменили в другой вкладке");
    expect((await read()).text).toBe("Текст другой вкладки");
  }, 30000);

  it("does not bring a deleted capsule back", async () => {
    await open();
    await edit();
    await browser.tab().request(`/capsules/${id}`, "DELETE", undefined, true);
    since = mock.calls.length;
    expect(await fails()).toContain("удалили в другой вкладке");
    expect(writes()).toEqual([]);
    expect(saveButton().disabled).toBe(true);
    expect(mock.capsules.size).toBe(0);
  }, 30000);

  it("says that the process has begun", async () => {
    await open();
    await edit();
    mock.moveTo("CHECK_IN_PENDING");
    expect(await fails()).toContain("Идёт проверка связи");
    expect(stored().meta.keyVersion).toBe(1);
  }, 30000);
});

describe("k and the trusted persons", () => {
  it("asks about another k before a new version, and not for the delay", async () => {
    mock.settings.k = 1;
    await open();
    await type(field("Дополнительная задержка"), "5");
    expect(question()).toBeNull();
    await edit();
    expect(question()!.textContent).toContain("1 из 2");
    expect(saveButton().disabled).toBe(true);
    await click(button("Подтвердить: 1 из 2"));
    await saved();
    expect(stored().shares.k).toBe(1);
    expect(client.memory.approved()!.k).toBe(1);
  }, 30000);

  it.each<[string, RegExp]>([
    ["before the save", /^GET \/persons/],
    ["during the upload", UPLOAD],
  ])(
    "stores nothing when k changes %s",
    async (_, moment) => {
      await open();
      await edit();
      browser.hook = (path, method, when) => {
        if (moment.test(`${method} ${path}`) && when === "after")
          mock.settings.k = 1;
      };
      expect(await fails()).toContain("число подтверждений изменились");
      expect(stored().meta.keyVersion).toBe(1);
      expect(question()!.textContent).toContain("1 из 2");
      expect(field("Сообщение").value).toBe("Новый текст");
    },
    30000,
  );

  it("stores nothing when a holder leaves during the upload, because the form showed them", async () => {
    await client.load();
    const holder = await client.updatePerson(r2, {
      roles: ["RECIPIENT", "TRUSTED_PERSON"],
    });
    await client.comparePerson(holder, mock.fixtures()[r2]);
    await client.create({
      title: "Другая",
      text: "",
      files: [],
      recipientIds: [r1],
      releaseDelayDays: 0,
    });
    await open();
    await edit();
    expect(question()).toBeNull();
    browser.hook = (path, method, when) => {
      if (UPLOAD.test(`${method} ${path}`) && when === "after")
        mock.persons.find((p) => p.id === r2)!.roles = ["RECIPIENT"];
    };
    expect(await fails()).toContain("Доверенные лица или число подтверждений");
    expect(writes()).toEqual(["PUT /old/content"]);
    await saved();
    expect(stored().shares.shares).toHaveLength(2);
  }, 30000);

  it("keeps the old version when a key is lost during the edit", async () => {
    await open();
    await edit();
    browser.hook = (path, method, when) => {
      if (UPLOAD.test(`${method} ${path}`) && when === "after")
        mock.persons[2].keyStatus = "LOST";
    };
    await fails();
    expect(writes()).toEqual(["PUT /old/content"]);
    expect(stored().meta.keyVersion).toBe(1);
    expect(outdated()).toContain("Ключ потерян: Доверенное лицо 2");
    expect(saveButton().disabled).toBe(true);
    expect(field("Сообщение").value).toBe("Новый текст");
  }, 30000);

  it("uploads nothing without an approval, whatever a form sends", async () => {
    const { CapsuleEdit } = await import("./capsule-edit");
    const opened = await CapsuleEdit.open(client, owner, id);
    mock.settings.k = 1;
    since = mock.calls.length;
    await expect(
      opened.save({ ...opened.saved, text: "Новый текст" }),
    ).rejects.toMatchObject({ cause: { code: "SPLIT_NOT_APPROVED" } });
    expect(writes()).toEqual([]);
    expect(client.isKeyUpdateHeld).toBe(false);
  }, 30000);

  it("needs the codes compared in this session for a new text", async () => {
    client = new CabinetApi(api, owner, client.memory);
    await open();
    await edit();
    expect(saveButton().disabled).toBe(true);
    expect(outdated()).toContain("Сверьте коды безопасности ещё раз");
  }, 30000);

  it("remembers the shares, so that a later holder needs no new key", async () => {
    await open();
    await edit();
    await saved();
    const { capsules, persons } = await client.load();
    expect(client.canResplit(capsules[0], persons, 2)).toBe(true);
  }, 30000);
});

describe("loading", () => {
  const isLoading = () => !!document.querySelector(".capsule-loading");

  it("can be cancelled, and nothing changes", async () => {
    let release = () => {};
    const held = new Promise<void>((done) => (release = done));
    let asked = false;
    browser.hook = async (path, method, when) => {
      if (path.endsWith("/content") && when === "after") {
        asked = true;
        await held;
      }
    };
    await open(id, false);
    await waitFor("the download", () => asked);
    const decrypted = vi.spyOn(client, "usingCapsuleKey");
    expect(document.querySelector("progress")!.max).toBe(
      stored().meta.sizeBytes,
    );
    expect(
      document
        .querySelector('[role="dialog"]')!
        .contains(document.activeElement),
    ).toBe(true);
    await click(button("Отменить загрузку"));
    expect(onClose).toHaveBeenCalledWith(false);
    await page!.unmount();
    page = undefined;
    release();
    await settle(100);
    expect(decrypted).not.toHaveBeenCalled();
    expect(writes()).toEqual([]);
    expect(client.isKeyUpdateHeld).toBe(false);
  }, 30000);

  it("stops in the middle of the content", async () => {
    const { CapsuleEdit } = await import("./capsule-edit");
    const abort = new AbortController();
    const title = vi.spyOn(client, "title");
    await expect(
      CapsuleEdit.open(client, owner, id, {
        signal: abort.signal,
        onProgress: () => abort.abort(),
      }),
    ).rejects.toMatchObject({ name: "AbortError" });
    expect(title).not.toHaveBeenCalled();
  }, 30000);

  it.each<[string, () => void]>([
    ["content", () => void (stored().content[40] ^= 1)],
    [
      "title",
      () => void (stored().meta.encryptedTitle = toBase64(new Uint8Array(40))),
    ],
    ["wrapped key", () => void delete stored().meta.ownerWrappedKey],
  ])(
    "says that the %s cannot be decrypted",
    async (_, damage) => {
      damage();
      await open(id, false);
      const message = await waitFor("the message", alert);
      expect(message).toContain("не удалось расшифровать");
      expect(message).toContain("На сервере ничего не изменено.");
      expect(message).not.toContain("подключение");
      expect(isLoading()).toBe(true);
      expect(writes()).toEqual([]);
      await click(button("Закрыть"));
      expect(onClose).toHaveBeenCalled();
    },
    30000,
  );

  it("waits for a key update that is already running", async () => {
    opened = id;
    data = await client.load();
    since = mock.calls.length;
    page = await renderDom(element(true));
    await settle(50);
    expect(text()).toContain("Кабинет обновляет ключи капсул");
    expect(mock.calls).toHaveLength(since);
    await page.rerender(element());
    await waitFor("the form", () => document.querySelector("textarea"));
  }, 30000);

  it("can be tried again after a lost connection", async () => {
    lose(/content$/, "before");
    await open(id, false);
    expect(await waitFor("the message", alert)).toContain("Сервер не ответил");
    await click(button("Попробовать снова"));
    await waitFor("the form", () => document.querySelector("textarea"));
    expect(field("Сообщение").value).toBe("Старый текст");
  }, 30000);
});

describe("the automatic key update", () => {
  const finished = (u: KeyUpdater) =>
    waitFor("the update", () => !u.isRunning());

  it("waits while the form is open and runs after it", async () => {
    const updater = new KeyUpdater(client, owner);
    await open();
    mock.rekeyBaseline.set(id, 1);
    await edit();
    updater.consider(await client.load());
    expect(updater.isRunning()).toBe(false);
    expect(writes()).toEqual([]);
    // The edit itself gives the new key that the cancellation asked for.
    await saved();
    expect(stored().meta.keyVersion).toBe(2);
    await page!.unmount();
    page = undefined;
    updater.consider(await client.load());
    expect(updater.isRunning()).toBe(false);
    mock.rekeyBaseline.set(id, 2);
    updater.consider(await client.load());
    expect(updater.isRunning()).toBe(true);
    await finished(updater);
    expect(stored().meta.keyVersion).toBe(3);
    expect((await read()).text).toBe("Новый текст");
    await updater.dispose();
  }, 30000);
});
