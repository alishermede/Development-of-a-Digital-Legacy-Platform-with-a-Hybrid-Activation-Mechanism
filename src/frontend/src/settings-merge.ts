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

/** The fields in which the form differs from the values that it was opened with. */
export const editedSettings = (base: Settings, draft: Settings) =>
  fields.filter((field) => !same(base, draft, field));

/** `conflicts`: edited here and changed to something else on the server since `base`. */
export function mergeSettings(base: Settings, draft: Settings, now: Settings) {
  const edited = editedSettings(base, draft);
  return {
    value: take(draft, now, edited),
    conflicts: edited.filter(
      (field) => !same(base, now, field) && !same(draft, now, field),
    ),
  };
}

/** New values of the server in an open form: edited fields keep the text and their old base. */
export function rebaseSettings(base: Settings, draft: Settings, now: Settings) {
  const edited = editedSettings(base, draft);
  return { base: take(base, now, edited), draft: take(draft, now, edited) };
}

const channelNames = { TELEGRAM: "Telegram", SMS: "SMS" };
export const conflictText = (now: Settings, conflicts: (keyof Settings)[]) =>
  `Настройки не сохранены: их уже изменили в другой вкладке или на другом устройстве. Сейчас в форме новые значения: ${conflicts
    .map(
      (field) =>
        `«${settingNames[field]}»: ${field === "channels" ? now.channels.map((c) => channelNames[c]).join(", ") : now[field]}`,
    )
    .join("; ")}. Проверьте их и сохраните снова.`;
