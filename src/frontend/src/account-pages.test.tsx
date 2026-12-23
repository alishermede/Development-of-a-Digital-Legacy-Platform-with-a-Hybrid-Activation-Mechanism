// @vitest-environment mura-dom
import { act } from "react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { OwnerAccountPanel } from "./OwnerAccountPanel";
import {
  AccountError,
  loginOwner,
  registerOwner,
  type OwnerApi,
  type UnlockedOwner,
} from "./owner-api";
import { emailProblem, registrationProblem } from "./owner-messages";
import { phoneCodePending } from "./phone-code";
import { testBrowser, type Hook } from "./test-client";
import {
  button,
  click,
  field,
  renderDom,
  text,
  type,
  waitFor,
} from "./test-dom";

const password = "only a local test password";
let mock: MockServer, browser: ReturnType<typeof testBrowser>;
let page: Awaited<ReturnType<typeof renderDom>> | undefined;
let owner: UnlockedOwner | undefined;
beforeEach(async () => {
  mock = await new MockServer().init();
  browser = testBrowser(mock);
  sessionStorage.clear();
  localStorage.clear();
});
afterEach(async () => {
  await page?.unmount();
  page = undefined;
  owner?.lock();
  owner = undefined;
  vi.unstubAllGlobals();
});
const leaving = () => {
  const event = new Event("beforeunload", { cancelable: true });
  window.dispatchEvent(event);
  return event.defaultPrevented;
};

it("puts the recovery key first and the email step after it is saved", async () => {
  vi.stubGlobal("fetch", (url: string, init: RequestInit) =>
    mock.fetch(url, init),
  );
  document.body.innerHTML = '<div id="root"></div>';
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  Element.prototype.scrollIntoView ??= () => {};
  window.scrollTo = () => {};
  vi.resetModules();
  await act(async () => void (await import("./connected")));
  await waitFor("the form", () => text().includes("Регистрация"));
  await click(button("Регистрация"));
  const submit = async (email: string, value: string) => {
    await type(field("Почта"), email);
    await type(field("Мастер-пароль"), value);
    await act(async () =>
      document
        .querySelector("form")!
        .dispatchEvent(
          new Event("submit", { bubbles: true, cancelable: true }),
        ),
    );
  };
  await submit("owner@gmail", password);
  expect(text()).toContain("должен быть полный домен");
  await submit("owner@example.test", " ".repeat(12));
  expect(text()).toContain("одних пробелов");
  expect(mock.owners.size).toBe(0);
  // The same check stands before a repeated confirmation email.
  await type(field("Почта"), "abc");
  await click(button("Отправить письмо подтверждения повторно"));
  expect(text()).toContain("должен быть полный домен");
  expect(mock.calls.some((c) => c.path.includes("resend"))).toBe(false);

  await submit("owner@example.test", password);
  await waitFor("the key", () => document.querySelector("code"));
  expect(document.activeElement!.textContent).toContain(
    "Сохраните ключ восстановления",
  );
  expect(document.querySelector("form")).toBeNull();
  expect(text()).not.toContain("Теперь проверьте почту");
  expect(leaving()).toBe(true);
  await click(button("Я сохранил ключ"));
  expect(document.querySelector("code")).toBeNull();
  expect(text()).toContain("Теперь проверьте почту owner@example.test");
  expect(leaving()).toBe(false);
}, 30000);

it("refuses a password of spaces and an address without a full domain", async () => {
  expect(registrationProblem("a@b.kz", "several words with spaces")).toBe("");
  expect(registrationProblem("a@b.kz", " ".repeat(14))).toContain("пробел");
  for (const bad of ["abc", "a@b", "name@gmail", "a@b.", "a@.kz", "a b@c.kz"])
    expect(emailProblem(bad), bad).toBeTruthy();
  for (const good of ["a@b.kz", " x+1@mail.example.org "])
    expect(emailProblem(good), good).toBe("");
  await expect(
    registerOwner(browser.tab(), "a@b.test", " ".repeat(12)),
  ).rejects.toEqual(new AccountError("PASSWORD_BLANK"));
  expect(mock.owners.size).toBe(0);
});

let api: OwnerApi;
async function openPanel(hook?: Hook) {
  api = browser.tab();
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  browser.hook = hook;
  await show();
}
async function show() {
  await page?.unmount();
  page = await renderDom(
    <OwnerAccountPanel
      api={api}
      owner={owner!}
      changed={async () => {}}
      paused={false}
    />,
  );
}

it("keeps the Telegram link until Start was pressed", async () => {
  await openPanel((path, method) =>
    path === "/account/telegram-link" && method === "POST"
      ? Response.json({
          botLink: "https://t.me/mura_test_bot?start=own_x",
          expiresAt: "2030-01-01T00:00:00Z",
        })
      : undefined,
  );
  await click(button("Подключить Telegram"));
  const link = () =>
    document.querySelector<HTMLInputElement>(".copy-field input")?.value;
  expect(link()).toContain("start=own_x");
  await click(button("Проверить привязку"));
  await waitFor("the answer", () => text().includes("ещё не привязан"));
  expect(link()).toContain("start=own_x");
  mock.owners.get("owner@example.test").telegramLinked = true;
  await click(button("Проверить привязку"));
  await waitFor("the link", () => text().includes("Аккаунт привязан"));
  expect(link()).toBeUndefined();
}, 30000);

it("explains the SMS bot and shows no code field when nothing was sent", async () => {
  await openPanel((path, method) =>
    path === "/account/phone" && method === "PUT"
      ? Response.json(
          { smsSent: false, expiresAt: "2030-01-01T00:00:00Z" },
          { status: 202 },
        )
      : undefined,
  );
  expect(text()).toContain("второй, отдельный бот");
  expect(text()).toContain("Поделиться своим номером");
  await type(field("Номер телефона"), "+77010000102");
  await click(button("Отправить код"));
  await waitFor("the refusal", () => text().includes("Код не отправлен"));
  expect(document.querySelector('[role="alert"]')!.textContent).toContain(
    "Код не отправлен",
  );
  expect(text()).not.toContain("Код из сообщения");
}, 30000);

it("keeps the code field over other sections while the code is valid", async () => {
  await openPanel();
  await type(field("Номер телефона"), "+77010000102");
  await click(button("Отправить код"));
  await waitFor("the field", () => text().includes("Код из сообщения"));
  await show();
  expect(text()).toContain("Код из сообщения");
  const kept = JSON.stringify({ ...sessionStorage });
  expect(kept).not.toContain("77010000102");
  const id = owner!.session.ownerId;
  expect(phoneCodePending("someone else")).toBe(false);
  expect(phoneCodePending(id, Date.now() + 11 * 60_000)).toBe(false);
  await type(field("Код из сообщения"), "123456");
  await click(button("Подтвердить номер"));
  await waitFor("the result", () => text().includes("Номер подтверждён."));
  await show();
  expect(text()).not.toContain("Код из сообщения");
}, 30000);
