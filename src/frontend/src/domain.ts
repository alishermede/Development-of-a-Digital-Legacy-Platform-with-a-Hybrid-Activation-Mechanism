export type Phase = "draft" | "active" | "waiting" | "paused" | "notarmed";
export type Capsule = {
  id: string;
  title: string;
  category: string;
  recipient: string;
  initials: string;
  color: string;
  phase: Phase;
  date: string;
  note: string;
  files: string[];
  releaseDelay: number;
};
export type Policy = {
  trustedCount: number;
  interval: number;
  waiting: number;
  threshold: number;
  telegram: boolean;
  sms: boolean;
};
export const initialPolicy: Policy = {
  interval: 30,
  trustedCount: 3,
  waiting: 7,
  threshold: 2,
  telegram: true,
  sms: true,
};
export function policyErrors(p: Policy, accepted: number): string[] {
  const errors: string[] = [];
  if (
    !Number.isInteger(p.trustedCount) ||
    p.trustedCount < 1 ||
    p.trustedCount > 5
  )
    errors.push("Выберите от 1 до 5 доверенных лиц.");
  if (!Number.isInteger(p.interval) || p.interval < 1 || p.interval > 180)
    errors.push("Интервал проверки: от 1 до 180 дней.");
  if (!Number.isInteger(p.waiting) || p.waiting < 1 || p.waiting > 60)
    errors.push("Период ожидания: от 1 до 60 дней.");
  if (
    !Number.isInteger(p.threshold) ||
    p.threshold < 1 ||
    p.threshold > 5 ||
    p.threshold > p.trustedCount
  )
    errors.push("Нужен порог от 1 до числа выбранных доверенных лиц.");
  if (!p.telegram && !p.sms)
    errors.push("Выберите хотя бы один канал проверки.");
  return errors;
}
export function cancelRelease(c: Capsule): Capsule {
  if (c.phase !== "waiting" && c.phase !== "paused")
    throw new Error("Нет активного процесса выдачи.");
  return { ...c, phase: "active" };
}
export const seedCapsules: Capsule[] = [
  {
    id: "family",
    title: "Самое важное для семьи",
    category: "Инструкции",
    recipient: "Алия Самат",
    initials: "АС",
    color: "sage",
    phase: "active",
    date: "7 ноября 2026",
    note: "Демонстрационный пример семейных инструкций. Реальных данных здесь нет.",
    releaseDelay: 0,
    files: ["Пример инструкции.pdf"],
  },
  {
    id: "letter",
    title: "Письмо в будущее",
    category: "Личное сообщение",
    recipient: "Данияр Самат",
    initials: "ДС",
    color: "sand",
    phase: "active",
    date: "5 ноября 2026",
    note: "Здесь будет ваше личное послание человеку, которому вы доверяете.",
    releaseDelay: 0,
    files: [],
  },
  {
    id: "business",
    title: "Дела, которые стоит продолжить",
    category: "Деловые доступы",
    recipient: "Алия Самат",
    initials: "АС",
    color: "lavender",
    phase: "draft",
    date: "3 ноября 2026",
    note: "Пример капсулы с инструкциями по рабочим проектам.",
    releaseDelay: 0,
    files: [],
  },
];

export function releaseDelayErrors(days: number): string[] {
  return Number.isInteger(days) && days >= 0 && days <= 365
    ? []
    : ["Задержка раскрытия: от 0 до 365 дней."];
}

export function policyReady(p: Policy, accepted: number): boolean {
  return policyErrors(p, accepted).length === 0 && accepted >= p.threshold;
}
