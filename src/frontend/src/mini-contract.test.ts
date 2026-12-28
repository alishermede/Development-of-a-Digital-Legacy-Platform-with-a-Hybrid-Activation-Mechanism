import { expect, it, vi } from "vitest";
import { MiniApi, miniMessage } from "./mini-api";
import { ApiError } from "./owner-api";

it("binds withdrawal to the activation episode", async () => {
  let request = "";
  const api = new MiniApi("synthetic", async (url) => {
    request = String(url);
    return new Response(null, { status: 204 });
  });
  await api.withdraw("owner", "episode");
  expect(request).toBe("/api/v1/mini/confirmations/owner?activationId=episode");
});
it("allows five minutes for content while keeping fifteen seconds for small requests", async () => {
  const timeout = vi
    .spyOn(AbortSignal, "timeout")
    .mockImplementation(() => new AbortController().signal);
  try {
    const api = new MiniApi(
      "synthetic",
      async () => new Response(null, { status: 204 }),
    );
    await api.raw("/capsules/id/content");
    await api.raw("/me");
    expect(timeout.mock.calls.map((call) => call[0])).toEqual([300000, 15000]);
  } finally {
    timeout.mockRestore();
  }
});

it.each([
  "NO_KEY",
  "KEY_NOT_LOST",
  "KEY_MISMATCH",
  "STALE_ACTIVATION",
  "WAITING_PERIOD",
])("explains 409 %s without the generic conflict message", (code) => {
  expect(miniMessage(new ApiError(409, code))).not.toBe(
    "Данные изменились. Обновите экран перед повторной попыткой.",
  );
});
