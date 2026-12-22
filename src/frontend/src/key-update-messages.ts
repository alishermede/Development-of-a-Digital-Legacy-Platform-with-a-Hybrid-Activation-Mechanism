import type { Person } from "./cabinet-api";
import type { KeyUpdateState } from "./key-update";

const names = (people: Person[]) =>
  people.map((p) => p.name || "без имени").join(", ");
/** Nothing is lost by a failure: a capsule changes only when the server commits the new version. */
const kept = "Необновлённые капсулы сохранены в прежнем виде.";

export type KeyUpdateText = { title: string; text?: string };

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
    case "done": {
      if (state.rearmed)
        return {
          title: state.updated
            ? "Доли обновлены, проверки связи снова включены"
            : "Проверки связи снова включены",
        };
      return {
        title:
          state.mode === "rotate" ? "Ключи капсул обновлены" : "Доли обновлены",
      };
    }
    case "waiting":
      if (state.reason === "check-in")
        return {
          title: "Ключи капсул нужно обновить",
          text: "Сначала ответьте на проверку связи. После ответа кабинет обновит ключи сам.",
        };
      if (state.reason === "compare")
        return {
          title: "Для обновления ключей сверьте коды безопасности",
          text: `Нужна сверка в этом входе: ${names(state.people)}. После неё кабинет обновит капсулы сам.`,
        };
      return {
        title: "Ключи капсул пока нельзя обновить",
        text:
          `Нужно доверенных лиц со сверенными ключами: ${state.k}, сейчас ${state.holders}. ` +
          (state.people.length
            ? `Сверьте коды безопасности: ${names(state.people)}.`
            : "Добавьте доверенное лицо, дождитесь ответа на приглашение или уменьшите число подтверждений в настройках."),
      };
    case "failed": {
      const progress = state.total
        ? `Обновлено ${state.updated} из ${state.total}. `
        : "";
      const capsules = state.capsules.length
        ? ` Не обновлены: ${state.capsules.join(", ")}.`
        : "";
      switch (state.reason) {
        case "arm":
          return {
            title: "Проверки связи не включились",
            text: "Доли готовы, но сервер не подтвердил запуск. Повторите или запустите проверки в разделе «Передача».",
          };
        case "stopped":
          return {
            title: "Обновление ключей остановлено",
            text: progress + kept,
          };
        case "connection":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Нет связи с сервером. ${kept}`,
          };
        case "session":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Сервер не принял запрос. Если повтор не поможет, выйдите и войдите снова. ${kept}`,
          };
        case "server":
          return {
            title: "Ключи капсул не обновлены",
            text: `${progress}Сервис временно недоступен. ${kept}`,
          };
        case "capsule":
          return {
            title: "Не все капсулы обновлены",
            text: `${progress}Содержимое не удалось открыть или сохранить.${capsules} ${kept}`,
          };
        case "changed":
          return {
            title: "Не все капсулы обновлены",
            text: `${progress}Данные изменились во время обновления.${capsules} ${kept}`,
          };
      }
    }
  }
}
