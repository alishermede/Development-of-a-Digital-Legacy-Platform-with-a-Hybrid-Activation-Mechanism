import { useEffect, useRef, useState } from "react";
import { MIN_PASSWORD_LENGTH, OwnerApi, recoverAccount } from "./owner-api";
import { recoveryMessage } from "./owner-messages";
import { Feedback } from "./components/Feedback";
import { PasswordInput } from "./components/PasswordInput";

/** A new master password set with the recovery key. Closing the panel drops the key and the password. */
export function RecoveryPanel({
  api,
  email,
  setEmail,
  onRecovered,
  onBack,
}: {
  api: OwnerApi;
  email: string;
  setEmail: (value: string) => void;
  onRecovered: () => void;
  onBack: () => void;
}) {
  const [recoveryKey, setRecoveryKey] = useState("");
  const [password, setPassword] = useState("");
  const [repeat, setRepeat] = useState("");
  const mismatch = !!repeat && password !== repeat;
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => heading.current?.focus(), []);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  return (
    <section className="auth-panel">
      <h1 ref={heading} tabIndex={-1}>
        Восстановление доступа
      </h1>
      <p className="auth-intro">
        Введите ключ восстановления, который вы сохранили при регистрации, и
        задайте новый мастер-пароль. Капсулы и ключи останутся прежними.
      </p>
      <form
        onSubmit={async (event) => {
          event.preventDefault();
          setBusy(true);
          setError("");
          const value = password;
          setPassword("");
          setRepeat("");
          try {
            await recoverAccount(api, email.trim(), recoveryKey, value);
            onRecovered();
          } catch (e) {
            setError(recoveryMessage(e));
            setBusy(false);
          }
        }}
      >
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
          Ключ восстановления
          <textarea
            required
            rows={3}
            autoComplete="off"
            spellCheck={false}
            autoCapitalize="characters"
            aria-describedby="recovery-key-hint"
            value={recoveryKey}
            onChange={(e) => setRecoveryKey(e.target.value)}
            disabled={busy}
          />
        </label>
        <p id="recovery-key-hint" className="auth-password-hint">
          52 буквы и цифры. Дефисы и пробелы можно не вводить.
        </p>
        <label>
          Новый мастер-пароль
          <PasswordInput
            name="new-password"
            autoCapitalize="none"
            spellCheck={false}
            autoComplete="new-password"
            minLength={MIN_PASSWORD_LENGTH}
            required
            aria-describedby="recovery-password-hint"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            disabled={busy}
          />
        </label>
        <p id="recovery-password-hint" className="auth-password-hint">
          Не менее {MIN_PASSWORD_LENGTH} символов.
        </p>
        <label>
          Повторите новый мастер-пароль
          <PasswordInput
            name="repeat-password"
            autoCapitalize="none"
            spellCheck={false}
            autoComplete="new-password"
            minLength={MIN_PASSWORD_LENGTH}
            required
            aria-invalid={mismatch || undefined}
            aria-describedby={mismatch ? "recovery-repeat-error" : undefined}
            value={repeat}
            onChange={(e) => setRepeat(e.target.value)}
            disabled={busy}
          />
        </label>
        {mismatch && (
          <p
            id="recovery-repeat-error"
            className="auth-password-hint field-error"
          >
            Пароли не совпадают.
          </p>
        )}
        {error && <Feedback error>{error}</Feedback>}
        <button disabled={busy || password !== repeat}>
          {busy ? "Подождите…" : "Сохранить новый пароль"}
        </button>
      </form>
      <button
        className="secondary"
        type="button"
        disabled={busy}
        onClick={onBack}
      >
        Вернуться ко входу
      </button>
    </section>
  );
}
