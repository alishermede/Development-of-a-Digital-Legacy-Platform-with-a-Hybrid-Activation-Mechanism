import { useRef, useState } from "react";
import { FileText, Upload, X } from "lucide-react";
import {
  CabinetApi,
  CabinetError,
  IncompleteSave,
  cabinetMessage,
  capsuleSaveBlockers,
  holderNames,
  recipientCandidates,
  shareHolders,
  splitText,
  splitToken,
  type CapsuleDraft,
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
import { Dialog } from "./components/Dialog";
import { Feedback } from "./components/Feedback";

const stages: Record<SaveStage, string> = {
  encrypting: "Шифруем на устройстве",
  creating: "Создаём капсулу",
  uploading: "Загружаем зашифрованные данные",
  committing: "Подтверждаем сохранение",
};

/** The form keeps everything typed until the server confirms the capsule or the owner discards it. */
export function CapsuleForm({
  client,
  paused,
  persons,
  k,
  refresh,
  onClose,
  onSaved,
}: {
  client: Pick<CabinetApi, "create" | "isCompared">;
  /** The capsule keys are being updated: nothing can be saved. */
  paused: boolean;
  persons: Person[];
  k: number;
  /** Reads the persons and k again after they changed on the server. */
  refresh: () => Promise<unknown>;
  /** `failed`: the list and the state may differ from what the page shows. */
  onClose: (failed: boolean) => void;
  onSaved: () => Promise<void>;
}) {
  const [title, setTitle] = useState(""),
    [text, setText] = useState(""),
    [files, setFiles] = useState<File[]>([]);
  const [recipients, setRecipients] = useState<string[]>([]);
  const [delay, setDelay] = useState(0),
    [busy, setBusy] = useState(false),
    [stage, setStage] = useState<SaveStage>(),
    [error, setError] = useState("");
  // The capsule of a failed attempt: a retry uses the same ID.
  const [attempt, setAttempt] = useState<{
    capsuleId: string;
    draft: CapsuleDraft;
  }>();
  const picker = useRef<HTMLInputElement>(null);
  const trustees = shareHolders(persons);
  const candidates = recipientCandidates(persons);
  const hiddenCount =
    persons.filter((p) => p.roles.includes("RECIPIENT")).length -
    candidates.length;
  const size = capsuleSize(text, files);
  const draft: CapsuleDraft = {
    title,
    text,
    files,
    recipientIds: recipients.filter((id) =>
      candidates.some((p) => p.id === id),
    ),
    releaseDelayDays: delay,
    split: splitToken(persons, k),
  };
  const blockers = capsuleSaveBlockers(persons, k, draft.recipientIds, (p) =>
    client.isCompared(p),
  );
  if (size > CAPSULE_LIMIT_BYTES)
    blockers.push(
      `Сообщение и файлы вместе занимают ${fileSize(size)}, а можно не больше 50 МБ. Уберите лишние файлы.`,
    );
  async function save() {
    setBusy(true);
    setError("");
    try {
      await client.create(
        draft,
        setStage,
        attempt && {
          capsuleId: attempt.capsuleId,
          unchanged: sameDraft(attempt.draft, draft),
        },
      );
    } catch (e) {
      if (e instanceof IncompleteSave)
        setAttempt({ capsuleId: e.capsuleId, draft });
      setError(`${cabinetMessage(e)} Текст и файлы остались в форме.`);
      if (e instanceof CabinetError && e.code === "SPLIT_CHANGED")
        await refresh();
      setBusy(false);
      return;
    }
    await onSaved();
  }
  return (
    <Dialog
      title="Новая капсула"
      wide
      busy={busy}
      unsaved={
        isDraftEmpty(draft)
          ? undefined
          : attempt
            ? "Введённый текст и выбранные файлы будут потеряны. В списке может остаться незавершённая капсула, её можно удалить."
            : "Введённый текст и выбранные файлы будут потеряны."
      }
      onClose={() => onClose(!!attempt || !!error)}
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
                  onChange={(e) =>
                    setRecipients(
                      e.target.checked
                        ? [...recipients, p.id]
                        : recipients.filter((id) => id !== p.id),
                    )
                  }
                />
                {distinctName(p, persons)}
              </label>
              {recipientStatus(p) && (
                <small id={`recipient-${p.id}`}>{recipientStatus(p)}</small>
              )}
            </div>
          ))}
          {!candidates.length && <p>Получателей пока нет.</p>}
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
        {!busy && blockers.length > 0 && (
          <div className="capsule-save-hint" id="capsule-save-hint" role="note">
            <strong>Сохранить пока нельзя:</strong>
            <ul>
              {blockers.map((reason) => (
                <li key={reason}>{reason}</li>
              ))}
            </ul>
          </div>
        )}
        <button
          className="button primary"
          aria-describedby={blockers.length ? "capsule-save-hint" : undefined}
          disabled={busy || paused || blockers.length > 0}
        >
          {error ? "Повторить сохранение" : "Сохранить капсулу"}
        </button>
      </form>
    </Dialog>
  );
}
