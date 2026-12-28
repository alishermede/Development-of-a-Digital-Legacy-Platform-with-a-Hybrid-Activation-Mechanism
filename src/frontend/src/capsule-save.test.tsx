// @vitest-environment mura-dom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { CapsuleForm } from "./CapsuleForm";
import {
  CabinetApi,
  splitToken,
  type Person,
  type Workspace,
} from "./cabinet-api";
import {
  loginOwner,
  registerOwner,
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
  renderDom,
  settle,
  text,
  type,
  waitFor,
} from "./test-dom";

/** The real form with the real client on the contract fixture. */
const password = "only a local test password";
let mock: MockServer,
  browser: ReturnType<typeof testBrowser>,
  api: OwnerApi,
  owner: UnlockedOwner,
  client: CabinetApi,
  data: Workspace,
  storage: ReturnType<typeof testStorage>,
  page: Awaited<ReturnType<typeof renderDom>>;
const onSaved = vi.fn(async () => {});

beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  api = browser.tab();
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  storage = testStorage();
  onSaved.mockClear();
  await unlock();
}, 30000);
afterEach(async () => {
  browser.hook = undefined;
  await page?.unmount();
  owner.lock();
});

/** A new unlock in this browser, or in another one with its own storage. */
async function unlock(kept = storage) {
  client = new CabinetApi(
    api,
    owner,
    new SplitMemory(owner.session.ownerId, kept),
  );
  const codes = mock.fixtures();
  for (const p of mock.persons)
    if (p.publicKey) await client.comparePerson(p, codes[p.id]);
}
const form = () => (
  <CapsuleForm
    client={client}
    paused={false}
    persons={data.persons}
    k={data.settings.k}
    capsules={data.capsules}
    refresh={async () => {
      data = await client.load();
      await page.rerender(form());
    }}
    onClose={() => {}}
    onSaved={onSaved}
  />
);
async function open() {
  data = await client.load();
  page = await renderDom(form());
}
const pick = (...names: string[]) =>
  chooseFiles(
    document.querySelector('input[type="file"]')!,
    names.map((n) => new File([n], n, { lastModified: 1 })),
  );
async function fill() {
  await type(field("Название"), "Старое название");
  await type(field("Сообщение"), "Старый текст");
  await click(field("Получатель 1"));
}
const create = (title: string) =>
  client.create({
    title,
    text: "text",
    files: [],
    recipientIds: [mock.persons[0].id],
    releaseDelayDays: 0,
  });
/** An attempt that fails and leaves the form open. */
async function failedAttempt(name = "Сохранить капсулу") {
  await click(button(name));
  await waitFor("the refusal", () => document.querySelector('[role="alert"]'));
  expect(onSaved).not.toHaveBeenCalled();
}
const stored = () => [...mock.capsules.values()][0];

describe("a retry after two lost answers and an edit between them", () => {
  it.each<[string, () => Promise<unknown>, () => Promise<void>]>([
    [
      "text",
      () => type(field("Сообщение"), "Новый текст"),
      async () => {
        const { bundle } = await client.open(stored().meta.id);
        expect(bundle.text).toBe("Новый текст");
      },
    ],
    [
      "title",
      () => type(field("Название"), "Новое название"),
      async () =>
        expect((await client.load()).capsules[0].title).toBe("Новое название"),
    ],
    [
      "files",
      () => pick("new.txt"),
      async () => {
        const { bundle } = await client.open(stored().meta.id);
        expect(bundle.files.map((f) => f.name)).toEqual(["new.txt"]);
      },
    ],
    [
      "delay",
      () => type(field("Дополнительная задержка"), "5"),
      async () => expect(stored().meta.releaseDelayDays).toBe(5),
    ],
    [
      "recipients",
      async () => {
        await click(field("Получатель 1"));
        await click(field("Получатель 2"));
      },
      async () =>
        expect(stored().meta.recipientIds).toEqual([mock.persons[3].id]),
    ],
  ])(
    "stores the new %s",
    async (_, edit, check) => {
      await client.invite({
        name: "Получатель 2",
        phone: "+77010000401",
        roles: ["RECIPIENT"],
      });
      mock.acceptAll();
      await open();
      await fill();
      // The first attempt is committed, only its answer is lost.
      mock.failNext = "commit-response";
      await failedAttempt();
      await edit();
      // The second one ends before anything new was sent.
      browser.hook = (path, method, when) => {
        if (
          when === "before" &&
          method === "GET" &&
          /^\/capsules\/.+/.test(path)
        )
          throw new TypeError("offline");
      };
      await failedAttempt("Повторить сохранение");
      browser.hook = undefined;
      await click(button("Повторить сохранение"));
      await waitFor("the save", () => onSaved.mock.calls.length);
      expect(mock.capsules.size).toBe(1);
      await check();
    },
    30000,
  );
});

describe("saving asks who can open the capsules", () => {
  const question = () =>
    document.querySelector('[role="group"][aria-label="Кто подтверждает"]');
  const blocked = () => button("Сохранить капсулу").disabled;
  const save = async () => {
    await click(button("Сохранить капсулу"));
    await waitFor("the save", () => onSaved.mock.calls.length);
  };
  const commits = () =>
    mock.calls.filter((c) => c.method === "PUT" && c.path.endsWith("/shares"))
      .length;

  it("does not approve a lower k of the server without an answer", async () => {
    await create("A");
    mock.settings.k = 1;
    await open();
    await fill();
    expect(question()!.textContent).toContain(
      "1 из 2: Доверенное лицо 1, Доверенное лицо 2",
    );
    expect(question()!.textContent).toContain("не подтверждайте");
    expect(blocked()).toBe(true);
    // The client refuses as well, whatever a form sends.
    await expect(create("B")).rejects.toMatchObject({
      code: "SPLIT_NOT_APPROVED",
    });
    expect(commits()).toBe(1);
    expect(client.memory.approved()!.k).toBe(2);
    await click(button("Подтвердить: 1 из 2"));
    expect(question()).toBeNull();
    expect(
      document
        .querySelector('[role="dialog"]')!
        .contains(document.activeElement),
    ).toBe(true);
    expect(commits()).toBe(1);
    await save();
    expect(client.memory.approved()!.k).toBe(1);
  }, 30000);

  it("asks about an unknown holder, and again after another change", async () => {
    await create("A");
    mock.persons[0].roles = ["RECIPIENT", "TRUSTED_PERSON"];
    await open();
    await fill();
    await click(button("Подтвердить: 2 из 3"));
    mock.settings.k = 1;
    await click(button("Сохранить капсулу"));
    await waitFor("the question", question);
    expect(question()!.textContent).toContain("1 из 3: Получатель 1");
    expect(button("Повторить сохранение").disabled).toBe(true);
    expect(commits()).toBe(1);
  }, 30000);

  it("does not ask a new owner without a saved capsule, also after an unfinished save", async () => {
    await open();
    await fill();
    expect(question()).toBeNull();
    mock.failNext = "commit-response";
    await failedAttempt();
    data = await client.load();
    await page.rerender(form());
    expect(question()).toBeNull();
    await click(button("Повторить сохранение"));
    await waitFor("the save", () => onSaved.mock.calls.length);
    expect(client.memory.approved()!.k).toBe(2);
  }, 30000);

  it("asks in a browser that remembers nothing when a saved capsule exists", async () => {
    await create("A");
    await unlock(testStorage());
    await open();
    await fill();
    expect(question()).toBeTruthy();
    expect(blocked()).toBe(true);
    await expect(create("B")).rejects.toMatchObject({
      code: "SPLIT_NOT_APPROVED",
    });
    await click(button("Подтвердить: 2 из 2"));
    await save();
    expect(client.memory.approved()!.holders).toHaveLength(2);
  }, 30000);

  const setK = async (k: number) => {
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k });
  };
  const approveK1 = async () => {
    await setK(2);
    mock.settings.k = 1;
    const { persons } = await client.load();
    client.approveSplit(splitToken(persons, 1));
  };
  const elsewhereK2 = async () => {
    mock.settings.k = 2;
  };
  it.each<[string, () => Promise<unknown>, () => Promise<unknown>]>([
    ["set, then changed by the owner", () => setK(1), () => setK(2)],
    ["approved, then changed by the owner", approveK1, () => setK(2)],
    ["set, then changed on another device", () => setK(1), elsewhereK2],
    ["approved, then changed on another device", approveK1, elsewhereK2],
  ])(
    "asks again about a lower k that was %s and saved with the other k",
    async (_, choose, change) => {
      await create("A");
      await choose();
      await change();
      await create("B");
      expect(client.memory.approved()!.k).toBe(2);
      mock.settings.k = 1;
      await expect(create("C")).rejects.toMatchObject({
        code: "SPLIT_NOT_APPROVED",
      });
      await open();
      await fill();
      expect(question()!.textContent).toContain("1 из 2");
      expect(commits()).toBe(2);
    },
    30000,
  );

  it.each<[string, () => Promise<unknown>]>([
    ["set", () => setK(1)],
    ["approved", approveK1],
  ])(
    "asks again about a lower k that was %s, when the page showed another k since",
    async (_, choose) => {
      await create("A");
      await choose();
      await elsewhereK2();
      await client.load();
      mock.settings.k = 1;
      await expect(create("B")).rejects.toMatchObject({
        code: "SPLIT_NOT_APPROVED",
      });
    },
    30000,
  );

  it("keeps the owner's change of k when an older answer arrives after it", async () => {
    await create("A");
    const { settings } = await client.load();
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    browser.hook = async (path, method, when) => {
      if (method === "GET" && path === "/activation" && when === "after")
        await held;
    };
    const older = client.load();
    await settle(20);
    await client.updateSettings({ ...settings, k: 1 });
    release();
    expect((await older).settings.k).toBe(2);
    browser.hook = undefined;
    await create("B");
    expect(client.memory.approved()!.k).toBe(1);
  }, 30000);

  it.each([false, true])(
    "asks about a lower k right after a larger one was saved, answer lost: %s",
    async (lost) => {
      await setK(1);
      await create("A");
      expect(client.memory.approved()!.k).toBe(1);
      const { settings } = await client.load();
      if (lost)
        browser.hook = (_, method, when) => {
          if (method === "PUT" && when === "after") throw new TypeError("lost");
        };
      await client.updateSettings({ ...settings, k: 2 }).catch(() => {});
      browser.hook = undefined;
      mock.settings.k = 1;
      await expect(create("B")).rejects.toMatchObject({
        code: "SPLIT_NOT_APPROVED",
      });
      // Also after the next unlock.
      await unlock();
      await expect(create("B")).rejects.toMatchObject({
        code: "SPLIT_NOT_APPROVED",
      });
    },
    30000,
  );

  it("forgets an approval of k when the answer to the next change is lost", async () => {
    await create("A");
    await setK(1);
    const { settings } = await client.load();
    browser.hook = (path, method, when) => {
      if (method === "PUT" && when === "after") throw new TypeError("lost");
    };
    await client.updateSettings({ ...settings, k: 2 }).catch(() => {});
    browser.hook = undefined;
    mock.settings.k = 1;
    await expect(create("B")).rejects.toMatchObject({
      code: "SPLIT_NOT_APPROVED",
    });
  }, 30000);

  it("keeps the owner's change of k after a refused one", async () => {
    await create("A");
    await setK(1);
    const { settings } = await client.load();
    browser.hook = (_, method, when) =>
      method === "PUT" && when === "before"
        ? Response.json({ status: 422 }, { status: 422 })
        : undefined;
    await expect(
      client.updateSettings({ ...settings, k: 2 }),
    ).rejects.toMatchObject({ status: 422 });
    browser.hook = undefined;
    await create("B");
  }, 30000);

  it("asks after a lost first save when k is not the one of that save", async () => {
    await open();
    await fill();
    mock.failNext = "commit-response";
    await failedAttempt();
    mock.settings.k = 1;
    await click(button("Повторить сохранение"));
    await waitFor("the question", question);
    expect(question()!.textContent).toContain("1 из 2");
    expect(button("Повторить сохранение").disabled).toBe(true);
    // The client refuses it too, not only the button.
    await expect(
      client.create(
        {
          title: "x",
          text: "x",
          files: [],
          recipientIds: [mock.persons[0].id],
          releaseDelayDays: 0,
        },
        undefined,
        {
          capsuleId: stored().meta.id,
          split: splitToken(mock.persons as Person[], 2),
          unchanged: false,
        },
      ),
    ).rejects.toMatchObject({ code: "SPLIT_NOT_APPROVED" });
    expect(commits()).toBe(1);
    await click(button("Подтвердить: 1 из 2"));
    await click(button("Повторить сохранение"));
    await waitFor("the save", () => onSaved.mock.calls.length);
    expect(client.memory.approved()!.k).toBe(1);
    expect(mock.capsules.size).toBe(1);
  }, 30000);

  it("does not ask about the owner's own change in this session", async () => {
    await create("A");
    const { settings } = await client.load();
    await client.updateSettings({ ...settings, k: 1 });
    await open();
    await fill();
    expect(question()).toBeNull();
    await save();
  }, 30000);
});

it.each(["KEY_NOT_VERIFIED", "SHARES_MISMATCH"])(
  "reads the persons again after %s and keeps the form",
  async (code) => {
    await open();
    await fill();
    browser.hook = (path, method, when) => {
      if (when !== "before" || method !== "PUT" || !path.endsWith("/shares"))
        return;
      mock.persons[2].keyStatus = "LOST";
      return Response.json({ status: 409, code }, { status: 409 });
    };
    await click(button("Сохранить капсулу"));
    await waitFor("the new list", () =>
      text().includes("Ключ потерян: Доверенное лицо 2"),
    );
    expect(field("Сообщение").value).toBe("Старый текст");
  },
  30000,
);
