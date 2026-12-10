import { tr } from "../i18n";
import React, { useState } from "react";
import {
  Clock3,
  Check,
  FolderLock,
  LockKeyhole,
  Users,
  Upload,
  FileText,
  X,
} from "lucide-react";
import { Capsule, Policy, policyErrors, releaseDelayErrors } from "../domain";
import { people } from "../people";
import { Dialog } from "./Dialog";
export function Wizard({
  policy,
  onClose,
  onCreate,
}: {
  policy: Policy;
  onClose: () => void;
  onCreate: (c: Capsule) => void;
}) {
  const [step, setStep] = useState(0),
    [title, setTitle] = useState(""),
    [category, setCategory] = useState("Инструкции"),
    [note, setNote] = useState(""),
    [recipient, setRecipient] = useState("Алия Самат"),
    [files, setFiles] = useState<string[]>([]),
    [releaseDelay, setReleaseDelay] = useState(0),
    [errors, setErrors] = useState<string[]>([]);
  const value = policy;
  const next = () => {
    let es =
      step === 0
        ? !title.trim()
          ? ["Дайте капсуле название."]
          : []
        : step === 2
          ? releaseDelayErrors(releaseDelay)
          : [];
    setErrors(es);
    if (!es.length) setStep((s) => s + 1);
  };
  return (
    <Dialog title={tr("Новая капсула")} onClose={onClose} wide>
      <div className="wizard-progress">
        {["Содержимое", "Получатель", "Условия", "Проверка"].map((s, i) => (
          <div className={i <= step ? "current" : ""} key={s}>
            <span>{i < step ? <Check size={13} /> : i + 1}</span>
            {tr(s)}
          </div>
        ))}
      </div>
      <div className="wizard-content">
        <p className="prototype-warning">
          {" " +
            tr(
              "Демо: не вводите пароли, личные документы или другие чувствительные данные. Шифрование пока не подключено.",
            ) +
            " "}
        </p>
        {step === 0 && (
          <>
            <label>
              {" " + tr("Название капсулы") + " "}
              <input
                autoFocus
                maxLength={80}
                placeholder={tr("Например, инструкции для семьи")}
                value={title}
                onChange={(e) => setTitle(e.target.value)}
              />
            </label>
            <label>
              {" " + tr("Что вы хотите сохранить?") + " "}
              <select
                value={category}
                onChange={(e) => setCategory(e.target.value)}
              >
                {[
                  "Инструкции",
                  "Личное сообщение",
                  "Файлы и фотографии",
                  "Учётные данные",
                  "Деловые доступы",
                ].map((x) => (
                  <option key={x}>{x}</option>
                ))}
              </select>
            </label>
            <label>
              {" " + tr("Сообщение или инструкция") + " "}
              <textarea
                rows={4}
                maxLength={5000}
                placeholder={tr("Напишите несколько слов для близких…")}
                value={note}
                onChange={(e) => setNote(e.target.value)}
              />
            </label>
            <label className="upload">
              <Upload size={22} />
              <strong>{tr("Добавить пример файла")}</strong>
              <span>{tr("До 50 МБ. В демо сохраняется только имя файла")}</span>
              <input
                type="file"
                multiple
                onChange={(e) => {
                  const fs = Array.from(e.target.files || []);
                  if (fs.some((f) => f.size > 50 * 1024 * 1024)) {
                    setErrors([
                      "Размер каждого файла не должен превышать 50 МБ.",
                    ]);
                    e.target.value = "";
                    return;
                  }
                  setErrors([]);
                  setFiles(fs.map((f) => f.name));
                }}
              />
            </label>
            {files.map((f, i) => (
              <div className="file-row" key={i}>
                <FileText size={16} />
                {f}
                <button
                  className="icon-button"
                  aria-label={"Убрать " + f}
                  onClick={() => setFiles(files.filter((_, n) => n !== i))}
                >
                  <X size={14} />
                </button>
              </div>
            ))}
          </>
        )}
        {step === 1 && (
          <>
            <h3>{tr("Кому адресована эта капсула?")}</h3>
            <p className="muted">
              {" " +
                tr("Выберите получателя из демонстрационного круга близких.") +
                " "}
            </p>
            {people
              .filter((p) => p.accepted)
              .map((p) => (
                <label
                  key={p.name}
                  className={`recipient-option ${recipient === p.name ? "chosen" : ""}`}
                >
                  <input
                    type="radio"
                    name="recipient"
                    checked={recipient === p.name}
                    onChange={() => setRecipient(p.name)}
                  />
                  <span className="avatar">{p.initials}</span>
                  <strong>{p.name}</strong>
                  <span>{tr("Получатель")}</span>
                </label>
              ))}
            <div className="info-strip small-info">
              <Users size={18} />
              <p>
                {" " +
                  tr(
                    "Получатель сможет открыть капсулу после завершения всех этапов передачи. Доверенные лица только подтверждают событие.",
                  ) +
                  " "}
              </p>
            </div>
          </>
        )}
        {step === 2 && (
          <>
            <h3>{tr("Условия передачи")}</h3>
            <p className="muted">
              {" " +
                tr(
                  "Проверки, порог и ожидание общие для аккаунта. Для капсулы можно добавить задержку после окончания периода ожидания.",
                ) +
                " "}
            </p>
            <label>
              {tr("Задержка раскрытия, дней")}
              <input
                type="number"
                min="0"
                max="365"
                value={releaseDelay}
                onChange={(e) => setReleaseDelay(Number(e.target.value))}
              />
              <small>
                {tr("От 0 до 365 дней после периода ожидания аккаунта.")}
              </small>
            </label>
          </>
        )}
        {step === 3 && (
          <>
            <div className="review-icon">
              <FolderLock size={30} />
            </div>
            <h3 className="review-title">{tr("Проверьте капсулу")}</h3>
            <div className="detail-row">
              <span>{tr("Капсула")}</span>
              <strong>{title}</strong>
            </div>
            <div className="detail-row">
              <span>{tr("Получатель")}</span>
              <strong>{recipient}</strong>
            </div>
            <div className="detail-row">
              <span>{tr("Содержимое")}</span>
              <strong>
                {category}
                {tr(", файлов:") + " "}
                {files.length}
              </strong>
            </div>
            <div className="detail-row">
              <span>{tr("Проверка / ожидание аккаунта")}</span>
              <strong>
                {value.interval} / {value.waiting}
                {" " + tr("дней") + " "}
              </strong>
            </div>
            <div className="info-strip small-info">
              <LockKeyhole size={18} />
              <p>
                {" " +
                  tr(
                    "Будет создан демонстрационный черновик. Для реальной готовности нужны сервер, криптографическое ядро и подтверждённые приглашения.",
                  ) +
                  " "}
              </p>
            </div>
          </>
        )}
        {errors.length > 0 && (
          <div className="form-errors" role="alert">
            {errors.map((e) => (
              <p key={e}>{tr(e)}</p>
            ))}
          </div>
        )}
      </div>
      <div className="wizard-footer">
        <button
          className="text-button"
          onClick={() => {
            if (step === 0) onClose();
            else {
              setStep((s) => s - 1);
              setErrors([]);
            }
          }}
        >
          {step === 0 ? tr("Отмена") : tr("Назад")}
        </button>
        <span>
          {tr("Шаг") + " "}
          {step + 1}
          {" " + tr("из 4")}
        </span>
        {step < 3 ? (
          <button className="button primary" onClick={next}>
            {" " + tr("Продолжить") + " "}
          </button>
        ) : (
          <button
            className="button primary"
            onClick={() =>
              onCreate({
                id: crypto.randomUUID(),
                title: title.trim(),
                category,
                recipient,
                initials: people.find((p) => p.name === recipient)!.initials,
                color: "sage",
                phase: "draft",
                date: new Date().toLocaleDateString("ru-RU"),
                note,
                files,
                releaseDelay,
              })
            }
          >
            {" " + tr("Создать демо-черновик") + " "}
          </button>
        )}
      </div>
    </Dialog>
  );
}
