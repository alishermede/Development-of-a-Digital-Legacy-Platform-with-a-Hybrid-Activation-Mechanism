// @vitest-environment mura-dom
import { act } from "react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { button, click, field, settle, text, waitFor } from "./test-dom";

/** A browser that refuses site data throws when the property itself is read. */
const names = ["localStorage", "sessionStorage"] as const;
const originals = names.map((n) =>
  Object.getOwnPropertyDescriptor(globalThis, n),
);
let mock: MockServer;
async function load(address: string, page: () => Promise<unknown>) {
  history.replaceState(null, "", address);
  document.body.innerHTML = '<div id="root"></div>';
  vi.resetModules();
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  Element.prototype.scrollIntoView ??= () => {};
  await act(async () => void (await page()));
}
beforeEach(async () => {
  mock = await new MockServer().init();
  vi.stubGlobal("fetch", (url: string, init: RequestInit) =>
    mock.fetch(url, init),
  );
  for (const target of [globalThis, window])
    for (const name of names)
      Object.defineProperty(target, name, {
        configurable: true,
        get() {
          throw new DOMException("refused", "SecurityError");
        },
      });
});
afterEach(() => {
  names.forEach((n, i) =>
    Object.defineProperty(globalThis, n, originals[i]!),
  );
  vi.unstubAllGlobals();
});

it("the check-in page still asks, changes the language and sends the answer", async () => {
  await load("/checkin#fixture-checkin", () => import("./checkin"));
  await waitFor("the question", () => text().includes("Тестовый владелец"));
  const picker = document.querySelector("select")!;
  await act(async () => {
    picker.value = "kk";
    picker.dispatchEvent(new Event("change", { bubbles: true }));
  });
  expect(document.documentElement.lang).toBe("kk");
  await act(async () => {
    picker.value = "ru";
    picker.dispatchEvent(new Event("change", { bubbles: true }));
  });
  await click(button("Со мной всё хорошо"));
  await waitFor("the answer", () => text().includes("Ответ сохранён."));
}, 20000);

it("the Mini App still opens", async () => {
  await load("/mini", () => import("./mini"));
  await settle();
  expect(document.getElementById("root")!.textContent).not.toBe("");
}, 20000);

it("the cabinet still opens", async () => {
  await load("/", () => import("./connected"));
  await waitFor("the entry", () => field("Почта"));
}, 20000);
