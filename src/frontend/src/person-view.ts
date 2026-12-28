import { shareHolders, type Activation, type Person } from "./cabinet-api";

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

/** The name in a list; it is deleted after a decline and when an invitation expired (FR-INV-08). */
export function personName(persons: Person[], id: string) {
  const person = persons.find((p) => p.id === id);
  return person && (person.name || "Имя удалено");
}

export function invitationText(p: Person) {
  if (p.invitation === "EXPIRED" && !p.name)
    return "Приглашение не приняли вовремя, имя и телефон удалены";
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
 * Trusted persons who get no share before the owner compares their key, for example a new key
 * after a loss. The key update goes on without them when enough others remain, so nothing else
 * would tell the owner. Before the first saved capsule there are no shares.
 */
export function newTrustedKeys(
  persons: Person[],
  capsules: { keyVersion: number }[],
) {
  return capsules.some((c) => c.keyVersion > 0)
    ? persons.filter(
        (p) =>
          p.roles.includes("TRUSTED_PERSON") &&
          p.keyStatus === "UNVERIFIED" &&
          !compareBlocker(p),
      )
    : [];
}

/**
 * What losing or gaining a trusted person means for the saved capsules and the checks: the
 * shares follow the trusted persons with VERIFIED keys, and the process needs k of them. The k
 * is fixed by the first saved capsule, so nothing is said about it before that.
 */
export function trustChangeNotes(
  {
    persons,
    capsules,
    settings,
    activation,
  }: {
    persons: Person[];
    capsules: { keyVersion: number }[];
    settings: { k: number };
    activation: Pick<Activation, "state" | "k">;
  },
  person: Person,
  change: "lost" | "gained",
): string[] {
  if (!capsules.some((c) => c.keyVersion > 0)) return [];
  if (change === "gained")
    return [
      "Доверенное лицо получит доли ключей, когда примет приглашение и вы сверите его код безопасности. Доли капсул кабинет обновит сам.",
    ];
  const holders = shareHolders(persons);
  if (!holders.some((p) => p.id === person.id)) return [];
  const left = holders.length - 1;
  // Until every capsule has new shares, the server needs the k of the stored ones.
  const needed = Math.max(settings.k, activation.k ?? 0);
  const count = `Доверенных лиц со сверенными ключами останется ${left}, а подтверждений по-прежнему нужно ${needed}.`;
  const access =
    "Доли этого человека не откроют новые версии капсул: кабинет создаст новые ключи";
  if (left >= needed)
    return [
      `Для передачи по-прежнему нужны подтверждения: ${needed} из ${left}.`,
      `${access} и разошлёт доли остальным доверенным лицам сам, если их коды безопасности сверены в этом входе.`,
    ];
  const what =
    left < settings.k
      ? "вы не добавите доверенное лицо или не уменьшите число подтверждений"
      : "кабинет не обновит доли капсул";
  return [
    count +
      (activation.state === "ACTIVE"
        ? ` Проверки связи остановятся, пока ${what}.`
        : activation.state === "NOT_ARMED"
          ? ` Проверки связи нельзя запустить, пока ${what}.`
          : ""),
    left < settings.k
      ? `${access}, когда доверенных лиц станет достаточно.`
      : `${access} и разошлёт доли сам, если коды безопасности остальных сверены в этом входе.`,
  ];
}
