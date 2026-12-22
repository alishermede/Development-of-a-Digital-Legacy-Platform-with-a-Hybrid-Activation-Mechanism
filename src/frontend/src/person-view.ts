import { shareHolders, type Person } from "./cabinet-api";

/** Up to two initials by user-perceived characters, so an emoji or surrogate pair is never split. */
export function initials(name: string) {
  return name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((word) => Array.from(word)[0] ?? "")
    .join("")
    .toUpperCase();
}

export function invitationText(p: Person) {
  return {
    SENT: "Ожидает ответа",
    ACCEPTED: "Приглашение принято",
    DECLINED: "Отказался от участия",
    EXPIRED: "Приглашение истекло",
  }[p.invitation];
}

/** The contract refuses a resend after acceptance and after the name and phone were deleted. */
export function canResend(p: Person) {
  return (p.invitation === "SENT" || p.invitation === "EXPIRED") && !!p.name;
}

/** Why the safety code cannot be compared yet and what comes next, or "" when it can. */
export function compareBlocker(p: Person) {
  if (p.invitation === "SENT")
    return "Сверка кода станет доступна, когда человек примет приглашение.";
  if (canResend(p)) return "Создайте новую ссылку и передайте её человеку.";
  if (p.invitation !== "ACCEPTED")
    return "Чтобы пригласить снова, удалите эту запись и добавьте человека заново.";
  if (p.keyStatus === "LOST")
    return "Ключ потерян. Сверка станет доступна, когда человек создаст новый ключ.";
  if (!p.publicKey) return "Ключа ещё нет.";
  return "";
}

/**
 * What losing or gaining a trusted person means for the saved capsules and the checks:
 * the shares follow the trusted persons with VERIFIED keys, and the process needs k of them.
 */
export function trustChangeNotes(
  persons: Person[],
  person: Person,
  k: number,
  hasCapsules: boolean,
  change: "lost" | "gained",
): string[] {
  const notes: string[] = [];
  const holders = shareHolders(persons);
  const isHolder = holders.some((p) => p.id === person.id);
  if (change === "gained") {
    if (hasCapsules)
      notes.push(
        "Доверенное лицо получит доли ключей, когда примет приглашение и вы сверите его код безопасности. Доли капсул кабинет обновит сам.",
      );
    return notes;
  }
  if (isHolder && hasCapsules)
    notes.push(
      "Доли ключей этого человека перестанут действовать. Остальным доверенным лицам кабинет разошлёт новые доли сам, если их коды безопасности сверены в этом входе.",
    );
  const left = holders.length - (isHolder ? 1 : 0);
  if (isHolder && left < k)
    notes.push(
      `Доверенных лиц со сверенными ключами останется ${left}, а подтверждений нужно ${k}. Проверки связи остановятся, пока вы не добавите доверенное лицо или не уменьшите число подтверждений.`,
    );
  return notes;
}
