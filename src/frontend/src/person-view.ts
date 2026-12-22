import type { Person } from "./cabinet-api";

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
