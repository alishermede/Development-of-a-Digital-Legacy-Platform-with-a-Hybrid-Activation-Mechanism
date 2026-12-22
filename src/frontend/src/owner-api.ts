import type { components } from "./api.generated";
import {
  DEFAULT_KDF_PARAMS,
  generateSalt,
  deriveOwnerKeys,
  generateAccountKey,
  generateRecoveryKey,
  deriveRecoveryAuthKey,
  generateIdentity,
  wrapAccountKeyWithPassword,
  wrapAccountKeyWithRecovery,
  wrapPrivateKey,
  unwrapAccountKeyWithPassword,
  unwrapAccountKeyWithRecovery,
  parseRecoveryKey,
  unwrapPrivateKey,
  identityFromSecretKey,
  constantTimeEqual,
  wipe,
} from "../../crypto-core/src/index";

type Schema = components["schemas"];
export type OwnerSession = Schema["OwnerSession"];
export const toBase64 = (bytes: Uint8Array) =>
  btoa(Array.from(bytes, (b) => String.fromCharCode(b)).join(""));
export const fromBase64 = (value: string) =>
  Uint8Array.from(atob(value), (c) => c.charCodeAt(0));

export type Problem = Partial<Schema["Problem"]>;
export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    /** Field names from a 422 detail such as "Invalid value: email." */
    public fields: string[] = [],
    /** The RFC 9457 body: `detail` and, for a refused arm, `readinessIssues`. */
    public problem: Problem = {},
  ) {
    super(`API ${status}: ${code}`);
  }
}

export const isConnectionError = (error: unknown) =>
  error instanceof TypeError ||
  (error instanceof Error &&
    ["TimeoutError", "AbortError"].includes(error.name));
/**
 * The request may have been carried out although no success came back: a timeout, a lost
 * connection or a 5xx, also one of a proxy. Errors raised before sending have status 0.
 */
export const isResultUnknown = (error: unknown) =>
  error instanceof ApiError ? error.status >= 500 : isConnectionError(error);

export type RequestOptions = {
  signal?: AbortSignal;
  /** Sent by the automatic key update, which blocks every other write while it runs. */
  keyUpdate?: boolean;
};
/** These end the session, so they must work at any time. */
const isLeaving = (path: string, method: string) =>
  path === "/auth/logout" || (path === "/account" && method === "DELETE");

/** Same-origin only. Passwords and unwrapped keys never enter this transport. */
export class OwnerApi {
  onSessionExpired?: () => void;
  /** Set by KeyUpdater for the whole run. */
  keyUpdateRunning = false;
  /** Writes of the owner that have no answer yet. */
  writesInFlight = 0;
  constructor(
    private transport: typeof fetch = (...args) => fetch(...args),
    private cookies = () => document.cookie,
  ) {}
  async request<T>(
    path: string,
    method = "GET",
    body?: unknown,
    csrf = false,
    options: RequestOptions = {},
  ): Promise<T> {
    const response = await this.raw(
      path,
      method,
      body === undefined ? undefined : JSON.stringify(body),
      csrf,
      {
        "Content-Type": "application/json",
        Accept: "application/json, application/problem+json",
      },
      options,
    );
    if (response.status === 204) return undefined as T;
    const text = await response.text();
    return text.length ? (JSON.parse(text) as T) : (undefined as T);
  }
  async raw(
    path: string,
    method = "GET",
    body?: BodyInit,
    csrf = false,
    extraHeaders: Record<string, string> = {},
    options: RequestOptions = {},
  ): Promise<Response> {
    if (!csrf || options.keyUpdate)
      return this.send(path, method, body, csrf, extraHeaders, options);
    if (this.keyUpdateRunning && !isLeaving(path, method))
      throw new ApiError(0, "KEY_UPDATE_RUNNING");
    this.writesInFlight++;
    try {
      return await this.send(path, method, body, csrf, extraHeaders, options);
    } finally {
      this.writesInFlight--;
    }
  }
  private async send(
    path: string,
    method: string,
    body: BodyInit | undefined,
    csrf: boolean,
    extraHeaders: Record<string, string>,
    { signal }: RequestOptions,
  ): Promise<Response> {
    const headers = new Headers(extraHeaders);
    if (csrf) {
      const token = this.cookies()
        .split(";")
        .map((x) => x.trim())
        .find((x) => x.startsWith("DL_CSRF="))
        ?.slice(8);
      if (!token) throw new ApiError(0, "CSRF_MISSING");
      headers.set("X-DL-CSRF", decodeURIComponent(token));
    }
    const timeout = AbortSignal.timeout(
      path.endsWith("/content") ? 300000 : 15000,
    );
    const response = await this.transport(`/api/v1${path}`, {
      method,
      headers,
      credentials: "same-origin",
      cache: "no-store",
      // Without AbortSignal.any (before Safari 17.4) a stop takes effect at the next request.
      signal:
        signal && "any" in AbortSignal
          ? AbortSignal.any([signal, timeout])
          : timeout,
      body,
    });
    if (!response.ok) {
      if (response.status === 401) {
        if (
          ["/auth/password", "/activation/cancel", "/account"].includes(path)
        ) {
          // A wrong reauthentication key is not an expired owner session.
          try {
            await this.session();
          } catch {
            /* session() handles an actual 401 */
          }
        } else this.onSessionExpired?.();
      }
      const body: unknown = await response.json().catch(() => ({}));
      const problem: Problem =
        body && typeof body === "object" ? (body as Problem) : {};
      const fieldList =
        typeof problem.detail === "string"
          ? /^Invalid value: ([A-Za-z][A-Za-z0-9., ]{0,200})\.$/.exec(
              problem.detail,
            )?.[1]
          : undefined;
      throw new ApiError(
        response.status,
        typeof problem.code === "string" ? problem.code : "REQUEST_FAILED",
        fieldList
          ? fieldList
              .split(", ")
              .filter((field) => /^[A-Za-z][A-Za-z0-9.]*$/.test(field))
          : [],
        problem,
      );
    }
    return response;
  }
  session() {
    return this.request<OwnerSession>("/auth/session");
  }
  logout() {
    return this.request<void>("/auth/logout", "POST", undefined, true);
  }
  confirmEmail(token: string) {
    return this.request<void>("/auth/confirm-email", "POST", { token });
  }
}

function checkedKdf(kdf: Schema["KdfParams"]) {
  // Bound untrusted server work before allocating Argon2 memory.
  if (
    kdf.algorithm !== "argon2id13" ||
    !Number.isInteger(kdf.opsLimit) ||
    kdf.opsLimit < 2 ||
    kdf.opsLimit > 6 ||
    !Number.isInteger(kdf.memLimitBytes) ||
    kdf.memLimitBytes < 19 * 1024 ** 2 ||
    kdf.memLimitBytes > 128 * 1024 ** 2
  ) {
    throw new Error("Unsupported KDF parameters");
  }
  const salt = fromBase64(kdf.salt);
  if (salt.length !== 16) throw new Error("Invalid KDF salt");
  return salt;
}

export async function registerOwner(
  api: OwnerApi,
  email: string,
  password: string,
  language: "ru" | "kk" = "ru",
) {
  if (isBlankPassword(password)) throw new AccountError("PASSWORD_BLANK");
  const ownerId = crypto.randomUUID();
  const salt = generateSalt();
  const keys = await deriveOwnerKeys(password, salt, DEFAULT_KDF_PARAMS);
  const account = generateAccountKey();
  const recovery = generateRecoveryKey();
  let recoveryAuth: Uint8Array | undefined;
  let secret: Uint8Array | undefined;
  try {
    const identity = await generateIdentity();
    secret = identity.secretKey;
    recoveryAuth = await deriveRecoveryAuthKey(recovery.bytes);
    const body: Schema["RegisterRequest"] = {
      ownerId,
      email,
      language,
      timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      kdf: {
        algorithm: "argon2id13",
        ...DEFAULT_KDF_PARAMS,
        salt: toBase64(salt),
      },
      authKey: toBase64(keys.authenticationKey),
      recoveryAuthKey: toBase64(recoveryAuth),
      publicKey: toBase64(identity.publicKey),
      encryptedAccountKey: toBase64(
        await wrapAccountKeyWithPassword(account, keys.encryptionKey, ownerId),
      ),
      encryptedAccountKeyByRecoveryKey: toBase64(
        await wrapAccountKeyWithRecovery(account, recovery.bytes, ownerId),
      ),
      encryptedPrivateKey: toBase64(
        await wrapPrivateKey(secret, account, ownerId),
      ),
    };
    await api.request<void>("/auth/register", "POST", body);
    return recovery.display;
  } finally {
    wipe(keys.authenticationKey);
    wipe(account);
    wipe(recovery.bytes);
    if (recoveryAuth) wipe(recoveryAuth);
    if (secret) wipe(secret);
  }
}

/** Only memory, discarded on logout/reload. JavaScript strings cannot be reliably wiped. */
export class UnlockedOwner {
  private locked = false;
  constructor(
    public readonly session: OwnerSession,
    private accountKey: Uint8Array,
    private secretKey: Uint8Array,
  ) {}
  assertOpen() {
    if (this.locked) throw new Error("ACCOUNT_LOCKED");
  }
  async withAccountKey<T>(
    operation: (key: Uint8Array) => Promise<T>,
  ): Promise<T> {
    this.assertOpen();
    const result = await operation(this.accountKey);
    this.assertOpen();
    return result;
  }
  lock() {
    this.locked = true;
    wipe(this.accountKey);
    wipe(this.secretKey);
  }
}

export async function unlockOwner(session: OwnerSession, password: string) {
  const keys = await deriveOwnerKeys(
    password,
    checkedKdf(session.kdf),
    session.kdf,
  );
  let account: Uint8Array | undefined;
  let secret: Uint8Array | undefined;
  try {
    account = await unwrapAccountKeyWithPassword(
      fromBase64(session.encryptedAccountKey),
      keys.encryptionKey,
      session.ownerId,
    );
    secret = await unwrapPrivateKey(
      fromBase64(session.encryptedPrivateKey),
      account,
      session.ownerId,
    );
    const identity = await identityFromSecretKey(secret);
    if (!constantTimeEqual(identity.publicKey, fromBase64(session.publicKey)))
      throw new Error("Identity mismatch");
    return new UnlockedOwner(session, account, secret);
  } catch (error) {
    if (account) wipe(account);
    if (secret) wipe(secret);
    throw error;
  } finally {
    wipe(keys.authenticationKey);
  }
}

export async function loginOwner(
  api: OwnerApi,
  email: string,
  password: string,
  totp?: string,
) {
  const kdf = await api.request<Schema["KdfParams"]>("/auth/prelogin", "POST", {
    email,
  });
  const keys = await deriveOwnerKeys(password, checkedKdf(kdf), kdf);
  try {
    const session = await api.request<OwnerSession>("/auth/login", "POST", {
      email,
      authKey: toBase64(keys.authenticationKey),
      ...(totp ? { totp } : {}),
    } satisfies Schema["LoginRequest"]);
    return await unlockOwner(session, password);
  } finally {
    wipe(keys.authenticationKey);
  }
}

export async function cancelActivation(
  api: OwnerApi,
  owner: UnlockedOwner,
  password: string,
) {
  owner.assertOpen();
  const keys = await deriveOwnerKeys(
    password,
    checkedKdf(owner.session.kdf),
    owner.session.kdf,
  );
  try {
    return await api.request<components["schemas"]["ActivationState"]>(
      "/activation/cancel",
      "POST",
      { authKey: toBase64(keys.authenticationKey) },
      true,
    );
  } finally {
    wipe(keys.authenticationKey);
  }
}

/** The browser rule for a new master password (NFR-SEC-11); the server sees only derived keys. */
export const MIN_PASSWORD_LENGTH = 12;
/** Only this device sees the password, so only it can refuse a string of spaces. */
export const isBlankPassword = (password: string) => !password.trim();
function checkNewPassword(password: string) {
  if (password.length < MIN_PASSWORD_LENGTH)
    throw new AccountError("PASSWORD_TOO_SHORT");
  if (isBlankPassword(password)) throw new AccountError("PASSWORD_BLANK");
}
export class AccountError extends Error {
  constructor(
    public code:
      | "PASSWORD_TOO_SHORT"
      | "PASSWORD_BLANK"
      | "RECOVERY_KEY_INVALID"
      | "RECOVERY_FAILED"
      /** The new password is valid, but the CSRF cookie was lost with the response. */
      | "PASSWORD_CHANGED_LOGIN_AGAIN"
      /** The server did not confirm the change; the old password was valid a moment later. */
      | "PASSWORD_NOT_CONFIRMED"
      | "PASSWORD_UNKNOWN"
      | "DELETION_NOT_CONFIRMED"
      /** The account may be gone: the caller drops the unlocked keys. */
      | "DELETION_UNKNOWN",
  ) {
    super(code);
  }
}

async function newPasswordWrap(
  password: string,
  accountKey: Uint8Array,
  ownerId: string,
) {
  checkNewPassword(password);
  const salt = generateSalt();
  const keys = await deriveOwnerKeys(password, salt, DEFAULT_KDF_PARAMS);
  try {
    return {
      kdf: {
        algorithm: "argon2id13" as const,
        ...DEFAULT_KDF_PARAMS,
        salt: toBase64(salt),
      },
      authKey: toBase64(keys.authenticationKey),
      encryptedAccountKey: toBase64(
        await wrapAccountKeyWithPassword(
          accountKey,
          keys.encryptionKey,
          ownerId,
        ),
      ),
    };
  } finally {
    wipe(keys.authenticationKey);
  }
}

async function currentAuthKey(owner: UnlockedOwner, password: string) {
  owner.assertOpen();
  const keys = await deriveOwnerKeys(
    password,
    checkedKdf(owner.session.kdf),
    owner.session.kdf,
  );
  try {
    return toBase64(keys.authenticationKey);
  } finally {
    wipe(keys.authenticationKey);
  }
}

/**
 * Re-wraps the account key in memory with a key from the new password (FR-CRY-03).
 * On success the server ends other sessions and replaces the CSRF cookie; the unlocked
 * session keeps working with the new KDF parameters. When no answer comes, the salt that
 * the server returns tells which password is valid.
 */
export async function changePassword(
  api: OwnerApi,
  owner: UnlockedOwner,
  current: string,
  next: string,
) {
  checkNewPassword(next);
  const currentKey = await currentAuthKey(owner, current);
  const wrap = await owner.withAccountKey((account) =>
    newPasswordWrap(next, account, owner.session.ownerId),
  );
  try {
    await api.request<void>(
      "/auth/password",
      "PUT",
      {
        currentAuthKey: currentKey,
        ...wrap,
      } satisfies Schema["PasswordChange"],
      true,
    );
  } catch (error) {
    if (!isResultUnknown(error)) throw error;
    const now = await api.session().catch(() => undefined);
    throw new AccountError(
      !now
        ? "PASSWORD_UNKNOWN"
        : now.kdf.salt === wrap.kdf.salt
          ? "PASSWORD_CHANGED_LOGIN_AGAIN"
          : "PASSWORD_NOT_CONFIRMED",
    );
  }
  owner.session.kdf = wrap.kdf;
  owner.session.encryptedAccountKey = wrap.encryptedAccountKey;
}

/**
 * Sets a new master password with the recovery key in a clean browser (FR-CRY-09).
 * An unknown address and a wrong key fail the same way, so the result does not show
 * whether the account exists.
 */
export async function recoverAccount(
  api: OwnerApi,
  email: string,
  recoveryKey: string,
  next: string,
) {
  checkNewPassword(next);
  let recovery: Uint8Array;
  try {
    recovery = parseRecoveryKey(recoveryKey);
  } catch {
    throw new AccountError("RECOVERY_KEY_INVALID");
  }
  let account: Uint8Array | undefined;
  let recoveryAuth: Uint8Array | undefined;
  try {
    const start = await api.request<Schema["RecoveryStartResponse"]>(
      "/auth/recovery/start",
      "POST",
      { email } satisfies Schema["EmailRequest"],
    );
    try {
      account = await unwrapAccountKeyWithRecovery(
        fromBase64(start.encryptedAccountKeyByRecoveryKey),
        recovery,
        start.ownerId,
      );
    } catch {
      throw new AccountError("RECOVERY_FAILED");
    }
    recoveryAuth = await deriveRecoveryAuthKey(recovery);
    const wrap = await newPasswordWrap(next, account, start.ownerId);
    await api.request<void>("/auth/recovery/complete", "POST", {
      email,
      recoveryAuthKey: toBase64(recoveryAuth),
      ...wrap,
    } satisfies Schema["RecoveryComplete"]);
  } catch (error) {
    if (error instanceof ApiError && error.status === 401)
      throw new AccountError("RECOVERY_FAILED");
    throw error;
  } finally {
    wipe(recovery);
    if (account) wipe(account);
    if (recoveryAuth) wipe(recoveryAuth);
  }
}

/** Deletes the account and all its data (FR-OWN-11); needs the master password again. */
export async function deleteAccount(
  api: OwnerApi,
  owner: UnlockedOwner,
  password: string,
) {
  const authKey = await currentAuthKey(owner, password);
  try {
    await api.request<void>(
      "/account",
      "DELETE",
      { authKey } satisfies Schema["ReauthRequest"],
      true,
    );
  } catch (error) {
    if (!isResultUnknown(error)) throw error;
    const now = await api.session().catch(() => undefined);
    throw new AccountError(now ? "DELETION_NOT_CONFIRMED" : "DELETION_UNKNOWN");
  }
}
