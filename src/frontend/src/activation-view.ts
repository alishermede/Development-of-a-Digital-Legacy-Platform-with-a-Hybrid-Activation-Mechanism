import type { Activation, Settings } from "./cabinet-api";
import { channelName } from "./history-text";

/** Date and time in the owner's time zone from the settings, with the zone named. */
export function ownerTime(value: string, timeZone: string): string {
  const format = (zone?: string) =>
    new Intl.DateTimeFormat("ru-RU", {
      day: "numeric",
      month: "long",
      year: "numeric",
      hour: "2-digit",
      minute: "2-digit",
      timeZone: zone,
    }).format(new Date(value));
  try {
    return `${format(timeZone)} (${timeZone})`;
  } catch {
    return format();
  }
}

/** What is happening now and what the owner can do, in the order of importance. */
export function activationNotes(
  state: Activation,
  settings: Pick<Settings, "timeZone" | "channels" | "waitingPeriodDays">,
): string[] {
  const notes: string[] = [];
  const confirmed = `Подтвердили ${state.confirmations} из ${state.k}.`;
  if (state.state === "CHECK_IN_PENDING")
    notes.push(
      "Мы отправили вам проверку связи. Ответьте кнопкой «Со мной всё хорошо» или в самом сообщении.",
    );
  if (state.state === "AWAITING_CONFIRMATION")
    notes.push(
      confirmed,
      state.startedBy === "REPORT"
        ? "Доверенное лицо сообщило, что с вами что-то случилось, поэтому мы спросили всех доверенных лиц."
        : "Вы не ответили на проверки связи, поэтому мы спросили доверенных лиц.",
      `Отменить передачу можно сейчас и во время периода ожидания. Он начнётся, когда подтверждений станет ${state.k}. Его длительность в днях: ${settings.waitingPeriodDays}.`,
    );
  if (state.state === "WAITING_PERIOD") {
    notes.push(confirmed);
    if (state.deliveryFault)
      notes.push(
        "Уведомление для вас не принял ни один канал, поэтому отсчёт приостановлен. После первого отправленного уведомления период ожидания начнётся заново.",
        "Передачу всё ещё можно отменить.",
      );
    else if (state.waitingPeriodEndsAt)
      notes.push(
        `Отменить передачу можно до ${ownerTime(state.waitingPeriodEndsAt, settings.timeZone)}. Потом получатели откроют капсулы.`,
      );
    else notes.push("Передачу ещё можно отменить.");
  }
  if (state.state === "RELEASED")
    notes.push(
      "Получателям открыт доступ к капсулам. Если у капсулы есть дополнительная задержка, она откроется позже.",
    );
  if (state.deliveryFault && state.state !== "WAITING_PERIOD")
    notes.push(
      state.state === "ACTIVE" || state.state === "CHECK_IN_PENDING"
        ? `Проверку связи не удалось отправить. Выбранные каналы: ${settings.channels.map(channelName).filter(Boolean).join(", ")}. Проверьте их привязку в разделе «Настройки». Мы попробуем снова в следующее время проверки.`
        : "Есть проблема с доставкой уведомлений. Проверьте привязку каналов в разделе «Настройки».",
    );
  return notes;
}

/** Why each button of the page cannot be used in this state, or "" when it can. */
export function buttonReasons(state: string) {
  const released = "Данные уже переданы.";
  return {
    checkIn: ["ACTIVE", "CHECK_IN_PENDING"].includes(state)
      ? ""
      : state === "RELEASED"
        ? released
        : ["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(state)
          ? "Доверенных лиц уже спросили. Если с вами всё хорошо, отмените передачу."
          : "Отвечать пока не нужно: проверки связи не запущены.",
    arm:
      state === "NOT_ARMED"
        ? ""
        : state === "RELEASED"
          ? released
          : "Проверки связи уже запущены.",
    cancel: ["AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(state)
      ? ""
      : state === "RELEASED"
        ? "Отменить уже нельзя: данные переданы."
        : "Отменять пока нечего: доверенных лиц ещё не спрашивали.",
  };
}
