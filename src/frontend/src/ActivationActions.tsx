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
import { currentNote, processKey, type ProcessNote } from "./process-note";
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
  /** Reads the state again; returns the one that the page shows now. */
  changed: () => Promise<Activation | undefined>;
  history?: AuditEvent[];
  persons: Person[];
  capsules: CapsuleView[];
  refreshing: boolean;
  /** The capsule keys are being updated: nothing can be changed. */
  paused: boolean;
}) {
  const [busy, setBusy] = useState(false),
    [note, setNote] = useState<ProcessNote>(),
    [cancel, setCancel] = useState(false),
    [password, setPassword] = useState("");
  const reasons = buttonReasons(state.state);
  const process = processKey(state);
  // Dropped, not only hidden: the same state may come back later.
  useEffect(() => setNote((n) => currentNote(n, process)), [process]);
  const shown = currentNote(note, process);
  // Reasons of a refused start; the next loaded state replaces them.
  const [refused, setRefused] = useState<ReadinessIssue[]>([]);
  useEffect(() => setRefused([]), [state]);
  const issues = refused.length
    ? refused
    : state.state === "RELEASED"
      ? []
      : state.readinessIssues;
  async function run(
    action: () => Promise<unknown>,
    success: string,
    context: MessageContext = "default",
  ) {
    setBusy(true);
    setNote(undefined);
    setRefused([]);
    try {
      await action();
      const now = await changed();
      setNote({ text: success, process: processKey(now) });
    } catch (e) {
      setNote({ text: cabinetMessage(e, context), error: true, process });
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
            <li key={i}>{readinessText(v, persons)}</li>
          ))}
        </ul>
      )}
      <div className="workspace-actions">
        <button
          className="button primary"
          disabled={busy || paused || !!reasons.arm}
          aria-describedby={reasons.arm ? "arm-reason" : undefined}
          onClick={() =>
            run(
              () => api.request("/activation/arm", "POST", undefined, true),
              "Проверки запущены.",
            )
          }
        >
          Запустить проверки
        </button>
        <button
          className="button secondary"
          disabled={busy || paused || !!reasons.cancel}
          aria-describedby={reasons.cancel ? "cancel-reason" : undefined}
          onClick={() => {
            setNote(undefined);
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
      {shown && !cancel && (
        <Feedback error={shown.error} onClose={() => setNote(undefined)}>
          {shown.text}
        </Feedback>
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
              setNote(undefined);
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
              void run(
                async () => {
                  await cancelActivation(api, owner, value);
                  setCancel(false);
                },
                "Передача отменена. Теперь капсулам нужны новые ключи, кабинет обновит их сам.",
                "reauth",
              );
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
            {shown && <Feedback error={shown.error}>{shown.text}</Feedback>}
            <button className="button primary" disabled={busy || paused}>
              Подтвердить отмену
            </button>
          </form>
        </Dialog>
      )}
    </section>
  );
}
