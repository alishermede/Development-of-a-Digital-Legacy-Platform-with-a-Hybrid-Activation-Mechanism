import React from "react";
import { BrandMark } from "./BrandMark";
import { PasswordInput } from "./PasswordInput";
import { Feedback } from "./Feedback";

const sections: Record<string, string> = {
  capsules: "Капсулы",
  people: "Близкие люди",
  activation: "Передача",
  settings: "Настройки",
};

/** Reload preserves the authenticated session and route, not decrypted keys. */
export function SessionUnlockScreen({
  fragment,
  email,
  password,
  busy,
  message,
  error,
  onPassword,
  onSubmit,
  onLogout,
  onRecover,
}: {
  fragment: string;
  email: string;
  password: string;
  busy: boolean;
  message: string;
  error: boolean;
  onPassword: (value: string) => void;
  onSubmit: (event: React.FormEvent) => void;
  onLogout: () => void;
  onRecover: () => void;
}) {
  const title = Object.hasOwn(sections, fragment.slice(1))
    ? sections[fragment.slice(1)]
    : sections.capsules;
  return (
    <div className="session-workspace">
      <header className="session-workspace__header">
        <BrandMark />
        <button
          className="session-workspace__logout"
          onClick={onLogout}
          disabled={busy}
        >
          Выйти
        </button>
      </header>
      <main className="session-workspace__main">
        <h1>{title}</h1>
        <p className="session-workspace__context">Вход сохранён: {email}</p>
        <section
          className="session-unlock"
          aria-labelledby="session-unlock-title"
        >
          <h2 id="session-unlock-title">Разблокировать данные</h2>
          <p>
            После обновления страницы ключи удалены из памяти. Введите
            мастер-пароль, чтобы продолжить в этом разделе.
          </p>
          <form onSubmit={onSubmit}>
            <label htmlFor="unlock-password">
              Мастер-пароль
              <PasswordInput
                id="unlock-password"
                autoComplete="current-password"
                value={password}
                disabled={busy}
                required
                autoFocus
                onChange={(e) => onPassword(e.target.value)}
              />
            </label>
            {message && <Feedback error={error}>{message}</Feedback>}
            <button className="session-unlock__submit" disabled={busy}>
              {busy ? "Открываем…" : "Продолжить"}
            </button>
          </form>
          <button
            className="session-unlock__recover"
            onClick={onRecover}
            disabled={busy}
          >
            Забыли мастер-пароль?
          </button>
        </section>
      </main>
    </div>
  );
}
