import type { CapsuleDraft, Person } from "./cabinet-api";

/** The contract's limit of one capsule: the message and the files together. */
export const CAPSULE_LIMIT_BYTES = 50_000_000;

/** Files chosen again are added; the same file chosen twice stays once. */
export function addFiles(current: File[], added: Iterable<File>): File[] {
  const result = [...current];
  for (const file of added)
    if (
      !result.some(
        (f) =>
          f.name === file.name &&
          f.size === file.size &&
          f.lastModified === file.lastModified,
      )
    )
      result.push(file);
  return result;
}

/** Decimal units, as in the limit; rounded up, so a value above the limit never looks equal to it. */
export function fileSize(bytes: number): string {
  if (bytes < 1000) return `${bytes} Б`;
  const [unit, name] = bytes < 1_000_000 ? [1000, "КБ"] : [1_000_000, "МБ"];
  const value =
    name === "КБ"
      ? Math.ceil(bytes / unit)
      : Math.ceil((bytes / unit) * 10) / 10;
  return `${value.toLocaleString("ru-RU")} ${name}`;
}

export function capsuleSize(text: string, files: File[]) {
  return (
    new TextEncoder().encode(text).length +
    files.reduce((sum, f) => sum + f.size, 0)
  );
}

export function isDraftEmpty(draft: CapsuleDraft) {
  return (
    !draft.title &&
    !draft.text &&
    !draft.files.length &&
    !draft.recipientIds.length &&
    draft.releaseDelayDays === 0
  );
}

export function sameDraft(a: CapsuleDraft, b: CapsuleDraft) {
  return (
    a.title === b.title &&
    a.text === b.text &&
    a.releaseDelayDays === b.releaseDelayDays &&
    a.split === b.split &&
    a.files.length === b.files.length &&
    a.files.every((f, i) => f === b.files[i]) &&
    a.recipientIds.length === b.recipientIds.length &&
    a.recipientIds.every((id) => b.recipientIds.includes(id))
  );
}

/** What still has to happen before a chosen recipient can open the capsule, or "". */
export function recipientStatus(p: Person): string {
  if (p.invitation === "DECLINED") return "Отказался(ась), капсулу не получит";
  if (p.invitation === "EXPIRED") return "Не принял(а) приглашение вовремя";
  if (p.invitation !== "ACCEPTED") return "Ещё не принял(а) приглашение";
  if (p.keyStatus === "LOST") return "Ключ потерян, ждём новый";
  if (p.keyStatus !== "VERIFIED") return "Код безопасности ещё не сверен";
  return "";
}

const plainName = (name: string) =>
  name.normalize("NFC").trim().replace(/\s+/g, " ").toLocaleLowerCase("ru");

/** Another person in the list with the same name; the owner could not tell the two apart. */
export function sameNamePerson(
  persons: Person[],
  name: string,
  exceptId?: string,
) {
  return persons.find(
    (p) =>
      p.id !== exceptId && !!p.name && plainName(p.name) === plainName(name),
  );
}

export const sameNameMessage = (name: string) =>
  `Человек с именем «${name.trim()}» уже есть в списке. Добавьте фамилию или уточнение, чтобы не перепутать людей.`;

/** The name, with the masked phone when somebody else in the list has the same name. */
export function distinctName(person: Person, persons: Person[]) {
  const name = person.name || "Без имени";
  return person.phoneMasked && sameNamePerson(persons, name, person.id)
    ? `${name} (${person.phoneMasked})`
    : name;
}

/** Why capsules, persons and settings cannot be changed in this state, or "". */
export function changeBlock(state: string): string {
  return (
    {
      CHECK_IN_PENDING:
        "Сейчас идёт проверка связи, поэтому изменения недоступны. Ответьте на неё кнопкой «Со мной всё хорошо».",
      AWAITING_CONFIRMATION:
        "Доверенных лиц уже спросили о передаче, поэтому изменения недоступны. Если с вами всё хорошо, отмените передачу в разделе «Передача».",
      WAITING_PERIOD:
        "Идёт период ожидания перед передачей, поэтому изменения недоступны. Если с вами всё хорошо, отмените передачу в разделе «Передача».",
      RELEASED: "Данные уже переданы получателям. Изменения больше недоступны.",
    }[state] ?? ""
  );
}
