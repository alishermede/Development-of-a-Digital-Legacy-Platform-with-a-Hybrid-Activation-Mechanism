// @vitest-environment mura-dom
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { MiniConnected } from "./MiniConnected";
import { LanguagePicker } from "./components/LanguagePicker";
import i18n from "./i18n";
import { dropToken, keepToken } from "./kept-token";
import { startLanguage } from "./mini-language";
import {
  MiniError,
  miniMessage,
  type MiniMe,
  type ReceivedCapsule,
} from "./mini-api";
import { act } from "react";
import { button, click, press, renderDom, text, waitFor } from "./test-dom";

const ownerId = "a3073587-5d12-4b96-94c8-1bfc7ea77879";
const initData = (language_code?: string) =>
  new URLSearchParams({
    user: JSON.stringify({ id: 1, first_name: "Т", language_code }),
    hash: "x",
  }).toString();

let me: MiniMe, capsules: ReceivedCapsule[];
let taskAnswer: () => Response, reportAnswer: () => Response;
let calls: Array<{ path: string; method: string; body?: any }>;
let page: Awaited<ReturnType<typeof renderDom>>;
const problem = (status: number, code: string) =>
  Response.json({ status, code }, { status });
beforeEach(async () => {
  sessionStorage.clear();
  localStorage.clear();
  await i18n.changeLanguage("ru");
  me = {
    keyStatus: "VERIFIED",
    publicKey: "AAAA",
    roles: [
      {
        ownerId,
        ownerName: "Людмила",
        roles: ["TRUSTED_PERSON", "RECIPIENT"],
        status: "CONFIRMED",
      },
    ],
  };
  capsules = [];
  calls = [];
  taskAnswer = () => problem(409, "NOT_AWAITING_CONFIRMATION");
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const path = url.replace("/api/v1/mini", "");
    calls.push({
      path,
      method: init.method!,
      body: init.body && JSON.parse(String(init.body)),
    });
    if (path === "/me") return Response.json(me);
    if (path === "/capsules") return Response.json(capsules);
    if (path === "/invitations/used") return problem(410, "GONE");
    if (path === "/invitations/cut") return problem(422, "INVALID");
    if (path === "/invitations/fresh/accept") return Response.json(me);
    if (path.startsWith("/invitations/fresh"))
      return Response.json({
        ownerName: "Людмила",
        roles: ["RECIPIENT"],
        phoneVerified: true,
        expiresAt: "2027-01-01T00:00:00Z",
      });
    if (path.startsWith("/confirmations/")) return taskAnswer();
    if (path.endsWith("/report-event")) return reportAnswer();
    throw new Error("unexpected " + path);
  });
});
afterEach(async () => {
  await page?.unmount();
  vi.unstubAllGlobals();
});
const memory = new Map<string, string>();
async function open(token = "") {
  memory.clear();
  page = await renderDom(
    <MiniConnected
      initData={initData()}
      invitationToken={token}
      storage={{
        getItem: async (k) => ({ value: memory.get(k) ?? null }),
        setItem: async (k, v) => void memory.set(k, v),
        deleteItem: async (k) => void memory.delete(k),
      }}
    />,
  );
  await waitFor("the screen", () =>
    document.querySelector('.mini-actions [aria-busy="false"]'),
  );
}
const has = (name: string) =>
  Array.from(document.querySelectorAll("button")).some(
    (b) => b.textContent === name,
  );

it("offers no withdrawal in the waiting period and says what to do", async () => {
  await open();
  expect(has("Отозвать подтверждение")).toBe(false);
  expect(text()).toContain("Отозвать его уже нельзя");
  expect(text()).toContain("«Отменить передачу»");
});

it("shows one confirmation step and cancels without confirming or leaving the role", async () => {
  me.roles[0].status = "CONFIRMATION_REQUESTED";
  taskAnswer = () => Response.json({
    ownerId, activationId: "a1", personId: "p1", capsules: [], blockedRecipients: [],
  });
  await open();
  const start = button("Подтвердить событие");
  const leave = button("Отказаться от участия");
  await click(start);
  await waitFor("confirmation step", () => document.querySelector('.mini-confirm'));
  expect(start.hidden).toBe(true);
  expect(leave.hidden).toBe(true);
  expect(button("Я подтверждаю событие").classList.contains("mini-confirm-action")).toBe(true);
  await click(button("Пока не подтверждать"));
  expect(start.hidden).toBe(false);
  expect(leave.hidden).toBe(false);
  expect(document.activeElement).toBe(start);
  expect(document.querySelector('.mini-confirm')).toBeNull();
  await click(start);
  await press("Escape");
  expect(document.activeElement).toBe(start);
  expect(document.querySelector('.mini-confirm')).toBeNull();
  expect(calls.some((c) => c.method !== "GET")).toBe(false);
  await click(start);
  await act(async () => void (await i18n.changeLanguage("kk")));
  expect(button("Әзірге растамау")).toBeTruthy();
});

it("switches to that explanation when the period begins after the screen was loaded", async () => {
  taskAnswer = () => Response.json({ ownerId, activationId: "a1" });
  await open();
  expect(has("Отозвать подтверждение")).toBe(true);
  taskAnswer = () => problem(409, "NOT_AWAITING_CONFIRMATION");
  await click(button("Отозвать подтверждение"));
  await waitFor("the explanation", () => text().includes("Отозвать его уже"));
  expect(has("Отозвать подтверждение")).toBe(false);
  expect(calls.some((c) => c.method === "DELETE")).toBe(false);
});

it.each<[string, string, string, string]>([
  [
    "CONFIRMATION_REQUESTED",
    "Подтвердить событие",
    "Подтвердить событие в этот раз не получится. Возможные причины: ни у одного получателя нет сверенного ключа",
    "Бұл жолы оқиғаны растау мүмкін емес",
  ],
  [
    "CONFIRMED",
    "Отозвать подтверждение",
    "Отозвать подтверждение здесь не получится. Возможные причины: ни у одного получателя нет сверенного ключа",
    "Растауды осы жерде қайтарып алу мүмкін емес",
  ],
])(
  "explains a missing task to a person with %s and does not blame the connection",
  async (status, name, ru, kk) => {
    me.roles[0].status = status as MiniMe["roles"][0]["status"];
    taskAnswer = () => problem(404, "NOT_FOUND");
    await open();
    await click(button(name));
    await waitFor("the reason", () => text().includes(ru));
    expect(text()).toContain("у вас нет долей для нынешнего ключа");
    expect(text()).toContain("вы больше не доверенное лицо");
    expect(text()).toContain("Ваш ключ может быть в порядке");
    expect(text()).not.toContain("Проверьте соединение");
    expect(has("Я подтверждаю событие")).toBe(false);
    await act(async () => void (await i18n.changeLanguage("kk")));
    expect(text()).toContain(kk);
    expect(text()).toContain("бірде-бір алушының салыстырылған кілті жоқ");
    expect(calls.some((c) => c.method !== "GET")).toBe(false);
  },
);

it("lets a trusted person report the event and then asks for the own confirmation", async () => {
  me.roles[0].status = "ACCEPTED";
  reportAnswer = () => {
    me.roles[0].status = "CONFIRMATION_REQUESTED";
    return new Response(null, { status: 204 });
  };
  taskAnswer = () =>
    Response.json({ ownerId, activationId: "a1", blockedRecipients: [] });
  await open();
  await click(button("Сообщить о событии"));
  expect(text()).toContain("Ждать пропущенных проверок не нужно");
  expect(calls.some((c) => c.method === "POST")).toBe(false);
  await click(button("Да, сообщить"));
  await waitFor("the own confirmation", () => has("Я подтверждаю событие"));
  expect(calls.filter((c) => c.method === "POST").map((c) => c.path)).toEqual([
    `/owners/${ownerId}/report-event`,
  ]);
});

it("explains that enough others confirmed already", async () => {
  me.roles[0].status = "ACCEPTED";
  reportAnswer = () => problem(409, "WAITING_PERIOD");
  await open();
  await click(button("Сообщить о событии"));
  await click(button("Да, сообщить"));
  await waitFor("the explanation", () =>
    text().includes("уже подтвердили другие доверенные лица"),
  );
});

it("offers no report to a person who is only a recipient", async () => {
  me.roles[0].status = "ACCEPTED";
  me.roles[0].roles = ["RECIPIENT"];
  await open();
  expect(has("Сообщить о событии")).toBe(false);
});

it("says when a scheduled capsule opens", async () => {
  capsules = [
    {
      id: "c1",
      ownerName: "Людмила",
      status: "SCHEDULED",
      availableFrom: "2027-02-03T12:00:00Z",
    },
  ];
  await open();
  expect(text()).toMatch(/Будет доступна 3 февраля 2027/);
  expect(text()).not.toContain("Период ожидания ещё не завершён");
  expect(text()).toContain("Отправитель: Людмила");
});

it("treats a used invitation of a participant as no error and forgets it", async () => {
  keepToken("mura_invitation", "used");
  await open("used");
  expect(text()).toContain("ничего делать не нужно");
  expect(text()).toContain("Отозвать его уже нельзя");
  expect(keepToken("mura_invitation", "")).toBe("");
});

it("explains an empty list without claiming that the transfer is still ahead", async () => {
  await open();
  expect(text()).toContain("Пока нет капсул");
  expect(text()).not.toContain("после передачи");
  expect(text()).toContain("сверил ваш код безопасности");
  await act(async () => void (await i18n.changeLanguage("kk")));
  expect(text()).toContain("Әзірге капсула жоқ");
  expect(text()).toContain("қауіпсіздік кодыңызды");
});

it("goes on without a damaged invitation link and names the real reason", async () => {
  capsules = [
    { id: "c1", ownerName: "Людмила", status: "SCHEDULED" } as ReceivedCapsule,
  ];
  keepToken("mura_invitation", "cut");
  await open("cut");
  expect(text()).toContain("Ссылка приглашения повреждена");
  expect(text()).not.toContain("Проверьте соединение");
  expect(text()).toContain("Отправитель: Людмила");
  expect(keepToken("mura_invitation", "")).toBe("");
  await i18n.changeLanguage("kk");
  expect(miniMessage(new MiniError("INVITATION_DAMAGED"))).toBe(
    "Ссылка приглашения повреждена. Откройте её в боте ещё раз или попросите владельца отправить новую.",
  );
  expect(text()).toContain("Шақыру сілтемесі бүлінген");
});

it("accepts with the language on the screen and forgets the invitation", async () => {
  me = { keyStatus: "NONE", roles: [] };
  await i18n.changeLanguage("kk");
  keepToken("mura_invitation", "fresh");
  await open("fresh");
  expect(text()).toContain("Шақырған адам: Людмила");
  await click(document.querySelector('input[type="checkbox"]')!);
  await click(button(/^Шақыруды қабылдау$/));
  await waitFor("the acceptance", () =>
    calls.find((c) => c.path.endsWith("/accept")),
  );
  expect(calls.find((c) => c.path.endsWith("/accept"))!.body.language).toBe(
    "kk",
  );
  await waitFor("the end", () => keepToken("mura_invitation", "") === "");
});

it("starts in the language of Telegram until another one is chosen by hand", async () => {
  expect(startLanguage(initData("kk"), localStorage)).toBe("kk");
  expect(startLanguage(initData("kk-KZ"), localStorage)).toBe("kk");
  for (const other of ["ru", "en", undefined])
    expect(startLanguage(initData(other), localStorage)).toBe("ru");
  expect(startLanguage("user=%7Bbroken", localStorage)).toBe("ru");
  expect(startLanguage("", undefined)).toBe("ru");
  page = await renderDom(<LanguagePicker />);
  const select = document.querySelector("select")!;
  await act(async () => {
    select.value = "kk";
    select.dispatchEvent(new Event("change", { bubbles: true }));
  });
  expect(i18n.language).toBe("kk");
  expect(startLanguage(initData("ru"), localStorage)).toBe("kk");
});

it("keeps a link token over a reload, the newest one, until it is dropped", () => {
  expect(keepToken("mura_checkin", "first")).toBe("first");
  expect(keepToken("mura_checkin", "")).toBe("first");
  expect(keepToken("mura_checkin", "second")).toBe("second");
  expect(keepToken("mura_checkin", "not a token")).toBe("second");
  expect(keepToken("mura_invitation", "")).toBe("");
  dropToken("mura_checkin");
  expect(keepToken("mura_checkin", "")).toBe("");
});
