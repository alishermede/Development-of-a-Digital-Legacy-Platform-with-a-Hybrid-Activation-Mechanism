import { beforeEach, afterEach, it, expect, describe } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  OwnerApi,
  ApiError,
  registerOwner,
  loginOwner,
  type UnlockedOwner,
} from "./owner-api";
import {
  CabinetApi,
  CabinetError,
  cabinetMessage,
  isKnownTimeZone,
  readinessText,
  refusedReadiness,
} from "./cabinet-api";

describe("problem codes become specific messages", () => {
  const problem = (status: number, code: string, detail?: string) =>
    new ApiError(status, code, [], { status, code, detail });
  it("names the reason instead of the generic conflict text", () => {
    expect(cabinetMessage(problem(409, "PERSON_EXISTS"))).toBe(
      "Человек с таким номером уже добавлен. Проверьте список близких людей.",
    );
    expect(cabinetMessage(problem(409, "LIMIT_REACHED"))).toContain(
      "20 капсул",
    );
    expect(cabinetMessage(problem(409, "LIMIT_REACHED"))).not.toContain(
      "приглашений",
    );
    expect(cabinetMessage(problem(409, "NOT_READY"))).toContain(
      "условия передачи ещё не выполнены",
    );
    for (const code of [
      "ACTIVATION_IN_PROGRESS",
      "RELEASED",
      "LIMIT_REACHED",
      "NAME_REQUIRED",
      "RECIPIENT_IN_USE",
      "INVITATION_ACCEPTED",
      "INVITATION_CLOSED",
      "KEY_CHANGED",
      "SHARES_MISMATCH",
      "CANCEL_REQUIRED",
      "NOTHING_TO_CANCEL",
    ])
      expect(cabinetMessage(problem(409, code))).not.toContain(
        "Данные изменились",
      );
    expect(cabinetMessage(problem(409, "STALE_VERSION"))).toContain(
      "Данные изменились",
    );
  });
  it("uses the context for 401, 410 and 422", () => {
    expect(cabinetMessage(problem(422, "WRONG_CODE"), "phoneCode")).toBe(
      "Неверный код. Проверьте код из сообщения и введите его снова.",
    );
    expect(cabinetMessage(problem(410, "GONE"), "phoneCode")).toContain(
      "Запросите новый код",
    );
    expect(
      cabinetMessage(
        problem(422, "INVALID", "Invalid value: timeZone."),
        "settings",
      ),
    ).toContain("Неизвестный часовой пояс");
    expect(cabinetMessage(problem(422, "INVALID"), "accountName")).toContain(
      "не длиннее 60 символов",
    );
    expect(cabinetMessage(problem(422, "INVALID"), "personName")).toContain(
      "не длиннее 80 символов",
    );
    expect(cabinetMessage(problem(401, "UNAUTHENTICATED"), "reauth")).toContain(
      "Мастер-пароль неверен",
    );
    expect(cabinetMessage(problem(401, "UNAUTHENTICATED"))).toBe(
      "Сессия закончилась. Войдите снова.",
    );
    expect(cabinetMessage(problem(422, "INVALID"))).toBe(
      "Проверьте заполненные поля.",
    );
  });
  it("names the block that holds the owner's name", () => {
    expect(cabinetMessage(problem(409, "NAME_REQUIRED"))).toContain(
      "«Профиль»",
    );
  });
  it("names the limit behind a 429", () => {
    const limited = problem(429, "RATE_LIMITED");
    for (const context of ["phone", "telegramLink"] as const) {
      expect(cabinetMessage(limited, context)).toContain("раз в минуту");
      expect(cabinetMessage(limited, context)).toContain("10 раз за сутки");
    }
    expect(cabinetMessage(limited, "personName")).toContain("20 приглашений");
    expect(cabinetMessage(limited)).toBe(
      "Слишком много запросов. Попробуйте позже.",
    );
  });
  it("lists readiness reasons only for a refused arm", () => {
    const refused = new ApiError(409, "NOT_READY", [], {
      code: "NOT_READY",
      readinessIssues: [
        { code: "NO_CAPSULES" },
        { code: "CHANNEL_NOT_LINKED", channel: "TELEGRAM" },
      ],
    });
    expect(refusedReadiness(refused).map((i) => readinessText(i))).toEqual([
      "Добавьте капсулу",
      "Привяжите выбранный канал связи (Telegram)",
    ]);
    expect(refusedReadiness(problem(409, "RELEASED"))).toEqual([]);
    expect(refusedReadiness(new Error("x"))).toEqual([]);
  });
  it("knows IANA time zones", () => {
    expect(isKnownTimeZone("Asia/Almaty")).toBe(true);
    expect(isKnownTimeZone("Mars/Phobos")).toBe(false);
    expect(isKnownTimeZone(" ")).toBe(false);
  });
});

describe("the transport keeps the problem body", () => {
  let mock: MockServer, api: OwnerApi, owner: UnlockedOwner, client: CabinetApi;
  beforeEach(async () => {
    mock = await new MockServer().init();
    const jar = new Map<string, string>();
    const transport: typeof fetch = async (input, init = {}) => {
      const headers = new Headers(init.headers);
      headers.set("Cookie", [...jar].map(([k, v]) => `${k}=${v}`).join("; "));
      const response = await mock.fetch(input, { ...init, headers });
      for (const cookie of response.headers.getSetCookie()) {
        const [k, ...v] = cookie.split(";")[0].split("=");
        jar.set(k, v.join("="));
      }
      return response;
    };
    api = new OwnerApi(transport, () =>
      [...jar].map(([k, v]) => `${k}=${v}`).join("; "),
    );
    await registerOwner(
      api,
      "owner@example.test",
      "only a local test password",
    );
    owner = await loginOwner(
      api,
      "owner@example.test",
      "only a local test password",
    );
    client = new CabinetApi(api, owner);
  }, 15000);
  afterEach(() => owner?.lock());

  it("passes readiness issues of a refused arm", async () => {
    const error = await api
      .request("/activation/arm", "POST", undefined, true)
      .catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(refusedReadiness(error).map((i) => i.code)).toEqual([
      "NO_CAPSULES",
      "NOT_ENOUGH_TRUSTED_PERSONS",
      "CHANNEL_NOT_LINKED",
    ]);
  });
  it("reports a duplicate phone and a missing owner name by code", async () => {
    const person = {
      name: "Айгерим",
      phone: "+77010000101",
      roles: ["RECIPIENT" as const],
    };
    await expect(client.invite(person)).rejects.toMatchObject({
      code: "NAME_REQUIRED",
    });
    await api.request("/account", "PATCH", { name: "Алия" }, true);
    await client.invite(person);
    const error = await client.invite(person).catch((e) => e);
    expect(cabinetMessage(error, "personName")).toBe(
      "Человек с таким номером уже добавлен. Проверьте список близких людей.",
    );
  });
  it("refuses an unknown time zone before any request", async () => {
    const before = mock.calls.length;
    const settings = await api.request<any>("/activation/settings");
    await expect(
      client.updateSettings({ ...settings, timeZone: "Mars/Phobos" }),
    ).rejects.toBeInstanceOf(CabinetError);
    expect(
      mock.calls.slice(before).filter((c) => c.method === "PUT"),
    ).toHaveLength(0);
  });
  it("tells a wrong SMS code from an expired one", async () => {
    await api.request("/account/phone", "PUT", { phone: "+77010000102" }, true);
    const wrong = await api
      .request("/account/phone/verify", "POST", { code: "000000" }, true)
      .catch((e) => e);
    expect(wrong).toMatchObject({ status: 422, code: "WRONG_CODE" });
    expect(cabinetMessage(wrong, "phoneCode")).toContain("Неверный код");
  });
});
