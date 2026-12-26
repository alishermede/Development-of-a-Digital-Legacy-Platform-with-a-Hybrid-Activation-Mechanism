import {
  CabinetError,
  IncompleteSave,
  cabinetMessage,
  type Person,
} from "./cabinet-api";
import { distinctName } from "./capsule-form";
import { IncompleteEdit, isNothing, type EditParts } from "./capsule-edit";
import { ApiError, isResultUnknown } from "./owner-api";

/** A recipient of the capsule who is not in the persons that this page could load. */
export const UNKNOWN_RECIPIENT = "Неизвестный получатель";
export const UNCHANGED = "Изменений не было, капсула осталась прежней.";
export const OLD_LEFT =
  "Капсула сохранена для новых получателей. Удаление прежней не подтверждено: если она осталась в списке, проверьте её и удалите. Пока она есть, её содержание предназначено её получателям.";

const NO_ANSWER =
  "Сервер не ответил или временно недоступен. Проверьте подключение и повторите.";
const causeText = (cause: unknown) =>
  isResultUnknown(cause) ? NO_ANSWER : cabinetMessage(cause);

/** «удаление получателей (Имя); дополнительная задержка (5 дн.)» */
function partsText(
  { content, removed, added, delay }: EditParts,
  persons: Person[],
  contentText = "название, сообщение и файлы",
) {
  const names = (ids: string[]) =>
    ids
      .map((id) => {
        const person = persons.find((p) => p.id === id);
        return person
          ? distinctName(person, persons)
          : UNKNOWN_RECIPIENT.toLowerCase();
      })
      .join(", ");
  return [
    content && contentText,
    removed.length && `удаление получателей (${names(removed)})`,
    added.length && `новые получатели (${names(added)})`,
    delay !== undefined && `дополнительная задержка (${delay} дн.)`,
  ]
    .filter(Boolean)
    .join("; ");
}

const codeOf = (cause: unknown) =>
  cause instanceof CabinetError || cause instanceof ApiError
    ? cause.code
    : undefined;

/**
 * What is saved after a failed edit, what is not, what is unknown, and what to do. "Не сохранено"
 * and "ничего не записано" stand here only for something that was not sent or was refused.
 */
export function editFailure(error: unknown, persons: Person[]): string {
  if (!(error instanceof IncompleteEdit)) return causeText(error);
  const { cause, saved, left, unsure, unsureBefore, mayHaveNewCapsule } = error;
  const code = codeOf(cause);
  // The new capsule for new recipients; the old one is deleted only after it is saved.
  const replacing = cause instanceof IncompleteSave;
  const list = (title: string, parts: EditParts, content?: string) =>
    isNothing(parts) ? "" : `${title}: ${partsText(parts, persons, content)}.`;
  const nothingWritten = isNothing(saved) && isNothing(unsure) && !unsureBefore;
  const newCapsule = mayHaveNewCapsule || code === "NEW_CAPSULE_CHANGED";
  // A foreign change came after our earlier writes and may have replaced them.
  const overtaken = code === "CAPSULE_CHANGED" || code === "CAPSULE_GONE";
  return [
    replacing && cabinetMessage(cause),
    nothingWritten &&
      (replacing || newCapsule
        ? "В прежнюю капсулу ничего не записано."
        : "Изменения не сохранены."),
    list(
      overtaken
        ? "До этого было сохранено"
        : replacing
          ? "В прежней капсуле уже сохранено"
          : "Уже сохранено",
      saved,
      left.content || unsure.content
        ? "прежний вариант названия, сообщения и файлов"
        : undefined,
    ),
    list("Неизвестно, сохранилось ли", unsure),
    unsureBefore &&
      "Неизвестно, сохранилось ли то, что отправила предыдущая попытка.",
    !replacing && !nothingWritten && list("Не сохранено", left),
    // The answer of this attempt says the same when it did not come.
    mayHaveNewCapsule &&
      code !== "NEW_CAPSULE_CHANGED" &&
      !(replacing && isResultUnknown(cause.cause)) &&
      "Новая капсула от предыдущей попытки могла сохраниться: проверьте список капсул.",
    code === "CAPSULE_CHANGED" &&
      isNothing(unsure) &&
      !unsureBefore &&
      "Поверх чужих изменений ничего не записано.",
    !replacing && causeText(cause),
    code === "LIMIT_REACHED" &&
      "Все прежние получатели заменены, поэтому изменения сохраняются в новую капсулу, а прежняя удаляется после неё: на это время нужно место для ещё одной капсулы. Скопируйте свой текст, закройте форму и удалите ненужную капсулу.",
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
