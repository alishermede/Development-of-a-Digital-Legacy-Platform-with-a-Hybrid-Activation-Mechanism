import type { components } from "./api.generated";
import { ApiError, toBase64, fromBase64 } from "./owner-api";
import type { SdkStorage } from "./telegram-sdk";
import {
  generateIdentity,
  identityFromSecretKey,
  constantTimeEqual,
  wipe,
  safetyCode,
  signKeyCheck,
  verifyKeyCheck,
  openSealed,
  reseal,
  signConfirmation,
  reconstructKey,
  decodeShare,
  decryptField,
  decryptContent,
  CryptoCoreError,
  DecryptionError,
  OutdatedShareError,
  RecipientNotApprovedError,
  ReconstructionError,
  SharingError,
  UnsupportedVersionError,
  type Identity,
  type CapsuleBundle,
} from "../../crypto-core/src/index";
type S = components["schemas"];
export type MiniMe = S["MiniMe"];
export type Invitation = S["InvitationDetails"];
export type Task = S["ConfirmationTask"];
export type ReceivedCapsule = S["RecipientCapsule"];
const STORAGE_KEY = "mura_identity_v1";
export class MiniError extends Error {
  constructor(
    code: string,
    public diagnostic?: string,
  ) {
    super(code);
  }
}
/** No k shares open the capsule (FR-CRY-15); the code says what became of the request for new ones. */
export class CapsuleNotOpened extends MiniError {}
/** SecureStorage only. Missing, corrupt and unavailable are different states. */
export class MiniKeyStore {
  private creating = false;
  constructor(
    private storage: SdkStorage,
    private recordKey = STORAGE_KEY,
  ) {}
  pending() {
    return new MiniKeyStore(this.storage, STORAGE_KEY + "_pending");
  }
  async clear() {
    await this.storage.deleteItem(this.recordKey);
  }
  async save(identity: Identity) {
    await this.storage.setItem(
      this.recordKey,
      JSON.stringify({
        version: 1,
        publicKey: toBase64(identity.publicKey),
        secretKey: toBase64(identity.secretKey),
      }),
    );
    const saved = await this.read();
    try {
      if (!saved || !constantTimeEqual(saved.publicKey, identity.publicKey))
        throw new MiniError("STORAGE_NOT_CONFIRMED");
    } finally {
      if (saved) wipe(saved.secretKey);
    }
  }
  async read(): Promise<Identity | undefined> {
    const result = await this.storage.getItem(this.recordKey);
    const value = result.value;
    // Native clients may omit value for an absent key. Do not parse undefined as a saved record.
    if (value == null || value === "") {
      // A recoverable key is not a fresh installation: never silently replace it.
      if (result.canRestore) throw new MiniError("KEY_RESTORE_REQUIRED");
      return undefined;
    }
    let secret: Uint8Array | undefined;
    let stage = "JSON";
    try {
      const record = JSON.parse(value);
      stage = "FORMAT";
      if (
        record.version !== 1 ||
        typeof record.secretKey !== "string" ||
        typeof record.publicKey !== "string"
      )
        throw Error();
      stage = "ENCODING";
      secret = fromBase64(record.secretKey);
      if (secret.length !== 64) throw Error();
      stage = "IDENTITY";
      const identity = await identityFromSecretKey(secret);
      stage = "MATCH";
      if (!constantTimeEqual(identity.publicKey, fromBase64(record.publicKey)))
        throw Error();
      return identity;
    } catch {
      if (secret) wipe(secret);
      // The record has the right form, so it is the library that did not start.
      throw new MiniError(
        stage === "IDENTITY" ? "CRYPTO_UNAVAILABLE" : "KEY_CORRUPT",
        `${this.recordKey.endsWith("_pending") ? "PENDING" : "KEY"}_${stage}`,
      );
    }
  }
  async create(): Promise<Identity> {
    if (this.creating) throw new MiniError("BUSY");
    this.creating = true;
    let generated: Identity | undefined;
    try {
      const existing = await this.read();
      if (existing) return existing;
      generated = await generateIdentity();
      await this.storage.setItem(
        this.recordKey,
        JSON.stringify({
          version: 1,
          publicKey: toBase64(generated.publicKey),
          secretKey: toBase64(generated.secretKey),
        }),
      );
      const saved = await this.read();
      if (!saved || !constantTimeEqual(saved.publicKey, generated.publicKey)) {
        if (saved) wipe(saved.secretKey);
        throw new MiniError("STORAGE_NOT_CONFIRMED");
      }
      return saved;
    } finally {
      if (generated) wipe(generated.secretKey);
      this.creating = false;
    }
  }
}
/** The confirmation can no longer be withdrawn. */
export const isFinal = (error: unknown) =>
  error instanceof ApiError &&
  ["NOT_AWAITING_CONFIRMATION", "WAITING_PERIOD"].includes(error.code);
/** initData is an opaque credential; identity and roles come from the backend. */
export class MiniApi {
  private expired = false;
  assertActive() {
    if (this.expired) throw new MiniError("SESSION_EXPIRED");
  }
  onExpired?: () => void;
  constructor(
    private initData: string,
    private transport: typeof fetch = (...args) => fetch(...args),
  ) {}
  async raw(path: string, method = "GET", body?: unknown) {
    this.assertActive();
    if (!this.initData) throw new MiniError("OPEN_IN_TELEGRAM");
    const response = await this.transport("/api/v1/mini" + path, {
      method,
      credentials: "omit",
      cache: "no-store",
      signal: AbortSignal.timeout(
        method === "GET" && path.endsWith("/content") ? 300000 : 15000,
      ),
      headers: {
        "X-Telegram-Init-Data": this.initData,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (!response.ok) {
      if (response.status === 401) {
        this.expired = true;
        this.onExpired?.();
      }
      const problem = await response.json().catch(() => ({}));
      throw new ApiError(
        response.status,
        typeof problem.code === "string" ? problem.code : "REQUEST_FAILED",
      );
    }
    this.assertActive();
    return response;
  }
  async request<T>(path: string, method = "GET", body?: unknown): Promise<T> {
    const response = await this.raw(path, method, body);
    if (response.status === 204) return undefined as T;
    const text = await response.text();
    this.assertActive();
    return text ? (JSON.parse(text) as T) : (undefined as T);
  }
  me() {
    return this.request<MiniMe>("/me");
  }
  invitation(token: string) {
    return this.request<Invitation>(
      "/invitations/" + encodeURIComponent(token),
    );
  }
  decline(token: string) {
    return this.request<void>(
      "/invitations/" + encodeURIComponent(token) + "/decline",
      "POST",
    );
  }
  /**
   * 404 has three causes that the answer does not tell apart: no recipient of the capsules has
   * a VERIFIED key, no shares for the present key of this person (for example after a new
   * key), or no accepted trusted person (any more).
   */
  private async confirmation<T>(
    ownerId: string,
    method = "GET",
    body?: S["Confirmation"],
  ) {
    try {
      return await this.request<T>(
        "/confirmations/" + encodeURIComponent(ownerId),
        method,
        body,
      );
    } catch (error) {
      if (error instanceof ApiError && error.status === 404)
        throw new MiniError("NO_SHARES");
      throw error;
    }
  }
  task(ownerId: string) {
    return this.confirmation<Task>(ownerId);
  }
  submit(ownerId: string, confirmation: S["Confirmation"]) {
    return this.confirmation<void>(ownerId, "POST", confirmation);
  }
  withdraw(ownerId: string, activationId: string) {
    return this.request<void>(
      "/confirmations/" +
        encodeURIComponent(ownerId) +
        "?activationId=" +
        encodeURIComponent(activationId),
      "DELETE",
    );
  }
  /** A trusted person knows that something happened (FR-ACT-17); it is no confirmation. */
  reportEvent(ownerId: string) {
    return this.request<void>(
      "/owners/" + encodeURIComponent(ownerId) + "/report-event",
      "POST",
    );
  }
  capsules() {
    return this.request<ReceivedCapsule[]>("/capsules");
  }
  /** Asks trusted persons for new shares; `sealedShares` exactly as received. */
  reportInvalidShares(id: string, sealedShares: string[]) {
    return this.request<S["InvalidSharesResult"]>(
      "/capsules/" + encodeURIComponent(id) + "/invalid-shares",
      "POST",
      { sealedShares } satisfies S["InvalidShares"],
    );
  }
  /**
   * Owners whose confirmation of this person is final: the waiting period has begun. The role
   * stays CONFIRMED then, but the server has no confirmation task any more.
   */
  async finalConfirmations(me: MiniMe): Promise<Set<string>> {
    const final = new Set<string>();
    for (const role of me.roles.filter((r) => r.status === "CONFIRMED"))
      try {
        await this.task(role.ownerId);
      } catch (error) {
        if (isFinal(error)) final.add(role.ownerId);
        // Without this answer the button stays; pressing it explains the reason.
        else if (error instanceof ApiError && error.status === 401) throw error;
      }
    return final;
  }
}
/**
 * The share of this person, sealed to the recipients of the task. The server names them, so the
 * share itself must say that the owner approved each with exactly this key (FR-CRY-19).
 */
async function sealApproved(
  key: Identity,
  capsule: S["ConfirmationTask"]["capsules"][number],
) {
  try {
    return await reseal(key, fromBase64(capsule.sealedShare), {
      capsuleId: capsule.capsuleId,
      keyVersion: capsule.keyVersion,
      recipients: capsule.recipients.map((r) => ({
        recipientId: r.recipientId,
        publicKey: fromBase64(r.publicKey),
      })),
    });
  } catch (error) {
    if (error instanceof RecipientNotApprovedError)
      throw new MiniError("RECIPIENT_NOT_APPROVED");
    if (error instanceof OutdatedShareError)
      throw new MiniError("SHARE_OUTDATED");
    throw error;
  }
}
export class MiniClient {
  private busy = false;
  private checking?: Promise<void>;
  /** Losses and replacements so far: a check that began before the last one is out of date. */
  private keyChanges = 0;
  constructor(
    public api: MiniApi,
    private keys: MiniKeyStore,
  ) {}
  private dropCheck() {
    this.checking = undefined;
    this.keyChanges++;
  }
  private async serial<T>(run: () => Promise<T>) {
    if (this.busy) throw new MiniError("BUSY");
    this.busy = true;
    try {
      return await run();
    } finally {
      this.busy = false;
    }
  }
  private async identity(me: MiniMe, create = false): Promise<Identity> {
    if (me.keyStatus === "LOST") throw new MiniError("KEY_LOST");
    const local =
      (await this.keys.read()) ??
      (create && me.keyStatus === "NONE" && !me.publicKey
        ? await this.keys.create()
        : undefined);
    if (!local) throw new MiniError("KEY_MISSING");
    if (
      me.publicKey &&
      !constantTimeEqual(local.publicKey, fromBase64(me.publicKey))
    ) {
      wipe(local.secretKey);
      throw new MiniError("KEY_MISMATCH");
    }
    if (me.keyStatus !== "NONE" && !me.publicKey) {
      wipe(local.secretKey);
      throw new MiniError("KEY_MISMATCH");
    }
    return local;
  }
  async accept(token: string, consent: boolean, language: "ru" | "kk") {
    if (!consent) throw new MiniError("CONSENT_REQUIRED");
    return this.serial(async () => {
      const invitation = await this.api.invitation(token);
      if (!invitation.phoneVerified) throw new MiniError("CONTACT_REQUIRED");
      const identity = await this.identity(await this.api.me(), true);
      try {
        await this.api.request<MiniMe>(
          "/invitations/" + encodeURIComponent(token) + "/accept",
          "POST",
          {
            consent: true,
            publicKey: toBase64(identity.publicKey),
            language,
          } satisfies S["InvitationAccept"],
        );
        return await safetyCode(identity.publicKey);
      } finally {
        wipe(identity.secretKey);
      }
    });
  }
  /** Reconcile a committed PUT whose response was lost, without generating or submitting another key. */
  async reconcileKey(me: MiniMe) {
    // The server has no key, so there is nothing to finish; the person makes a new one.
    if (me.keyStatus === "LOST") return false;
    const pending = this.keys.pending();
    const candidate = await pending.read().catch(async (error) => {
      // An unreadable remainder does no harm while the registered key is here. It stays.
      if (error instanceof MiniError && (await this.hasRegisteredKey(me)))
        return undefined;
      throw error;
    });
    try {
      if (
        !candidate ||
        !me.publicKey ||
        !constantTimeEqual(candidate.publicKey, fromBase64(me.publicKey))
      )
        return false;
      await this.keys.save(candidate);
      await pending.clear();
      return true;
    } finally {
      if (candidate) wipe(candidate.secretKey);
    }
  }
  private async hasRegisteredKey(me: MiniMe) {
    if (!me.publicKey) return false;
    try {
      wipe((await this.identity(me)).secretKey);
      return true;
    } catch {
      return false;
    }
  }
  async reportLost() {
    return this.serial(async () => {
      this.dropCheck();
      await this.api.request<void>("/key/lost", "POST");
    });
  }
  async replaceLostKey() {
    return this.serial(async () => {
      this.dropCheck();
      const me = await this.api.me();
      const pending = this.keys.pending();
      let candidate = await pending.read().catch(async (error) => {
        // Nobody can use this remainder: it is unreadable and the server has no key.
        if (
          me.keyStatus !== "LOST" ||
          !(error instanceof MiniError) ||
          error.message !== "KEY_CORRUPT"
        )
          throw error;
        await pending.clear();
        return undefined;
      });
      try {
        if (me.keyStatus !== "LOST") {
          if (
            !candidate ||
            !me.publicKey ||
            !constantTimeEqual(candidate.publicKey, fromBase64(me.publicKey))
          )
            throw new MiniError("KEY_NOT_LOST");
        } else {
          candidate ??= await pending.create();
          const registered = await this.api.request<MiniMe>("/key", "PUT", {
            publicKey: toBase64(candidate.publicKey),
          });
          if (
            registered.keyStatus === "LOST" ||
            !registered.publicKey ||
            !constantTimeEqual(
              candidate.publicKey,
              fromBase64(registered.publicKey),
            )
          )
            throw new MiniError("KEY_MISMATCH");
        }
        await this.keys.save(candidate!);
        await pending.clear();
        return await safetyCode(candidate!.publicKey);
      } finally {
        if (candidate) wipe(candidate.secretKey);
      }
    });
  }
  declineRole(ownerId: string) {
    return this.serial(() =>
      this.api.request<void>(
        "/owners/" + encodeURIComponent(ownerId) + "/decline-role",
        "POST",
      ),
    );
  }
  async code() {
    const key = await this.identity(await this.api.me());
    try {
      return await safetyCode(key.publicKey);
    } finally {
      wipe(key.secretKey);
    }
  }
  async checkKey() {
    return this.serial(() => this.proveKey());
  }
  /**
   * The check without the lock of the actions, so that a check in the background refuses none of
   * them. A second caller joins the running check: a new challenge makes the former one invalid.
   */
  proveKey(me?: MiniMe): Promise<void> {
    if (this.checking) return this.checking;
    const running: Promise<void> = this.answerChallenge(me).finally(() => {
      if (this.checking === running) this.checking = undefined;
    });
    return (this.checking = running);
  }
  private async answerChallenge(me?: MiniMe) {
    const changes = this.keyChanges;
    const key = await this.identity(me ?? (await this.api.me()));
    try {
      const challenge =
        await this.api.request<S["KeyCheckChallenge"]>("/key-check");
      const bytes = fromBase64(challenge.challenge);
      if (
        bytes.length !== 32 ||
        !Number.isFinite(Date.parse(challenge.expiresAt))
      )
        throw new MiniError("CHALLENGE_EXPIRED");
      const signature = await signKeyCheck(key, bytes);
      // The server tells the owners about a wrong signature, so it never gets one from here.
      if (!(await verifyKeyCheck(key.publicKey, bytes, signature)))
        throw (await canSign(bytes))
          ? new MiniError("KEY_CORRUPT", "KEY_SIGNATURE")
          : new MiniError("CRYPTO_UNAVAILABLE");
      // A late challenge may belong to the new key, and the owners would hear of a failed check.
      if (changes !== this.keyChanges) throw new MiniError("CHALLENGE_EXPIRED");
      await this.api.request<void>("/key-check", "POST", {
        challenge: challenge.challenge,
        signature: toBase64(signature),
      } satisfies S["KeyCheckResponse"]);
    } finally {
      wipe(key.secretKey);
    }
  }
  /** Answers a request for new shares after the release (FR-CRY-15); it confirms no event. */
  async sendNewShare(ownerId: string) {
    try {
      await this.confirm(ownerId, true);
    } catch (error) {
      if (
        (error instanceof MiniError && error.message === "NO_SHARES") ||
        (error instanceof ApiError &&
          error.code === "NOT_AWAITING_CONFIRMATION")
      )
        throw new MiniError("REQUEST_CLOSED");
      throw error;
    }
  }
  /**
   * Re-fetches the task on explicit confirmation; writes are never automatically retried.
   * Both kinds of task have the same signature format, so a task of the other kind than the
   * person was asked about is refused.
   */
  async confirm(ownerId: string, afterRelease = false) {
    return this.serial(async () => {
      const key = await this.identity(await this.api.me());
      try {
        const task = await this.api.task(ownerId);
        if (task.ownerId !== ownerId) throw new MiniError("INVALID_TASK");
        if (!!task.afterRelease !== afterRelease)
          throw new MiniError("TASK_CHANGED");
        if (!task.capsules.length) throw new MiniError("EMPTY_TASK");
        const items: S["Confirmation"]["items"] = [];
        const seen = new Set<string>();
        for (const capsule of task.capsules) {
          if (capsule.keyVersion < 1 || !capsule.recipients.length)
            throw new MiniError("INVALID_TASK");
          for (const { recipientId } of capsule.recipients) {
            const pair = capsule.capsuleId + ":" + recipientId;
            if (seen.has(pair)) throw new MiniError("INVALID_TASK");
            seen.add(pair);
          }
          const sealed = await sealApproved(key, capsule);
          capsule.recipients.forEach(({ recipientId }, i) =>
            items.push({
              capsuleId: capsule.capsuleId,
              keyVersion: capsule.keyVersion,
              recipientId,
              sealedShare: toBase64(sealed[i]),
            }),
          );
        }
        const issuedAt = new Date().toISOString();
        const signature = await signConfirmation(key, {
          ownerId,
          trustedPersonId: task.trustedPersonId,
          activationId: task.activationId,
          issuedAt,
          items: items.map((i) => ({
            ...i,
            sealedShare: fromBase64(i.sealedShare),
          })),
        });
        await this.api.submit(ownerId, {
          activationId: task.activationId,
          issuedAt,
          items,
          signature: toBase64(signature),
        });
      } finally {
        wipe(key.secretKey);
      }
    });
  }
  /**
   * Asks for new shares and returns the error that tells the person what came of it. A
   * failure of the report is not a failure of the connection only: the capsule did not open.
   */
  private async reportShares(
    id: string,
    sealedShares: string[],
    noneOpens: boolean,
  ): Promise<Error> {
    try {
      const { outcome } = await this.api.reportInvalidShares(id, [
        ...new Set(sealedShares),
      ]);
      if (outcome === "REQUESTED")
        return new CapsuleNotOpened("SHARES_REQUESTED");
      if (outcome === "NOT_ENOUGH_PERSONS")
        return new CapsuleNotOpened("NOT_ENOUGH_PERSONS");
    } catch (error) {
      if (error instanceof MiniError) return error;
      if (error instanceof ApiError) {
        if ([401, 403, 404].includes(error.status)) return error;
        if (error.status === 429)
          return new CapsuleNotOpened("REPORT_TOO_SOON");
        // Usual reason: the capsule was handed over for the key before a replacement.
        if (error.code === "KEY_NOT_VERIFIED")
          return new CapsuleNotOpened(
            noneOpens ? "SHARES_FOR_OTHER_KEY" : "KEY_NOT_VERIFIED",
          );
        if (["SHARES_CHANGED", "REPORT_LIMIT"].includes(error.code))
          return new CapsuleNotOpened(error.code);
      }
    }
    return new CapsuleNotOpened("REPORT_UNKNOWN");
  }
  async open(
    id: string,
  ): Promise<{ title: string; bundle: CapsuleBundle; invalidShares: number }> {
    const identity = await this.identity(await this.api.me());
    const shares: Uint8Array[] = [];
    const unopened: string[] = [];
    let rebuilt: Uint8Array | undefined;
    try {
      const meta = await this.api.request<S["RecipientCapsuleKeys"]>(
        "/capsules/" + encodeURIComponent(id),
      );
      if (
        meta.id !== id ||
        meta.keyVersion < 1 ||
        meta.sealedShares.length < 1 ||
        meta.sealedShares.length > 5
      )
        throw new MiniError("INVALID_CAPSULE");
      for (const sealed of meta.sealedShares) {
        let share: Uint8Array | undefined;
        try {
          share = await openSealed(identity, fromBase64(sealed));
          decodeShare(share);
          shares.push(share);
        } catch {
          if (share) wipe(share);
          unopened.push(sealed);
        }
      }
      // Shares of one split have the same header. A false share with another header must not
      // keep the good ones from being tried.
      const splits = new Map<string, Uint8Array[]>();
      for (const share of shares) {
        const { scheme, k, n } = decodeShare(share);
        const split = [scheme, k, n].join();
        splits.set(split, [...(splits.get(split) ?? []), share]);
      }
      const opensTitle = async (candidate: Uint8Array) => {
        try {
          await decryptField(
            candidate,
            id,
            "title",
            fromBase64(meta.encryptedTitle),
          );
          return true;
        } catch (error) {
          // For example a newer format: then the shares may be good.
          if (error instanceof DecryptionError) return false;
          throw error;
        }
      };
      let good = 0;
      for (const split of splits.values())
        try {
          const result = await reconstructKey(split, opensTitle);
          rebuilt = result.key;
          good = split.length - result.invalid.length;
          break;
        } catch (error) {
          if (
            !(error instanceof ReconstructionError) &&
            !(error instanceof SharingError)
          )
            throw error;
        }
      if (!rebuilt) {
        // Too few shares open: the others are the bad ones. Otherwise nobody can tell.
        const tooFew =
          splits.size === 1 && shares.length < decodeShare(shares[0]).k;
        throw await this.reportShares(
          id,
          tooFew && unopened.length ? unopened : meta.sealedShares,
          !shares.length,
        );
      }
      const content = await this.api.raw(
        "/capsules/" + encodeURIComponent(id) + "/content",
      );
      if (content.headers.get("X-DL-Key-Version") !== String(meta.keyVersion))
        throw new MiniError("VERSION_CHANGED");
      const bytes = new Uint8Array(await content.arrayBuffer());
      const title = new TextDecoder("utf-8", { fatal: true }).decode(
        await decryptField(
          rebuilt,
          id,
          "title",
          fromBase64(meta.encryptedTitle),
        ),
      );
      const bundle = await decryptContent(rebuilt, id, bytes);
      try {
        this.api.assertActive();
      } catch (error) {
        bundle.files.forEach((f) => wipe(f.data));
        throw error;
      }
      return {
        title,
        bundle,
        invalidShares: meta.sealedShares.length - good,
      };
    } finally {
      wipe(identity.secretKey);
      shares.forEach(wipe);
      if (rebuilt) wipe(rebuilt);
    }
  }
}
/** Whether this phone makes a good signature with a fresh key: then a bad one is due to the stored key. */
async function canSign(challenge: Uint8Array) {
  const probe = await generateIdentity();
  try {
    return await verifyKeyCheck(
      probe.publicKey,
      challenge,
      await signKeyCheck(probe, challenge),
    );
  } finally {
    wipe(probe.secretKey);
  }
}
export function miniMessage(error: unknown): string {
  if (error instanceof Error) {
    if (error.message === "STORAGE_UNAVAILABLE")
      return "Хранилище ключей недоступно. Закройте Mini App и откройте его снова через бота. Новый ключ не создавайте.";
    if (error.message === "STORAGE_TIMEOUT")
      return "Хранилище ключей не ответило вовремя. Действие могло не выполниться. Откройте приложение заново и обновите состояние.";
    if (error.name === "TimeoutError" || error.name === "AbortError")
      return "Ответ сервера не получен вовремя. Обновите экран, чтобы узнать результат. Запрос записи не повторяется автоматически.";
  }
  if (error instanceof ApiError) {
    if (error.status === 401)
      return "Вход устарел. Закройте приложение и откройте его из бота.";
    if (error.code === "PHONE_NOT_VERIFIED")
      return "Сначала отправьте боту свой контакт кнопкой в сообщении.";
    const specific: Record<string, string> = {
      NO_KEY: "Ключ ещё не зарегистрирован или отмечен как потерянный.",
      KEY_MISMATCH:
        "Ключ устройства отличается от зарегистрированного. Действие остановлено.",
      KEY_NOT_LOST: "Замена доступна только после сообщения о потере ключа.",
      KEY_LOST:
        "Ключ отмечен как потерянный. Нужна замена и повторная сверка с владельцем.",
      STALE_ACTIVATION: "Эпизод активации изменился. Обновите экран.",
      WAITING_PERIOD:
        "Период ожидания уже начался. Отозвать подтверждение нельзя.",
      NOT_AWAITING_CONFIRMATION:
        "Сейчас подтверждать или отзывать нечего: состояние передачи изменилось.",
      NOT_ARMED:
        "Сообщить о событии сейчас нельзя: владелец ещё не запустил проверки или они остановлены. Свяжитесь с ним или с другими близкими.",
      REKEY_REQUIRED:
        "Сообщить о событии сейчас нельзя: владелец недавно отменил передачу и ещё не обновил ключи капсул.",
      CANNOT_CONFIRM:
        "Сообщить о событии сейчас нельзя: владелец не сверил ваш ключ или у вас нет долей всех капсул для нынешнего ключа. Сообщить может другое доверенное лицо.",
      RELEASED: "Период ожидания закончился, капсулы уже переданы получателям.",
      ISSUED_AT_OUT_OF_RANGE:
        "Проверьте дату и время телефона, затем повторите.",
      KEY_CHECK_FAILED:
        "Ключ на этом телефоне не прошёл проверку: он не подходит к зарегистрированному.",
      ITEMS_MISMATCH:
        "Данные изменились. Обновите экран перед повторной попыткой.",
    };
    if (specific[error.code]) return specific[error.code];
    if (error.status === 403) return "Действие недоступно для вашего аккаунта.";
    if (error.status === 404)
      return "Сервер не нашёл этих данных, или они вам больше недоступны. Обновите экран.";
    if (error.status === 409)
      return "Данные изменились. Обновите экран перед повторной попыткой.";
    if (error.status === 410)
      return "Ссылка или запрос уже использованы либо срок действия истёк.";
    if (error.status === 429) return "Слишком много попыток. Попробуйте позже.";
  }
  if (error instanceof MiniError)
    return (
      (
        {
          OPEN_IN_TELEGRAM: "Откройте приложение из бота Telegram.",
          INVITATION_DAMAGED:
            "Ссылка приглашения повреждена. Откройте её в боте ещё раз или попросите владельца отправить новую.",
          SESSION_EXPIRED:
            "Вход устарел. Закройте приложение и откройте его из бота.",
          EMPTY_TASK:
            "Нет доступных пар для подтверждения. Обновите экран или свяжитесь с владельцем.",
          ENOUGH_CONFIRMATIONS:
            "Событие уже подтвердили другие доверенные лица. Идёт период ожидания, от вас ничего не требуется.",
          NO_SHARES:
            "Подтвердить событие в этот раз не получится. Возможные причины: ни у одного получателя нет сверенного ключа, у вас нет долей для нынешнего ключа или вы больше не доверенное лицо этого владельца. Ваш ключ может быть в порядке: если он на этом устройстве, не сообщайте о его потере.",
          NO_SHARES_TO_WITHDRAW:
            "Отозвать подтверждение здесь не получится. Возможные причины: ни у одного получателя нет сверенного ключа, у вас нет долей для нынешнего ключа или вы больше не доверенное лицо этого владельца. Ваш ключ может быть в порядке: если он на этом устройстве, не сообщайте о его потере. Если владелец на связи, попросите его отменить передачу в кабинете.",
          SHARES_FOR_OTHER_KEY:
            "Эту капсулу нельзя открыть вашим нынешним ключом. Так бывает, если её передали для прежнего ключа, а потом ключ заменили. Новый ключ к ней не подходит.",
          SHARES_REQUESTED:
            "Капсула не открылась: части ключа не подошли. Мы попросили доверенных лиц передать новые. Ответят ли они, заранее неизвестно. Когда придёт новая часть, бот напишет вам. Тогда откройте капсулу ещё раз.",
          NOT_ENOUGH_PERSONS:
            "Капсула не открылась: части ключа не подошли. Попросить новые не у кого: доверенных лиц, которые могут их передать, осталось слишком мало. Открыть эту капсулу нельзя.",
          REPORT_TOO_SOON:
            "Капсула не открылась: части ключа не подошли. Сейчас новый запрос отправить нельзя: новые части можно просить раз в сутки. Если их уже попросили, бот напишет, когда придёт новая.",
          SHARES_CHANGED:
            "Пока капсула открывалась, пришла новая часть ключа. Откройте капсулу ещё раз.",
          KEY_NOT_VERIFIED:
            "Капсула не открылась: части ключа не подошли. Попросить новые нельзя, потому что ваш нынешний ключ не сверен с владельцем.",
          REPORT_LIMIT:
            "Капсула не открылась: части ключа не подошли. Новые части уже просили пять раз за последние 30 дней. Попробуйте позже. Если кто-то ещё ответит, бот напишет вам.",
          REPORT_UNKNOWN:
            "Капсула не открылась: части ключа не подошли. Мы не знаем, дошла ли просьба о новых частях: сервер не подтвердил её. Попробуйте открыть капсулу позже.",
          REQUEST_CLOSED:
            "Передать часть ключа сейчас нельзя: её больше не просят или ключи изменились. Обновите экран.",
          RECIPIENT_NOT_APPROVED:
            "Ничего не отправлено. Сервер назвал получателя или ключ, которых владелец для этой капсулы не подтверждал. Так может выглядеть попытка прочитать чужие данные. Не повторяйте это действие. Свяжитесь с владельцем или его близкими другим способом.",
          SHARE_OUTDATED:
            "Ничего не отправлено. Ваша часть ключа сделана раньше, чем в неё стали записывать получателей, и проверить их нельзя. Новую часть кабинет сделает, когда владелец в него войдёт.",
          TASK_CHANGED:
            "Состояние передачи изменилось, ничего не отправлено. Обновите экран.",
          KEY_NOT_LOST:
            "Замена доступна только после сообщения о потере ключа.",
          KEY_MISSING:
            "На устройстве нет ключа. Не создавайте новый без восстановления доступа.",
          KEY_CORRUPT: "Сохранённый ключ повреждён. Действие остановлено.",
          KEY_RESTORE_REQUIRED:
            "Telegram сообщает, что ключ можно восстановить. Не сообщайте о потере и не создавайте новый ключ. Само приложение восстановить его пока не может. Если прежний телефон у вас, откройте MURA на нём.",
          CRYPTO_UNAVAILABLE:
            "Телефон не смог выполнить шифрование. Это не значит, что ключ потерян. Обновите Telegram и откройте приложение снова.",
          KEY_MISMATCH:
            "Ключ устройства отличается от зарегистрированного. Действие остановлено.",
          KEY_LOST:
            "Ключ отмечен как потерянный. Нужна замена и повторная сверка с владельцем.",
          STORAGE_NOT_CONFIRMED:
            "Не удалось подтвердить сохранение ключа. Приглашение не принято.",
          CONSENT_REQUIRED: "Подтвердите согласие на участие.",
          CONTACT_REQUIRED:
            "Сначала отправьте боту свой контакт кнопкой в сообщении.",
          RECIPIENTS_BLOCKED:
            "Не все ключи получателей доступны. Свяжитесь с владельцем.",
          VERSION_CHANGED: "Версия капсулы изменилась. Откройте её заново.",
          CHALLENGE_EXPIRED: "Запрос проверки истёк. Запустите проверку снова.",
        } as Record<string, string>
      )[error.message] ?? "Не удалось выполнить действие."
    );
  if (error instanceof UnsupportedVersionError)
    return "Эти данные записаны в более новом формате. Закройте приложение и откройте его снова через бота.";
  if (error instanceof CryptoCoreError)
    return "Не удалось расшифровать данные: они повреждены или частей ключа не хватает. Обновите экран и попробуйте ещё раз.";
  return "Не удалось выполнить действие. Проверьте соединение и обновите экран. Запрос записи не повторяется автоматически.";
}
