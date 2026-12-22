import React, { useEffect, useState } from "react";
import { OwnerApi, cancelActivation, type UnlockedOwner } from "./owner-api";
import {
  cabinetMessage,
  readinessText,
  refusedReadiness,
  type Activation,
  type MessageContext,
  type ReadinessIssue,
} from "./cabinet-api";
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
export function ActivationActions({
  api,
  owner,
  state,
  changed,
  history,
  refreshing,
  paused,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  state: Activation;
  changed: () => Promise<void>;
  history?: AuditEvent[];
  refreshing: boolean;
  /** The capsule keys are being updated: nothing can be changed. */
  paused: boolean;
}) {
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState(""),
    [cancel, setCancel] = useState(false),
    [password, setPassword] = useState("");
  const [messageError, setMessageError] = useState(false);
  // Reasons of a refused start; the next loaded state replaces them.
  const [refused, setRefused] = useState<ReadinessIssue[]>([]);
  useEffect(() => setRefused([]), [state]);
  const issues = refused.length ? refused : state.readinessIssues;
  async function run(
    action: () => Promise<void>,
    context: MessageContext = "default",
  ) {
    setBusy(true);
    setMessage("");
    setRefused([]);
    setMessageError(false);
    try {
      await action();
      await changed();
    } catch (e) {
      setMessageError(true);
      setMessage(cabinetMessage(e, context));
      setRefused(refusedReadiness(e));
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
      {!!issues.length && (
        <ul aria-label="Что нужно сделать">
          {issues.map((v, i) => (
            <li key={i}>{readinessText(v)}</li>
          ))}
        </ul>
      )}
      <div className="workspace-actions">
        <button
          className="button primary"
          disabled={busy || paused || state.state !== "NOT_ARMED"}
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
            paused ||
            !["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(state.state)
          }
          onClick={() => {
            setMessage("");
            setCancel(true);
          }}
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
      {message && !cancel && (
        <Feedback error={messageError}>{message}</Feedback>
      )}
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
              setMessage("");
            }
          }}
        >
          <p>
            Отмена доступна до окончательной передачи. После неё кабинет сам
            обновит ключи капсул. Для этого сверьте коды безопасности доверенных
            лиц в этом входе.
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
                  "Передача отменена. Теперь капсулам нужны новые ключи, кабинет обновит их сам.",
                );
              }, "reauth");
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
            {message && <Feedback error={messageError}>{message}</Feedback>}
            <button className="button primary" disabled={busy || paused}>
              Подтвердить отмену
            </button>
          </form>
        </Dialog>
      )}
    </section>
  );
}
