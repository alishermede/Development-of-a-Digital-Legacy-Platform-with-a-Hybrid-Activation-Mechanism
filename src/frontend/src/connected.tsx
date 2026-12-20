import { confirmationFromFragment } from "./owner-launch";
import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  ApiError,
  OwnerApi,
  loginOwner,
  registerOwner,
  type UnlockedOwner,
} from "./owner-api";
import "./connected.css";
import "@fontsource-variable/golos-text";
import { ConnectedCabinet } from "./ConnectedCabinet";
import { BrandMark } from "./components/BrandMark";
import { PasswordInput } from "./components/PasswordInput";
import { LegacyLetter } from "./components/LegacyLetter";
import "./auth-layout.css";
const api = new OwnerApi();
const emailConfirmation = confirmationFromFragment(location.hash);
if (location.hash.startsWith("#confirm-email="))
  history.replaceState(history.state, "", location.pathname + location.search);
function App() {
  const [register, setRegister] = useState(false);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState(emailConfirmation);
  const [owner, setOwner] = useState<UnlockedOwner>();
  const [recovery, setRecovery] = useState("");
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    api.onSessionExpired = owner
      ? () => {
          owner.lock();
          setOwner(undefined);
          setMessage("Сессия закончилась. Войдите снова.");
        }
      : undefined;
    return () => {
      api.onSessionExpired = undefined;
    };
  }, [owner]);
  useEffect(() => () => owner?.lock(), [owner]);
  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setBusy(true);
    setMessage("");
    const value = password;
    setPassword("");
    try {
      if (register) {
        setRecovery(await registerOwner(api, email.trim(), value));
        setMessage(
          import.meta.env.MODE === "mock"
            ? "Тестовый аккаунт создан. Сохраните ключ и войдите. Письмо в этом режиме не отправляется."
            : "Проверьте почту. Аккаунт будет создан после подтверждения адреса.",
        );
      } else {
        owner?.lock();
        setOwner(undefined);
        setOwner(await loginOwner(api, email.trim(), value));
      }
    } catch (error) {
      setMessage(
        error instanceof ApiError
          ? error.status === 401
            ? "Проверьте почту и мастер-пароль."
            : error.status === 422
              ? error.fields.includes("email")
                ? "Проверьте адрес почты: сервер не принял его формат."
                : `Сервер отклонил данные (${error.status}, ${error.code}${error.fields.length ? ": " + error.fields.join(", ") : ""}). Сообщите этот код при проверке стенда.`
              : error.status === 403
                ? "Действие недоступно. Проверьте данные."
                : error.status === 429
                  ? "Слишком много попыток. Попробуйте позже."
                  : `Не удалось выполнить действие (${error.status}, ${error.code}). Сообщите этот код при проверке стенда.`
          : "Не удалось войти. Проверьте пароль или попробуйте позже.",
      );
    } finally {
      setBusy(false);
    }
  }
  async function logout() {
    owner?.lock();
    setOwner(undefined);
    setRecovery("");
    setBusy(true);
    try {
      await api.logout();
      setMessage("Вы вышли из аккаунта.");
    } catch {
      setMessage(
        "Ключи удалены из памяти страницы. Сервер не подтвердил выход; повторите выход после восстановления связи.",
      );
    } finally {
      setBusy(false);
    }
  }
  if (owner)
    return <ConnectedCabinet api={api} owner={owner} onLogout={logout} />;
  return (
    <div className="account-gate">
      <aside className="auth-story">
        <BrandMark />
        <div className="auth-story__content">
          <h2>
            Письма и файлы
            <br />
            для близких
          </h2>
          <p>Подготовьте то, что хотите передать выбранным людям.</p>
          <LegacyLetter />
        </div>
        <p className="auth-story__note">
          Вы выбираете получателей и условия передачи.
        </p>
      </aside>
      <main id="account-content">
        <header>
          <a href="./">
            <BrandMark />
          </a>
          <span>Личный кабинет</span>
        </header>
        {import.meta.env.MODE === "mock" && (
          <p role="note">
            Тестовый сервер. Используйте вымышленные данные и отдельный тестовый
            пароль.
          </p>
        )}
        {confirmation && (
          <section>
            <h2>Подтверждение почты</h2>
            <button
              disabled={busy}
              onClick={async () => {
                setBusy(true);
                try {
                  await api.confirmEmail(confirmation);
                  setConfirmation("");
                  setMessage(
                    "Почта подтверждена. Теперь войдите с мастер-паролем.",
                  );
                } catch {
                  setMessage(
                    "Не удалось подтвердить адрес. Ссылка могла устареть или уже использована.",
                  );
                } finally {
                  setBusy(false);
                }
              }}
            >
              Подтвердить адрес
            </button>
          </section>
        )}
        <section className="auth-panel">
          <div className="auth-switch" aria-label="Действие с аккаунтом">
            {[false, true].map((mode) => (
              <button
                key={String(mode)}
                type="button"
                aria-pressed={register === mode}
                disabled={busy || !!recovery}
                onClick={() => {
                  setRegister(mode);
                  setPassword("");
                  setMessage("");
                }}
              >
                {mode ? "Регистрация" : "Вход"}
              </button>
            ))}
          </div>
          <h1>{register ? "Создать аккаунт" : "Вход в MURA"}</h1>
          <p className="auth-intro">
            {register
              ? "Используйте почту, к которой у вас есть доступ."
              : "Откройте свои капсулы и настройки передачи."}
          </p>
          <form onSubmit={submit}>
            <label>
              Почта
              <input
                type="email"
                name="email"
                spellCheck={false}
                autoComplete="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                disabled={busy}
              />
            </label>
            <label>
              Мастер-пароль
              <PasswordInput
                name="password"
                autoComplete={register ? "new-password" : "current-password"}
                minLength={register ? 12 : 1}
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                disabled={busy}
              />
            </label>
            <button disabled={busy || !!recovery}>
              {busy ? "Подождите…" : register ? "Создать аккаунт" : "Войти"}
            </button>
          </form>
          <button
            className="secondary"
            disabled={busy || !email.trim()}
            onClick={async () => {
              setBusy(true);
              try {
                await api.request<void>("/auth/confirm-email/resend", "POST", {
                  email: email.trim(),
                });
                setMessage(
                  "Если регистрация ожидает подтверждения, новое письмо отправлено.",
                );
              } catch {
                setMessage("Не удалось запросить письмо. Попробуйте позже.");
              } finally {
                setBusy(false);
              }
            }}
          >
            Отправить письмо подтверждения повторно
          </button>
        </section>
        {recovery && (
          <section>
            <h2>Сохраните ключ восстановления</h2>
            <p>
              Перепишите его в безопасное место. После закрытия блока он больше
              не будет показан.
            </p>
            <code>{recovery}</code>
            <button
              onClick={() => {
                setRecovery("");
                setRegister(false);
              }}
            >
              Я сохранил ключ
            </button>
          </section>
        )}
        {message && <p role="status">{message}</p>}
        <footer>Мастер-пароль открывает ваши данные на этом устройстве.</footer>
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
