import React, { useEffect, useState } from "react";
import { OwnerApi, cancelActivation, type UnlockedOwner } from "./owner-api";
import {
  cabinetMessage,
  readinessText,
  refusedReadiness,
  type Activation,
  type CapsuleView,
  type Person,
  type MessageContext,
  type ReadinessIssue,
} from "./cabinet-api";
import { Dialog } from "./components/Dialog";
import { PasswordInput } from "./components/PasswordInput";
import { Feedback } from "./components/Feedback";
import type { AuditEvent } from "./workspace-loader";
import { ActivationHistory } from "./ActivationHistory";
import { buttonReasons } from "./activation-view";
export function ActivationActions({
  api,
  owner,
  state,
  changed,
  history,
  persons,
  capsules,
  refreshing,
  paused,
}: {
  api: OwnerApi;
  owner: UnlockedOwner;
  state: Activation;
  changed: () => Promise<void>;
  history?: AuditEvent[];
  persons: Person[];
  capsules: CapsuleView[];
  refreshing: boolean;
  /** The capsule keys are being updated: nothing can be changed. */
  paused: boolean;
}) {
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState(""),
    [cancel, setCancel] = useState(false),
    [password, setPassword] = useState("");
  const [messageError, setMessageError] = useState(false);
  const reasons = buttonReasons(state.state);
  // Reasons of a refused start; the next loaded state replaces them.
  const [refused, setRefused] = useState<ReadinessIssue[]>([]);
  useEffect(() => setRefused([]), [state]);
  const issues = refused.length
    ? refused
    : state.state === "RELEASED"
      ? []
      : state.readinessIssues;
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
          disabled={busy || paused || !!reasons.arm}
          aria-describedby={reasons.arm ? "arm-reason" : undefined}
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
          disabled={busy || paused || !!reasons.cancel}
          aria-describedby={reasons.cancel ? "cancel-reason" : undefined}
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
      <ul className="button-reasons">
        {reasons.arm && (
          <li id="arm-reason">«Запустить проверки»: {reasons.arm}</li>
        )}
        {reasons.cancel && (
          <li id="cancel-reason">«Отменить передачу»: {reasons.cancel}</li>
        )}
      </ul>
      {message && !cancel && (
        <Feedback error={messageError}>{message}</Feedback>
      )}
      {history && (
        <ActivationHistory
          events={history}
          persons={persons}
          capsules={capsules}
        />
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
