import {
  CabinetError,
  IncompleteSave,
  cabinetMessage,
  type Person,
} from "./cabinet-api";
import { distinctName } from "./capsule-form";
import { IncompleteEdit, isNothing, type EditParts } from "./capsule-edit";
import { ApiError, isResultUnknown } from "./owner-api";

export const UNCHANGED = "Изменений не было, капсула осталась прежней.";
export const OLD_LEFT =
  "Капсула сохранена для новых получателей. Удаление прежней не подтверждено: если она осталась в списке, удалите её. В ней прежнее содержание для прежних получателей.";

const NO_ANSWER =
  "Сервер не ответил или временно недоступен. Проверьте подключение и повторите.";
const causeText = (cause: unknown) =>
  isResultUnknown(cause) ? NO_ANSWER : cabinetMessage(cause);

/** «удаление получателей (Имя); дополнительная задержка (5 дн.)» */
function partsText(
  { content, removed, added, delay }: EditParts,
  persons: Person[],
) {
  const names = (ids: string[]) =>
    ids
      .map((id) => {
        const person = persons.find((p) => p.id === id);
        return person ? distinctName(person, persons) : "без имени";
      })
      .join(", ");
  return [
    content && "название, сообщение и файлы",
    removed.length && `удаление получателей (${names(removed)})`,
    added.length && `новые получатели (${names(added)})`,
    delay !== undefined && `дополнительная задержка (${delay} дн.)`,
  ]
    .filter(Boolean)
    .join("; ");
}

/** What is saved after a failed edit, what is not, and what to do. */
export function editFailure(error: unknown, persons: Person[]): string {
  if (!(error instanceof IncompleteEdit)) return causeText(error);
  const { cause, saved, left, unsure } = error;
  // The new capsule for new recipients; the old one is deleted only after it is saved.
  if (cause instanceof IncompleteSave)
    return `${cabinetMessage(cause)} Прежняя капсула не изменилась.`;
  const list = (title: string, parts: EditParts) =>
    isNothing(parts) ? "" : `${title}: ${partsText(parts, persons)}.`;
  const nothingSaved = isNothing(saved);
  return [
    nothingSaved && !unsure && "Изменения не сохранены.",
    list("Уже сохранено", saved),
    unsure && list("Неизвестно, сохранилось ли", unsure),
    (!nothingSaved || unsure) && list("Не сохранено", left),
    causeText(cause),
  ]
    .filter(Boolean)
    .join(" ");
}

/** Why the form of a saved capsule did not open. */
export function loadFailure(error: unknown): string {
  const text =
    error instanceof ApiError && error.status === 404
      ? "Эту капсулу уже удалили. Закройте окно и обновите список."
      : error instanceof CabinetError && error.code === "VERSION_CHANGED"
        ? "Капсула изменилась во время загрузки. Попробуйте ещё раз."
        : causeText(error);
  return `${text} На сервере ничего не изменено.`;
}
