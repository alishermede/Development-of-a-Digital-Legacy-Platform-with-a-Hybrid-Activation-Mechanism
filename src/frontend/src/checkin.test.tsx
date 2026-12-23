// @vitest-environment mura-dom
import { act } from "react";
import { beforeEach, expect, it, vi } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import { button, click, text, waitFor } from "./test-dom";

let mock: MockServer;
/** The page as after opening or reloading its address. */
async function load(address: string) {
  history.replaceState(null, "", address);
  document.body.innerHTML = '<div id="root"></div>';
  vi.resetModules();
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  Element.prototype.scrollIntoView ??= () => {};
  await act(async () => void (await import("./checkin")));
}
beforeEach(async () => {
  mock = await new MockServer().init();
  sessionStorage.clear();
  vi.stubGlobal("fetch", (url: string, init: RequestInit) =>
    mock.fetch(url, init),
  );
});

it("still asks after a reload and forgets the token after the answer", async () => {
  await load("/checkin#fixture-checkin");
  await waitFor("the question", () => text().includes("Тестовый владелец"));
  expect(location.hash).toBe("");
  await load("/checkin");
  await waitFor("the question", () => text().includes("Тестовый владелец"));
  await click(button("Со мной всё хорошо"));
  await waitFor("the answer", () => text().includes("Ответ сохранён."));
  expect(sessionStorage.length).toBe(0);
  await load("/checkin");
  await waitFor("the hint", () =>
    text().includes("Откройте ссылку из сообщения ещё раз."),
  );
}, 20000);
