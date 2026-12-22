import { useState } from "react";
import {
  AccountError,
  MIN_PASSWORD_LENGTH,
  OwnerApi,
  changePassword,
  deleteAccount,
  type UnlockedOwner,
} from "./owner-api";
import { SplitMemory } from "./split-memory";
import { accountMessage } from "./owner-messages";
import { Dialog } from "./components/Dialog";
import { Feedback } from "./components/Feedback";
import { PasswordInput } from "./components/PasswordInput";

/** Password change and account deletion on the settings page. */
export function AccountSecurity({
  api,
  owner,
  onDeleted,
  onLoginAgain,
  onBusy,
  paused,
  beforeDelete,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  onDeleted: () => void;
  /** Drops the unlocked keys and shows the login form with this explanation. */
  onLoginAgain: (message: string, error?: boolean) => void;
  /** Leaving the page would hide the result of a running change. */
  onBusy: (busy: boolean) => void;
  /** The capsule keys are being updated: the password change waits, the deletion does not. */
  paused: boolean;
  /** Stops a running key update before the account is deleted. */
  beforeDelete: () => Promise<void>;
}) {
  const [current, setCurrent] = useState(""),
    [next, setNext] = useState(""),
    [repeat, setRepeat] = useState(""),
    [busy, setBusy] = useState(false),
    [note, setNote] = useState<{ text: string; error?: boolean }>(),
    [remove, setRemove] = useState(false);
  const mismatch = !!repeat && next !== repeat;
  return (
    <>
      <section className="workspace-form" aria-label="Мастер-пароль">
        <h2>Мастер-пароль</h2>
        <p>
          Пароль не уходит на сервер. После смены другие входы в аккаунт
          завершатся, ключ восстановления останется прежним.
        </p>
        <form
          className="password-form"
          onSubmit={async (e) => {
            e.preventDefault();
            const [oldValue, newValue] = [current, next];
            setCurrent("");
            setNext("");
            setRepeat("");
            setBusy(true);
            onBusy(true);
            setNote(undefined);
            try {
              await changePassword(api, owner, oldValue, newValue);
              setNote({ text: "Мастер-пароль изменён." });
            } catch (error) {
              const code = error instanceof AccountError ? error.code : "";
              if (code === "PASSWORD_CHANGED_LOGIN_AGAIN")
                onLoginAgain(accountMessage(error));
              else if (code === "PASSWORD_UNKNOWN")
                onLoginAgain(accountMessage(error), true);
              else setNote({ text: accountMessage(error), error: true });
            } finally {
              setBusy(false);
              onBusy(false);
            }
          }}
        >
          {/* Lets a password manager update the entry of this account. */}
          <input
            hidden
            type="text"
            autoComplete="username"
            readOnly
            value={owner.session.email}
          />
          <label>
            Текущий мастер-пароль
            <PasswordInput
              autoComplete="current-password"
              required
              value={current}
              disabled={busy}
              onChange={(e) => setCurrent(e.target.value)}
            />
          </label>
          <label>
            Новый мастер-пароль
            <PasswordInput
              autoComplete="new-password"
              minLength={MIN_PASSWORD_LENGTH}
              required
              aria-describedby="new-password-hint"
              value={next}
              disabled={busy}
              onChange={(e) => setNext(e.target.value)}
            />
            <small id="new-password-hint">
              Не менее {MIN_PASSWORD_LENGTH} символов.
            </small>
          </label>
          <label>
            Повторите новый мастер-пароль
            <PasswordInput
              autoComplete="new-password"
              minLength={MIN_PASSWORD_LENGTH}
              required
              aria-invalid={mismatch || undefined}
              aria-describedby={mismatch ? "repeat-password-error" : undefined}
              value={repeat}
              disabled={busy}
              onChange={(e) => setRepeat(e.target.value)}
            />
            {mismatch && (
              <small id="repeat-password-error" className="field-error">
                Пароли не совпадают.
              </small>
            )}
          </label>
          {note && <Feedback error={note.error}>{note.text}</Feedback>}
          <button
            className="button secondary"
            disabled={
              busy ||
              paused ||
              !current ||
              next.length < MIN_PASSWORD_LENGTH ||
              next !== repeat
            }
          >
            {busy ? "Подождите…" : "Сменить мастер-пароль"}
          </button>
        </form>
      </section>
      <section className="workspace-form" aria-label="Удаление аккаунта">
        <h2>Удаление аккаунта</h2>
        <p>
          Аккаунт, капсулы, доли ключей и список близких людей будут удалены без
          возможности восстановления.
        </p>
        <button
          className="button secondary"
          disabled={busy}
          onClick={() => setRemove(true)}
        >
          Удалить аккаунт
        </button>
      </section>
      {remove && (
        <DeleteAccountDialog
          api={api}
          owner={owner}
          close={() => setRemove(false)}
          onDeleted={onDeleted}
          onLoginAgain={onLoginAgain}
          beforeDelete={beforeDelete}
        />
      )}
    </>
  );
}

function DeleteAccountDialog({
  api,
  owner,
  close,
  onDeleted,
  onLoginAgain,
  beforeDelete,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  close: () => void;
  onDeleted: () => void;
  onLoginAgain: (message: string, error?: boolean) => void;
  beforeDelete: () => Promise<void>;
}) {
  const [email, setEmail] = useState(""),
    [password, setPassword] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const emailMatches = sameEmail(email, owner.session.email);
  return (
    <Dialog title="Удалить аккаунт?" onClose={() => !busy && close()}>
      <p>
        Это действие нельзя отменить. Получатели не получат капсулы, а
        доверенные лица больше не будут участвовать.
      </p>
      <form
        onSubmit={async (e) => {
          e.preventDefault();
          const value = password;
          setPassword("");
          setBusy(true);
          setError("");
          try {
            await beforeDelete();
            await deleteAccount(api, owner, value);
            new SplitMemory(owner.session.ownerId).clear();
            onDeleted();
          } catch (e) {
            if (e instanceof AccountError && e.code === "DELETION_UNKNOWN") {
              // If the account still exists, the cabinet only asks once more.
              new SplitMemory(owner.session.ownerId).clear();
              onLoginAgain(accountMessage(e), true);
              return;
            }
            setError(accountMessage(e));
            setBusy(false);
          }
        }}
      >
        <label>
          Введите свою почту:{" "}
          <span className="person-name">{owner.session.email}</span>
          {/* Not an email field: the browser must not fill this safeguard in. */}
          <input
            type="text"
            name="deletion-check"
            inputMode="email"
            autoCapitalize="none"
            spellCheck={false}
            autoComplete="off"
            required
            value={email}
            disabled={busy}
            onChange={(e) => setEmail(e.target.value)}
          />
        </label>
        <label>
          Мастер-пароль
          <PasswordInput
            autoComplete="current-password"
            required
            value={password}
            disabled={busy}
            onChange={(e) => setPassword(e.target.value)}
          />
        </label>
        {error && <Feedback error>{error}</Feedback>}
        <div className="dialog-actions">
          <button
            type="button"
            className="button secondary"
            disabled={busy}
            onClick={close}
          >
            Оставить аккаунт
          </button>
          <button
            className="button primary"
            disabled={busy || !emailMatches || !password}
          >
            {busy ? "Удаляем…" : "Удалить навсегда"}
          </button>
        </div>
      </form>
    </Dialog>
  );
}

/** The server keeps the part before @ as typed and lower-cases the domain. */
export function sameEmail(typed: string, account: string) {
  const norm = (v: string) => {
    const value = v.trim();
    const at = value.lastIndexOf("@");
    return at < 0 ? value : value.slice(0, at) + value.slice(at).toLowerCase();
  };
  return !!typed.trim() && norm(typed) === norm(account);
}
