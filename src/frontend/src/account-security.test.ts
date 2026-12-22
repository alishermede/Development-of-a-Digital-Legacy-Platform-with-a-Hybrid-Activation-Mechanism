import { beforeEach, it, expect } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  OwnerApi,
  AccountError,
  ApiError,
  changePassword,
  deleteAccount,
  loginOwner,
  recoverAccount,
  registerOwner,
} from "./owner-api";
import { accountMessage } from "./owner-messages";

const email = "owner@example.test";
const password = "only a local test password";
let mock: MockServer, api: OwnerApi, recoveryKey: string;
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
  recoveryKey = await registerOwner(api, email, password);
}, 15000);

const wire = () => mock.calls.map((c) => JSON.stringify(c.body)).join("\n");

it("changes the password without sending it and keeps the session usable", async () => {
  const owner = await loginOwner(api, email, password);
  const next = "a new local test password";
  await expect(
    changePassword(api, owner, "wrong password here", next),
  ).rejects.toMatchObject({ status: 401 });
  await changePassword(api, owner, password, next);
  // The CSRF cookie was replaced and later writes still pass.
  await api.request("/account", "PATCH", { name: "Алия" }, true);
  owner.lock();
  await expect(loginOwner(api, email, password)).rejects.toMatchObject({
    status: 401,
  });
  (await loginOwner(api, email, next)).lock();
  expect(wire()).not.toContain(password);
  expect(wire()).not.toContain(next);
}, 60000);

it("refuses a new password shorter than 12 characters before any request", async () => {
  const owner = await loginOwner(api, email, password);
  const before = mock.calls.length;
  await expect(
    changePassword(api, owner, password, "short pass"),
  ).rejects.toBeInstanceOf(AccountError);
  await expect(
    recoverAccount(api, email, recoveryKey, "eleven char"),
  ).rejects.toMatchObject({ code: "PASSWORD_TOO_SHORT" });
  expect(mock.calls.length).toBe(before);
  owner.lock();
}, 30000);

it("recovers with the recovery key; a wrong key and an unknown address fail alike", async () => {
  const next = "recovered local password";
  const other = recoveryKey.replace(/^./, (c) => (c === "A" ? "B" : "A"));
  const wrong = await recoverAccount(api, email, other, next).catch((e) => e);
  const unknown = await recoverAccount(
    api,
    "nobody@example.test",
    recoveryKey,
    next,
  ).catch((e) => e);
  expect(wrong).toMatchObject({ code: "RECOVERY_FAILED" });
  expect(unknown).toMatchObject({ code: "RECOVERY_FAILED" });
  expect(accountMessage(wrong)).toBe(accountMessage(unknown));
  await expect(
    recoverAccount(api, email, "not a key", next),
  ).rejects.toMatchObject({ code: "RECOVERY_KEY_INVALID" });
  // The printed form may be typed in lower case and with spaces.
  await recoverAccount(
    api,
    email,
    recoveryKey.toLowerCase().replace(/-/g, " "),
    next,
  );
  (await loginOwner(api, email, next)).lock();
  expect(wire()).not.toContain(recoveryKey);
}, 60000);

it("deletes the account only with the right master password", async () => {
  const owner = await loginOwner(api, email, password);
  await expect(
    deleteAccount(api, owner, "wrong password here"),
  ).rejects.toMatchObject({ status: 401 });
  expect(mock.owners.has(email)).toBe(true);
  await deleteAccount(api, owner, password);
  expect(mock.owners.has(email)).toBe(false);
  const call = mock.calls.at(-1)!;
  expect(call).toMatchObject({ path: "/account", method: "DELETE" });
  expect(call.headers["x-dl-csrf"]).toBeTruthy();
  owner.lock();
}, 30000);

it("confirms deletion only with the account's own address", async () => {
  const { sameEmail } = await import("./AccountSecurity");
  expect(sameEmail(" Owner@Example.KZ ", "Owner@example.kz")).toBe(true);
  expect(sameEmail("owner@example.kz", "Owner@example.kz")).toBe(false);
  expect(sameEmail("", "")).toBe(false);
});

it("explains a connection failure and an ended session without blaming the password", () => {
  expect(accountMessage(new TypeError("private transport details"))).toContain(
    "интернет",
  );
  expect(accountMessage(new ApiError(403, "CSRF"))).toContain("Войдите снова");
  expect(accountMessage(new ApiError(401, "UNAUTHENTICATED"))).toContain(
    "Мастер-пароль неверен",
  );
  expect(accountMessage(new ApiError(500, "PRIVATE_CANARY"))).not.toContain(
    "PRIVATE_CANARY",
  );
});
