import React, { useState } from "react";
import {
  OwnerApi,
  cancelActivation,
  type UnlockedOwner,
  ApiError,
} from "./owner-api";
import type { Activation } from "./cabinet-api";
import { cabinetMessage } from "./cabinet-api";
import { Dialog } from "./components/Dialog";
import { PasswordInput } from "./components/PasswordInput";
import { Feedback } from "./components/Feedback";
import type { AuditEvent } from "./workspace-loader";
const eventNames: Record<string, string> = {
  STATE_CHANGED: "Состояние изменилось",
  CHECK_IN_SENT: "Проверка отправлена",
  NOTICE_SENT: "Отправлено уведомление",
  CHECK_IN_ANSWERED: "Ответ на проверку",
  CONFIRMED: "Событие подтверждено",
  WITHDRAWN: "Подтверждение отозвано",
  CANCELLED: "Передача отменена",
  CAPSULE_AVAILABLE: "Капсула доступна",
};
const issues: Record<string, string> = {
  REKEY_REQUIRED: "Нужно обновить ключи капсул",
  UPLOAD_PENDING: "Есть незавершённая загрузка",
  NO_CAPSULES: "Добавьте капсулу",
  SHARES_MISSING: "Нет долей ключа",
  SHARES_OUTDATED: "Нужно обновить доли",
  NOT_ENOUGH_TRUSTED_PERSONS:
    "Недостаточно доверенных лиц со сверенными ключами",
  INVITATION_NOT_ACCEPTED: "Приглашение ещё не принято",
  KEY_NOT_VERIFIED: "Сверьте код безопасности",
  KEY_LOST: "Один из ключей потерян",
  CHANNEL_NOT_LINKED: "Привяжите выбранный канал связи",
};
export function ActivationActions({
  api,
  owner,
  state,
  changed,
  history,
  refreshing,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  state: Activation;
  changed: () => Promise<void>;
  history?: AuditEvent[];
  refreshing: boolean;
}) {
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState(""),
    [cancel, setCancel] = useState(false),
    [password, setPassword] = useState("");
  const [messageError, setMessageError] = useState(false);
  async function run(action: () => Promise<void>) {
    setBusy(true);
    setMessage("");
    setMessageError(false);
    try {
      await action();
      await changed();
    } catch (e) {
      setMessageError(true);
      setMessage(
        e instanceof ApiError && e.status === 401
          ? "Проверьте мастер-пароль и попробуйте снова."
          : cabinetMessage(e),
      );
    } finally {
      setBusy(false);
    }
  }
  return (
    <section
      className="workspace-form transmission-panel"
      aria-label="Управление передачей"
    >
      <h2>Управление передачей</h2>
      {!!state.readinessIssues.length && (
        <ul>
          {state.readinessIssues.map((v, i) => (
            <li key={i}>
              {issues[v.code] ?? "Обновите настройки передачи"}
              {v.channel
                ? ` (${v.channel === "SMS" ? "SMS" : "Telegram"})`
                : ""}
            </li>
          ))}
        </ul>
      )}
      <div className="workspace-actions">
        <button
          className="button primary"
          disabled={busy || state.state !== "NOT_ARMED"}
          onClick={() =>
            run(async () => {
              await api.request("/activation/arm", "POST", undefined, true);
              setMessage("Проверки запущены.");
            })
          }
        >
          Запустить проверки
        </button>
        <button
          className="button secondary"
          disabled={
            busy ||
            !["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(state.state)
          }
          onClick={() => setCancel(true)}
        >
          Отменить передачу
        </button>
        <button
          className="button secondary"
          disabled={busy || refreshing}
          onClick={changed}
        >
          {refreshing ? "Обновляем историю…" : "Обновить историю"}
        </button>
      </div>
      {message && <Feedback error={messageError}>{message}</Feedback>}
      {history && (
        <div className="activation-history">
          <h3>История событий</h3>
          {history.length ? (
            <ol className="event-list">
              {history.map((e, i) => (
                <li key={i}>
                  <time dateTime={e.at}>
                    {new Date(e.at).toLocaleDateString("ru-RU")}
                    <span>
                      {new Date(e.at).toLocaleTimeString("ru-RU", {
                        hour: "2-digit",
                        minute: "2-digit",
                        second: "2-digit",
                      })}
                    </span>
                  </time>
                  <div>
                    <strong>{eventNames[e.type] ?? "Событие"}</strong>
                    {e.channel && (
                      <small className="event-channel">{e.channel}</small>
                    )}
                    {e.result && (
                      <small>
                        {e.result === "ACCEPTED"
                          ? "Канал принял сообщение"
                          : "Канал не принял сообщение"}
                      </small>
                    )}
                  </div>
                </li>
              ))}
            </ol>
          ) : (
            <p>Событий пока нет.</p>
          )}
        </div>
      )}
      {cancel && (
        <Dialog
          title="Отменить передачу"
          onClose={() => {
            if (!busy) {
              setCancel(false);
              setPassword("");
            }
          }}
        >
          <p>
            Отмена доступна до окончательной передачи. После неё потребуется
            обновить ключи капсул.
          </p>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const value = password;
              setPassword("");
              void run(async () => {
                await cancelActivation(api, owner, value);
                setCancel(false);
                setMessage(
                  "Передача отменена. Обновите ключи капсул перед новой активацией.",
                );
              });
            }}
          >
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
            <button className="button primary" disabled={busy}>
              Подтвердить отмену
            </button>
          </form>
        </Dialog>
      )}
    </section>
  );
}
