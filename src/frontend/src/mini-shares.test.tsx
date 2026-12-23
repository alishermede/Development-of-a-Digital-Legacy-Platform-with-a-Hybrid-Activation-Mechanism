// @vitest-environment mura-dom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act } from "react";
import { MockServer } from "../dev/mock-server.mjs";
import {
  generateIdentity,
  openSealed,
  type Identity,
} from "../../crypto-core/src/index";
import { MiniConnected } from "./MiniConnected";
import { CLOSE_AFTER_MS } from "./MiniKeyCheck";
import i18n from "./i18n";
import { MiniApi, MiniClient, MiniKeyStore } from "./mini-api";
import { fromBase64, toBase64 } from "./owner-api";
import { sealedCapsule } from "./mini-test-release";
import { button, click, press, renderDom, text, waitFor } from "./test-dom";

const initData = "fixture&start_param=inv_token";
const memory = new Map<string, string>();
const storage = {
  getItem: async (k: string) => ({ value: memory.get(k) ?? null }),
  setItem: async (k: string, v: string) => void memory.set(k, v),
  deleteItem: async (k: string) => void memory.delete(k),
};
let mock: MockServer, mine: Identity;
let refuse: ((path: string, method: string) => Response | void) | undefined;
let page: Awaited<ReturnType<typeof renderDom>> | undefined;
const sent = (path: string, method = "POST") =>
  mock.calls.filter((c) => c.path === "/mini" + path && c.method === method);
const reports = () => mock.calls.filter((c) => /invalid-shares$/.test(c.path));
const has = (name: string) =>
  Array.from(document.querySelectorAll("button")).some(
    (b) => b.textContent === name,
  );

beforeEach(async () => {
  memory.clear();
  sessionStorage.clear();
  await i18n.changeLanguage("ru");
  mock = await new MockServer().init();
  refuse = undefined;
  mine = await generateIdentity();
  mock.miniPublicKey = toBase64(mine.publicKey);
  await new MiniKeyStore(storage).save(mine);
  vi.stubGlobal(
    "fetch",
    async (url: string, init: RequestInit) =>
      // The request reaches the fixture only when the test does not answer it.
      refuse?.(url.replace("/api/v1/mini", ""), init.method!) ??
      mock.fetch(url, init),
  );
});
afterEach(async () => {
  // unmount() waits on real time.
  vi.useRealTimers();
  await page?.unmount();
  page = undefined;
  vi.unstubAllGlobals();
});
const idle = () =>
  waitFor("the screen", () =>
    document.querySelector('.mini-actions [aria-busy="false"]'),
  );
async function open(props: { keyCheck?: boolean; close?: () => void } = {}) {
  page = await renderDom(
    <MiniConnected
      initData={initData}
      invitationToken=""
      storage={storage}
      {...props}
    />,
  );
  await idle();
}
async function tap(name: string) {
  await click(button(name));
  await idle();
}

describe("a capsule that does not open", () => {
  const ids = ["p1", "p2", "p3"];
  async function released(
    values: (
      c: Awaited<ReturnType<typeof sealedCapsule>>,
    ) => Promise<(string | undefined)[]> | (string | undefined)[],
    { canSend = [true, true, true], k = 2, verified = true } = {},
  ) {
    const made = await sealedCapsule(mine.publicKey, { k });
    const sealedShares = await values(made);
    mock.miniSetup({
      capsule: {
        ...made.capsule,
        persons: ids.map((id, i) => ({
          id,
          sealedShare: sealedShares[i],
          canSend: canSend[i],
        })),
      },
      verified,
    });
    return made;
  }

  it("asks for new shares with all of them when nobody can tell the bad one, and opens after an answer", async () => {
    const made = await released(async (c) => [
      c.sealed[0],
      await c.falseShare(1),
      undefined,
    ]);
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Мы попросили доверенных лиц передать новые");
    expect(reports()).toHaveLength(1);
    expect(reports()[0].body).toEqual({
      sealedShares: mock.miniCapsule.persons
        .map((p: any) => p.sealedShare)
        .filter(Boolean),
    });
    expect(mock.calls.some((c) => c.path.endsWith("/content"))).toBe(false);
    await tap("Открыть капсулу");
    expect(text()).toContain("раз в сутки");
    mock.miniNewShare("p3", made.sealed[2]);
    await tap("Открыть капсулу");
    expect(text()).toContain("Тайный текст");
    expect(text()).not.toContain("части ключа не подошли");
    expect(reports()).toHaveLength(2);
  });
  it("names only the shares that do not open when the others are too few", async () => {
    const made = await released((c) => [
      c.sealed[0],
      c.damaged(1),
      c.damaged(2),
    ]);
    await open();
    await tap("Открыть капсулу");
    expect(reports()[0].body.sealedShares).toEqual([
      made.damaged(1),
      made.damaged(2),
    ]);
  });
  it("reports the shares that open too when they are enough and still do not work", async () => {
    await released(async (c) => [
      c.sealed[0],
      await c.falseShare(1),
      c.damaged(2),
    ]);
    await open();
    await tap("Открыть капсулу");
    expect(reports()[0].body.sealedShares).toHaveLength(3);
  });
  it("opens with k good shares and reports nothing, also when a false share claims another split", async () => {
    await released(async (c) => {
      const other = c.shares[0].slice();
      other[2] = 3;
      other[3] = 4;
      return [await c.seal(other), c.sealed[1], c.sealed[2]];
    });
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Тайный текст");
    expect(text()).toContain("неподходящие доли: 1");
    expect(reports()).toHaveLength(0);
  });
  it("reports the only copy of the key when it is damaged", async () => {
    await released((c) => [c.damaged(0), undefined, undefined], { k: 1 });
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Мы попросили доверенных лиц");
    expect(text()).not.toContain("прежнего ключа");
  });
  it("says that the capsule cannot be opened when too few persons are left", async () => {
    await released(
      async (c) => [await c.falseShare(0), c.damaged(1), undefined],
      { canSend: [false, true, false], k: 3 },
    );
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Открыть эту капсулу нельзя");
    expect(mock.miniCapsule.reports).toHaveLength(0);
  });
  it("asks five times at most", async () => {
    await released((c) => [c.damaged(0), c.damaged(1), undefined]);
    let now = Date.now();
    mock.now = () => now;
    await open();
    for (let i = 0; i < 5; i++) {
      await tap("Открыть капсулу");
      expect(text()).toContain("Мы попросили доверенных лиц");
      now += 86400000;
    }
    await tap("Открыть капсулу");
    expect(text()).toContain("уже просили пять раз");
  });
  it("asks to open again when a new share arrived meanwhile", async () => {
    const made = await released((c) => [c.sealed[0], c.damaged(1), undefined]);
    await open();
    refuse = (path) => {
      if (path.endsWith("/invalid-shares"))
        mock.miniCapsule.persons[1].sealedShare = made.sealed[1];
    };
    await tap("Открыть капсулу");
    expect(text()).toContain("пришла новая часть ключа");
    await tap("Открыть капсулу");
    expect(text()).toContain("Тайный текст");
  });
  it("explains a key that was not compared, and shares for the key before the replacement", async () => {
    await released((c) => [c.sealed[0], c.damaged(1), undefined], {
      verified: false,
    });
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("не сверен с владельцем");
    mine = await generateIdentity();
    await new MiniKeyStore(storage).save(mine);
    mock.miniPublicKey = toBase64(mine.publicKey);
    await tap("Открыть капсулу");
    expect(text()).toContain("для прежнего ключа");
  });
  it.each([
    [
      "no answer",
      () => {
        throw new TypeError("Failed to fetch");
      },
    ],
    ["503", () => Response.json({}, { status: 503 })],
  ])("does not claim that anybody was asked after %s", async (_, answer) => {
    await released((c) => [c.damaged(0), c.damaged(1), undefined]);
    refuse = (path) =>
      path.endsWith("/invalid-shares") ? answer() : undefined;
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Мы не знаем, дошла ли просьба");
    expect(text()).not.toContain("Мы попросили");
  });
  it("does not report when the shares were not received", async () => {
    await released((c) => [c.damaged(0), c.damaged(1), undefined]);
    refuse = (path, method) => {
      if (/^\/capsules\/[^/]+$/.test(path) && method === "GET")
        throw new TypeError("Failed to fetch");
    };
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("Проверьте соединение");
    expect(reports()).toHaveLength(0);
  });
  it("tells it in Kazakh next to the button", async () => {
    await released((c) => [c.damaged(0), c.damaged(1), undefined]);
    await i18n.changeLanguage("kk");
    await open();
    await tap("Капсуланы ашу");
    expect(
      document.querySelector(".mini-card .mini-message")!.textContent,
    ).toContain("Біз сенімді адамдардан жаңа бөліктерді жіберуді сұрадық");
  });
});

describe("a request for a new share", () => {
  const recipientId = crypto.randomUUID();
  async function asked(state: "RELEASED" | "AWAITING_CONFIRMATION") {
    const recipient = await generateIdentity();
    const { capsule, sealed, shares } = await sealedCapsule(mine.publicKey);
    mock.miniSetup({
      trusted: {
        personId: crypto.randomUUID(),
        state,
        activationId: crypto.randomUUID(),
        capsules: [
          {
            capsuleId: capsule.id,
            keyVersion: 1,
            sealedShare: sealed[0],
            recipients: [
              { recipientId, publicKey: toBase64(recipient.publicKey) },
            ],
          },
        ],
      },
    });
    return { recipient, share: shares[0] };
  }
  const post = () =>
    mock.calls.filter(
      (c) => /confirmations/.test(c.path) && c.method === "POST",
    );

  it("is explained without a confirmation of the event and answered with one tap", async () => {
    const { recipient, share } = await asked("RELEASED");
    await open();
    expect(text()).toContain("отправитель: Тестовый владелец");
    expect(text()).toContain("Подтверждать событие ещё раз не нужно");
    expect(text()).toContain("Больше ничего не изменится");
    expect(has("Подтвердить событие")).toBe(false);
    await tap("Передать часть ключа");
    expect(text()).toContain("Часть ключа передана");
    expect(text()).not.toContain("Подтверждение записано");
    expect(has("Передать часть ключа")).toBe(false);
    expect(post()).toHaveLength(1);
    // The fixture verified the signature over the exact bytes; the recipient can open the share.
    expect(
      await openSealed(
        recipient,
        fromBase64(post()[0].body.items[0].sealedShare),
      ),
    ).toEqual(share);
    expect(mock.auditEvents[0].type).toBe("SHARE_SENT");
  });
  it("says that it is over when somebody closed it", async () => {
    await asked("RELEASED");
    await open();
    mock.miniTrusted.open = false;
    await tap("Передать часть ключа");
    expect(text()).toContain("её больше не просят");
    await tap("Обновить");
    expect(has("Передать часть ключа")).toBe(false);
  });
  it("never confirms the event instead of sending a share, or the other way round", async () => {
    const client = () =>
      new MiniClient(new MiniApi(initData), new MiniKeyStore(storage));
    await asked("AWAITING_CONFIRMATION");
    await expect(
      client().sendNewShare("a3073587-5d12-4b96-94c8-1bfc7ea77879"),
    ).rejects.toThrow("TASK_CHANGED");
    await open();
    await tap("Подтвердить событие");
    mock.miniTrusted.state = "RELEASED";
    mock.miniTrusted.open = true;
    await tap("Я подтверждаю событие");
    expect(text()).toContain("ничего не отправлено");
    expect(post()).toHaveLength(0);
  });
  it("does not ask to confirm the event on an old screen after the release", async () => {
    await asked("AWAITING_CONFIRMATION");
    await open();
    mock.miniTrusted.state = "RELEASED";
    mock.miniTrusted.open = true;
    await tap("Подтвердить событие");
    expect(text()).toContain("ничего не отправлено");
    expect(has("Я подтверждаю событие")).toBe(false);
  });
  it("leaves the ordinary confirmation as it was", async () => {
    await asked("AWAITING_CONFIRMATION");
    await open();
    expect(has("Передать часть ключа")).toBe(false);
    await tap("Подтвердить событие");
    await tap("Я подтверждаю событие");
    expect(text()).toContain("Подтверждение записано.");
    expect(mock.auditEvents[0].type).toBe("CONFIRMED");
  });
});

describe("the key check by the button of the bot", () => {
  beforeEach(() => mock.miniSetup({}));
  const pass = (ms: number) =>
    act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
  const visibility = (state: "visible" | "hidden") =>
    act(async () => {
      Object.defineProperty(document, "visibilityState", {
        configurable: true,
        get: () => state,
      });
      document.dispatchEvent(new Event("visibilitychange"));
    });
  afterEach(() => {
    delete (document as { visibilityState?: unknown }).visibilityState;
  });
  /** The countdown on fake time; everything before it runs on real time. */
  async function passed(close?: () => void) {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    page = await renderDom(
      <MiniConnected
        initData={initData}
        invitationToken=""
        storage={storage}
        keyCheck
        close={close}
      />,
    );
    for (let i = 0; i < 200 && !text().includes("Ключ на месте"); i++)
      await act(async () => void (await new Promise(setImmediate)));
    expect(text()).toContain("Ключ на месте");
  }

  it("runs once, shows the result, then closes", async () => {
    const close = vi.fn();
    await passed(close);
    await pass(CLOSE_AFTER_MS - 100);
    expect(close).not.toHaveBeenCalled();
    expect(text()).toContain("закроется само");
    await pass(200);
    expect(close).toHaveBeenCalledTimes(1);
    // The client did nothing: the app stays usable and does not try again.
    expect(text()).toContain("Приложение можно закрыть");
    await pass(60000);
    expect(close).toHaveBeenCalledTimes(1);
    expect(sent("/key-check")).toHaveLength(1);
    vi.useRealTimers();
    await tap("Обновить");
    expect(sent("/key-check")).toHaveLength(1);
  });
  it("counts only the time when the person can see the result", async () => {
    const close = vi.fn();
    await passed(close);
    await visibility("hidden");
    await pass(CLOSE_AFTER_MS * 3);
    expect(close).not.toHaveBeenCalled();
    await visibility("visible");
    await pass(CLOSE_AFTER_MS - 100);
    expect(close).not.toHaveBeenCalled();
    await pass(200);
    expect(close).toHaveBeenCalledTimes(1);
  });
  it.each<[string, () => Promise<unknown>]>([
    [
      "a touch",
      () =>
        act(
          async () =>
            void document.body.dispatchEvent(
              new Event("pointerdown", { bubbles: true }),
            ),
        ),
    ],
    ["a key", () => press("Tab")],
    ["the button", () => click(button("Остаться в приложении"))],
  ])("stays open after %s", async (_, touch) => {
    const close = vi.fn();
    await passed(close);
    await touch();
    await pass(CLOSE_AFTER_MS * 3);
    expect(close).not.toHaveBeenCalled();
    expect(text()).toContain("Приложение можно закрыть");
  });
  it("works in a client that cannot close the app", async () => {
    await open({ keyCheck: true });
    expect(text()).toContain("Ключ на месте. Больше ничего делать не нужно.");
    expect(text()).toContain("Приложение можно закрыть");
    expect(text()).not.toContain("закроется само");
  });
  it("does nothing without the parameter", async () => {
    await open({ close: () => {} });
    expect(text()).not.toContain("Проверка ключа");
    expect(mock.calls.some((c) => /key-check/.test(c.path))).toBe(false);
  });
  it.each<[string, () => unknown, string]>([
    ["is missing", () => memory.clear(), "На этом телефоне нет вашего ключа"],
    ["is damaged", () => memory.set("mura_identity_v1", "bad"), "повреждён"],
    [
      "is another one",
      async () => new MiniKeyStore(storage).save(await generateIdentity()),
      "не подходит к зарегистрированному",
    ],
    [
      "is refused by the server",
      () => {
        refuse = (path, method) =>
          path === "/key-check" && method === "POST"
            ? Response.json({ code: "KEY_CHECK_FAILED" }, { status: 422 })
            : undefined;
      },
      "не подходит к зарегистрированному",
    ],
  ])(
    "leads to the report of a loss when the key %s, and changes nothing itself",
    async (_, prepare, reason) => {
      await prepare();
      const before = memory.get("mura_identity_v1");
      const close = vi.fn();
      await open({ keyCheck: true, close });
      expect(text()).toContain(reason);
      expect(text()).toContain("на другом телефоне");
      expect(text()).not.toContain("Приложение можно закрыть");
      await click(button("Ключа больше нет"));
      expect(document.activeElement!.getAttribute("aria-label")).toBe(
        "Потеря ключа",
      );
      expect(memory.get("mura_identity_v1")).toBe(before);
      expect(sent("/key/lost")).toHaveLength(0);
      expect(sent("/key", "PUT")).toHaveLength(0);
      await tap("Подтвердить потерю");
      expect(sent("/key/lost")).toHaveLength(1);
      expect(text()).not.toContain("Проверка ключа");
      expect(has("Создать и зарегистрировать новый ключ")).toBe(true);
      expect(close).not.toHaveBeenCalled();
    },
  );
  it("does not suggest a loss when only the connection failed, and checks again on request", async () => {
    refuse = () => {
      throw new TypeError("Failed to fetch");
    };
    await open({ keyCheck: true });
    expect(text()).toContain("Проверьте соединение");
    expect(text().match(/Проверьте соединение/g)).toHaveLength(1);
    expect(has("Ключа больше нет")).toBe(false);
    // One button repeats everything.
    expect(has("Повторить подключение")).toBe(false);
    refuse = undefined;
    await tap("Проверить ещё раз");
    expect(text()).toContain("Ключ на месте");
  });
  it("does not suggest a loss when the storage does not answer", async () => {
    const getItem = storage.getItem;
    storage.getItem = async () => {
      throw new Error("STORAGE_TIMEOUT");
    };
    try {
      await open({ keyCheck: true });
      expect(text()).toContain("Хранилище ключей не ответило");
      expect(has("Ключа больше нет")).toBe(false);
    } finally {
      storage.getItem = getItem;
    }
  });
  it("says what to do when the key was reported lost, and when there is none yet", async () => {
    mock.miniKeyLost = true;
    await open({ keyCheck: true });
    expect(text()).toContain("уже отмечен как потерянный");
    await page!.unmount();
    mock.miniKeyLost = false;
    mock.miniPublicKey = "";
    await open({ keyCheck: true });
    expect(text()).toContain("Проверять пока нечего");
    expect(sent("/key-check")).toHaveLength(0);
  });
});
