import type { Person } from "./cabinet-api";
import { splitText } from "./cabinet-api";
import type { KeyUpdateState, Pending, SplitView } from "./key-update";

const names = (people: Person[]) =>
  people.map((p) => p.name || "без имени").join(", ");
/** Nothing is lost by a failure: a capsule changes only when the server commits the new version. */
const kept = "Необновлённые капсулы сохранены в прежнем виде.";

/** What the owner loses while the update is not finished; nothing else on the page says it. */
function consequence({ cause, running }: Pending) {
  if (cause === "cancelled")
    return "Пока ключи не обновлены, передача не начнётся, даже если вы перестанете отвечать.";
  const until =
    cause === "shares"
      ? "Пока доли не обновлены, проверки связи"
      : "Пока незавершённая загрузка не заменена, проверки связи";
  return `${until} ${running ? "могут остановиться" : "нельзя запустить"}.`;
}
/** The server cannot name fewer or other people without the owner seeing it here. */
export const whoConfirms = ({ k, names }: SplitView) =>
  `Для передачи нужны подтверждения ${splitText(k, names)}.`;

/** The question of the notice and of the capsule form. */
export const splitQuestion = ({ k, names }: SplitView) =>
  `Проверьте, сколько подтверждений нужно и кто получит доли: ${splitText(k, names)}. Если вы этого не меняли, не подтверждайте.`;

export type KeyUpdateText = { title: string; text?: string };

export const newKeysText = (people: Person[]): KeyUpdateText => ({
  title: "Сверьте коды безопасности доверенных лиц",
  text: `Пока код не сверен, у человека нет долей ключей и он не может подтвердить передачу: ${names(people)}. После сверки кабинет обновит доли сам.`,
});

/** What the cabinet says about the automatic key update; undefined when there is nothing to say. */
export function keyUpdateText(
  state: KeyUpdateState,
): KeyUpdateText | undefined {
  switch (state.phase) {
    case "idle":
      return undefined;
    case "running":
      return {
        title: `Обновляем ${state.mode === "rotate" ? "ключи" : "доли ключей"}: ${state.current} из ${state.total}`,
        text: "Капсулы можно открывать. Изменения станут доступны после обновления. Не закрывайте страницу.",
      };
    case "arming":
      return { title: "Включаем проверки связи" };
    case "offer-arm":
      return {
        title: "Проверки связи остановлены",
        text: "Условия передачи снова выполнены. Пока проверки не включены, передача не начнётся.",
      };
    case "done": {
      const updated =
        state.mode === "rotate" ? "Ключи капсул обновлены" : "Доли обновлены";
      return {
        title: !state.rearmed
          ? updated
          : state.updated
            ? `${updated}, проверки связи снова включены`
            : "Проверки связи снова включены",
        text: state.split && whoConfirms(state.split),
      };
    }
    case "waiting": {
      const why = consequence(state);
      if (state.reason === "check-in")
        return {
          title: "Ключи капсул нужно обновить",
          text: `Сначала ответьте на проверку связи. После ответа кабинет обновит ключи сам. ${why}`,
        };
      if (state.reason === "compare") {
        const parts = [];
        if (state.people.length)
          parts.push(`Нужна сверка в этом входе: ${names(state.people)}.`);
        if (state.split) parts.push(splitQuestion(state.split));
        parts.push("После этого кабинет обновит капсулы сам.", why);
        return {
          title: state.people.length
            ? "Для обновления ключей сверьте коды безопасности"
            : "Для обновления ключей подтвердите доверенных лиц",
          text: parts.join(" "),
        };
      }
      return {
        title: "Ключи капсул пока нельзя обновить",
        text:
          `Нужно доверенных лиц со сверенными ключами: ${state.k}, сейчас ${state.holders}. ` +
          (state.people.length
            ? `Сверьте коды безопасности: ${names(state.people)}. `
            : "Добавьте доверенное лицо, дождитесь ответа на приглашение или уменьшите число подтверждений в настройках. ") +
          why,
      };
    }
    case "failed": {
      const progress = state.total
        ? `Обновлено ${state.updated} из ${state.total}. `
        : "";
      const one = state.capsules.length === 1;
      const capsules = state.capsules.length
        ? ` Не ${one ? "обновлена" : "обновлены"}: ${state.capsules.join(", ")}.`
        : "";
      const why = state.pending ? ` ${consequence(state.pending)}` : "";
      switch (state.reason) {
        case "arm":
          return {
            title: "Проверки связи не включились",
            text: "Доли готовы, но сервер не подтвердил запуск. Повторите или запустите проверки в разделе «Передача».",
          };
        case "stopped":
          return {
            title: "Обновление ключей остановлено",
            text: progress + kept + why,
          };
        case "connection":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Нет связи с сервером. ${kept}${why}`,
          };
        case "session":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Сервер не принял запрос. Если повтор не поможет, выйдите и войдите снова. ${kept}${why}`,
          };
        case "server":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Сервис временно недоступен. ${kept}${why}`,
          };
        case "capsule":
          return {
            title: "Не все капсулы обновлены",
            text:
              `${progress}Содержимое не удалось открыть или сохранить.${capsules}${why} ` +
              (one
                ? "Повторите на другом устройстве, если этому не хватает памяти, или удалите эту капсулу."
                : "Повторите на другом устройстве, если этому не хватает памяти, или удалите эти капсулы."),
          };
        case "changed":
          return {
            title: "Не все капсулы обновлены",
            text: `${progress}Данные изменились во время обновления.${capsules} ${kept}${why}`,
          };
      }
    }
  }
}
