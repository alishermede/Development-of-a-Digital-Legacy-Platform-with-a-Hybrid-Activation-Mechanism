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

/** Same-origin only. Passwords and unwrapped keys never enter this transport. */
export class OwnerApi {
  onSessionExpired?: () => void;
  constructor(
    private transport: typeof fetch = (...args) => fetch(...args),
    private cookies = () => document.cookie,
  ) {}
  async request<T>(
    path: string,
    method = "GET",
    body?: unknown,
    csrf = false,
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
    const response = await this.transport(`/api/v1${path}`, {
      method,
      headers,
      credentials: "same-origin",
      cache: "no-store",
      signal: AbortSignal.timeout(path.endsWith("/content") ? 300000 : 15000),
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
