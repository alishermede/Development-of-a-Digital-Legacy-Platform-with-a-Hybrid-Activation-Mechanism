import { beforeEach, describe, it, expect } from "vitest";
import { MockServer } from "../dev/mock-server.mjs";
import {
  OwnerApi,
  AccountError,
  ApiError,
  cancelActivation,
  changePassword,
  deleteAccount,
  loginOwner,
  recoverAccount,
  registerOwner,
} from "./owner-api";
import { accountMessage, recoveryMessage } from "./owner-messages";

const email = "owner@example.test";
const password = "only a local test password";
let mock: MockServer, api: OwnerApi, recoveryKey: string;
/** What happens to the matching request: the answer is lost, a proxy answers, or it never arrives. */
let fault: ((path: string, method: string) => string | undefined) | undefined;
beforeEach(async () => {
  fault = undefined;
  mock = await new MockServer().init();
  const jar = new Map<string, string>();
  const transport: typeof fetch = async (input, init = {}) => {
    const headers = new Headers(init.headers);
    headers.set("Cookie", [...jar].map(([k, v]) => `${k}=${v}`).join("; "));
    const kind = fault?.(String(input).slice(7), init.method || "GET");
    if (kind === "offline") throw new TypeError("offline");
    if (kind === "proxy-before") return new Response("", { status: 502 });
    const response = await mock.fetch(input, { ...init, headers });
    if (kind === "lost") throw new DOMException("timeout", "TimeoutError");
    if (kind === "proxy-after") return new Response("", { status: 504 });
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
  // Reauthentication in the same session uses the new KDF parameters.
  expect(owner.session.kdf.salt).toBe(mock.owners.get(email).kdf.salt);
  mock.activation.state = "NOT_ARMED";
  await expect(cancelActivation(api, owner, next)).rejects.toMatchObject({
    status: 409,
  });
  await expect(cancelActivation(api, owner, password)).rejects.toMatchObject({
    status: 401,
  });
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

describe("no answer to the password change", () => {
  const next = "a new local test password";
  it.each(["lost", "proxy-after"])(
    "finds out through the salt that the password changed (%s)",
    async (kind) => {
      const owner = await loginOwner(api, email, password);
      fault = (path) => (path === "/auth/password" ? kind : undefined);
      const error = await changePassword(api, owner, password, next).catch(
        (e) => e,
      );
      expect(error).toMatchObject({ code: "PASSWORD_CHANGED_LOGIN_AGAIN" });
      expect(accountMessage(error)).toContain("Мастер-пароль изменён");
      fault = undefined;
      owner.lock();
      (await loginOwner(api, email, next)).lock();
    },
    30000,
  );
  it("says that the old password is still valid when the change did not arrive", async () => {
    const owner = await loginOwner(api, email, password);
    fault = (path) => (path === "/auth/password" ? "proxy-before" : undefined);
    const error = await changePassword(api, owner, password, next).catch(
      (e) => e,
    );
    expect(error).toMatchObject({ code: "PASSWORD_NOT_CONFIRMED" });
    fault = undefined;
    await changePassword(api, owner, password, next);
    owner.lock();
  }, 30000);
  it("claims nothing when the session cannot be read either", async () => {
    const owner = await loginOwner(api, email, password);
    fault = (path) =>
      path === "/auth/password"
        ? "lost"
        : path === "/auth/session"
          ? "offline"
          : undefined;
    const error = await changePassword(api, owner, password, next).catch(
      (e) => e,
    );
    expect(error).toMatchObject({ code: "PASSWORD_UNKNOWN" });
    expect(accountMessage(error)).toContain("мог уже вступить в силу");
    owner.lock();
  }, 30000);
  it("keeps an error raised before sending as a failure", async () => {
    const owner = await loginOwner(api, email, password);
    const noCookie = new OwnerApi(
      () => Promise.reject(new Error("must not be sent")),
      () => "",
    );
    await expect(
      changePassword(noCookie, owner, password, next),
    ).rejects.toMatchObject({ code: "CSRF_MISSING" });
    owner.lock();
  }, 30000);
});

it("never sends a wrapped key after a lock during the key derivation", async () => {
  const owner = await loginOwner(api, email, password);
  const stored = mock.owners.get(email).encryptedAccountKey;
  // The lock lands inside withAccountKey, between reading the account key and the request.
  const original = owner.withAccountKey.bind(owner);
  owner.withAccountKey = (operation) =>
    original((key) => {
      const result = operation(key);
      owner.lock();
      return result;
    });
  await expect(
    changePassword(api, owner, password, "a new local test password"),
  ).rejects.toThrow("ACCOUNT_LOCKED");
  expect(mock.calls.some((c) => c.path === "/auth/password")).toBe(false);
  expect(mock.owners.get(email).encryptedAccountKey).toBe(stored);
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

it.each([
  ["lost", "DELETION_UNKNOWN", "ключи убраны"],
  ["proxy-before", "DELETION_NOT_CONFIRMED", "аккаунт пока существует"],
])(
  "reports an unanswered deletion as unknown, not as failed (%s)",
  async (kind, code, text) => {
    const owner = await loginOwner(api, email, password);
    fault = (path) => (path === "/account" ? kind : undefined);
    const error = await deleteAccount(api, owner, password).catch((e) => e);
    expect(error).toMatchObject({ code });
    expect(accountMessage(error)).toContain(text);
    expect(mock.owners.has(email)).toBe(kind !== "lost");
    owner.lock();
  },
  30000,
);

it("keeps the session after a wrong password for the deletion", async () => {
  const owner = await loginOwner(api, email, password);
  let expired = 0;
  api.onSessionExpired = () => expired++;
  await expect(
    deleteAccount(api, owner, "wrong password here"),
  ).rejects.toMatchObject({ status: 401 });
  expect(expired).toBe(0);
  owner.lock();
}, 30000);

it("explains a refused site address during recovery", () => {
  const text = recoveryMessage(new ApiError(403, "FORBIDDEN"));
  expect(text).toContain("актуальную ссылку");
  expect(text).not.toContain("Сессия");
});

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
