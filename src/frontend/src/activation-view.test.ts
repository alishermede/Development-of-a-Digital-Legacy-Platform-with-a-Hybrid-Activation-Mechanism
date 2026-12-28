import { describe, expect, it } from "vitest";
import type { Activation } from "./cabinet-api";
import { activationNotes, buttonReasons, ownerTime } from "./activation-view";
import { historyText } from "./history-text";

const at = "2026-12-22T10:00:00Z";
const persons = [{ id: "p1", name: "Берик" }];
const capsules = [
  { id: "c1", title: "Письмо" },
  { id: "c2", title: "Не удалось открыть название", unreadable: true },
];
const line = (event: object) =>
  historyText({ at, type: "STATE_CHANGED", ...event }, persons, capsules);

describe("history in simple words", () => {
  it("tells every transition of the process apart", () => {
    const path = [
      ["NOT_ARMED", "ACTIVE"],
      ["ACTIVE", "CHECK_IN_PENDING"],
      ["CHECK_IN_PENDING", "ACTIVE"],
      ["CHECK_IN_PENDING", "AWAITING_CONFIRMATION"],
      ["AWAITING_CONFIRMATION", "WAITING_PERIOD"],
      ["WAITING_PERIOD", "RELEASED"],
      ["WAITING_PERIOD", "CANCELLED"],
      ["CANCELLED", "ACTIVE"],
      ["ACTIVE", "NOT_ARMED"],
    ].map(([from, to]) => line({ from, to }).title);
    expect(new Set(path).size).toBe(path.length);
    expect(path[0]).toBe("Проверки связи запущены");
    expect(path[5]).toContain("данные переданы");
  });
  it("names the person, the capsule, the channel and the result", () => {
    expect(line({ type: "CONFIRMED", personId: "p1" }).title).toBe(
      "Событие подтверждено. Кто: Берик",
    );
    expect(line({ type: "WITHDRAWN", personId: "gone" }).title).toContain(
      "уже нет в списке",
    );
    expect(
      line({
        type: "NOTICE_SENT",
        personId: "p1",
        capsuleId: "c1",
        channel: "TELEGRAM",
        result: "FAILED",
      }),
    ).toEqual({
      title: "Не удалось отправить уведомление. Кому: Берик",
      note: "Telegram · сообщение не отправлено · Капсула «Письмо»",
    });
    expect(
      line({ type: "CHECK_IN_SENT", channel: "SMS", result: "ACCEPTED" }),
    ).toEqual({
      title: "Вам отправлена проверка связи",
      note: "SMS · сообщение принято к отправке",
    });
    expect(line({ type: "CAPSULE_AVAILABLE", capsuleId: "c1" }).title).toBe(
      "Капсула «Письмо» доступна получателям",
    );
    expect(line({ type: "CAPSULE_AVAILABLE", capsuleId: "c2" }).title).toBe(
      "Капсула доступна получателям",
    );
    expect(line({ type: "CANCELLED", channel: "WEB" }).note).toBe(
      "Личный кабинет",
    );
  });
  it("tells about new shares after the release", () => {
    const asked = line({
      type: "SHARES_REQUESTED",
      capsuleId: "c1",
      personId: "p1",
    });
    expect(asked.title).toBe("Получатель не смог открыть капсулу. Кто: Берик");
    expect(asked.note).toBe(
      "Капсула «Письмо» · доверенных лиц попросили передать части ключа",
    );
    expect(line({ type: "SHARE_SENT", personId: "p1" }).title).toBe(
      "Передана новая часть ключа. Кто: Берик",
    );
    expect(line({ type: "SHARE_SENT" }).title).toContain("Доверенное лицо");
  });
  it("tells a deleted name from a person who is not in the list", () => {
    const title = (id: string) =>
      historyText(
        { at, type: "CONFIRMED", personId: id },
        [{ id: "p3" }],
        capsules,
      ).title;
    expect(title("p3")).toContain("человек, имя которого удалено");
    expect(title("p4")).toContain("человек, которого уже нет в списке");
  });
  it("never shows a raw code", () => {
    for (const event of [
      { type: "NEW_TYPE", channel: "PIGEON" },
      { type: "constructor" },
      { from: "A", to: "SOMETHING_NEW" },
      { type: "NOTICE_SENT", channel: "PIGEON", result: "MAYBE" },
    ]) {
      const { title, note } = line(event);
      expect(title + note).not.toMatch(/[A-Z_]{3,}|function/);
      expect(title).toBeTruthy();
    }
  });
});

const state = (change: Partial<Activation>): Activation => ({
  state: "ACTIVE",
  k: 2,
  confirmations: 0,
  rekeyRequired: false,
  readinessIssues: [],
  deliveryFault: false,
  ...change,
});
const settings = {
  timeZone: "Asia/Almaty",
  channels: ["TELEGRAM", "SMS"] as ("TELEGRAM" | "SMS")[],
  waitingPeriodDays: 7,
};
const notes = (change: Partial<Activation>) =>
  activationNotes(state(change), settings).join(" ");

describe("the state of the process", () => {
  it("counts the confirmations and names the end of the waiting period in the owner's zone", () => {
    expect(notes({ state: "AWAITING_CONFIRMATION", confirmations: 1 })).toMatch(
      /Подтвердили 1 из 2\..*в днях: 7/,
    );
    expect(notes({ state: "AWAITING_CONFIRMATION" })).toContain(
      "Вы не ответили на проверки связи",
    );
    const reported = notes({
      state: "AWAITING_CONFIRMATION",
      startedBy: "REPORT",
    });
    expect(reported).toContain("Доверенное лицо сообщило");
    expect(reported).not.toContain("Вы не ответили");
    const waiting = notes({
      state: "WAITING_PERIOD",
      confirmations: 2,
      waitingPeriodEndsAt: "2026-12-24T20:30:00Z",
    });
    expect(waiting).toContain("Подтвердили 2 из 2.");
    expect(waiting).toMatch(/25 декабря 2026.*01:30 \(Asia\/Almaty\)/);
    expect(ownerTime(at, "Mars/Phobos")).toContain("2026");
  });
  it("does not promise a date while the countdown is paused", () => {
    const paused = notes({
      state: "WAITING_PERIOD",
      deliveryFault: true,
      waitingPeriodEndsAt: at,
    });
    expect(paused).toContain("отсчёт приостановлен");
    expect(paused).not.toContain("декабря");
  });
  it("says which channels failed and what to do", () => {
    expect(notes({ deliveryFault: true })).toMatch(
      /Telegram, SMS.*«Настройки»/,
    );
    expect(notes({})).toBe("");
  });
  it("gives a reason exactly for the buttons that do not work", () => {
    const usable = (s: string) =>
      Object.entries(buttonReasons(s))
        .filter(([, reason]) => !reason)
        .map(([name]) => name);
    expect(usable("NOT_ARMED")).toEqual(["arm"]);
    expect(usable("ACTIVE")).toEqual(["checkIn"]);
    expect(usable("CHECK_IN_PENDING")).toEqual(["checkIn"]);
    expect(usable("AWAITING_CONFIRMATION")).toEqual(["cancel"]);
    expect(usable("WAITING_PERIOD")).toEqual(["cancel"]);
    expect(usable("RELEASED")).toEqual([]);
  });
});
