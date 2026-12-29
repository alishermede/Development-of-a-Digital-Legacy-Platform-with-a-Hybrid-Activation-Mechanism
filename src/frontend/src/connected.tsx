import { restoreOwnerSession } from "./restore-owner-session";
import { SessionRestoreScreen } from "./components/SessionRestoreScreen";
import { SessionUnlockScreen } from "./components/SessionUnlockScreen";
import { confirmationFromFragment } from "./owner-launch";
import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  ApiError,
  MIN_PASSWORD_LENGTH,
  OwnerApi,
  loginOwner,
  registerOwner,
  unlockOwner,
  type OwnerSession,
  type UnlockedOwner,
} from "./owner-api";
import "./connected.css";
import "@fontsource-variable/golos-text";
import { ConnectedCabinet } from "./ConnectedCabinet";
import { RecoveryPanel } from "./RecoveryPanel";
import { BrandMark } from "./components/BrandMark";
import { PasswordInput } from "./components/PasswordInput";
import { ArchiveScene } from "./components/ArchiveScene";
import { Feedback } from "./components/Feedback";
import {
  emailProblem,
  ownerMessage,
  registrationProblem,
} from "./owner-messages";
import { RecoveryKeyCard } from "./RecoveryKeyCard";
import "./auth-layout.css";
import "./editorial-design.css";
const api = new OwnerApi();
const emailConfirmation = confirmationFromFragment(location.hash);
if (location.hash.startsWith("#confirm-email="))
  history.replaceState(history.state, "", location.pathname + location.search);
function App() {
  const [register, setRegister] = useState(false);
  const [recovering, setRecovering] = useState(false);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState(emailConfirmation);
  const [owner, setOwner] = useState<UnlockedOwner>();
  const [recovery, setRecovery] = useState("");
  const [message, setMessage] = useState("");
  const [messageError, setMessageError] = useState(false);
  const [busy, setBusy] = useState(false);
  const [checking, setChecking] = useState(true);
  const [locked, setLocked] = useState<OwnerSession>();
  const [sessionUnavailable, setSessionUnavailable] = useState(false);
  const [sessionAttempt, setSessionAttempt] = useState(0);
  useEffect(() => {
    if (emailConfirmation) {
      setChecking(false);
      return;
    }
    let active = true;
    setChecking(true);
    setSessionUnavailable(false);
    void restoreOwnerSession(api).then((result) => {
      if (!active) return;
      if (result.state === "active") {
        setLocked(result.session);
        setEmail(result.session.email);
      } else if (result.state === "anonymous") {
        setLocked(undefined);
      } else setSessionUnavailable(true);
      setChecking(false);
    });
    return () => {
      active = false;
    };
  }, [sessionAttempt]);
  useEffect(() => {
    api.onSessionExpired = owner
      ? () => {
          owner.lock();
          setOwner(undefined);
          setLocked(undefined);
          setMessageError(true);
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
    const problem = register ? registrationProblem(email, password) : "";
    if (problem) {
      setMessageError(true);
      setMessage(problem);
      return;
    }
    setBusy(true);
    setMessage("");
    setMessageError(false);
    const value = password;
    setPassword("");
    try {
      if (register) {
        const key = await registerOwner(api, email.trim(), value);
        setRecovery(key);
      } else {
        owner?.lock();
        setOwner(undefined);
        if (locked) {
          const current = await api.session();
          if (current.ownerId !== locked.ownerId)
            throw Error("Session changed");
          setOwner(await unlockOwner(current, value));
        } else setOwner(await loginOwner(api, email.trim(), value));
      }
    } catch (error) {
      if (error instanceof ApiError && error.status === 401)
        setLocked(undefined);
      setMessageError(true);
      setMessage(ownerMessage(error));
    } finally {
      setBusy(false);
    }
  }
  async function logout() {
    owner?.lock();
    setOwner(undefined);
    setLocked(undefined);
    setPassword("");
    setMessageError(false);
    setRecovery("");
    setBusy(true);
    try {
      await api.logout();
      setMessage("Вы вышли из аккаунта.");
    } catch {
      setMessageError(true);
      setMessage(
        "Ключи удалены из памяти страницы. Сервер не подтвердил выход; повторите выход после восстановления связи.",
      );
    } finally {
      setBusy(false);
    }
  }
  if (checking || sessionUnavailable)
    return (
      <SessionRestoreScreen
        unavailable={sessionUnavailable}
        onRetry={() => setSessionAttempt((attempt) => attempt + 1)}
      />
    );
  if (owner)
    return (
      <ConnectedCabinet
        api={api}
        owner={owner}
        onLogout={logout}
        onLoginAgain={(text, error = false) => {
          owner.lock();
          setOwner(undefined);
          setLocked(undefined);
          setPassword("");
          setMessageError(error);
          setMessage(text);
        }}
        onDeleted={() => {
          owner.lock();
          setOwner(undefined);
          setLocked(undefined);
          setEmail("");
          setMessageError(false);
          setMessage("Аккаунт и все его данные удалены.");
        }}
      />
    );
  if (locked && !recovering)
    return (
      <SessionUnlockScreen
        fragment={location.hash}
        email={locked.email}
        password={password}
        busy={busy}
        message={message}
        error={messageError}
        onPassword={setPassword}
        onSubmit={submit}
        onLogout={logout}
        onRecover={() => {
          setRecovering(true);
          setPassword("");
          setMessage("");
          setMessageError(false);
        }}
      />
    );
  return (
    <div className="account-gate">
      <aside className="auth-story">
        <BrandMark />
        <div className="auth-story__content">
          <h2>
            Сохраните важное.
            <br />
            Для своих.
          </h2>
          <p>
            Письма, документы и личные сообщения для тех, кому вы доверяете.
          </p>
          <ArchiveScene />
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
        {confirmation && !recovery && (
          <section>
            <h2>Подтверждение почты</h2>
            <button
              disabled={busy}
              onClick={async () => {
                setBusy(true);
                try {
                  setMessageError(false);
                  await api.confirmEmail(confirmation);
                  setConfirmation("");
                  setMessage(
                    "Почта подтверждена. Теперь войдите с мастер-паролем.",
                  );
                } catch {
                  setMessageError(true);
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
        {recovering && message && (
          <Feedback error={messageError}>{message}</Feedback>
        )}
        {recovery ? (
          <RecoveryKeyCard
            recoveryKey={recovery}
            onSaved={() => {
              setRecovery("");
              setRegister(false);
              setMessageError(false);
              setMessage(
                import.meta.env.MODE === "mock"
                  ? "Тестовый аккаунт создан, войдите. Письмо в этом режиме не отправляется."
                  : `Теперь проверьте почту ${email.trim()} и подтвердите адрес по ссылке из письма. Аккаунт будет создан после этого.`,
              );
            }}
          />
        ) : recovering ? (
          <RecoveryPanel
            api={api}
            email={email}
            setEmail={setEmail}
            onRecovered={() => {
              // The server ended every session, this browser's one included.
              setLocked(undefined);
              setRecovering(false);
              setMessageError(false);
              setMessage(
                "Новый мастер-пароль сохранён, другие входы завершены. Войдите с новым паролем.",
              );
            }}
            onBack={() => {
              setRecovering(false);
              if (locked) setEmail(locked.email);
            }}
          />
        ) : (
          <section className="auth-panel">
            {!locked && (
              <div className="auth-switch" aria-label="Действие с аккаунтом">
                {[false, true].map((mode) => (
                  <button
                    key={String(mode)}
                    type="button"
                    aria-pressed={register === mode}
                    disabled={busy}
                    onClick={() => {
                      setRegister(mode);
                      setPassword("");
                      setMessage("");
                      setMessageError(false);
                    }}
                  >
                    {mode ? "Регистрация" : "Вход"}
                  </button>
                ))}
              </div>
            )}
            <h1>
              {locked
                ? "Открыть кабинет"
                : register
                  ? "Создать аккаунт"
                  : "Вход в MURA"}
            </h1>
            <p className="auth-intro">
              {locked
                ? "Вы уже вошли. После обновления страницы нужен только мастер-пароль, чтобы открыть данные."
                : register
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
                  disabled={busy || checking}
                  readOnly={!!locked}
                />
              </label>
              <label>
                Мастер-пароль
                <PasswordInput
                  name="password"
                  autoCapitalize="none"
                  spellCheck={false}
                  aria-describedby={
                    register ? "master-password-hint" : undefined
                  }
                  autoComplete={register ? "new-password" : "current-password"}
                  minLength={register ? MIN_PASSWORD_LENGTH : 1}
                  required
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  disabled={busy || checking}
                />
              </label>
              {register && (
                <p id="master-password-hint" className="auth-password-hint">
                  Не менее {MIN_PASSWORD_LENGTH} символов. Можно использовать
                  фразу из нескольких слов с пробелами.
                </p>
              )}
              {message && <Feedback error={messageError}>{message}</Feedback>}
              <button disabled={busy || checking}>
                {checking
                  ? "Проверяем сессию…"
                  : busy
                    ? "Подождите…"
                    : locked
                      ? "Открыть кабинет"
                      : register
                        ? "Создать аккаунт"
                        : "Войти"}
              </button>
            </form>
            {!register && (
              <button
                className="secondary"
                disabled={busy || checking}
                onClick={() => {
                  setRecovering(true);
                  setPassword("");
                  setMessage("");
                  setMessageError(false);
                }}
              >
                Забыли мастер-пароль?
              </button>
            )}
            {locked && (
              <button className="secondary" disabled={busy} onClick={logout}>
                Выйти из этого аккаунта
              </button>
            )}
            {!locked && (
              <>
                <button
                  className="secondary"
                  disabled={busy || !email.trim()}
                  onClick={async () => {
                    setMessage("");
                    if (emailProblem(email)) {
                      setMessageError(true);
                      setMessage(emailProblem(email));
                      return;
                    }
                    setBusy(true);
                    setMessageError(false);
                    try {
                      await api.request<void>(
                        "/auth/confirm-email/resend",
                        "POST",
                        {
                          email: email.trim(),
                        },
                      );
                      setMessage(
                        "Если регистрация ожидает подтверждения, новое письмо отправлено.",
                      );
                    } catch (error) {
                      setMessageError(true);
                      setMessage(
                        error instanceof ApiError &&
                          [422, 429].includes(error.status)
                          ? ownerMessage(error)
                          : "Не удалось запросить письмо. Попробуйте позже.",
                      );
                    } finally {
                      setBusy(false);
                    }
                  }}
                >
                  Отправить письмо подтверждения повторно
                </button>
              </>
            )}
          </section>
        )}
        <footer>Мастер-пароль открывает ваши данные на этом устройстве.</footer>
      </main>
    </div>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
