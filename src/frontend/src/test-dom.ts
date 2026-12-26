import { act, type ReactElement } from "react";
import { createRoot, type Root } from "react-dom/client";

/** Tests only: renders a component in jsdom and drives it like a person. */
export async function renderDom(element: ReactElement) {
  (
    globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
  ).IS_REACT_ACT_ENVIRONMENT = true;
  Element.prototype.scrollIntoView ??= () => {};
  window.scrollTo = () => {};
  const host = document.body.appendChild(document.createElement("div"));
  let root: Root;
  await act(async () => {
    root = createRoot(host);
    root.render(element);
  });
  return {
    host,
    rerender: (next: ReactElement) => act(async () => root.render(next)),
    unmount: async () => {
      await act(async () => root.unmount());
      host.remove();
      await settle();
    },
  };
}
/** Lets timers, history events and promises finish. */
export const settle = (ms = 20) =>
  act(async () => {
    await new Promise((done) => setTimeout(done, ms));
  });
/** Waits for work of unknown length, such as key derivation. */
export async function waitFor<T>(
  what: string,
  probe: () => T,
  timeout = 20000,
) {
  const end = Date.now() + timeout;
  for (;;) {
    const value = probe();
    if (value) return value as NonNullable<T>;
    if (Date.now() > end)
      throw new Error(`Timed out: ${what}\n${document.body.textContent}`);
    await settle();
  }
}
const visible = (el: Element) => !el.closest("[hidden]");
export const text = () =>
  Array.from(document.body.children)
    .filter(visible)
    .map((el) => el.textContent)
    .join(" ")
    .replace(/\s+/g, " ");
export function button(name: string | RegExp): HTMLButtonElement {
  const found = Array.from(document.querySelectorAll("button")).find((b) => {
    const label = (b.getAttribute("aria-label") ?? b.textContent ?? "").trim();
    return (
      visible(b) && (name instanceof RegExp ? name.test(label) : name === label)
    );
  });
  if (!found) throw new Error(`No button ${name}: ${text()}`);
  return found;
}
export const click = (el: Element) =>
  act(async () => {
    (el as HTMLElement).focus();
    (el as HTMLElement).click();
  });
export const press = (key: string) =>
  act(async () => {
    (document.activeElement ?? document.body).dispatchEvent(
      new KeyboardEvent("keydown", { key, bubbles: true, cancelable: true }),
    );
  });
export function field<T extends HTMLInputElement = HTMLInputElement>(
  label: string,
): T {
  const found = Array.from(document.querySelectorAll("label")).find(
    (l) => visible(l) && l.textContent!.trim().startsWith(label),
  );
  const input = found?.querySelector("input,textarea,select");
  if (!input) throw new Error(`No field ${label}: ${text()}`);
  return input as T;
}
export const type = (
  el: HTMLInputElement | HTMLTextAreaElement,
  value: string,
) =>
  act(async () => {
    const proto =
      el.tagName === "TEXTAREA"
        ? HTMLTextAreaElement.prototype
        : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, "value")!.set!.call(el, value);
    el.dispatchEvent(new Event("input", { bubbles: true }));
  });
export const chooseFiles = (el: HTMLInputElement, files: File[]) =>
  act(async () => {
    Object.defineProperty(el, "files", { configurable: true, value: files });
    el.dispatchEvent(new Event("change", { bubbles: true }));
  });
export const goBack = async () => {
  await settle(50);
  await act(
    () =>
      new Promise<void>((done, failed) => {
        const late = setTimeout(() => failed(new Error("No popstate")), 5000);
        window.addEventListener(
          "popstate",
          () => {
            clearTimeout(late);
            done();
          },
          { once: true },
        );
        history.back();
      }),
  );
  await settle(100);
};
