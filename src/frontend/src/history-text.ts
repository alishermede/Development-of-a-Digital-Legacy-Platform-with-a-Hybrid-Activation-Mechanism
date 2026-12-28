import type { AuditEvent } from "./workspace-loader";

type Named = { id: string; name?: string };
type Titled = { id: string; title: string; unreadable?: boolean };

export function channelName(channel?: string): string {
  return (
    {
      TELEGRAM: "Telegram",
      SMS: "SMS",
      EMAIL: "почта",
      WEB: "личный кабинет",
    }[channel ?? ""] ?? ""
  );
}

function stateChange(from?: string, to?: string): string {
  if (to === "ACTIVE") {
    if (from === "NOT_ARMED") return "Проверки связи запущены";
    if (from === "CHECK_IN_PENDING")
      return "Вы на связи, проверки продолжаются";
    if (from === "CANCELLED") return "Проверки связи снова работают";
    if (from === "AWAITING_CONFIRMATION")
      return "Сообщение никто не подтвердил, проверки связи продолжаются";
  }
  return (
    {
      NOT_ARMED: "Проверки связи остановлены",
      ACTIVE: "Проверки связи работают",
      CHECK_IN_PENDING: "Началась проверка связи, ждём вашего ответа",
      AWAITING_CONFIRMATION: "Ждём подтверждений доверенных лиц",
      WAITING_PERIOD: "Подтверждений достаточно. Начался период ожидания",
      RELEASED: "Период ожидания закончился, данные переданы",
      CANCELLED: "Передача остановлена",
    }[to ?? ""] ?? "Событие передачи"
  );
}

/** One history entry in the owner's words. Unknown types and codes are never shown as they are. */
export function historyText(
  event: AuditEvent,
  persons: Named[],
  capsules: Titled[],
): { title: string; note: string } {
  const listed = persons.find((p) => p.id === event.personId);
  const person = event.personId
    ? listed?.name ||
      (listed
        ? "человек, имя которого удалено"
        : "человек, которого уже нет в списке")
    : "";
  const capsule = capsules.find(
    (c) => c.id === event.capsuleId && !c.unreadable,
  )?.title;
  const channel = channelName(event.channel);
  const about = capsule ? `Капсула «${capsule}»` : "";
  const sent = event.result
    ? event.result === "ACCEPTED"
      ? "сообщение принято к отправке"
      : event.result === "FAILED"
        ? "сообщение не отправлено"
        : ""
    : "";
  const note = (...parts: string[]) => {
    const line = parts.filter(Boolean).join(" · ");
    return line && line[0].toLocaleUpperCase("ru") + line.slice(1);
  };
  switch (event.type) {
    case "STATE_CHANGED":
      return {
        title: stateChange(event.from, event.to),
        note: note(channel),
      };
    case "CHECK_IN_SENT":
      return {
        title:
          event.result === "FAILED"
            ? "Не удалось отправить вам проверку связи"
            : "Вам отправлена проверка связи",
        note: note(channel, sent),
      };
    case "NOTICE_SENT":
      return {
        title:
          event.result === "FAILED"
            ? person
              ? `Не удалось отправить уведомление. Кому: ${person}`
              : "Не удалось отправить вам уведомление"
            : person
              ? `Отправлено уведомление. Кому: ${person}`
              : "Вам отправлено уведомление",
        note: note(channel, sent, about),
      };
    case "CHECK_IN_ANSWERED":
      return {
        title: "Вы ответили, что с вами всё хорошо",
        note: note(channel),
      };
    case "REPORTED":
      return {
        title: person
          ? `Доверенное лицо сообщило, что с вами что-то случилось. Кто: ${person}`
          : "Доверенное лицо сообщило, что с вами что-то случилось",
        note: "",
      };
    case "CONFIRMED":
      return {
        title: person
          ? `Событие подтверждено. Кто: ${person}`
          : "Доверенное лицо подтвердило событие",
        note: "",
      };
    case "WITHDRAWN":
      return {
        title: person
          ? `Подтверждение отозвано. Кто: ${person}`
          : "Доверенное лицо отозвало подтверждение",
        note: "",
      };
    case "CANCELLED":
      return { title: "Вы отменили передачу", note: note(channel) };
    case "CAPSULE_AVAILABLE":
      return {
        title: capsule
          ? `Капсула «${capsule}» доступна получателям`
          : "Капсула доступна получателям",
        note: "",
      };
    case "SHARES_REQUESTED":
      return {
        title: person
          ? `Получатель не смог открыть капсулу. Кто: ${person}`
          : "Получатель не смог открыть капсулу",
        note: note(about, "доверенных лиц попросили передать части ключа"),
      };
    case "SHARE_SENT":
      return {
        title: person
          ? `Передана новая часть ключа. Кто: ${person}`
          : "Доверенное лицо передало новую часть ключа",
        note: "",
      };
    default:
      return { title: "Событие передачи", note: note(channel) };
  }
}
