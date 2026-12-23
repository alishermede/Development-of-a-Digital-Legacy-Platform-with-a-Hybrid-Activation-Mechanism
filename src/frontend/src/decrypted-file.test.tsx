// @vitest-environment mura-dom
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { DecryptedFile } from "./components/DecryptedFile";
import { button, click, renderDom, text, waitFor } from "./test-dom";
import i18n from "./i18n";

let page: Awaited<ReturnType<typeof renderDom>>;
const file = { name: "test.txt", type: "text/plain", data: new TextEncoder().encode("hello") };
beforeEach(async () => {
  await i18n.changeLanguage("ru");
  vi.stubGlobal("URL", Object.assign(URL, { createObjectURL: vi.fn(() => "blob:local"), revokeObjectURL: vi.fn() }));
  Object.defineProperty(navigator, "canShare", { configurable: true, value: undefined });
});
afterEach(async () => { await page?.unmount(); vi.unstubAllGlobals(); });

it("offers a real-browser action when the webview has no file share, without opening it after an async upload", async () => {
  const openBrowser = vi.fn();
  const browserExport = vi.fn(async () => ({ token: "A".repeat(43), expiresAt: new Date(Date.now() + 300000).toISOString(), url: "https://stand.example/save-file.html#private" }));
  page = await renderDom(<DecryptedFile file={file} browserExport={browserExport} openBrowser={openBrowser} />);
  expect(document.querySelectorAll("button").length).toBe(1);
  expect(text()).not.toContain("Сохранить через браузер");
  await click(button("Сохранить файл"));
  await waitFor("prepared file", () => text().includes("Файл подготовлен"));
  expect(browserExport).toHaveBeenCalledTimes(1);
  expect(openBrowser).not.toHaveBeenCalled();
  expect(document.querySelectorAll("button").length).toBe(1);
  await click(button("Открыть браузер и сохранить"));
  expect(openBrowser).toHaveBeenCalledWith("https://stand.example/save-file.html#private");
});

it("shows a recoverable preparation error instead of a silent download no-op", async () => {
  page = await renderDom(<DecryptedFile file={file} browserExport={async () => { throw new TypeError("offline"); }} openBrowser={() => {}} />);
  await click(button("Сохранить файл"));
  await waitFor("error", () => text().includes("Не удалось подготовить файл"));
  expect(button("Сохранить файл").disabled).toBe(false);
});

it("does not open an expired capability", async () => {
  const openBrowser = vi.fn();
  page = await renderDom(<DecryptedFile file={file} browserExport={async () => ({ token: "A".repeat(43), expiresAt: "2020-01-01T00:00:00Z", url: "https://stand.example/save-file.html#private" })} openBrowser={openBrowser} />);
  await click(button("Сохранить файл"));
  await waitFor("prepared", () => text().includes("Файл подготовлен"));
  await click(button("Открыть браузер и сохранить"));
  expect(openBrowser).not.toHaveBeenCalled();
  expect(text()).toContain("Ссылка истекла");
});
