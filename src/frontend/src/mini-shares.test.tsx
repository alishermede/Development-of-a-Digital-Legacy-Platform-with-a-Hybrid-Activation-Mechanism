// @vitest-environment mura-dom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act } from "react";
import { MockServer } from "../dev/mock-server.mjs";
import {
  encodeEnvelope,
  generateIdentity,
  openSealed,
  type Identity,
} from "../../crypto-core/src/index";
import * as core from "../../crypto-core/src/index";
import { MiniConnected } from "./MiniConnected";
import { CLOSE_AFTER_MS, keyFault } from "./MiniKeyCheck";
import i18n from "./i18n";
import { MiniApi, MiniClient, MiniError, MiniKeyStore } from "./mini-api";
import { fromBase64, toBase64 } from "./owner-api";
import { sealedCapsule } from "./mini-test-release";
import {
  button,
  click,
  press,
  renderDom,
  settle,
  text,
  waitFor,
} from "./test-dom";

vi.mock("../../crypto-core/src/index", async (original) => ({
  ...(await original<typeof core>()),
}));

const initData = "fixture&start_param=inv_token";
const memory = new Map<string, string>();
const restorable = new Set<string>();
const storage = {
  getItem: async (k: string) => ({
    value: memory.get(k) ?? null,
    canRestore: restorable.has(k),
  }),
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
  restorable.clear();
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
async function open(
  props: {
    keyCheck?: boolean;
    close?: () => void;
    invitationToken?: string;
  } = {},
) {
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
  it("asks nobody when the shares are good but the title has a newer format", async () => {
    const made = await released((c) => c.sealed);
    const title = fromBase64(made.capsule.encryptedTitle);
    title[0] = 2;
    mock.miniCapsule.encryptedTitle = toBase64(title);
    await open();
    await tap("Открыть капсулу");
    expect(text()).toContain("в более новом формате");
    expect(reports()).toHaveLength(0);
  });
  it("sends equal shares once", async () => {
    await released((c) => [c.damaged(0), c.damaged(0), undefined]);
    await open();
    await tap("Открыть капсулу");
    expect(reports()[0].body.sealedShares).toHaveLength(1);
    expect(text()).toContain("Мы попросили доверенных лиц");
  });
  it.each([
    [401, "UNAUTHENTICATED", "Откройте приложение заново через бота"],
    [403, "NOT_AVAILABLE", "Действие недоступно"],
    [404, "NOT_FOUND", "Сервер не нашёл этих данных"],
  ])(
    "gives the real reason when the report is refused with %s",
    async (status, code, reason) => {
      await released((c) => [c.damaged(0), c.damaged(1), undefined]);
      refuse = (path) =>
        path.endsWith("/invalid-shares")
          ? Response.json({ code }, { status })
          : undefined;
      await open();
      await tap("Открыть капсулу").catch(() => {});
      expect(text()).toContain(reason);
      expect(text()).not.toContain("Мы не знаем");
    },
    30000,
  );
  it("names the capsule that did not open, not the others", async () => {
    const { capsule } = await released((c) => [
      c.damaged(0),
      c.damaged(1),
      undefined,
    ]);
    refuse = (path) =>
      path === "/capsules"
        ? Response.json(
            [crypto.randomUUID(), capsule.id].map((id) => ({
              id,
              ownerName: "Людмила",
              status: "AVAILABLE",
            })),
          )
        : undefined;
    await open();
    const buttons = Array.from(document.querySelectorAll("button")).filter(
      (b) => b.textContent === "Открыть капсулу",
    );
    expect(buttons).toHaveLength(2);
    await click(buttons[1]);
    await idle();
    expect(buttons[0].parentElement!.textContent).not.toContain("не открылась");
    expect(buttons[1].parentElement!.textContent).toContain("не открылась");
  });
  it.each([true, false])(
    "wipes the secret key after an opening (it opens: %s)",
    async (opens) => {
      await released((c) =>
        opens ? c.sealed : [c.damaged(0), c.damaged(1), undefined],
      );
      const read = vi.spyOn(MiniKeyStore.prototype, "read");
      try {
        const client = new MiniClient(
          new MiniApi(initData),
          new MiniKeyStore(storage),
        );
        await client.open(mock.miniCapsule.id).catch(() => {});
        const keys = await Promise.all(read.mock.results.map((r) => r.value));
        expect(keys).toHaveLength(1);
        expect(keys[0].secretKey.every((b: number) => b === 0)).toBe(true);
      } finally {
        read.mockRestore();
      }
    },
  );
  it("asks five times in 30 days at most", async () => {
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
    expect(text()).toContain("уже просили пять раз за последние 30 дней");
    now += 25 * 86400000;
    await tap("Открыть капсулу");
    expect(text()).toContain("Мы попросили доверенных лиц");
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
    const { capsule, seal, shares } = await sealedCapsule(mine.publicKey);
    const envelope = await encodeEnvelope(shares[0], {
      capsuleId: capsule.id,
      keyVersion: 1,
      recipients: [{ recipientId, publicKey: recipient.publicKey }],
    });
    mock.miniSetup({
      trusted: {
        personId: crypto.randomUUID(),
        state,
        activationId: crypto.randomUUID(),
        capsules: [
          {
            capsuleId: capsule.id,
            keyVersion: 1,
            sealedShare: await seal(envelope),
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
    expect(text()).toContain("Нужна ваша часть");
    expect(text()).toContain("Это не подтверждение события");
    expect(text()).toContain("с вашей частью капсула может открыться");
    expect(text()).toContain(
      "Если владелец на связи, не передавайте свою часть",
    );
    // Also asked: persons who never confirmed and never sent a share.
    expect(text()).not.toMatch(/нов\S+ копи|ещё раз|ничего не изменится/);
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
  it("says that it is over when the shares are gone, without a word about a confirmation", async () => {
    await asked("RELEASED");
    await open();
    refuse = (path) =>
      path.startsWith("/confirmations/")
        ? Response.json({ code: "NOT_FOUND" }, { status: 404 })
        : undefined;
    await tap("Передать часть ключа");
    expect(text()).toContain("её больше не просят");
    expect(text()).not.toContain("Подтвердить событие");
  });
  it("is not called a failure when only the refresh failed", async () => {
    await asked("RELEASED");
    await open();
    refuse = () => {
      if (post().length) throw new TypeError("Failed to fetch");
    };
    await tap("Передать часть ключа");
    expect(text()).toContain("Часть ключа передана");
    expect(text()).toContain("обновить экран не удалось");
    expect(text()).not.toContain("Не удалось выполнить действие");
  });
  it("does not speak of a confirmation when the phone's clock is wrong", async () => {
    await asked("RELEASED");
    await open();
    mock.now = () => Date.now() + 3600000;
    await tap("Передать часть ключа");
    expect(text()).toContain("дату и время телефона");
    expect(text()).not.toContain("повторите подтверждение");
  });
  it("signs nothing for another owner than the one on the card", async () => {
    await asked("RELEASED");
    const task = await mock.fetch(
      "/api/v1/mini/confirmations/a3073587-5d12-4b96-94c8-1bfc7ea77879",
      { headers: { "X-Telegram-Init-Data": initData } },
    );
    const other = { ...(await task.json()), ownerId: crypto.randomUUID() };
    refuse = (path, method) =>
      path.startsWith("/confirmations/") && method === "GET"
        ? Response.json(other)
        : undefined;
    await open();
    await tap("Передать часть ключа");
    expect(post()).toHaveLength(0);
    expect(text()).not.toContain("Часть ключа передана");
  });
  it("replaces an open confirmation when the release happens meanwhile", async () => {
    await asked("AWAITING_CONFIRMATION");
    await open();
    await tap("Подтвердить событие");
    expect(has("Я подтверждаю событие")).toBe(true);
    mock.miniTrusted.state = "RELEASED";
    mock.miniTrusted.open = true;
    await tap("Обновить");
    expect(has("Передать часть ключа")).toBe(true);
    expect(has("Я подтверждаю событие")).toBe(false);
  });
  it("withdraws a confirmation, but not after the waiting period began", async () => {
    await asked("AWAITING_CONFIRMATION");
    await open();
    await tap("Подтвердить событие");
    await tap("Я подтверждаю событие");
    await tap("Отозвать подтверждение");
    expect(text()).toContain("Подтверждение отозвано.");
    expect(has("Подтвердить событие")).toBe(true);
    await tap("Подтвердить событие");
    await tap("Я подтверждаю событие");
    const { activationId } = mock.miniTrusted;
    mock.miniTrusted.state = "WAITING_PERIOD";
    const api = new MiniApi(initData);
    const owner = "a3073587-5d12-4b96-94c8-1bfc7ea77879";
    await expect(api.withdraw(owner, activationId)).rejects.toMatchObject({
      code: "WAITING_PERIOD",
    });
    await expect(
      api.withdraw(owner, crypto.randomUUID()),
    ).rejects.toMatchObject({ code: "STALE_ACTIVATION" });
  });
  it.each(["AWAITING_CONFIRMATION", "RELEASED"] as const)(
    "keeps the app open after a key check (%s)",
    async (state) => {
      await asked(state);
      await open({ keyCheck: true, close: () => {} });
      expect(text()).toContain("Ключ на месте.");
      expect(text()).toContain("Ниже есть просьба, которая ждёт вашего ответа");
      expect(text()).not.toContain("закроется само");
      expect(text()).not.toContain("можно закрыть");
    },
  );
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
  const realTimeout = setTimeout;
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
      await act(
        async () => void (await new Promise((done) => realTimeout(done, 0))),
      );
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
    expect(text()).toContain("Ключ на месте. Проверка закончена.");
    expect(text()).toContain("Приложение можно закрыть");
    expect(text()).not.toContain("закроется само");
  });
  it("keeps the app open when an invitation waits for an answer", async () => {
    mock.miniInvitationUsed = false;
    await open({
      keyCheck: true,
      close: () => {},
      invitationToken: "token",
    });
    expect(text()).toContain("Вас приглашают");
    expect(text()).toContain("Ниже есть просьба");
    expect(text()).not.toContain("закроется само");
  });
  it("starts no countdown before the requests of the person are loaded", async () => {
    let answer!: () => void;
    const wait = new Promise<void>((done) => (answer = done));
    const through = globalThis.fetch;
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      if (url.endsWith("/me") && sent("/key-check").length) await wait;
      return through(url, init);
    });
    // Not open(): it waits for the end of the load, and two act() calls must not overlap.
    page = await renderDom(
      <MiniConnected
        initData={initData}
        invitationToken=""
        storage={storage}
        keyCheck
        close={() => {}}
      />,
    );
    await waitFor("the check", () => sent("/key-check").length === 1);
    await settle(50);
    expect(text()).toContain("Проверяем ключ…");
    expect(text()).not.toContain("закроется само");
    answer();
    await idle();
    expect(text()).toContain("закроется само");
  });
  it("shows an error of the refresh after a pass and does not close", async () => {
    refuse = (path) =>
      path === "/capsules" ? Response.json({}, { status: 503 }) : undefined;
    await open({ keyCheck: true, close: () => {} });
    expect(text()).toContain("Ключ на месте.");
    expect(text()).toContain("Не удалось выполнить действие");
    expect(text()).not.toContain("закроется само");
  });
  it("shows an error of the refresh also when the key is missing", async () => {
    memory.clear();
    refuse = (path) =>
      path === "/capsules" ? Response.json({}, { status: 503 }) : undefined;
    await open({ keyCheck: true });
    expect(text()).toContain("На этом телефоне нет вашего ключа");
    expect(text()).toContain("Не удалось выполнить действие");
  });
  it("finishes a replacement of the key before it checks", async () => {
    // The answer to PUT /mini/key was lost: the registered key is still in the pending record.
    memory.set("mura_identity_v1_pending", memory.get("mura_identity_v1")!);
    await new MiniKeyStore(storage).save(await generateIdentity());
    await open({ keyCheck: true });
    expect(text()).toContain("Ключ на месте.");
    expect(memory.has("mura_identity_v1_pending")).toBe(false);
  });
  it("ignores a damaged pending record while the registered key is good", async () => {
    memory.set("mura_identity_v1_pending", "{half");
    await open({ keyCheck: true });
    expect(text()).toContain("Ключ на месте.");
    expect(text()).not.toContain("повреждён");
    expect(memory.get("mura_identity_v1_pending")).toBe("{half");
  });
  it("registers a new key after a loss although the pending record is damaged", async () => {
    memory.set("mura_identity_v1_pending", "{half");
    await new MiniKeyStore(storage).save(await generateIdentity());
    await open({ keyCheck: true });
    await tap("Ключа больше нет");
    await tap("Подтвердить потерю");
    expect(text()).toContain("Потеря ключа отмечена");
    expect(text()).not.toContain("повреждён");
    await tap("Создать и зарегистрировать новый ключ");
    expect(text()).toContain("Новый ключ зарегистрирован");
    expect(memory.has("mura_identity_v1_pending")).toBe(false);
  });
  it("does not ignore it when the registered key is not here", async () => {
    memory.set("mura_identity_v1_pending", "{half");
    await new MiniKeyStore(storage).save(await generateIdentity());
    await open({ keyCheck: true });
    expect(text()).toContain("не подходит к зарегистрированному");
  });
  it("warns against a loss report when Telegram can restore the key", async () => {
    memory.clear();
    restorable.add("mura_identity_v1");
    await open({ keyCheck: true });
    expect(text()).toContain("Не сообщайте о потере");
    expect(has("Ключа больше нет")).toBe(false);
  });
  it.each([
    [410, "GONE"],
    [429, "RATE_LIMITED"],
    [409, "NO_KEY"],
  ])("takes %s %s neither for a pass nor for a loss", async (status, code) => {
    refuse = (path, method) =>
      path === "/key-check" && method === "POST"
        ? Response.json({ code }, { status })
        : undefined;
    await open({ keyCheck: true, close: () => {} });
    expect(text()).toContain("Проверка не завершена.");
    expect(text()).not.toContain("Ключ на месте");
    expect(has("Ключа больше нет")).toBe(false);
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
      expect(text()).not.toContain("Приглашение");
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

describe("the silent key check at every opening", () => {
  const checks = () => sent("/key-check").length;
  const challenges = () => sent("/key-check", "GET").length;
  beforeEach(() => mock.miniSetup({}));
  it("counts an opening without the button of the bot, once, and shows nothing", async () => {
    const close = vi.fn();
    await open({ close });
    await waitFor("the check", () => checks() === 1);
    await settle();
    expect(text()).not.toContain("Проверка ключа");
    expect(text()).not.toContain("закроется само");
    await tap("Обновить");
    await settle();
    expect(checks()).toBe(1);
    expect(close).not.toHaveBeenCalled();
  });
  it("runs with the first successful load", async () => {
    refuse = () => {
      throw new TypeError("Failed to fetch");
    };
    await open();
    refuse = undefined;
    await tap("Повторить подключение");
    await waitFor("the check", () => checks() === 1);
  });
  it("does not hold the screen or an action", async () => {
    let answer!: () => void;
    const wait = new Promise<void>((done) => (answer = done));
    const through = globalThis.fetch;
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      if (url.endsWith("/key-check")) await wait;
      return through(url, init);
    });
    await open();
    await tap("Отказаться от участия");
    await tap("Подтвердить отказ");
    expect(text()).toContain("Участие прекращено.");
    // The button joins the running check: a second challenge would make the first one invalid.
    await click(button("Проверить ключ"));
    answer();
    await waitFor("the pass", () => text().includes("подтверждён сервером"));
    expect([challenges(), checks()]).toEqual([1, 1]);
  });
  it.each<[string, () => unknown, string]>([
    ["missing", () => memory.clear(), "На этом телефоне нет вашего ключа"],
    [
      "another one",
      async () => new MiniKeyStore(storage).save(await generateIdentity()),
      "не подходит к зарегистрированному",
    ],
  ])(
    "shows the card and asks the server nothing when the key is %s",
    async (_, prepare, reason) => {
      await prepare();
      const close = vi.fn();
      await open({ close });
      await waitFor("the card", () => text().includes(reason));
      expect(has("Ключа больше нет")).toBe(true);
      expect(challenges() + checks()).toBe(0);
    },
  );
  it("never closes the app, also after a repeated check", async () => {
    const saved = memory.get("mura_identity_v1")!;
    memory.clear();
    await open({ close: () => {} });
    await waitFor("the card", () => has("Проверить ещё раз"));
    memory.set("mura_identity_v1", saved);
    await tap("Проверить ещё раз");
    expect(text()).toContain("Ключ на месте.");
    expect(text()).not.toContain("закроется само");
  });
  it("finds a missing key behind a damaged pending record", async () => {
    memory.clear();
    memory.set("mura_identity_v1_pending", "{half");
    await open();
    await waitFor("the card", () =>
      text().includes("На этом телефоне нет вашего ключа"),
    );
    // The record of an unfinished replacement is not the key.
    expect(keyFault(new MiniError("KEY_CORRUPT", "PENDING_JSON"))).toBe("");
  });
  it("finds a damaged key by its own signature, so the owners get no message", async () => {
    const record = JSON.parse(memory.get("mura_identity_v1")!);
    const secret = fromBase64(record.secretKey);
    secret[0] ^= 1;
    memory.set(
      "mura_identity_v1",
      JSON.stringify({ ...record, secretKey: toBase64(secret) }),
    );
    await open();
    await waitFor("the card", () => text().includes("повреждён"));
    expect(checks()).toBe(0);
  });
  it("does not start the countdown after a request was answered", async () => {
    mock.miniInvitationUsed = false;
    await open({ keyCheck: true, close: () => {}, invitationToken: "token" });
    await tap("Отклонить");
    expect(text()).toContain("Ключ на месте.");
    expect(text()).not.toContain("закроется само");
  });
  it("forgets a result that is older than the report of a loss", async () => {
    let answer!: () => void;
    const wait = new Promise<void>((done) => (answer = done));
    const get = storage.getItem;
    storage.getItem = async (key) => {
      if (key === "mura_identity_v1") {
        await wait;
        return { value: null, canRestore: false };
      }
      return get(key);
    };
    try {
      await open();
      await tap("Сообщить о потере ключа");
      await tap("Подтвердить потерю");
      answer();
      await settle(50);
      expect(text()).toContain("Потеря ключа отмечена");
      expect(text()).not.toContain("Проверка ключа");
    } finally {
      storage.getItem = get;
    }
  });
  it("waits until an unfinished replacement is finished", async () => {
    memory.set("mura_identity_v1_pending", memory.get("mura_identity_v1")!);
    await new MiniKeyStore(storage).save(await generateIdentity());
    const get = storage.getItem;
    storage.getItem = async (key) => {
      if (key.endsWith("_pending")) await new Promise((r) => setTimeout(r, 50));
      return get(key);
    };
    try {
      await open();
      await waitFor("the check", () => checks() === 1);
      await settle(50);
      expect(text()).not.toContain("Проверка ключа");
    } finally {
      storage.getItem = get;
    }
  });
  it("does not sign the challenge of a new key with the old one", async () => {
    let go!: () => void;
    const wait = new Promise<void>((done) => (go = done));
    const through = globalThis.fetch;
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      // The request itself is late, so the server answers it for the new key.
      if (url.endsWith("/key-check") && init.method === "GET") await wait;
      return through(url, init);
    });
    await open();
    await tap("Сообщить о потере ключа");
    await tap("Подтвердить потерю");
    await tap("Создать и зарегистрировать новый ключ");
    expect(challenges()).toBe(0);
    go();
    await waitFor("the challenge", () => challenges() === 1);
    await settle(100);
    expect(checks()).toBe(0);
    expect(text()).not.toContain("Проверка ключа");
  });
  it.each(["reportLost", "replaceLostKey"] as const)(
    "is dropped by %s: a later check does not join it, and it sends nothing",
    async (change) => {
      const client = new MiniClient(
        new MiniApi(initData),
        new MiniKeyStore(storage),
      );
      let go!: () => void;
      const wait = new Promise<void>((done) => (go = done));
      const through = globalThis.fetch;
      vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
        const answer = await through(url, init);
        if (url.endsWith("/key-check") && init.method === "GET") await wait;
        return answer;
      });
      const old = client.proveKey();
      const result = old.then(
        () => "passed",
        (error) => error.message,
      );
      await vi.waitFor(() => expect(challenges()).toBe(1));
      if (change === "replaceLostKey") mock.miniKeyLost = true;
      await client[change]();
      const next = client.proveKey();
      const nextResult = next.catch(() => {});
      expect(next).not.toBe(old);
      go();
      expect(await result).toBe("CHALLENGE_EXPIRED");
      await nextResult;
      // Only the check of the new key reaches the server.
      expect(checks()).toBe(change === "replaceLostKey" ? 1 : 0);
    },
  );
  it("does not send a signature that this phone made wrong", async () => {
    const sign = vi
      .spyOn(core, "signKeyCheck")
      .mockResolvedValue(new Uint8Array(64));
    try {
      await open();
      await waitFor("the challenge", () => challenges() === 1);
      await settle(100);
      expect(sign).toHaveBeenCalled();
      expect(checks()).toBe(0);
      expect(text()).not.toContain("Проверка ключа");
    } finally {
      sign.mockRestore();
    }
  });
  it.each<[string, () => void]>([
    [
      "no connection",
      () => {
        refuse = (path) => {
          if (path === "/key-check") throw new TypeError("Failed to fetch");
        };
      },
    ],
    [
      "410",
      () => {
        refuse = (path, method) =>
          path === "/key-check" && method === "POST"
            ? Response.json({ code: "GONE" }, { status: 410 })
            : undefined;
      },
    ],
    [
      "a key that Telegram can restore",
      () => {
        memory.clear();
        restorable.add("mura_identity_v1");
      },
    ],
  ])("stays silent after %s", async (_, prepare) => {
    prepare();
    await open();
    await settle(100);
    expect(text()).not.toContain("Проверка ключа");
    expect(text()).not.toContain("Проверьте соединение");
  });
  it.each<[string, () => void]>([
    ["was reported lost", () => void (mock.miniKeyLost = true)],
    ["does not exist yet", () => void (mock.miniPublicKey = "")],
  ])("is left out when the key %s", async (_, prepare) => {
    prepare();
    await open();
    await settle(50);
    expect(challenges()).toBe(0);
    expect(text()).not.toContain("Проверка ключа");
  });
  it("runs although the pending record is damaged, and keeps the screen working", async () => {
    memory.set("mura_identity_v1_pending", "{half");
    await open();
    await waitFor("the check", () => checks() === 1);
    expect(text()).not.toContain("повреждён");
  });
});
