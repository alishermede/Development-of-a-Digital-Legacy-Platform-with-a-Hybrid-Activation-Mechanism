import type { components } from "./api.generated";
import {
  ApiError,
  OwnerApi,
  UnlockedOwner,
  fromBase64,
  toBase64,
} from "./owner-api";
import {
  generateCapsuleKey,
  encryptField,
  decryptField,
  encryptContent,
  decryptContent,
  wrapCapsuleKey,
  unwrapCapsuleKey,
  splitAndSeal,
  safetyCode,
  utf8,
  fromUtf8,
  wipe,
  encodeBundle,
  type CapsuleBundle,
} from "../../crypto-core/src/index";

type S = components["schemas"];
export type Person = S["Person"];
export type Settings = S["ActivationSettings"];
export type Activation = S["ActivationState"];
export type CapsuleMeta = S["Capsule"];
export type CapsuleView = CapsuleMeta & { title: string; unreadable?: boolean };
export type Workspace = {
  capsules: CapsuleView[];
  persons: Person[];
  settings: Settings;
  activation: Activation;
};
export type CapsuleDraft = {
  title: string;
  text: string;
  files: File[];
  recipientIds: string[];
  releaseDelayDays: number;
};
export type SaveStage = "encrypting" | "creating" | "uploading" | "committing";

export class CabinetError extends Error {
  constructor(public code: string) {
    super(code);
  }
}
export class IncompleteSave extends Error {
  constructor(
    public capsuleId: string,
    public stage: SaveStage,
    public cause: unknown,
  ) {
    super("INCOMPLETE_SAVE");
  }
}
const personPath = (id: string) => `/persons/${encodeURIComponent(id)}`;
const capsulePath = (id: string) => `/capsules/${encodeURIComponent(id)}`;

/** Keys compared in this unlocked session. Server VERIFIED alone is not a client key pin. */
export class CabinetApi {
  private verified = new Map<string, string>();
  private saving = false;
  constructor(
    public readonly api: OwnerApi,
    private owner: UnlockedOwner,
  ) {}
  isCompared(person: Person) {
    return (
      person.invitation === "ACCEPTED" &&
      person.keyStatus !== "LOST" &&
      !!person.publicKey &&
      this.verified.get(person.id) === person.publicKey
    );
  }
  async codeFor(person: Person) {
    this.owner.assertOpen();
    if (
      !person.publicKey ||
      person.invitation !== "ACCEPTED" ||
      person.keyStatus === "LOST"
    )
      throw new CabinetError("KEY_UNAVAILABLE");
    return safetyCode(fromBase64(person.publicKey));
  }
  async comparePerson(person: Person, codeReadFromOtherDevice: string) {
    const expected = await this.codeFor(person);
    if (
      expected.replace(/\s/g, "") !==
      codeReadFromOtherDevice.replace(/[\s-]/g, "")
    )
      throw new CabinetError("CODE_MISMATCH");
    await this.api.request<void>(
      `${personPath(person.id)}/verify-key`,
      "POST",
      { publicKey: person.publicKey },
      true,
    );
    this.owner.assertOpen();
    this.verified.set(person.id, person.publicKey!);
  }
  async load(): Promise<Workspace> {
    this.owner.assertOpen();
    const [capsules, persons, settings, activation] = await Promise.all([
      this.api.request<CapsuleMeta[]>("/capsules"),
      this.api.request<Person[]>("/persons"),
      this.api.request<Settings>("/activation/settings"),
      this.api.request<Activation>("/activation"),
    ]);
    const views = await Promise.all(
      capsules.map(async (meta) => {
        try {
          return { ...meta, title: await this.title(meta) };
        } catch {
          return {
            ...meta,
            title: "Не удалось открыть название",
            unreadable: true,
          };
        }
      }),
    );
    this.owner.assertOpen();
    return { capsules: views, persons, settings, activation };
  }
  private async usingCapsuleKey<T>(
    meta: CapsuleMeta,
    work: (key: Uint8Array) => Promise<T>,
  ) {
    if (!meta.ownerWrappedKey) throw new CabinetError("KEY_UNAVAILABLE");
    return this.owner.withAccountKey(async (account) => {
      const key = await unwrapCapsuleKey(
        fromBase64(meta.ownerWrappedKey!),
        account,
        meta.id,
      );
      try {
        return await work(key);
      } finally {
        wipe(key);
      }
    });
  }
  title(meta: CapsuleMeta) {
    return this.usingCapsuleKey(meta, async (key) =>
      fromUtf8(
        await decryptField(
          key,
          meta.id,
          "title",
          fromBase64(meta.encryptedTitle),
        ),
      ),
    );
  }
  async open(
    id: string,
  ): Promise<{ meta: CapsuleMeta; bundle: CapsuleBundle }> {
    const meta = await this.api.request<CapsuleMeta>(capsulePath(id));
    if (meta.id !== id || meta.keyVersion < 1)
      throw new CabinetError("CONTENT_NOT_COMMITTED");
    const response = await this.api.raw(
      `${capsulePath(id)}/content`,
      "GET",
      undefined,
      false,
      { Accept: "application/octet-stream" },
    );
    if (response.headers.get("X-DL-Key-Version") !== String(meta.keyVersion))
      throw new CabinetError("VERSION_CHANGED");
    const bytes = new Uint8Array(await response.arrayBuffer());
    const bundle = await this.usingCapsuleKey(meta, (key) =>
      decryptContent(key, id, bytes),
    );
    this.owner.assertOpen();
    return { meta, bundle };
  }
  async create(
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void = () => {},
  ): Promise<string> {
    if (this.saving) throw new CabinetError("SAVE_IN_PROGRESS");
    this.saving = true;
    let stage: SaveStage = "encrypting";
    let created = false;
    const id = crypto.randomUUID();
    const key = generateCapsuleKey();
    const fileBytes: Uint8Array[] = [];
    try {
      this.owner.assertOpen();
      if (
        !draft.title.trim() ||
        draft.title.trim().length > 80 ||
        !Number.isInteger(draft.releaseDelayDays) ||
        draft.releaseDelayDays < 0 ||
        draft.releaseDelayDays > 365
      )
        throw new CabinetError("INVALID_DRAFT");
      if (draft.files.reduce((sum, f) => sum + f.size, 0) > 50_000_000)
        throw new CabinetError("CAPSULE_TOO_LARGE");
      const [persons, settings] = await Promise.all([
        this.api.request<Person[]>("/persons"),
        this.api.request<Settings>("/activation/settings"),
      ]);
      const select = (ids: string[], role: S["Role"]) => {
        if (!ids.length || new Set(ids).size !== ids.length)
          throw new CabinetError("INVALID_PEOPLE");
        return ids.map((id) => {
          const p = persons.find((p) => p.id === id);
          if (
            !p ||
            !p.roles.includes(role) ||
            p.invitation !== "ACCEPTED" ||
            p.keyStatus !== "VERIFIED" ||
            !this.isCompared(p)
          )
            throw new CabinetError("KEY_NOT_COMPARED");
          return p;
        });
      };
      if (
        !draft.recipientIds.length ||
        new Set(draft.recipientIds).size !== draft.recipientIds.length ||
        draft.recipientIds.some(
          (id) =>
            !persons.some((p) => p.id === id && p.roles.includes("RECIPIENT")),
        )
      )
        throw new CabinetError("INVALID_PEOPLE");
      const trusteeIds = persons
        .filter(
          (p) =>
            p.roles.includes("TRUSTED_PERSON") &&
            p.invitation === "ACCEPTED" &&
            p.keyStatus === "VERIFIED" &&
            p.publicKey,
        )
        .map((p) => p.id);
      const trustees = select(trusteeIds, "TRUSTED_PERSON");
      if (trustees.length > 5 || settings.k < 1 || settings.k > trustees.length)
        throw new CabinetError("NOT_ENOUGH_TRUSTED_PERSONS");
      progress(stage);
      const files = [];
      for (const file of draft.files) {
        const data = new Uint8Array(await file.arrayBuffer());
        fileBytes.push(data);
        files.push({
          name: file.name,
          type: file.type || "application/octet-stream",
          data,
        });
      }
      const bundle = { text: draft.text, files };
      // Check the total container, including manifest, before sending any metadata.
      const preflight = encodeBundle(bundle);
      wipe(preflight);
      const encryptedTitle = toBase64(
        await encryptField(key, id, "title", utf8(draft.title.trim())),
      );
      const ownerWrappedKey = await this.owner.withAccountKey(async (account) =>
        toBase64(await wrapCapsuleKey(key, account, id)),
      );
      const content = await encryptContent(key, id, bundle);
      const shares = await splitAndSeal(
        key,
        settings.k,
        trustees.map((p) => fromBase64(p.publicKey!)),
      );
      this.owner.assertOpen();
      stage = "creating";
      progress(stage);
      await this.api.request<CapsuleMeta>(
        "/capsules",
        "POST",
        {
          id,
          encryptedTitle,
          ownerWrappedKey,
          recipientIds: draft.recipientIds,
          releaseDelayDays: draft.releaseDelayDays,
        } satisfies S["CapsuleCreate"],
        true,
      );
      created = true;
      this.owner.assertOpen();
      stage = "uploading";
      progress(stage);
      const response = await this.api.raw(
        `${capsulePath(id)}/content`,
        "PUT",
        new Blob([content]),
        true,
        { "Content-Type": "application/octet-stream", "X-DL-Key-Version": "1" },
      );
      const pending = (await response.json()) as S["PendingUpload"];
      if (
        pending.keyVersion !== 1 ||
        !pending.uploadId ||
        pending.sizeBytes !== content.length
      )
        throw new CabinetError("INVALID_PENDING_UPLOAD");
      this.owner.assertOpen();
      stage = "committing";
      progress(stage);
      await this.api.request<void>(
        `${capsulePath(id)}/shares`,
        "PUT",
        {
          keyVersion: 1,
          uploadId: pending.uploadId,
          k: settings.k,
          n: trustees.length,
          scheme: settings.k === 1 ? "copy" : "shamir",
          encryptedTitle,
          ownerWrappedKey,
          shares: shares.map((s, index) => ({
            trustedPersonId: trustees[index].id,
            sealedShare: toBase64(s.sealedShare),
          })),
        } satisfies S["ShareSet"],
        true,
      );
      this.owner.assertOpen();
      return id;
    } catch (error) {
      // A network failure can be ambiguous even before the POST response arrived. Never retry writes automatically.
      if (created || stage !== "encrypting")
        throw new IncompleteSave(id, stage, error);
      throw error;
    } finally {
      this.saving = false;
      wipe(key);
      fileBytes.forEach(wipe);
    }
  }
  invite(input: S["PersonCreate"]) {
    this.owner.assertOpen();
    return this.api.request<S["InvitationCreated"]>(
      "/persons",
      "POST",
      input,
      true,
    );
  }
  updateSettings(value: Settings) {
    this.owner.assertOpen();
    return this.api.request<S["ActivationSettingsResult"]>(
      "/activation/settings",
      "PUT",
      value,
      true,
    );
  }
  checkIn() {
    this.owner.assertOpen();
    return this.api.request<Activation>(
      "/activation/check-in",
      "POST",
      undefined,
      true,
    );
  }
  remove(id: string) {
    this.owner.assertOpen();
    return this.api.request<void>(capsulePath(id), "DELETE", undefined, true);
  }
}

export function cabinetMessage(error: unknown): string {
  if (error instanceof IncompleteSave)
    return "Сохранение не подтверждено. Обновите список и проверьте черновик, прежде чем повторять.";
  if (error instanceof ApiError) {
    if (error.status === 401) return "Сессия закончилась. Войдите снова.";
    if (error.status === 409) {
      const conflicts: Record<string, string> = {
        NAME_REQUIRED:
          "Сначала сохраните своё имя в настройках аккаунта. Оно будет указано в приглашении.",
        PERSON_EXISTS:
          "Человек с таким номером уже добавлен. Проверьте список близких людей.",
        LIMIT_REACHED:
          "Достигнут лимит для этого действия. Проверьте число капсул, людей и приглашений.",
        KEY_CHANGED:
          "Ключ человека изменился. Обновите данные и заново сверьте код безопасности.",
        ACTIVATION_IN_PROGRESS:
          "Сейчас идёт передача. Изменения станут доступны после её завершения или отмены.",
      };
      return (
        conflicts[error.code] ??
        "Данные изменились. Обновите страницу раздела и повторите действие."
      );
    }
    if (error.status === 413) return "Размер капсулы превышает 50 МБ.";
    if (error.status === 429)
      return "Слишком много запросов. Попробуйте позже.";
    if (error.status === 422) return "Проверьте заполненные поля.";
  }
  if (error instanceof CabinetError)
    return (
      (
        {
          KEY_NOT_COMPARED:
            "Сначала сверьте коды безопасности выбранных людей.",
          CODE_MISMATCH: "Коды не совпадают. Не подтверждайте этот ключ.",
          KEY_UNAVAILABLE: "Ключ недоступен. Дождитесь принятия приглашения.",
          VERSION_CHANGED: "Капсула обновилась. Закройте её и откройте снова.",
          CONTENT_NOT_COMMITTED: "Сохранение этой капсулы ещё не завершено.",
          NOT_ENOUGH_TRUSTED_PERSONS:
            "Недостаточно выбранных доверенных лиц для этого порога.",
          INVALID_DRAFT: "Проверьте название и задержку капсулы.",
          CAPSULE_TOO_LARGE: "Общий размер капсулы не должен превышать 50 МБ.",
        } as Record<string, string>
      )[error.code] ||
      "Не удалось выполнить действие. Обновите данные и попробуйте снова."
    );
  return "Не удалось выполнить действие. Проверьте подключение и попробуйте снова.";
}
