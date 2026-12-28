import type { components } from "./api.generated";
import {
  ApiError,
  OwnerApi,
  UnlockedOwner,
  fromBase64,
  isResultUnknown,
  toBase64,
} from "./owner-api";
import {
  generateCapsuleKey,
  encryptField,
  decryptField,
  decodeBundle,
  CryptoCoreError,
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

import { distinctName } from "./capsule-form";
import {
  editedSettings,
  mergeSettings,
  openSettings,
  type SettingsEdit,
} from "./settings-merge";
import { SplitMemory, type Holder, type Split } from "./split-memory";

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
  /** splitToken() of the persons and the k that the form showed. */
  split?: string;
};
export type SaveStage =
  | "encrypting"
  | "creating"
  | "uploading"
  | "committing"
  /** PATCH: the recipients and the delay of a saved capsule. */
  | "updating";

export class CabinetError extends Error {
  constructor(public code: string) {
    super(code);
  }
}
/** Fields that the owner edited have other new values on the server; nothing was saved. */
export class SettingsChanged extends CabinetError {
  constructor(
    public now: Settings,
    public conflicts: (keyof Settings)[],
  ) {
    super("SETTINGS_CHANGED");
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
export const capsulePath = (id: string) =>
  `/capsules/${encodeURIComponent(id)}`;

/** Keys compared in this unlocked session. Server VERIFIED alone is not a client key pin. */
export class CabinetApi {
  private verified = new Map<string, string>();
  private saving = false;
  private keyUpdateHolds = 0;
  // What the owner did in this session. Such a change needs no second question.
  /** The persons as the server last showed them to the owner. */
  private shown = new Map<string, Person>();
  private shownSettings?: Settings;
  private ownK?: number;
  /** Persons whom the owner made trusted, by the name that the owner saw or typed. */
  private madeTrusted = new Map<string, string>();
  private approvedToken?: string;
  constructor(
    public readonly api: OwnerApi,
    private owner: UnlockedOwner,
    public readonly memory = new SplitMemory(owner.session.ownerId),
  ) {}
  /**
   * Whether the owner agreed to exactly these holders and this k. Both come from the server,
   * so a lower k or an unknown holder is a question to the owner, not a fact.
   */
  isApproved(persons: Person[], k: number) {
    if (this.approvedToken === splitToken(persons, k)) return true;
    const known = this.memory.approved();
    if (!known || (k < known.k && k !== this.ownK)) return false;
    return shareHolders(persons).every(
      (p) =>
        includesHolder(known.holders, p) ||
        (!!p.name && this.madeTrusted.get(p.id) === p.name),
    );
  }
  approveSplit(token: string) {
    this.approvedToken = token;
    this.keepOwnK(JSON.parse(token)[0]);
  }
  /** Shares with this split are stored now. An older approval of another one is over. */
  rememberApproval(split: Split, token: string) {
    this.memory.approve(split);
    if (this.approvedToken !== token) this.approvedToken = undefined;
    this.keepOwnK(split.k);
  }
  /** The owner's choice of k in this session ends as soon as another k is in force. */
  private keepOwnK(k: number) {
    if (this.ownK !== k) this.ownK = undefined;
  }
  /**
   * The server shows another split than the one that the owner chose or approved here: if the
   * old one comes back later, it is a question again.
   */
  private noticeSplit(persons: Person[], k: number) {
    this.keepOwnK(k);
    if (this.approvedToken !== splitToken(persons, k))
      this.approvedToken = undefined;
  }
  /**
   * Whether a new capsule needs the owner's answer about k and the holders first. Without a
   * remembered approval it does when saved capsules exist: then k and the holders were chosen
   * before, and this browser cannot tell whether they are still the same. A new owner has none
   * and sees both in the form. `attempt`: the capsule that the form itself tries to save, with
   * the split of that attempt, which the server may have stored although the answer was lost.
   */
  needsApproval(
    persons: Person[],
    k: number,
    capsules: Pick<CapsuleMeta, "id" | "keyVersion">[],
    attempt?: { capsuleId: string; split?: string },
  ) {
    return (
      !this.isApproved(persons, k) &&
      (!!this.memory.approved() ||
        (!!attempt?.split && attempt.split !== splitToken(persons, k)) ||
        capsules.some((c) => c.keyVersion > 0 && c.id !== attempt?.capsuleId))
    );
  }
  /** After a removal; a refused request has changed nothing. */
  private async withoutShares<T>(id: string, change: () => Promise<T>) {
    const forget = () => {
      this.madeTrusted.delete(id);
      this.approvedToken = undefined;
      this.memory.disapprove(id);
    };
    try {
      const result = await change();
      forget();
      return result;
    } catch (error) {
      if (isResultUnknown(error)) forget();
      throw error;
    }
  }
  /**
   * Whether new shares of the same key are enough. Only when everyone who ever had a share of
   * this key still has one, and k is not higher: otherwise old shares would open it (FR-CRY-08).
   */
  canResplit(meta: CapsuleMeta, persons: Person[], k: number) {
    const before = this.memory.sharesOf(meta.id, meta);
    if (!before || k > before.k) return false;
    const now = splitOf(persons, k).holders;
    return before.holders.every(([id, key]) =>
      now.some((h) => h[0] === id && h[1] === key),
    );
  }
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
    const chosen = { k: this.ownK, token: this.approvedToken };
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
    this.shown = new Map(persons.map((p) => [p.id, p]));
    this.shownSettings = settings;
    // An answer from before the owner's last decision says nothing about it.
    if (chosen.k === this.ownK && chosen.token === this.approvedToken)
      this.noticeSplit(persons, settings.k);
    return { capsules: views, persons, settings, activation };
  }
  /** A capsule is being created; its requests must not be interleaved with a key update. */
  get isSaving() {
    return this.saving;
  }
  /**
   * An open edit form works with one version of its capsule, so the automatic key update waits
   * until the form is closed. Returns the release.
   */
  holdKeyUpdate() {
    let held = true;
    this.keyUpdateHolds++;
    return () => {
      if (held) this.keyUpdateHolds--;
      held = false;
    };
  }
  get isKeyUpdateHeld() {
    return this.keyUpdateHolds > 0;
  }
  /**
   * The persons who get a share of a capsule key: exactly the trusted persons with VERIFIED
   * keys, as PUT /shares requires. Each key must be the one whose code the owner compared in
   * this session (FR-CRY-17).
   */
  trusteesForShares(persons: Person[], k: number): Person[] {
    const trustees = shareHolders(persons);
    if (!trustees.length) throw new CabinetError("INVALID_PEOPLE");
    if (trustees.some((p) => !this.isCompared(p)))
      throw new CabinetError("KEY_NOT_COMPARED");
    if (trustees.length > 5 || k < 1 || k > trustees.length)
      throw new CabinetError("NOT_ENOUGH_TRUSTED_PERSONS");
    return trustees;
  }
  /**
   * The recipients whom the shares of a capsule name (FR-CRY-19): exactly those with VERIFIED
   * keys, as PUT /shares requires. Trusted persons seal their shares only to these keys, so
   * each must be the one whose code the owner compared in this session, as for the holders.
   */
  recipientsForShares(persons: Person[], ids: string[]): NamedRecipient[] {
    const recipients = namedRecipients(persons, ids);
    if (recipients.some((p) => !this.isCompared(p)))
      throw new CabinetError("KEY_NOT_COMPARED");
    return recipients.map((p) => ({
      recipientId: p.id,
      publicKey: p.publicKey!,
    }));
  }
  /** Runs `work` with the unwrapped capsule key and wipes the key afterwards. */
  async usingCapsuleKey<T>(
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
    { signal, onProgress }: DownloadOptions = {},
  ): Promise<{ meta: CapsuleMeta; bundle: CapsuleBundle }> {
    const meta = await this.api.request<CapsuleMeta>(
      capsulePath(id),
      "GET",
      undefined,
      false,
      { signal },
    );
    if (meta.id !== id || meta.keyVersion < 1)
      throw new CabinetError("CONTENT_NOT_COMMITTED");
    const response = await this.api.raw(
      `${capsulePath(id)}/content`,
      "GET",
      undefined,
      false,
      { Accept: "application/octet-stream" },
      { signal },
    );
    if (response.headers.get("X-DL-Key-Version") !== String(meta.keyVersion))
      throw new CabinetError("VERSION_CHANGED");
    const bytes = await readBody(response, meta.sizeBytes, {
      signal,
      onProgress,
    });
    const container = await this.usingCapsuleKey(meta, (key) =>
      decryptField(key, id, "content", bytes),
    );
    try {
      signal?.throwIfAborted();
      this.owner.assertOpen();
      return { meta, bundle: decodeBundle(container) };
    } finally {
      wipe(container);
    }
  }
  /**
   * After an IncompleteSave the owner may retry with its capsule ID. The capsule of the failed
   * attempt is then reused or replaced under the same ID, so a retry never makes a second one.
   */
  async create(
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void = () => {},
    retry?: { capsuleId: string; split?: string; unchanged: boolean },
  ): Promise<string> {
    if (this.saving) throw new CabinetError("SAVE_IN_PROGRESS");
    this.saving = true;
    let stage: SaveStage = "encrypting";
    let started = false;
    const id = retry?.capsuleId ?? crypto.randomUUID();
    const key = generateCapsuleKey();
    let container: Uint8Array | undefined;
    try {
      this.owner.assertOpen();
      checkDraft(draft);
      const [persons, settings] = await Promise.all([
        this.api.request<Person[]>("/persons"),
        this.api.request<Settings>("/activation/settings"),
      ]);
      if (
        !draft.recipientIds.length ||
        new Set(draft.recipientIds).size !== draft.recipientIds.length ||
        draft.recipientIds.some(
          (id) => !recipientCandidates(persons).some((p) => p.id === id),
        )
      )
        throw new CabinetError("INVALID_PEOPLE");
      const trustees = this.trusteesForShares(persons, settings.k);
      const recipients = this.recipientsForShares(persons, draft.recipientIds);
      // Saving approves the holders and k, so they must be the ones on the screen.
      if (draft.split && draft.split !== splitToken(persons, settings.k))
        throw new CabinetError("SPLIT_CHANGED");
      if (
        !this.isApproved(persons, settings.k) &&
        this.needsApproval(
          persons,
          settings.k,
          await this.api.request<CapsuleMeta[]>("/capsules"),
          retry,
        )
      )
        throw new CabinetError("SPLIT_NOT_APPROVED");
      progress(stage);
      // Also checks the total size, including the manifest, before sending any metadata.
      container = await packContent(draft);
      const encryptedTitle = toBase64(
        await encryptField(key, id, "title", utf8(draft.title.trim())),
      );
      const ownerWrappedKey = await this.owner.withAccountKey(async (account) =>
        toBase64(await wrapCapsuleKey(key, account, id)),
      );
      const content = await encryptField(key, id, "content", container);
      wipe(container);
      const shares = await splitAndSeal(
        key,
        settings.k,
        trustees.map((p) => fromBase64(p.publicKey!)),
        shareScope(id, 1, recipients),
      );
      this.owner.assertOpen();
      stage = "creating";
      progress(stage);
      if (retry) {
        started = true;
        const left = await this.leftover(id);
        // The previous commit had succeeded, only its answer was lost.
        if (left && left.keyVersion > 0 && retry.unchanged) {
          const split = splitOf(trustees, settings.k);
          this.rememberApproval(split, splitToken(trustees, settings.k));
          // A later version may have come from another browser with other holders.
          if (left.keyVersion === 1)
            this.memory.rememberShares(id, split, left);
          return id;
        }
        if (left) await this.remove(id);
        started = false;
      }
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
      started = true;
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
          recipients,
          shares: shares.map((s, index) => ({
            trustedPersonId: trustees[index].id,
            sealedShare: toBase64(s.sealedShare),
          })),
        } satisfies S["ShareSet"],
        true,
      );
      this.owner.assertOpen();
      const split = splitOf(trustees, settings.k);
      this.rememberApproval(split, splitToken(trustees, settings.k));
      // Without an answer the next change of the holders makes a new key, which is always safe.
      await this.api
        .request<CapsuleMeta>(capsulePath(id))
        .then((meta) => this.memory.rememberShares(id, split, meta))
        .catch(() => {});
      this.owner.assertOpen();
      return id;
    } catch (error) {
      // A network failure can be ambiguous even before the POST response arrived. Never retry writes automatically.
      // A refused POST has created nothing.
      const refused = error instanceof ApiError && error.status < 500;
      if (started || (stage !== "encrypting" && !refused))
        throw new IncompleteSave(id, stage, error);
      throw error;
    } finally {
      this.saving = false;
      wipe(key);
      if (container) wipe(container);
    }
  }
  /** What an unfinished save left on the server under this ID. */
  private async leftover(id: string): Promise<CapsuleMeta | undefined> {
    try {
      return await this.api.request<CapsuleMeta>(capsulePath(id));
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) return undefined;
      throw error;
    }
  }
  async invite(input: S["PersonCreate"]) {
    this.owner.assertOpen();
    const created = await this.api.request<S["InvitationCreated"]>(
      "/persons",
      "POST",
      input,
      true,
    );
    // The answer must not turn somebody whom the owner already knows into a trusted person.
    if (
      input.roles.includes("TRUSTED_PERSON") &&
      !this.shown.has(created.personId)
    )
      this.madeTrusted.set(created.personId, input.name);
    return created;
  }
  async updatePerson(id: string, change: S["PersonUpdate"]) {
    this.owner.assertOpen();
    const before = this.shown.get(id);
    const send = () =>
      this.api.request<Person>(personPath(id), "PATCH", change, true);
    if (change.roles && !change.roles.includes("TRUSTED_PERSON"))
      return this.withoutShares(id, send);
    const updated = await send();
    const name = change.name ?? before?.name;
    if (
      name &&
      (this.madeTrusted.has(id) ||
        (change.roles && before && !before.roles.includes("TRUSTED_PERSON")))
    )
      this.madeTrusted.set(id, name);
    return updated;
  }
  deletePerson(id: string) {
    this.owner.assertOpen();
    return this.withoutShares(id, () =>
      this.api.request<void>(personPath(id), "DELETE", undefined, true),
    );
  }
  /** A new single-use link; the previous one stops working (FR-INV-06). */
  resendInvitation(id: string) {
    this.owner.assertOpen();
    return this.api.request<S["InvitationCreated"]>(
      `${personPath(id)}/resend`,
      "POST",
      undefined,
      true,
    );
  }
  readSettings() {
    this.owner.assertOpen();
    return this.api.request<Settings>("/activation/settings");
  }
  /** Saves only what the owner edited, and returns the settings that the server has now. */
  async updateSettings(
    draft: Settings,
    form?: Omit<SettingsEdit, "draft">,
  ): Promise<Settings> {
    this.owner.assertOpen();
    if (!isKnownTimeZone(draft.timeZone))
      throw new CabinetError("UNKNOWN_TIME_ZONE");
    const now = await this.readSettings();
    const { base, typed } = form ?? openSettings(this.shownSettings ?? now);
    const { value, conflicts } = mergeSettings({ base, draft, typed }, now);
    if (conflicts.length) throw new SettingsChanged(now, conflicts);
    // Another setting saved together with the k of the server is not a decision about k.
    const changed = editedSettings(base, draft).includes("k");
    const forget = () => {
      if (!changed) return;
      this.ownK = undefined;
      this.approvedToken = undefined;
      // From now on a lower k is a question, also before shares with the larger one exist.
      const known = this.memory.approved();
      if (known && value.k > known.k)
        this.memory.approve({ ...known, k: value.k });
    };
    try {
      await this.api.request<S["ActivationSettingsResult"]>(
        "/activation/settings",
        "PUT",
        value,
        true,
      );
    } catch (error) {
      if (isResultUnknown(error)) forget();
      throw error;
    }
    forget();
    if (changed) this.ownK = value.k;
    this.shownSettings = value;
    return value;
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

export type DownloadOptions = {
  signal?: AbortSignal;
  /** Received and expected bytes of the ciphertext. */
  onProgress?: (received: number, total: number) => void;
};
async function readBody(
  response: Response,
  size: number | undefined,
  { signal, onProgress }: DownloadOptions,
) {
  if (!onProgress || !response.body || !size)
    return new Uint8Array(await response.arrayBuffer());
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let received = 0;
  for (;;) {
    const { done, value } = await reader.read();
    // Without AbortSignal.any the request does not see the signal.
    if (signal?.aborted) {
      await reader.cancel().catch(() => {});
      signal.throwIfAborted();
    }
    if (done) break;
    chunks.push(value);
    received += value.length;
    onProgress(received, size);
  }
  return new Uint8Array(await new Blob(chunks).arrayBuffer());
}

export function checkDraft(draft: CapsuleDraft) {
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
}
/** The plaintext container of the message and the files; the caller wipes it. */
export async function packContent({ text, files }: CapsuleDraft) {
  const bundle: CapsuleBundle = { text, files: [] };
  try {
    for (const file of files)
      bundle.files.push({
        name: file.name,
        type: file.type || "application/octet-stream",
        data: new Uint8Array(await file.arrayBuffer()),
      });
    return encodeBundle(bundle);
  } catch (error) {
    if (error instanceof CryptoCoreError)
      throw new CabinetError("CAPSULE_TOO_LARGE");
    throw error;
  } finally {
    bundle.files.forEach((f) => wipe(f.data));
  }
}

/** Trusted persons who get a share of every capsule key: accepted, with a VERIFIED key. */
const hasVerifiedKey = (p: Person) =>
  p.invitation === "ACCEPTED" && p.keyStatus === "VERIFIED" && !!p.publicKey;
export function shareHolders(persons: Person[]) {
  return persons.filter(
    (p) => p.roles.includes("TRUSTED_PERSON") && hasVerifiedKey(p),
  );
}
export type NamedRecipient = S["ShareSet"]["recipients"][number];
/** Those of a capsule's recipients whom its shares name. The others get new shares later. */
export function namedRecipients(persons: Person[], ids: string[]) {
  return persons.filter(
    (p) =>
      ids.includes(p.id) && p.roles.includes("RECIPIENT") && hasVerifiedKey(p),
  );
}
/** What splitAndSeal() puts next to every share. */
export const shareScope = (
  capsuleId: string,
  keyVersion: number,
  recipients: NamedRecipient[],
) => ({
  capsuleId,
  keyVersion,
  recipients: recipients.map((r) => ({
    recipientId: r.recipientId,
    publicKey: fromBase64(r.publicKey),
  })),
});
const includesHolder = (holders: Holder[], p: Person) =>
  holders.some(([id, key]) => id === p.id && key === p.publicKey);
export const splitOf = (persons: Person[], k: number): Split => ({
  k,
  holders: shareHolders(persons).map((p) => [p.id, p.publicKey!] as const),
});
/** Names exactly what the owner sees when agreeing: k, the holders, their keys and names. */
export const splitToken = (persons: Person[], k: number) =>
  JSON.stringify([
    k,
    ...shareHolders(persons).map((p) => [p.id, p.publicKey, p.name ?? ""]),
  ]);
/** "2 из 3: Имя, Имя, Имя" */
export const splitText = (k: number, names: string[]) =>
  `${k} из ${names.length}: ${names.join(", ")}`;
export const holderNames = (persons: Person[]) =>
  shareHolders(persons).map((p) => p.name || "без имени");
/** Persons who can become recipients: a declined or expired invitation gives nobody a key. */
export function recipientCandidates(persons: Person[]) {
  return persons.filter(
    (p) =>
      p.roles.includes("RECIPIENT") &&
      (p.invitation === "ACCEPTED" || p.invitation === "SENT"),
  );
}
const listNames = (persons: Person[]) =>
  persons.map((p) => p.name || "без имени").join(", ");

/**
 * Why "Save capsule" is unavailable, with what to do, in the order the owner fixes it.
 * Mirrors CabinetApi.create: the content is committed only together with the key shares
 * (PUT /shares), so a capsule needs k share holders whose codes were compared in this session.
 */
export function capsuleSaveBlockers(
  persons: Person[],
  k: number,
  recipientIds: string[],
  isCompared: (p: Person) => boolean,
): string[] {
  const blockers: string[] = [];
  if (!recipientCandidates(persons).length)
    blockers.push(
      "Добавьте получателя в разделе «Близкие люди»: капсулу получат только выбранные получатели.",
    );
  else if (!recipientIds.length) blockers.push(CHOOSE_RECIPIENT);
  return [...blockers, ...shareBlockers(persons, k, isCompared, recipientIds)];
}
export const CHOOSE_RECIPIENT = "Выберите хотя бы одного получателя.";

/** Why no capsule key can be split now, so neither a new capsule nor a new version is possible. */
export function shareBlockers(
  persons: Person[],
  k: number,
  isCompared: (p: Person) => boolean,
  recipientIds: string[],
): string[] {
  const blockers: string[] = [];
  const holders = shareHolders(persons);
  if (holders.length < k) {
    blockers.push(
      `Ключ капсулы делится между доверенными лицами, поэтому сохранить её можно, когда не меньше ${k} доверенных лиц приняли приглашение и вы сверили их коды безопасности. Сейчас таких: ${holders.length}.`,
    );
    const trusted = persons.filter((p) => p.roles.includes("TRUSTED_PERSON"));
    const waiting = trusted.filter((p) => p.invitation === "SENT");
    const unverified = trusted.filter(
      (p) =>
        p.invitation === "ACCEPTED" &&
        p.keyStatus !== "VERIFIED" &&
        p.keyStatus !== "LOST",
    );
    const lost = trusted.filter(
      (p) => p.invitation === "ACCEPTED" && p.keyStatus === "LOST",
    );
    // Declined and expired invitations will not become share holders.
    if (holders.length + waiting.length + unverified.length + lost.length < k)
      blockers.push(
        "Пригласите доверенных лиц в разделе «Близкие люди» или уменьшите число подтверждений в настройках.",
      );
    if (waiting.length)
      blockers.push(
        `Ждут принятия приглашения: ${listNames(waiting)}. Человек принимает его в Telegram.`,
      );
    if (unverified.length)
      blockers.push(
        `Сверьте код безопасности в разделе «Близкие люди»: ${listNames(unverified)}.`,
      );
    if (lost.length)
      blockers.push(
        `Ключ потерян: ${listNames(lost)}. Дождитесь нового ключа и сверьте его код.`,
      );
  }
  const notCompared = holders.filter((p) => !isCompared(p));
  if (notCompared.length)
    blockers.push(
      `Сверьте коды безопасности ещё раз в этом входе: ${listNames(notCompared)}. Доли получат все доверенные лица со сверенными ключами, а сверка хранится только до выхода из кабинета.`,
    );
  const recipients = namedRecipients(persons, recipientIds).filter(
    (p) => !isCompared(p) && !notCompared.includes(p),
  );
  if (recipients.length)
    blockers.push(
      `Сверьте коды безопасности получателей ещё раз в этом входе: ${listNames(recipients)}. Доверенные лица смогут передать капсулу только на сверенные вами ключи.`,
    );
  return blockers;
}

const readinessTexts: Record<string, string> = {
  REKEY_REQUIRED: "Нужны новые ключи капсул, кабинет обновит их сам",
  UPLOAD_PENDING:
    "Есть незавершённая загрузка. В сохранённой капсуле кабинет заменит её сам, остальные сервер удалит через 24 часа после загрузки",
  NO_CAPSULES: "Добавьте капсулу",
  SHARES_MISSING:
    "Сохранение капсулы не завершено. Удалите её и создайте заново",
  SHARES_OUTDATED: "Нужны новые доли ключа, кабинет обновит их сам",
  NOT_ENOUGH_TRUSTED_PERSONS:
    "Доверенных лиц, которые могут подтвердить передачу, меньше, чем нужно подтверждений. Считаются те, чей код сверен и у кого есть доли всех капсул",
  INVITATION_NOT_ACCEPTED: "Приглашение ещё не принято",
  KEY_NOT_VERIFIED: "Сверьте код безопасности",
  KEY_LOST: "Ключ потерян, дождитесь нового и сверьте его код",
  CHANNEL_NOT_LINKED: "Привяжите выбранный канал связи",
};
export type ReadinessIssue = S["ReadinessIssue"];
/** One readiness condition as the owner reads it; used by the dashboard and by a refused arm. */
export function readinessText(
  issue: Pick<ReadinessIssue, "code" | "channel" | "personId">,
  persons: Person[] = [],
) {
  const person = persons.find((p) => p.id === issue.personId);
  if (issue.code === "KEY_LOST" && person)
    return `Ключ потерян: ${distinctName(person, persons)}. Дождитесь нового ключа и сверьте его код`;
  return (
    (readinessTexts[issue.code] ?? "Обновите настройки передачи") +
    (person ? `: ${distinctName(person, persons)}` : "") +
    (issue.channel ? ` (${issue.channel === "SMS" ? "SMS" : "Telegram"})` : "")
  );
}

/** Where the error happened; it decides what a generic 401, 410, 422 or 429 means for the owner. */
export type MessageContext =
  | "default"
  | "accountName"
  | "personName"
  | "personEdit"
  | "phone"
  | "phoneCode"
  | "telegramLink"
  | "settings"
  | "reauth";

// Operation codes of contract v0.9.0 that the cabinet can receive and the owner can act on.
const codeMessages: Record<string, string> = {
  NOT_READY:
    "Проверки не запущены: условия передачи ещё не выполнены. Выполните их и попробуйте снова.",
  ACTIVATION_IN_PROGRESS:
    "Идёт проверка связи или передача данных, поэтому изменения недоступны. Ответьте на проверку, а если уже ждут подтверждений или идёт период ожидания, отмените передачу.",
  RELEASED: "Данные уже переданы. Изменения больше недоступны.",
  PERSON_EXISTS:
    "Человек с таким номером уже добавлен. Проверьте список близких людей.",
  LIMIT_REACHED:
    "Достигнут предел: не больше 20 капсул, 20 человек и 5 доверенных лиц.",
  NAME_REQUIRED:
    "Сначала сохраните своё имя в настройках, в блоке «Профиль»: его увидит приглашённый человек.",
  RECIPIENT_IN_USE:
    "Человек указан получателем капсулы. Пока эта капсула есть, удалить его или снять роль получателя нельзя.",
  INVITATION_ACCEPTED: "Приглашение уже принято, повторная отправка не нужна.",
  INVITATION_CLOSED:
    "Приглашение закрыто: человек отказался или срок истёк. Удалите запись и добавьте человека заново.",
  WRONG_CODE: "Неверный код. Проверьте код из сообщения и введите его снова.",
  KEY_CHANGED:
    "Ключ человека изменился. Обновите данные и сверьте код безопасности заново.",
  KEY_NOT_VERIFIED:
    "Ключ доверенного лица не сверен. Сверьте код безопасности и повторите.",
  SHARES_MISMATCH:
    "Доверенные лица, получатели или порог подтверждений изменились. Обновите данные и сохраните снова.",
  STALE_UPLOAD:
    "Загрузку этой капсулы заменила другая вкладка или другое устройство. Сохраните ещё раз.",
  REKEY_REQUIRED: "Сначала нужно обновить ключи капсул.",
  NOT_ARMED: "Проверки ещё не запущены.",
  CANCEL_REQUIRED:
    "Передача уже началась. Остановить её можно только отменой передачи.",
  NOTHING_TO_CANCEL:
    "Отменять пока нечего: доверенных лиц ещё не спрашивали. Ответьте на проверку связи.",
  CSRF: "Сессия устарела. Войдите снова.",
  CSRF_MISSING: "Сессия устарела. Войдите снова.",
  KEY_UPDATE_RUNNING:
    "Кабинет обновляет ключи капсул. Дождитесь окончания и повторите.",
};

function invalidMessage(context: MessageContext, detail = "") {
  if (context === "settings")
    return /timeZone/i.test(detail)
      ? "Неизвестный часовой пояс. Выберите пояс из списка, например Asia/Almaty."
      : "Проверьте значения настроек.";
  if (context === "accountName")
    return "Имя может содержать только буквы, пробелы, точки, дефисы и апострофы, начинаться с буквы, заканчиваться буквой или точкой и быть не длиннее 60 символов. Цифры и ссылки нельзя.";
  if (context === "personName")
    return "Проверьте имя (не длиннее 80 символов) и номер в формате +7XXXXXXXXXX.";
  if (context === "personEdit")
    return "Проверьте имя: не длиннее 80 символов, без служебных символов.";
  if (context === "phone") return "Проверьте номер: формат +7XXXXXXXXXX.";
  if (context === "phoneCode") return "Код состоит из 6 цифр.";
  return "Проверьте заполненные поля.";
}

/** The limits of the contract that the owner can reach by hand (NFR-SEC-05). */
function tooManyMessage(context: MessageContext) {
  if (context === "phone")
    return "Код можно запросить раз в минуту и не больше 10 раз за сутки. Попробуйте позже.";
  if (context === "telegramLink")
    return "Ссылку можно получить раз в минуту и не больше 10 раз за сутки. Попробуйте позже.";
  if (context === "personName")
    return "За сутки можно отправить не больше 20 приглашений. Попробуйте позже.";
  return "Слишком много запросов. Попробуйте позже.";
}

export function cabinetMessage(
  error: unknown,
  context: MessageContext = "default",
): string {
  if (error instanceof IncompleteSave) {
    const { cause } = error;
    const known = cause instanceof ApiError && cause.status < 500;
    return known
      ? `Капсула не сохранена. ${cabinetMessage(cause)}`
      : "Сервер не подтвердил сохранение капсулы. Повторите попытку: вторая капсула не появится.";
  }
  if (error instanceof ApiError) {
    if (error.status === 401)
      return context === "reauth"
        ? "Мастер-пароль неверен. Проверьте его и попробуйте снова."
        : "Сессия закончилась. Войдите снова.";
    if (codeMessages[error.code]) return codeMessages[error.code];
    if (error.status === 410)
      return context === "phoneCode"
        ? "Код устарел или попытки закончились. Запросите новый код."
        : "Ссылка или код больше не действуют. Запросите новые.";
    if (error.status === 409)
      return "Данные изменились. Обновите страницу раздела и повторите действие.";
    if (error.status === 413) return "Размер капсулы превышает 50 МБ.";
    if (error.status === 429) return tooManyMessage(context);
    if (error.status === 422)
      return invalidMessage(context, error.problem.detail);
    if (error.status === 404)
      return "Запись уже удалена. Обновите данные раздела.";
    if (error.status === 403)
      return "Сервер отклонил запрос с этого адреса сайта. Откройте актуальную ссылку и войдите снова.";
    if (error.status >= 500)
      return "Сервис временно недоступен. Обновите данные и проверьте результат, прежде чем повторять.";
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
          CAPSULE_CHANGED:
            "Капсулу изменили в другой вкладке или на другом устройстве. Скопируйте свой текст, закройте форму и откройте капсулу снова.",
          CAPSULE_CHANGED_TOO:
            "Одновременно капсулу изменили в другой вкладке или на другом устройстве, поэтому сейчас в ней могут быть другое содержание или другие получатели. Скопируйте свой текст, закройте форму и проверьте капсулу в списке.",
          NEW_CAPSULE_CHANGED:
            "Новую капсулу, которую сохранила предыдущая попытка, уже изменили в другой вкладке или на другом устройстве, поэтому она осталась в списке. Проверьте её. Если изменения нужны и здесь, сохраните ещё раз.",
          CAPSULE_GONE:
            "Капсулу удалили в другой вкладке или на другом устройстве. Скопируйте свой текст, закройте форму и создайте новую капсулу.",
          CAPSULE_UNREADABLE:
            "Капсулу не удалось расшифровать: данные повреждены или не подходят к ключу аккаунта.",
          SAVE_OVERTAKEN:
            "Предыдущая попытка сохранения завершилась только что. Сохраните ещё раз.",
          CONTENT_NOT_COMMITTED: "Сохранение этой капсулы ещё не завершено.",
          NOT_ENOUGH_TRUSTED_PERSONS:
            "Недостаточно выбранных доверенных лиц для этого порога.",
          SPLIT_CHANGED:
            "Доверенные лица или число подтверждений изменились. Проверьте их в этой форме и сохраните снова.",
          SPLIT_NOT_APPROVED:
            "Проверьте в этой форме, сколько подтверждений нужно и кто получит доли, и подтвердите это.",
          INVALID_PEOPLE:
            "Проверьте получателей и доверенных лиц: кто-то из них больше не участвует.",
          INVALID_DRAFT: "Проверьте название и задержку капсулы.",
          CAPSULE_TOO_LARGE: "Общий размер капсулы не должен превышать 50 МБ.",
          UNKNOWN_TIME_ZONE:
            "Неизвестный часовой пояс. Выберите пояс из списка, например Asia/Almaty.",
        } as Record<string, string>
      )[error.code] ||
      "Не удалось выполнить действие. Обновите данные и попробуйте снова."
    );
  return "Не удалось выполнить действие. Проверьте подключение и попробуйте снова.";
}

/** Readiness reasons sent with a refused arm (`409` `NOT_READY`). */
export function refusedReadiness(error: unknown): ReadinessIssue[] {
  return error instanceof ApiError &&
    error.code === "NOT_READY" &&
    Array.isArray(error.problem.readinessIssues)
    ? error.problem.readinessIssues
    : [];
}

/** IANA zones the browser knows; the server checks the same names. */
export function knownTimeZones(): string[] {
  const list = (
    Intl as { supportedValuesOf?: (key: string) => string[] }
  ).supportedValuesOf?.("timeZone");
  return list ?? [];
}
export function isKnownTimeZone(zone: string) {
  if (!zone.trim()) return false;
  try {
    new Intl.DateTimeFormat("en", { timeZone: zone });
    return true;
  } catch {
    return false;
  }
}
