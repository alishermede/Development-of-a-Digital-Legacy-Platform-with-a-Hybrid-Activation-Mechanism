// The owner's clock of a test stand (contract v0.9.0, demo profile only). It moves only the logged-in owner's
// process; the session cookie goes with the request, and the CSRF token is copied from DL_CSRF into X-DL-CSRF.
"use strict";

const EVENTS = {
  SCHEDULED_CHECK_IN: "плановая проверка связи",
  REPEATED_CHECK_IN: "повторная проверка",
  FINAL_CHECK_IN: "последняя проверка",
  CHECK_INS_EXPIRED: "запрос подтверждений у доверенных лиц",
  WAITING_NOTICE: "уведомление о периоде ожидания",
  WAITING_END: "конец периода ожидания",
  CAPSULE_AVAILABLE: "выдача капсулы получателю",
};

const CODES = {
  NOTHING_SCHEDULED: "Ничего не запланировано: процесс не запущен, остановлен, завершён или ждёт подтверждений "
    + "доверенных лиц.",
  CSRF: "Сессия устарела. Войдите в кабинет снова и вернитесь сюда.",
};

const $ = (id) => document.getElementById(id);
const buttons = () => document.querySelectorAll("button");

function csrf() {
  const match = document.cookie.match(/(?:^|;\s*)DL_CSRF=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : "";
}

function show(text, error) {
  const message = $("message");
  message.textContent = text;
  message.classList.toggle("error", Boolean(error));
  message.hidden = !text;
}

async function call(method, path, body) {
  const headers = { Accept: "application/json" };
  if (method !== "GET") {
    headers["X-DL-CSRF"] = csrf();
  }
  if (body) {
    headers["Content-Type"] = "application/json";
  }
  const response = await fetch("/api/v1/dev/owner-clock" + path, {
    method, headers, credentials: "same-origin", body: body ? JSON.stringify(body) : undefined,
  });
  const json = await response.json().catch(() => null);
  if (response.ok) {
    return json;
  }
  if (response.status === 401) {
    $("clock").hidden = true;
    throw new Error("Сначала войдите в кабинет на этом адресе, затем откройте эту страницу снова.");
  }
  if (response.status === 404) {
    $("clock").hidden = true;
    throw new Error("Часы процесса есть только на тестовом стенде в демо-режиме.");
  }
  const code = json && json.code;
  throw new Error(CODES[code] || (json && json.detail) || "Ошибка " + response.status + (code ? " " + code : ""));
}

function days(isoDuration) {
  const match = /^P(\d+)D(?:T(?:(\d+)H)?(?:(\d+)M)?(?:[\d.]+S)?)?$/.exec(isoDuration || "");
  if (!match) {
    return isoDuration;
  }
  const parts = [match[1] + " дн."];
  if (match[2]) parts.push(match[2] + " ч");
  if (match[3]) parts.push(match[3] + " мин");
  return parts.join(" ");
}

function until(fromIso, toIso) {
  const seconds = Math.round((Date.parse(toIso) - Date.parse(fromIso)) / 1000);
  if (seconds <= 0) {
    return "уже наступило";
  }
  const d = Math.floor(seconds / 86400);
  const h = Math.floor((seconds % 86400) / 3600);
  const m = Math.floor((seconds % 3600) / 60);
  const parts = [d ? d + " дн." : "", h ? h + " ч" : "", !d && m ? m + " мин" : ""].filter(Boolean);
  return parts.length ? "через " + parts.join(" ") : "меньше чем через минуту";
}

function speed(value) {
  if (value <= 1) {
    return "реальное время";
  }
  const secondsPerDay = 86400 / value;
  return "1 день = " + (secondsPerDay >= 1 ? Math.round(secondsPerDay) + " с" : secondsPerDay.toFixed(2) + " с");
}

function render(clock) {
  $("now").textContent = new Date(clock.now).toLocaleString("ru-RU");
  $("speed").textContent = speed(clock.speed);
  $("moved").textContent = days(clock.movedBy);
  $("next").textContent = clock.nextEvent
    ? (EVENTS[clock.nextEvent.type] || clock.nextEvent.type) + ", " + until(clock.now, clock.nextEvent.at)
    : "ничего не запланировано";
  $("to-next").disabled = !clock.nextEvent;
  $("clock").hidden = false;
}

async function run(method, path, body) {
  buttons().forEach((button) => { button.disabled = true; });
  try {
    render(await call(method, path, body));
    if (method !== "GET") {
      show("Готово. Откройте кабинет или Telegram, чтобы увидеть, что произошло.");
    }
  } catch (error) {
    show(error.message, true);
  } finally {
    buttons().forEach((button) => { button.disabled = false; });
  }
}

document.querySelectorAll("button[data-days]").forEach((button) => {
  button.addEventListener("click", () => run("POST", "/advance", { days: Number(button.dataset.days) }));
});
$("to-next").addEventListener("click", () => run("POST", "/next-event"));
run("GET", "");
