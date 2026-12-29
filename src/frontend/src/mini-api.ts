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
  openSealed,
  sealTo,
  signConfirmation,
  reconstructKey,
  decodeShare,
  decryptField,
  decryptContent,
  CryptoCoreError,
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
      stage = "IDENTITY";
      const identity = await identityFromSecretKey(secret);
      stage = "MATCH";
      if (!constantTimeEqual(identity.publicKey, fromBase64(record.publicKey)))
        throw Error();
      return identity;
    } catch {
      if (secret) wipe(secret);
      throw new MiniError(
        "KEY_CORRUPT",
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
  /** Uploads only a separately encrypted selected file; initData stays in the request header. */
  async exportFile(ciphertext: Uint8Array, signal?: AbortSignal): Promise<import("./file-export").ExportTicket> {
    this.assertActive();
    if (!this.initData) throw new MiniError("OPEN_IN_TELEGRAM");
    const response = await this.transport("/api/v1/mini/file-exports", {
      method: "POST", credentials: "omit", cache: "no-store", redirect: "error",
      signal: signal ? (typeof AbortSignal.any === "function"
        ? AbortSignal.any([signal, AbortSignal.timeout(300000)]) : signal) : AbortSignal.timeout(300000),
      headers: { "X-Telegram-Init-Data": this.initData, "Content-Type": "application/octet-stream" },
      body: new Blob([ciphertext]),
    });
    if (!response.ok) {
      if (response.status === 401) { this.expired = true; this.onExpired?.(); }
      throw new ApiError(response.status, "EXPORT_FAILED");
    }
    this.assertActive();
    return response.json();
  }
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
/** What a sealed box adds to its content; something shorter is damaged for every key. */
const SEALED_BOX_BYTES = 48;
export class MiniClient {
  private busy = false;
  constructor(
    public api: MiniApi,
    private keys: MiniKeyStore,
  ) {}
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
    const pending = this.keys.pending();
    const candidate = await pending.read();
    try {
      if (
        !candidate ||
        me.keyStatus === "LOST" ||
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
  async reportLost() {
    return this.serial(async () => {
      await this.api.request<void>("/key/lost", "POST");
    });
  }
  async replaceLostKey() {
    return this.serial(async () => {
      const me = await this.api.me();
      const pending = this.keys.pending();
      let candidate = await pending.read();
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
    return this.serial(async () => {
      const key = await this.identity(await this.api.me());
      try {
        const challenge =
          await this.api.request<S["KeyCheckChallenge"]>("/key-check");
        const bytes = fromBase64(challenge.challenge);
        if (
          bytes.length !== 32 ||
          !Number.isFinite(Date.parse(challenge.expiresAt))
        )
          throw new MiniError("CHALLENGE_EXPIRED");
        await this.api.request<void>("/key-check", "POST", {
          challenge: challenge.challenge,
          signature: toBase64(await signKeyCheck(key, bytes)),
        } satisfies S["KeyCheckResponse"]);
      } finally {
        wipe(key.secretKey);
      }
    });
  }
  /** Re-fetches the task on explicit confirmation; writes are never automatically retried. */
  async confirm(ownerId: string) {
    return this.serial(async () => {
      const key = await this.identity(await this.api.me());
      try {
        const task = await this.api.task(ownerId);
        if (task.ownerId !== ownerId) throw new MiniError("INVALID_TASK");
        if (!task.capsules.length) throw new MiniError("EMPTY_TASK");
        const items: S["Confirmation"]["items"] = [];
        const seen = new Set<string>();
        for (const capsule of task.capsules) {
          if (capsule.keyVersion < 1 || !capsule.recipients.length)
            throw new MiniError("INVALID_TASK");
          const share = await openSealed(key, fromBase64(capsule.sealedShare));
          try {
            for (const recipient of capsule.recipients) {
              const pair = capsule.capsuleId + ":" + recipient.recipientId;
              if (seen.has(pair)) throw new MiniError("INVALID_TASK");
              seen.add(pair);
              items.push({
                capsuleId: capsule.capsuleId,
                keyVersion: capsule.keyVersion,
                recipientId: recipient.recipientId,
                sealedShare: toBase64(
                  await sealTo(fromBase64(recipient.publicKey), share),
                ),
              });
            }
          } finally {
            wipe(share);
          }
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
  async open(
    id: string,
  ): Promise<{ title: string; bundle: CapsuleBundle; invalidShares: number }> {
    const identity = await this.identity(await this.api.me());
    const shares: Uint8Array[] = [];
    let unopened = 0;
    let wrongKey = 0;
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
          const box = fromBase64(sealed);
          try {
            share = await openSealed(identity, box);
          } catch (error) {
            if (box.length > SEALED_BOX_BYTES) wrongKey++;
            throw error;
          }
          decodeShare(share);
          shares.push(share);
        } catch {
          if (share) wipe(share);
          unopened++;
        }
      }
      // One damaged share leaves others that open; a replaced key opens none of them.
      if (wrongKey === meta.sealedShares.length)
        throw new MiniError("SHARES_FOR_OTHER_KEY");
      const content = await this.api.raw(
        "/capsules/" + encodeURIComponent(id) + "/content",
      );
      if (content.headers.get("X-DL-Key-Version") !== String(meta.keyVersion))
        throw new MiniError("VERSION_CHANGED");
      const bytes = new Uint8Array(await content.arrayBuffer());
      const result = await reconstructKey(shares, async (candidate) => {
        try {
          await decryptField(
            candidate,
            id,
            "title",
            fromBase64(meta.encryptedTitle),
          );
          return true;
        } catch {
          return false;
        }
      });
      rebuilt = result.key;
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
      return { title, bundle, invalidShares: unopened + result.invalid.length };
    } finally {
      wipe(identity.secretKey);
      shares.forEach(wipe);
      if (rebuilt) wipe(rebuilt);
    }
  }
}
export function miniMessage(error: unknown): string {
  if (error instanceof Error) {
    if (error.message === "STORAGE_UNAVAILABLE")
      return "Хранилище ключей недоступно. Закройте Mini App и откройте его снова через бота. Новый ключ не создавайте.";
    if (error.message === "STORAGE_TIMEOUT")
      return "Хранилище ключей не ответило вовремя. Приглашение могло остаться непринятым. Откройте приложение заново и обновите состояние.";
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
        "Проверьте дату и время телефона, затем повторите подтверждение.",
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
          KEY_NOT_LOST:
            "Замена доступна только после сообщения о потере ключа.",
          KEY_MISSING:
            "На устройстве нет ключа. Не создавайте новый без восстановления доступа.",
          KEY_CORRUPT: "Сохранённый ключ повреждён. Действие остановлено.",
          KEY_RESTORE_REQUIRED:
            "Telegram сообщает, что ключ можно восстановить. Создание нового ключа остановлено.",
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
  if (error instanceof CryptoCoreError)
    return "Не удалось расшифровать данные: они повреждены или частей ключа не хватает. Обновите экран и попробуйте ещё раз.";
  return "Не удалось выполнить действие. Проверьте соединение и обновите экран. Запрос записи не повторяется автоматически.";
}
