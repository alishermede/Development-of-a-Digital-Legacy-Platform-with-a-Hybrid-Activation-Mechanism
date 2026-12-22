import { expect, it, vi } from "vitest";
import { ApiError, type OwnerSession } from "./owner-api";
import { restoreOwnerSession } from "./restore-owner-session";

it("restores an existing session without another login", async () => {
  const session = {
    ownerId: "fixture-owner",
    email: "fixture@example.test",
  } as OwnerSession;
  const read = vi.fn().mockResolvedValue(session);
  expect(await restoreOwnerSession({ session: read })).toEqual({
    state: "active",
    session,
  });
  expect(read).toHaveBeenCalledTimes(1);
});

it("only treats a 401 as an absent session", async () => {
  expect(
    await restoreOwnerSession({
      session: async () => {
        throw new ApiError(401, "UNAUTHENTICATED");
      },
    }),
  ).toEqual({ state: "anonymous" });
});

it.each([
  new TypeError("offline"),
  new DOMException("timeout", "TimeoutError"),
  new ApiError(403, "FORBIDDEN"),
  new ApiError(500, "INTERNAL_ERROR"),
])(
  "keeps the session outcome unknown on transient/server failures: %s",
  async (error) => {
    expect(
      await restoreOwnerSession({
        session: async () => {
          throw error;
        },
      }),
    ).toEqual({ state: "unavailable" });
  },
);

it("can recover from an offline reload on retry", async () => {
  const session = { ownerId: "fixture-owner" } as OwnerSession;
  const read = vi
    .fn()
    .mockRejectedValueOnce(new TypeError("offline"))
    .mockResolvedValueOnce(session);
  expect(await restoreOwnerSession({ session: read })).toEqual({
    state: "unavailable",
  });
  expect(await restoreOwnerSession({ session: read })).toEqual({
    state: "active",
    session,
  });
});
