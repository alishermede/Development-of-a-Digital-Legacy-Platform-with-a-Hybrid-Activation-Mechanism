// @vitest-environment mura-dom
import { act } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { CabinetApi, type Settings } from "./cabinet-api";
import { ConnectedCabinet } from "./ConnectedCabinet";
import {
  loginOwner,
  registerOwner,
  type OwnerApi,
  type UnlockedOwner,
} from "./owner-api";
import { testBrowser } from "./test-client";
import {
  button,
  click,
  field,
  goBack,
  press,
  renderDom,
  settle,
  text,
  type,
  waitFor,
} from "./test-dom";

let browser: ReturnType<typeof testBrowser>;
let mock: MockServer, api: OwnerApi, owner: UnlockedOwner;
let page: Awaited<ReturnType<typeof renderDom>>;
const password = "only a local test password";
beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  api = browser.tab();
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  owner.session.name = "Алия";
  sessionStorage.clear();
  localStorage.clear();
  history.replaceState(null, "", "/");
}, 30000);
afterEach(async () => {
  browser.hook = undefined;
  await page.unmount();
  owner.lock();
});
async function open(section = "capsules") {
  history.replaceState(null, "", "/#" + section);
  page = await renderDom(
    <ConnectedCabinet
      api={api}
      owner={owner}
      onLogout={() => {}}
      onDeleted={() => {}}
      onLoginAgain={() => {}}
    />,
  );
  await waitFor("the data", () => text().includes("Обновлено в"));
}
const heading = () => document.querySelector("h1")!.textContent;
const dialog = () => document.querySelector('[role="dialog"]');

it("moves between sections with Back and closes a dialog first", async () => {
  await open();
  await click(button("Близкие люди"));
  await settle();
  await click(button("Передача"));
  await goBack();
  expect(heading()).toBe("Близкие люди");
  await waitFor("the list", () => document.querySelector(".person-card"));
  await click(button("Пригласить"));
  expect(dialog()).toBeTruthy();
  await goBack();
  expect(dialog()).toBeNull();
  expect(heading()).toBe("Близкие люди");
  // Closing in another way leaves no extra step behind.
  await click(button("Пригласить"));
  await press("Escape");
  await settle(50);
  expect(dialog()).toBeNull();
  await goBack();
  expect(heading()).toBe("Капсулы");
}, 30000);

it.each(["AWAITING_CONFIRMATION", "WAITING_PERIOD", "RELEASED"])(
  "says in %s why no capsule can be created",
  async (state) => {
    mock.activation.state = state;
    await open();
    const create = button(/Создать первую капсулу/);
    expect(create.disabled).toBe(true);
    const reason = document.getElementById(
      create.getAttribute("aria-describedby")!,
    )!;
    expect(reason.textContent).toMatch(/отмените передачу|уже переданы/);
  },
  30000,
);

it("shows the count, the deadline and the reasons on the activation page", async () => {
  Object.assign(mock.activation, {
    state: "WAITING_PERIOD",
    waitingPeriodEndsAt: "2026-12-24T20:30:00Z",
  });
  for (const p of mock.persons.slice(1, 3)) mock.confirmed.set(p.id, []);
  mock.auditEvents.unshift({
    at: "2026-12-22T10:00:00Z",
    type: "CONFIRMED",
    personId: mock.persons[1].id,
  });
  await open("activation");
  expect(text()).toContain("Подтвердили 2 из 2.");
  expect(text()).toContain("01:30 (Asia/Almaty)");
  expect(text()).toContain("отмените передачу");
  expect(text()).toContain("Кто: Доверенное лицо 1");
  expect(text()).not.toContain("STATE_CHANGED");
  expect(button("Отменить передачу").disabled).toBe(false);
}, 30000);

it("keeps a refusal inside the dialog and the keys working there", async () => {
  await open("people");
  await click(button("Пригласить"));
  await type(field("Имя"), "Доверенное лицо 1");
  await type(field("Телефон"), "+77010000111");
  await click(button("Создать приглашение"));
  expect(dialog()!.textContent).toContain("уже есть в списке");
  expect(dialog()!.contains(document.activeElement)).toBe(true);
  expect(mock.persons).toHaveLength(3);
  await press("Escape");
  expect(dialog()).toBeNull();
}, 30000);

it("shows a refused deletion of a capsule in its dialog", async () => {
  mock.capsules.set("c1", {
    ownerId: owner.session.ownerId,
    meta: {
      id: "c1",
      keyVersion: 1,
      recipientIds: [],
      encryptedTitle: "AAAA",
      ownerWrappedKey: "AAAA",
    },
  });
  await open();
  await click(button("Удалить"));
  mock.activation.state = "AWAITING_CONFIRMATION";
  await click(button("Удалить капсулу"));
  await waitFor("the refusal", () => dialog()?.querySelector('[role="alert"]'));
  expect(dialog()!.contains(document.activeElement)).toBe(true);
  await press("Escape");
  expect(dialog()).toBeNull();
  await waitFor("the fresh state", () => button("Удалить").disabled);
}, 30000);

it("asks for no preparation after the data has been handed over", async () => {
  mock.activation.state = "WAITING_PERIOD";
  await open("activation");
  expect(text()).toContain("Условия передачи ещё не выполнены");
  await page.unmount();
  mock.activation.state = "RELEASED";
  await open("activation");
  expect(text()).toContain("Данные переданы");
  expect(text()).not.toContain("Условия передачи ещё не выполнены");
  expect(text()).not.toContain("Привяжите выбранный канал");
}, 30000);

it("drops a result message when the process moves on", async () => {
  mock.activation.state = "CHECK_IN_PENDING";
  await open("activation");
  await click(button("Со мной всё хорошо"));
  await waitFor("the result", () => text().includes("Ответ сохранён."));
  mock.activation.state = "WAITING_PERIOD";
  await click(button("Обновить историю"));
  await waitFor("the new state", () => text().includes("Период ожидания"));
  expect(text()).not.toContain("Ответ сохранён.");
}, 30000);

it("does not bring an old result back with the old state", async () => {
  mock.activation.state = "AWAITING_CONFIRMATION";
  await open("activation");
  await click(button("Отменить передачу"));
  await type(
    document.querySelector<HTMLInputElement>('[role="dialog"] input')!,
    password,
  );
  await click(button("Подтвердить отмену"));
  const result = () => text().includes("Передача отменена.");
  await waitFor("the result", result);
  const after = mock.activation.state;
  for (const state of ["WAITING_PERIOD", after]) {
    mock.activation.state = state;
    await click(button("Обновить историю"));
    await waitFor("the update", () => !button("Обновить историю").disabled);
    expect(result()).toBe(false);
  }
}, 30000);

it("moves the focus to the page when a comparison removed its button", async () => {
  await open("people");
  const compared = mock.persons.find((p) => p.publicKey)!;
  const card = Array.from(document.querySelectorAll(".person-card")).find((c) =>
    c.textContent!.includes(compared.name),
  )!;
  const start = () =>
    Array.from(card.querySelectorAll("button")).find((b) =>
      /^(Сверить код|Повторить сверку)$/.test(b.textContent!.trim()),
    );
  await click(start()!);
  await type(
    field("Код с другого устройства"),
    mock.fixtures()[compared.id] as string,
  );
  await click(button("Подтвердить совпадение"));
  await waitFor("the closed dialog", () => !dialog() && !start());
  await settle(100);
  expect(document.activeElement?.id).toBe("workspace-content");
}, 30000);

describe("settings that another tab changed meanwhile", () => {
  const k = () => field("Сколько подтверждений нужно");
  const waiting = () => field("Период ожидания");
  const interval = () => field("Проверять раз в");
  /** Another tab or device saves a change. */
  async function elsewhere(change: object) {
    const tab = browser.tab();
    const now = await tab.request<object>("/activation/settings");
    await tab.request(
      "/activation/settings",
      "PUT",
      { ...now, ...change },
      true,
    );
  }
  async function save() {
    await click(button("Сохранить настройки"));
    await waitFor(
      "the answer",
      () =>
        !button("Сохранить настройки").disabled &&
        document.querySelector(".activation-settings .feedback"),
    );
    return document.querySelector(".activation-settings .feedback")!
      .textContent!;
  }
  const reads = () => mock.calls.filter((c) => c.method === "GET");
  const setVisibility = async (state: string) => {
    Object.defineProperty(document, "visibilityState", {
      configurable: true,
      value: state,
    });
    document.dispatchEvent(new Event("visibilitychange"));
    await settle(100);
  };

  it("keeps the other fields of the server", async () => {
    await open("settings");
    await elsewhere({ waitingPeriodDays: 9, k: 3, channels: ["SMS"] });
    await type(interval(), "10");
    expect(await save()).toContain("Настройки сохранены.");
    expect(mock.settings).toMatchObject({
      checkInIntervalDays: 10,
      waitingPeriodDays: 9,
      k: 3,
      channels: ["SMS"],
    });
    expect(waiting().value).toBe("9");
    expect(k().value).toBe("3");
  }, 30000);

  it.each<[string, () => HTMLInputElement, string, object, string, object]>([
    [
      "the waiting period",
      waiting,
      "5",
      { waitingPeriodDays: 9 },
      "«Период ожидания, дней»: 9",
      { waitingPeriodDays: 5 },
    ],
    ["k", k, "1", { k: 3 }, "«Сколько подтверждений нужно»: 3", { k: 1 }],
  ])(
    "shows a new value of %s instead of overwriting it",
    async (_, input, typed, other, shown, final) => {
      await open("settings");
      await elsewhere(other);
      await type(interval(), "10");
      await type(input(), typed);
      const before = { ...mock.settings };
      expect(await save()).toContain(shown);
      expect(mock.settings).toEqual(before);
      expect(input().value).toBe(String(Object.values(other)[0]));
      expect(interval().value).toBe("10");
      // After the check the owner decides, and nothing asks again.
      await type(input(), typed);
      expect(await save()).toContain("Настройки сохранены.");
      expect(mock.settings).toMatchObject({
        ...final,
        checkInIntervalDays: 10,
      });
    },
    30000,
  );

  it("reads an unedited form again once when the tab returns, and keeps an edited one", async () => {
    await open("settings");
    await elsewhere({ waitingPeriodDays: 9 });
    let before = reads().length;
    await setVisibility("hidden");
    expect(reads()).toHaveLength(before);
    await setVisibility("visible");
    expect(
      reads()
        .slice(before)
        .map((c) => c.path),
    ).toEqual(["/activation/settings"]);
    expect(waiting().value).toBe("9");
    await type(waiting(), "5");
    await elsewhere({ waitingPeriodDays: 11 });
    before = reads().length;
    await setVisibility("visible");
    expect(reads()).toHaveLength(before);
    expect(waiting().value).toBe("5");
  }, 30000);

  const saved = "Настройки сохранены.";
  const refresh = async () => {
    const before = reads().length;
    await click(button("Обновить данные"));
    await waitFor("the refresh", () => reads().length > before);
    await settle(100);
  };
  /** The server handles the next saves, but the matching answers are lost. */
  const loseAnswers = (matches: (path: string, method: string) => boolean) => {
    browser.hook = (path, method, when) => {
      if (when === "after" && matches(path, method))
        throw new TypeError("Failed to fetch");
    };
  };
  const isSave = (path: string, method: string) =>
    path === "/activation/settings" && method === "PUT";

  it.each<[string, () => HTMLInputElement, string[], string, () => unknown]>([
    ["k", k, ["1", "2", "1", "2"], "2", () => mock.settings.k],
    [
      "the waiting period",
      waiting,
      ["9", "11", "7", "9", "7"],
      "7",
      () => mock.settings.waitingPeriodDays,
    ],
  ])(
    "saves %s there and back in one form",
    async (_, input, values, first, server) => {
      await open("settings");
      expect(input().value).toBe(first);
      for (const value of values) {
        await type(input(), value);
        expect(await save()).toContain(saved);
        expect(String(server())).toBe(value);
        expect(input().value).toBe(value);
      }
    },
    30000,
  );

  it.each<[string, () => HTMLInputElement, string, object, () => unknown]>([
    ["k", k, "1", { k: 2 }, () => mock.settings.k],
    [
      "the waiting period",
      waiting,
      "9",
      { waitingPeriodDays: 7 },
      () => mock.settings.waitingPeriodDays,
    ],
  ])(
    "does not repeat its own save of %s that another tab took back",
    async (_, input, own, back, server) => {
      await open("settings");
      await type(input(), own);
      expect(await save()).toContain(saved);
      await elsewhere(back);
      await type(interval(), "10");
      expect(await save()).toContain(saved);
      expect(server()).toBe(Object.values(back)[0]);
      expect(input().value).toBe(String(Object.values(back)[0]));
      expect(mock.settings.checkInIntervalDays).toBe(10);
    },
    30000,
  );

  it("sees no conflict in a field that was saved before and not edited since", async () => {
    await open("settings");
    await type(waiting(), "9");
    expect(await save()).toContain(saved);
    await elsewhere({ waitingPeriodDays: 12 });
    await type(interval(), "10");
    expect(await save()).toContain(saved);
    expect(waiting().value).toBe("12");
    expect(mock.settings).toMatchObject({
      waitingPeriodDays: 12,
      checkInIntervalDays: 10,
    });
  }, 30000);

  it("is read again after a save when the tab returns", async () => {
    await open("settings");
    await type(waiting(), "9");
    expect(await save()).toContain(saved);
    await elsewhere({ waitingPeriodDays: 12 });
    const before = reads().length;
    await setVisibility("visible");
    expect(reads()).toHaveLength(before + 1);
    expect(waiting().value).toBe("12");
  }, 30000);

  it("sends the old value again when the refresh after the save failed", async () => {
    await open("settings");
    await elsewhere({ checkInIntervalDays: 12 });
    let stored = false;
    browser.hook = (path, method, when) => {
      if (isSave(path, method) && when === "after") stored = true;
      else if (stored && method === "GET")
        throw new TypeError("Failed to fetch");
    };
    await type(waiting(), "9");
    expect(await save()).toContain(saved);
    // The merged value of the other tab is known from the save itself.
    expect(interval().value).toBe("12");
    // The page knows them too: the form is opened again without an answer of the server.
    await click(button("Капсулы"));
    await click(button("Настройки"));
    await waitFor("the form", () =>
      document.querySelector(".activation-settings"),
    );
    expect(waiting().value).toBe("9");
    browser.hook = undefined;
    await type(waiting(), "7");
    expect(await save()).toContain(saved);
    expect(mock.settings.waitingPeriodDays).toBe(7);
    expect(waiting().value).toBe("7");
  }, 30000);

  it("saves the old value after a save whose answer was lost", async () => {
    await open("settings");
    loseAnswers(isSave);
    await type(waiting(), "9");
    expect(await save()).not.toContain(saved);
    browser.hook = undefined;
    expect(mock.settings.waitingPeriodDays).toBe(9);
    await type(waiting(), "7");
    expect(await save()).toContain(saved);
    expect(mock.settings.waitingPeriodDays).toBe(7);
    expect(waiting().value).toBe("7");
  }, 30000);

  it("claims no success after a lost answer when the settings could not be read either", async () => {
    await open("settings");
    let lost = false;
    loseAnswers((path, method) => (lost ||= isSave(path, method)));
    await type(waiting(), "9");
    expect(await save()).not.toContain(saved);
    browser.hook = undefined;
    await type(waiting(), "7");
    expect(await save()).toContain("«Период ожидания, дней»: 9");
    expect(waiting().value).toBe("9");
    await type(waiting(), "7");
    expect(await save()).toContain(saved);
    expect(mock.settings.waitingPeriodDays).toBe(7);
  }, 30000);

  it("keeps the edits when the save did not reach the server", async () => {
    await open("settings");
    browser.hook = (path, method, when) => {
      if (when === "before" && isSave(path, method))
        throw new TypeError("Failed to fetch");
    };
    await type(waiting(), "9");
    expect(await save()).not.toContain(saved);
    browser.hook = undefined;
    expect(waiting().value).toBe("9");
    expect(mock.settings.waitingPeriodDays).toBe(7);
    expect(await save()).toContain(saved);
    expect(mock.settings.waitingPeriodDays).toBe(9);
  }, 30000);

  it("keeps a value that was typed back when the tab returns or is refreshed", async () => {
    await open("settings");
    await elsewhere({ waitingPeriodDays: 9 });
    await type(waiting(), "8");
    await type(waiting(), "7");
    await setVisibility("visible");
    expect(waiting().value).toBe("7");
    await refresh();
    expect(waiting().value).toBe("7");
    expect(await save()).toContain("«Период ожидания, дней»: 9");
    expect(mock.settings.waitingPeriodDays).toBe(9);
  }, 30000);

  it("names a value of another tab that a save left as it was", async () => {
    await open("settings");
    loseAnswers(isSave);
    await type(waiting(), "9");
    expect(await save()).not.toContain(saved);
    browser.hook = undefined;
    await elsewhere({ waitingPeriodDays: 3 });
    expect(await save()).toContain("«Период ожидания, дней»: 3");
    expect(waiting().value).toBe("3");
    await type(interval(), "10");
    expect(await save()).toBe(saved);
  }, 30000);

  it("saves a value that another tab has saved too", async () => {
    await open("settings");
    await elsewhere({ waitingPeriodDays: 9 });
    await type(waiting(), "9");
    await type(interval(), "10");
    expect(await save()).toContain(saved);
    expect(mock.settings).toMatchObject({
      waitingPeriodDays: 9,
      checkInIntervalDays: 10,
    });
  }, 30000);

  it("shows what the server has after the save, not only what was sent", async () => {
    await open("settings");
    browser.hook = (path, method, when) => {
      // Another device saves right after this one.
      if (isSave(path, method) && when === "after")
        mock.settings = { ...mock.settings, waitingPeriodDays: 12 };
    };
    await type(waiting(), "9");
    await save();
    expect(waiting().value).toBe("12");
  }, 30000);

  it("ignores a read that was started before a save", async () => {
    await open("settings");
    const old = { ...mock.settings };
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    let first = true;
    browser.hook = async (path, method, when) => {
      if (path !== "/activation/settings" || method !== "GET" || !first) return;
      if (when === "before") return;
      first = false;
      await held;
      return Response.json(old);
    };
    await setVisibility("visible");
    await type(waiting(), "9");
    expect(await save()).toContain(saved);
    release();
    await settle(100);
    expect(waiting().value).toBe("9");
  }, 30000);

  it("shows no intermediate value of another tab after a refresh", async () => {
    await open("settings");
    await elsewhere({ waitingPeriodDays: 9 });
    await setVisibility("visible");
    expect(waiting().value).toBe("9");
    await elsewhere({ waitingPeriodDays: 7 });
    await refresh();
    expect(waiting().value).toBe("7");
  }, 30000);

  it("keeps what the owner is typing during a refresh", async () => {
    await open("settings");
    await type(waiting(), "5");
    await elsewhere({ checkInIntervalDays: 12 });
    await refresh();
    expect(waiting().value).toBe("5");
    expect(interval().value).toBe("12");
    expect(await save()).toContain(saved);
    expect(mock.settings).toMatchObject({
      waitingPeriodDays: 5,
      checkInIntervalDays: 12,
    });
  }, 30000);

  it("sends nothing by itself while the page stays open", async () => {
    await open("settings");
    const before = mock.calls.length;
    vi.useFakeTimers();
    await act(async () => void (await vi.advanceTimersByTimeAsync(600_000)));
    vi.useRealTimers();
    expect(mock.calls).toHaveLength(before);
  }, 30000);
});

describe("a trusted person with a new key", () => {
  const offers = () =>
    Array.from(document.querySelectorAll(".key-update button")).map((b) =>
      b.textContent!.trim(),
    );
  /** The other two have shares of every capsule; this person's key is new. */
  async function savedWithout() {
    const client = new CabinetApi(api, owner);
    const codes = mock.fixtures();
    for (const p of mock.persons) await client.comparePerson(p, codes[p.id]);
    const person = mock.persons[2];
    person.keyStatus = "UNVERIFIED";
    await client.updateSettings({ ...mock.settings, k: 1 } as Settings);
    await client.create({
      title: "A",
      text: "text",
      files: [],
      recipientIds: [mock.persons[0].id],
      releaseDelayDays: 0,
    });
    return person;
  }

  it("is offered for a comparison although nothing else is missing", async () => {
    const person = await savedWithout();
    await open();
    await waitFor("the notice", () => offers().length);
    expect(offers()).toEqual([`Сверить код: ${person.name}`]);
    expect(text()).toContain("нет долей ключей");
    await click(button(`Сверить код: ${person.name}`));
    expect(dialog()!.textContent).toContain(person.name);
  }, 30000);

  it("is not offered while the server refuses a comparison", async () => {
    await savedWithout();
    mock.activation.state = "AWAITING_CONFIRMATION";
    await open();
    await settle(100);
    expect(offers()).toEqual([]);
  }, 30000);

  it("is not offered before the first capsule", async () => {
    await open();
    await settle(100);
    expect(offers()).toEqual([]);
  }, 30000);
});

it("shows an expired invitation whose name was deleted", async () => {
  mock.expireInvitation(mock.persons[0].id);
  await open("people");
  const card = document.querySelector(".person-card")!;
  expect(card.textContent).toContain("Имя удалено");
  expect(card.textContent).toContain("Приглашение не приняли вовремя");
  expect(card.textContent).toContain("добавьте человека заново");
  expect(card.textContent).not.toContain("undefined");
  // Only a deletion is possible.
  expect(
    Array.from(card.querySelectorAll("button"), (b) => b.textContent),
  ).toEqual(["Удалить"]);
  await click(card.querySelector("button")!);
  expect(dialog()!.textContent).toContain("Имя удалено");
});

it("names the person whose key is lost", async () => {
  mock.capsules.set("c1", {
    ownerId: owner.session.ownerId,
    meta: {
      id: "c1",
      keyVersion: 0,
      recipientIds: [mock.persons[0].id],
      encryptedTitle: "AAAA",
      ownerWrappedKey: "AAAA",
    },
  });
  mock.persons[0].keyStatus = "LOST";
  await open("activation");
  expect(text()).toContain("Ключ потерян: Получатель 1");
}, 30000);

describe("editing a saved capsule", () => {
  const editButton = () => button(/^Изменить капсулу: /);
  const stored = () => [...mock.capsules.values()][0];
  const closed = () => waitFor("the closed dialog", () => !dialog());
  const loaded = () =>
    waitFor("the form", () => document.querySelector("textarea"));
  const refresh = async () => {
    const before = mock.calls.length;
    await click(button("Обновить данные"));
    await waitFor("the refresh", () => mock.calls.length > before);
    await settle(100);
  };
  beforeEach(async () => {
    const client = new CabinetApi(api, owner);
    for (const p of mock.persons)
      await client.comparePerson(p, mock.fixtures()[p.id]);
    await client.create({
      title: "Письмо",
      text: "Старый текст",
      files: [],
      recipientIds: [mock.persons[0].id],
      releaseDelayDays: 0,
    });
  }, 30000);
  /** The codes count only in the session of this page. */
  async function compareAll() {
    await click(button("Близкие люди"));
    await waitFor("the list", () => document.querySelector(".person-card"));
    for (const p of mock.persons) {
      const card = Array.from(document.querySelectorAll(".person-card")).find(
        (c) => c.textContent!.includes(p.name),
      )!;
      await click(
        Array.from(card.querySelectorAll("button")).find(
          (b) => b.textContent!.trim() === "Повторить сверку",
        )!,
      );
      await type(field("Код с другого устройства"), mock.fixtures()[p.id]);
      await click(button("Подтвердить совпадение"));
      await closed();
      await settle(100);
    }
    await click(button("Капсулы"));
    await waitFor("the capsules", () => document.querySelector("article"));
    await settle(100);
  }

  it.each([
    "CHECK_IN_PENDING",
    "AWAITING_CONFIRMATION",
    "WAITING_PERIOD",
    "RELEASED",
  ])(
    "is refused with a reason in %s",
    async (state) => {
      mock.activation.state = state;
      await open();
      for (const b of [editButton(), button("Удалить")]) {
        expect(b.disabled).toBe(true);
        expect(b.getAttribute("aria-describedby")).toBe("state-block");
      }
      expect(document.getElementById("state-block")!.textContent).toMatch(
        /недоступны/,
      );
    },
    30000,
  );

  it("shows a recipient whom another tab added after this page was loaded", async () => {
    await open();
    const other = new CabinetApi(browser.tab(), owner);
    const { personId } = await other.invite({
      name: "Марат",
      phone: "+77010000499",
      roles: ["RECIPIENT"],
    });
    mock.acceptAll();
    const recipientIds = [mock.persons[0].id, personId];
    await other.api.request(
      `/capsules/${stored().meta.id}`,
      "PATCH",
      { recipientIds },
      true,
    );
    await click(editButton());
    await loaded();
    expect(field("Марат").checked).toBe(true);
    // Nothing was changed here, so nothing is sent.
    await click(button("Сохранить изменения"));
    await closed();
    expect(text()).toContain("Изменений не было");
    expect(stored().meta.recipientIds).toEqual(recipientIds);
  }, 30000);

  it("is not offered for an unfinished first save", async () => {
    stored().meta.keyVersion = 0;
    await open();
    expect(() => editButton()).toThrow();
    expect(button("Удалить").disabled).toBe(false);
  }, 30000);

  it("saves a new text, says who confirms and keeps the focus", async () => {
    await open();
    await compareAll();
    const start = editButton();
    await click(start);
    await loaded();
    expect(dialog()!.contains(document.activeElement)).toBe(true);
    await type(field("Сообщение"), "Новый текст");
    await click(button("Сохранить изменения"));
    await closed();
    await waitFor("the message", () => text().includes("Изменения сохранены."));
    expect(text()).toContain("Для передачи нужны подтверждения 2 из 2");
    expect(stored().meta.keyVersion).toBe(2);
    await settle(100);
    expect(document.activeElement).toBe(editButton());
    await click(button(/Письмо/));
    await waitFor("the new text", () => text().includes("Новый текст"));
  }, 60000);

  it("asks before a changed form closes, also for Back and for leaving the page", async () => {
    await open();
    await click(editButton());
    await loaded();
    const leave = () => {
      const event = new Event("beforeunload", { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    };
    expect(leave()).toBe(false);
    await type(field("Сообщение"), "Другой текст");
    expect(leave()).toBe(true);
    await goBack();
    expect(text()).toContain("Сохранённая капсула останется прежней.");
    await click(button("Закрыть и удалить введённое"));
    await closed();
    // The next form starts from the capsule, not from the discarded text.
    await click(editButton());
    await loaded();
    expect(field("Сообщение").value).toBe("Старый текст");
    await press("Escape");
    expect(dialog()).toBeNull();
    expect(document.activeElement).toBe(editButton());
  }, 30000);

  it("sends nothing without a change and says so", async () => {
    await open();
    await click(editButton());
    await loaded();
    const before = mock.calls.length;
    await click(button("Сохранить изменения"));
    await closed();
    expect(text()).toContain("Изменений не было");
    expect(mock.calls).toHaveLength(before);
  }, 30000);

  it("holds the key update back until the form is closed", async () => {
    await open();
    await compareAll();
    await click(editButton());
    await loaded();
    // A cancellation on another device; the page behind the form reads the new state.
    mock.rekeyBaseline.set(stored().meta.id, 1);
    await refresh();
    expect(text()).toContain("нужны новые ключи");
    expect(stored().meta.keyVersion).toBe(1);
    expect(stored().meta.uploadPending).toBeFalsy();
    await press("Escape");
    await closed();
    await waitFor("the update", () => stored().meta.keyVersion === 2);
    await waitFor("the result", () =>
      text().includes("Ключи капсул обновлены"),
    );
  }, 60000);
});
