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
export function PolicyFields({
  value,
  onChange,
}: {
  value: Policy;
  onChange: (p: Policy) => void;
}) {
  return (
    <>
      <div className="form-grid">
        <label>
          {" " + tr("Проверять активность раз в") + " "}
          <input
            type="number"
            min="1"
            max="180"
            value={value.interval}
            onChange={(e) =>
              onChange({ ...value, interval: Number(e.target.value) })
            }
          />
          <small>{tr("От 1 до 180 дней")}</small>
        </label>
        <label>
          {" " + tr("Период ожидания, дней") + " "}
          <input
            type="number"
            min="1"
            max="60"
            value={value.waiting}
            onChange={(e) =>
              onChange({ ...value, waiting: Number(e.target.value) })
            }
          />
          <small>{tr("От 1 до 60 дней")}</small>
        </label>
      </div>
      <label>
        {tr("Число доверенных лиц")}
        <select
          value={value.trustedCount}
          onChange={(e) => {
            const n = Number(e.target.value);
            onChange({
              ...value,
              trustedCount: n,
              threshold: n === 1 ? 1 : Math.min(value.threshold, n),
            });
          }}
        >
          {people.map((_, i) => (
            <option key={i + 1} value={i + 1}>
              {i + 1}
            </option>
          ))}
        </select>
        <small>
          {people.slice(0, value.trustedCount).map(person => person.name).join(", ")}
        </small>
      </label>
      <label>
        {" " + tr("Сколько доверенных лиц должны подтвердить событие") + " "}
        <select
          value={value.threshold}
          onChange={(e) =>
            onChange({ ...value, threshold: Number(e.target.value) })
          }
        >
          {Array.from({ length: value.trustedCount }, (_, i) => (
            <option key={i + 1} value={i + 1}>
              {i + 1}
              {" " + tr("из") + " "}
              {value.trustedCount}
            </option>
          ))}
        </select>
        <small>
          {tr("Приняли приглашение:") + " "}
          {people.slice(0, value.trustedCount).filter((p) => p.accepted).length}
          {" " + tr("из") + " "}
          {value.trustedCount}
          {value.threshold === 1 && " " + tr("Одного подтверждения достаточно для передачи.")}
        </small>
      </label>
      <fieldset>
        <legend>{tr("Каналы проверки активности")}</legend>
        <label className="checkbox">
          <input
            type="checkbox"
            checked={value.telegram}
            onChange={(e) => onChange({ ...value, telegram: e.target.checked })}
          />
          Telegram
        </label>
        <label className="checkbox">
          <input
            type="checkbox"
            checked={value.sms}
            onChange={(e) => onChange({ ...value, sms: e.target.checked })}
          />
          SMS
        </label>
      </fieldset>
      <details className="schedule-details">
      <summary>{tr("Расписание проверок")}</summary>
      <div className="info-strip small-info">
        <Clock3 size={18} />
        <p>
          {" " +
            tr(
              "При успешной доставке запросы идут в день проверки, через 2 дня и ещё через день. До запроса подтверждений около",
            ) +
            " "}
          {value.interval + 3}
          {" " +
            tr(
              "дней и час на последний ответ. Недоставленное уведомление не считается пропуском.",
            ) +
            " "}
        </p>
      </div>
      </details>
    </>
  );
}
