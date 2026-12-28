import { it, expect } from "vitest";
import { OwnerApi } from "./owner-api";
import { CheckInClient } from "./checkin-api";
import { confirmationFromFragment } from "./owner-launch";
it("does not answer a check-in by constructing or loading the page", async () => {
  const calls: string[] = [];
  const client = new CheckInClient(
    "test-token",
    new OwnerApi(async (url, init = {}) => {
      calls.push((init.method ?? "GET") + " " + url);
      return Response.json({
        ownerName: "Test",
        stage: "SCHEDULED",
        expiresAt: "2030-01-01T00:00:00Z",
      });
    }),
  );
  expect(calls).toHaveLength(0);
  await client.load();
  expect(calls).toEqual(["GET /api/v1/checkins/test-token"]);
  await client.answer();
  expect(calls[1]).toBe("POST /api/v1/checkins/test-token/answer");
});
it("rejects malformed check-in tokens before any request", () => {
  const client = new CheckInClient(
    "bad/token",
    new OwnerApi(async () => {
      throw Error("must not fetch");
    }),
  );
  expect(() => client.load()).toThrow("BAD_LINK");
});
it.each(["/activation/cancel", "/auth/password"])(
  "does not log out on a wrong key at %s with a valid session",
  async (path) => {
    let expired = 0;
    const api = new OwnerApi(async (url) =>
      String(url).endsWith("/auth/session")
        ? Response.json({ ownerId: "test" })
        : Response.json({ code: "UNAUTHENTICATED" }, { status: 401 }),
    );
    api.onSessionExpired = () => expired++;
    await expect(api.request(path, "POST", {})).rejects.toMatchObject({
      status: 401,
    });
    expect(expired).toBe(0);
  },
);
it("does log out when reauthentication reveals an expired session", async () => {
  let expired = 0;
  const api = new OwnerApi(async () =>
    Response.json({ code: "UNAUTHENTICATED" }, { status: 401 }),
  );
  api.onSessionExpired = () => expired++;
  await expect(
    api.request("/activation/cancel", "POST", {}),
  ).rejects.toMatchObject({ status: 401 });
  expect(expired).toBe(1);
});
it("parses only one valid confirmation fragment token", () => {
  expect(confirmationFromFragment("#confirm-email=abc_123")).toBe("abc_123");
  expect(confirmationFromFragment("#confirm-email=a&confirm-email=b")).toBe("");
  expect(confirmationFromFragment("#confirm-email=bad%20token")).toBe("");
});
