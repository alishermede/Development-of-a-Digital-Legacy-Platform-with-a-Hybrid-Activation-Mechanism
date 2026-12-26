import type { Settings } from "./cabinet-api";

/**
 * The settings are saved as a whole and have no version, so a form that was opened earlier
 * could undo what another tab or device saved. Therefore only the fields that the owner
 * changed count, on top of the values that the server has now.
 */
export const settingNames: Record<keyof Settings, string> = {
  checkInIntervalDays: "Проверять раз в, дней",
  checkInTime: "Время проверки",
  timeZone: "Часовой пояс",
  waitingPeriodDays: "Период ожидания, дней",
  k: "Сколько подтверждений нужно",
  channels: "Каналы проверки связи",
};
const fields = Object.keys(settingNames) as (keyof Settings)[];
const same = (a: Settings, b: Settings, field: keyof Settings) =>
  field === "channels"
    ? [...a.channels].sort().join() === [...b.channels].sort().join()
    : a[field] === b[field];
const take = (from: Settings, to: Settings, chosen: (keyof Settings)[]) =>
  ({
    ...to,
    ...Object.fromEntries(chosen.map((field) => [field, from[field]])),
  }) as Settings;

/** The fields in which `draft` differs from `base`. */
export const editedSettings = (base: Settings, draft: Settings) =>
  fields.filter((field) => !same(base, draft, field));

/**
 * An open settings form. `base`: what the server had, as far as the form knows. `typed`: the
 * fields that the owner changed since the last save. A field that was typed back to `base`
 * stays there, because the server may have another value by now, for example from a save whose
 * answer was lost.
 */
export type SettingsEdit = {
  base: Settings;
  draft: Settings;
  typed: (keyof Settings)[];
};

/** `held`: the values that the server has. Nothing is edited. */
export const openSettings = (held: Settings): SettingsEdit => ({
  base: held,
  draft: held,
  typed: [],
});
export const typeSettings = (
  { base, draft, typed }: SettingsEdit,
  next: Settings,
): SettingsEdit => ({
  base,
  draft: next,
  typed: [...new Set([...typed, ...editedSettings(draft, next)])],
});

/** What a save sends. `conflicts`: edited here and changed to something else on the server. */
export function mergeSettings(
  { base, draft, typed }: SettingsEdit,
  now: Settings,
) {
  const sent = [...new Set([...typed, ...editedSettings(base, draft)])];
  return {
    value: take(draft, now, sent),
    conflicts: sent.filter(
      (field) => !same(base, now, field) && !same(draft, now, field),
    ),
  };
}

/**
 * New values of the server in an open form. A typed field with another value stays an edit,
 * with its old base; every other field shows what the server has.
 */
export function refreshSettings(
  { base, draft, typed }: SettingsEdit,
  now: Settings,
): SettingsEdit {
  const kept = typed.filter((field) => !same(draft, now, field));
  return {
    base: take(base, now, kept),
    draft: take(draft, now, kept),
    typed: kept,
  };
}

/** After a refused save: the conflicting fields show the server's values, other edits stay. */
export function resolveConflicts(
  form: SettingsEdit,
  now: Settings,
  conflicts: (keyof Settings)[],
): SettingsEdit {
  const { value } = mergeSettings(form, now);
  const draft = take(now, value, conflicts);
  return { base: now, draft, typed: editedSettings(now, draft) };
}

const channelNames = { TELEGRAM: "Telegram", SMS: "SMS" };
const valuesText = (now: Settings, names: (keyof Settings)[]) =>
  names
    .map(
      (field) =>
        `«${settingNames[field]}»: ${field === "channels" ? now.channels.map((c) => channelNames[c]).join(", ") : now[field]}`,
    )
    .join("; ");
export const conflictText = (now: Settings, conflicts: (keyof Settings)[]) =>
  `Настройки не сохранены: их уже изменили в другой вкладке или на другом устройстве. Сейчас в форме новые значения: ${valuesText(now, conflicts)}. Проверьте их и сохраните снова.`;
/** `shown`: the form at the click. A value of another tab that stayed is named. */
export function savedText(shown: Settings, held: Settings) {
  const others = editedSettings(shown, held);
  return others.length
    ? `Настройки сохранены. В другой вкладке или на другом устройстве изменили ещё и это, новые значения теперь в форме: ${valuesText(held, others)}.`
    : "Настройки сохранены.";
}
