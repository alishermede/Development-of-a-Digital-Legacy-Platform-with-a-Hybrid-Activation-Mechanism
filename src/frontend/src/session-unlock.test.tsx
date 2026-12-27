// @vitest-environment mura-dom
import { expect, it, vi } from "vitest";
import { SessionUnlockScreen } from "./components/SessionUnlockScreen";
import { renderDom, button, click, text, field, type } from "./test-dom";

it("keeps the requested section distinct from login and submits only an unlock", async () => {
  const submit = vi.fn((e) => e.preventDefault());
  const change = vi.fn();
  const page = await renderDom(
    <SessionUnlockScreen
      fragment="#people"
      email="fixture@example.test"
      password="fixture-password"
      busy={false}
      message=""
      error={false}
      onPassword={change}
      onSubmit={submit}
      onLogout={() => {}}
      onRecover={() => {}}
    />,
  );
  try {
    expect(document.querySelector("h1")?.textContent).toBe("Близкие люди");
    expect(text()).toContain("Вход сохранён");
    expect(document.querySelector('input[type="email"]')).toBeNull();
    expect(text()).not.toContain("Регистрация");
    await type(field("Мастер-пароль"), "updated-fixture-password");
    expect(change).toHaveBeenCalledWith("updated-fixture-password");
    await click(button("Продолжить"));
    expect(submit).toHaveBeenCalledOnce();
  } finally {
    await page.unmount();
  }
});

it("uses a safe section for unknown fragments and exposes recovery errors", async () => {
  const recover = vi.fn();
  const page = await renderDom(
    <SessionUnlockScreen
      fragment="#unknown"
      email="fixture@example.test"
      password=""
      busy={false}
      message="Не удалось открыть данные. Попробуйте ещё раз."
      error={true}
      onPassword={() => {}}
      onSubmit={() => {}}
      onLogout={() => {}}
      onRecover={recover}
    />,
  );
  try {
    expect(document.querySelector("h1")?.textContent).toBe("Капсулы");
    expect(document.querySelector('[role="alert"]')?.textContent).toContain(
      "Не удалось",
    );
    await click(button("Забыли мастер-пароль?"));
    expect(recover).toHaveBeenCalledOnce();
  } finally {
    await page.unmount();
  }
});
