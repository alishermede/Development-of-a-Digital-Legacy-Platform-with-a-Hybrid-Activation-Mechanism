// @vitest-environment mura-dom
import { afterEach, beforeEach, expect, it } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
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

let mock: MockServer, api: OwnerApi, owner: UnlockedOwner;
let page: Awaited<ReturnType<typeof renderDom>>;
const password = "only a local test password";
beforeEach(async () => {
  mock = await new MockServer().init();
  api = testBrowser(mock).tab();
  await registerOwner(api, "owner@example.test", password);
  owner = await loginOwner(api, "owner@example.test", password);
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  owner.session.name = "Алия";
  sessionStorage.clear();
  history.replaceState(null, "", "/");
}, 30000);
afterEach(async () => {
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
