import { useEffect, useRef, useState } from "react";
import { FileText, Upload, X } from "lucide-react";
import {
  CHOOSE_RECIPIENT,
  CabinetApi,
  CabinetError,
  IncompleteSave,
  cabinetMessage,
  capsuleSaveBlockers,
  holderNames,
  recipientCandidates,
  shareBlockers,
  shareHolders,
  splitText,
  splitToken,
  type CapsuleDraft,
  type CapsuleMeta,
  type Person,
  type SaveStage,
} from "./cabinet-api";
import {
  CAPSULE_LIMIT_BYTES,
  addFiles,
  capsuleSize,
  distinctName,
  fileSize,
  isDraftEmpty,
  recipientStatus,
  sameDraft,
} from "./capsule-form";
import {
  IncompleteEdit,
  type CapsuleEdit,
  type EditResult,
} from "./capsule-edit";
import { UNKNOWN_RECIPIENT, editFailure } from "./capsule-edit-messages";
import { Dialog } from "./components/Dialog";
import { Feedback } from "./components/Feedback";
import { splitQuestion } from "./key-update-messages";
import { ApiError } from "./owner-api";

const stages: Record<SaveStage, string> = {
  encrypting: "Шифруем на устройстве",
  creating: "Создаём капсулу",
  uploading: "Загружаем зашифрованные данные",
  committing: "Подтверждаем сохранение",
  updating: "Сохраняем изменения",
};

/** The persons, their keys or k are not what the form shows. */
const STALE_PEOPLE = [
  "SPLIT_CHANGED",
  "SPLIT_NOT_APPROVED",
  "KEY_NOT_COMPARED",
  "NOT_ENOUGH_TRUSTED_PERSONS",
  "INVALID_PEOPLE",
  "SHARES_MISMATCH",
  "KEY_NOT_VERIFIED",
];
const codeOf = (error: unknown): string | undefined =>
  error instanceof IncompleteSave || error instanceof IncompleteEdit
    ? codeOf(error.cause)
    : error instanceof CabinetError || error instanceof ApiError
      ? error.code
      : undefined;
/** The edited version is out of date: nothing can be saved from this form any more. */
const OUTDATED: Record<string, string> = {
  CAPSULE_CHANGED: "Капсула изменилась после открытия формы.",
  CAPSULE_CHANGED_TOO: "Капсулу одновременно изменили в другом месте.",
  CAPSULE_GONE: "Этой капсулы больше нет.",
};

/**
 * A new capsule, or the change of a saved one (`edit`). The form keeps everything typed until
 * the server confirms the capsule or the owner discards it.
 */
export function CapsuleForm({
  client,
  edit,
  paused,
  persons,
  k,
  capsules,
  refresh,
  onClose,
  onSaved,
}: {
  client: Pick<
    CabinetApi,
    "create" | "isCompared" | "needsApproval" | "approveSplit"
  >;
  /** The opened capsule; without it the form makes a new one. */
  edit?: CapsuleEdit;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  persons: Person[];
  k: number;
  capsules: Pick<CapsuleMeta, "id" | "keyVersion">[];
  /** Reads the persons and k again after they changed on the server. */
  refresh: () => Promise<unknown>;
  /** `changed`: the page has to read the state again, after a failure or an approval. */
  onClose: (changed: boolean) => void;
  /** `newVersion`: the title or the content changed, so new shares were made. */
  onSaved: (result?: EditResult, newVersion?: boolean) => Promise<void>;
}) {
  const [initial] = useState(() => edit?.saved);
  const [title, setTitle] = useState(initial?.title ?? ""),
    [text, setText] = useState(initial?.text ?? ""),
    [files, setFiles] = useState<File[]>(initial?.files ?? []);
  const [recipients, setRecipients] = useState<string[]>(
    initial?.recipientIds ?? [],
  );
  const [delay, setDelay] = useState(initial?.releaseDelayDays ?? 0),
    [busy, setBusy] = useState(false),
    [stage, setStage] = useState<SaveStage>(),
    [error, setError] = useState(""),
    [outdated, setOutdated] = useState("");
  // The capsule of a failed attempt: a retry uses the same ID.
  const [attempt, setAttempt] = useState<{
    capsuleId: string;
    draft: CapsuleDraft;
  }>();
  const picker = useRef<HTMLInputElement>(null);
  const saveButton = useRef<HTMLButtonElement>(null);
  const hint = useRef<HTMLDivElement>(null);
  /** How often the owner answered the question about k and the holders here. */
  const [approvals, setApprovals] = useState(0);
  // The answered question disappears together with its button.
  useEffect(() => {
    if (approvals) (hint.current ?? saveButton.current)?.focus();
  }, [approvals]);
  const trustees = shareHolders(persons);
  const selectable = recipientCandidates(persons);
  // A present recipient who declined stays in the list until the owner removes them.
  const candidates = persons.filter(
    (p) => selectable.includes(p) || edit?.isRecipient(p),
  );
  // Never dropped silently: the owner sees that somebody is there.
  const unknown = edit?.unknownRecipients(persons) ?? [];
  const toggle = (id: string, chosen: boolean) =>
    setRecipients(
      chosen ? [...recipients, id] : recipients.filter((r) => r !== id),
    );
  const hiddenCount =
    persons.filter((p) => p.roles.includes("RECIPIENT")).length -
    candidates.length;
  const size = capsuleSize(text, files);
  const draft: CapsuleDraft = {
    title,
    text,
    files,
    recipientIds: recipients.filter(
      (id) => unknown.includes(id) || candidates.some((p) => p.id === id),
    ),
    releaseDelayDays: delay,
    split: splitToken(persons, k),
  };
  /** Recipients and the delay alone need no new key, so no shares and no approval either. */
  const newVersion = !edit || edit.needsNewVersion(draft);
  const asking =
    newVersion &&
    trustees.length >= k &&
    client.needsApproval(
      persons,
      k,
      capsules,
      attempt && { capsuleId: attempt.capsuleId, split: attempt.draft.split },
    );
  const isCompared = (p: Person) => client.isCompared(p);
  const versionBlockers = edit
    ? shareBlockers(persons, k, isCompared, draft.recipientIds)
    : [];
  const blockers = !edit
    ? capsuleSaveBlockers(persons, k, draft.recipientIds, isCompared)
    : outdated
      ? [OUTDATED[outdated]]
      : [
          ...(draft.recipientIds.length ? [] : [CHOOSE_RECIPIENT]),
          ...(newVersion ? versionBlockers : []),
        ];
  if (size > CAPSULE_LIMIT_BYTES)
    blockers.push(
      `Сообщение и файлы вместе занимают ${fileSize(size)}, а можно не больше 50 МБ. Уберите лишние файлы.`,
    );
  async function save() {
    setBusy(true);
    setError("");
    if (edit) return saveEdit(edit);
    try {
      await client.create(
        draft,
        setStage,
        attempt && {
          capsuleId: attempt.capsuleId,
          split: attempt.draft.split,
          unchanged: sameDraft(attempt.draft, draft),
        },
      );
    } catch (e) {
      // Before the commit the server may still hold the capsule of an earlier attempt, so
      // that attempt stays the one to compare with.
      if (e instanceof IncompleteSave && (!attempt || e.stage === "committing"))
        setAttempt({ capsuleId: e.capsuleId, draft });
      setError(`${cabinetMessage(e)} Текст и файлы остались в форме.`);
      if (STALE_PEOPLE.includes(codeOf(e) ?? "")) await refresh();
      setBusy(false);
      return;
    }
    await onSaved();
  }
  async function saveEdit(edit: CapsuleEdit) {
    let result: EditResult;
    try {
      result = await edit.save(draft, setStage);
    } catch (e) {
      const code = codeOf(e) ?? "";
      if (code in OUTDATED) setOutdated(code);
      setError(`${editFailure(e, persons)} Текст и файлы остались в форме.`);
      if (STALE_PEOPLE.includes(code)) await refresh();
      setBusy(false);
      return;
    }
    await onSaved(result, edit.needsNewVersion(initial!));
  }
  const unsaved = edit
    ? edit.isDirty(draft)
      ? `Несохранённые изменения будут потеряны. ${
          outdated
            ? "Что сейчас на сервере, видно в списке капсул."
            : edit.leavesNewCapsule
              ? "Прежняя капсула останется. В списке может появиться и новая, её можно удалить."
              : edit.isUnsettled
                ? "Неизвестно, сохранила ли капсулу последняя попытка: проверьте её в списке."
                : edit.hasWritten
                  ? "То, что уже сохранено, останется."
                  : "Сохранённая капсула останется прежней."
        }`
      : undefined
    : isDraftEmpty(draft)
      ? undefined
      : attempt
        ? "Введённый текст и выбранные файлы будут потеряны. В списке может остаться сохранённая или незавершённая капсула, её можно удалить."
        : "Введённый текст и выбранные файлы будут потеряны.";
  return (
    <Dialog
      title={edit ? "Изменить капсулу" : "Новая капсула"}
      wide
      busy={busy}
      unsaved={unsaved}
      onClose={() => onClose(!!attempt || !!error || approvals > 0)}
    >
      <form
        className="workspace-form"
        onSubmit={(e) => {
          e.preventDefault();
          void save();
        }}
      >
        <label>
          Название
          <input
            required
            maxLength={80}
            value={title}
            disabled={busy}
            onChange={(e) => setTitle(e.target.value)}
          />
        </label>
        <label>
          Сообщение
          <textarea
            rows={4}
            value={text}
            disabled={busy}
            onChange={(e) => setText(e.target.value)}
          />
        </label>
        <label className="file-picker">
          <Upload size={23} strokeWidth={1.5} aria-hidden="true" />
          <span>
            <strong>Добавить файлы</strong>
            <small>Сообщение и вложения — до 50 МБ</small>
          </span>
          <input
            ref={picker}
            type="file"
            aria-label="Файлы"
            multiple
            disabled={busy}
            onChange={(e) => {
              const added = Array.from(e.target.files || []);
              setFiles((current) => addFiles(current, added));
              // The same file can be chosen again after it was removed.
              e.target.value = "";
            }}
          />
        </label>
        {files.length > 0 && (
          <>
            <ul className="selected-files">
              {files.map((file, i) => (
                <li key={i}>
                  <FileText size={16} aria-hidden="true" />
                  <span>{file.name}</span>
                  <small>{fileSize(file.size)}</small>
                  <button
                    type="button"
                    className="icon-button"
                    aria-label={`Убрать файл ${file.name}`}
                    disabled={busy}
                    onClick={() => {
                      setFiles((current) => current.filter((f) => f !== file));
                      picker.current?.focus();
                    }}
                  >
                    <X size={16} aria-hidden="true" />
                  </button>
                </li>
              ))}
            </ul>
            <p className="selected-files-total" role="status">
              Файлов: {files.length}. Вместе с сообщением: {fileSize(size)} из
              50 МБ.
            </p>
          </>
        )}
        <fieldset>
          <legend>Получатели</legend>
          {candidates.map((p) => (
            <div className="recipient-option" key={p.id}>
              <label className="checkbox">
                <input
                  type="checkbox"
                  disabled={busy}
                  aria-describedby={
                    recipientStatus(p) ? `recipient-${p.id}` : undefined
                  }
                  checked={recipients.includes(p.id)}
                  onChange={(e) => toggle(p.id, e.target.checked)}
                />
                {distinctName(p, persons)}
              </label>
              {recipientStatus(p) && (
                <small id={`recipient-${p.id}`}>{recipientStatus(p)}</small>
              )}
            </div>
          ))}
          {unknown.map((id, i) => (
            <div className="recipient-option" key={id}>
              <label className="checkbox">
                <input
                  type="checkbox"
                  disabled={busy}
                  aria-describedby={`recipient-${id}`}
                  checked={recipients.includes(id)}
                  onChange={(e) => toggle(id, e.target.checked)}
                />
                {UNKNOWN_RECIPIENT}
                {unknown.length > 1 && ` ${i + 1}`}
              </label>
              <small id={`recipient-${id}`}>
                Есть в капсуле, но не в загруженном списке людей. Имя появится,
                если закрыть форму и обновить данные.
              </small>
            </div>
          ))}
          {!candidates.length && !unknown.length && (
            <p>Получателей пока нет.</p>
          )}
          {hiddenCount > 0 && (
            <p>
              Не показаны те, кто отказался или не принял приглашение вовремя:{" "}
              {hiddenCount}.
            </p>
          )}
        </fieldset>
        <details className="capsule-details">
          <summary>
            {trustees.length >= k
              ? `Подтверждений нужно: ${splitText(k, holderNames(persons))}`
              : `Доверенных лиц: ${trustees.length} · Подтверждений нужно: ${k}`}
          </summary>
          <p>
            Доверенные лица общие для всех капсул. Каждое из них получит долю
            ключа.
          </p>
        </details>
        <label>
          Дополнительная задержка, дней
          <input
            type="number"
            min={0}
            max={365}
            required
            value={delay}
            disabled={busy}
            onChange={(e) => setDelay(Number(e.target.value))}
          />
          <small>После общего периода ожидания.</small>
        </label>
        {error && <Feedback error>{error}</Feedback>}
        {busy && stage && <p role="status">{stages[stage]}…</p>}
        {!busy && asking && (
          <div
            className="capsule-save-hint"
            id="capsule-split-question"
            role="group"
            aria-label="Кто подтверждает"
          >
            <strong>Подтвердите доверенных лиц</strong>
            <p>{splitQuestion({ k, names: holderNames(persons) })}</p>
            <button
              type="button"
              className="button secondary"
              disabled={paused}
              onClick={() => {
                client.approveSplit(draft.split!);
                setApprovals((n) => n + 1);
              }}
            >
              Подтвердить: {k} из {trustees.length}
            </button>
          </div>
        )}
        {!busy && !newVersion && !outdated && versionBlockers.length > 0 && (
          <div
            className="capsule-save-hint"
            id="capsule-version-hint"
            role="note"
          >
            <strong>
              Получателей и задержку можно изменить сейчас. Для нового названия,
              сообщения или файлов сначала нужно:
            </strong>
            <ul>
              {versionBlockers.map((reason) => (
                <li key={reason}>{reason}</li>
              ))}
            </ul>
          </div>
        )}
        {!busy && blockers.length > 0 && (
          <div
            className="capsule-save-hint"
            id="capsule-save-hint"
            role="note"
            tabIndex={-1}
            ref={hint}
          >
            <strong>Сохранить пока нельзя:</strong>
            <ul>
              {blockers.map((reason) => (
                <li key={reason}>{reason}</li>
              ))}
            </ul>
          </div>
        )}
        <button
          ref={saveButton}
          className="button primary"
          aria-describedby={
            [
              asking && "capsule-split-question",
              blockers.length > 0 && "capsule-save-hint",
            ]
              .filter(Boolean)
              .join(" ") || undefined
          }
          disabled={busy || paused || asking || blockers.length > 0}
        >
          {error
            ? "Повторить сохранение"
            : edit
              ? "Сохранить изменения"
              : "Сохранить капсулу"}
        </button>
      </form>
    </Dialog>
  );
}
