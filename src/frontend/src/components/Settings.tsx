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
import { PolicyFields } from "./PolicyFields";
export function Settings({
  policy,
  onSave,
}: {
  policy: Policy;
  onSave: (p: Policy) => void;
}) {
  const [value, setValue] = useState(policy),
    [errors, setErrors] = useState<string[]>([]);
  return (
    <form
      className="settings-panel"
      onSubmit={(e) => {
        e.preventDefault();
        const errs = policyErrors(
          value,
          people.slice(0, value.trustedCount).filter((p) => p.accepted).length,
        );
        setErrors(errs);
        if (!errs.length) onSave(value);
      }}
    >
      <h2>{tr("Условия передачи")}</h2>
      <p className="muted">
        {tr("Изменения действуют только в этой демо-сессии.")}
      </p>
      <PolicyFields value={value} onChange={setValue} />
      {errors.length > 0 && (
        <div role="alert" className="form-errors">
          {errors.map((x) => (
            <p key={x}>{tr(x)}</p>
          ))}
        </div>
      )}
      <button className="button primary" type="submit">
        {" " + tr("Сохранить настройки") + " "}
      </button>
    </form>
  );
}
