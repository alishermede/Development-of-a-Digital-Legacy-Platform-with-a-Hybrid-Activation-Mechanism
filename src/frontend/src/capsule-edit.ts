import {
  ApiError,
  isConnectionError,
  isResultUnknown,
  type UnlockedOwner,
} from "./owner-api";
import {
  CabinetError,
  IncompleteSave,
  capsulePath,
  checkDraft,
  packContent,
  recipientCandidates,
  splitToken,
  type CabinetApi,
  type CapsuleDraft,
  type CapsuleMeta,
  type DownloadOptions,
  type Person,
  type SaveStage,
  type Settings,
} from "./cabinet-api";
import { sameDraft } from "./capsule-form";
import {
  storeVersion,
  type Sealed,
  type VersionCommit,
} from "./capsule-version";
import { utf8, wipe } from "../../crypto-core/src/index";

/**
 * Editing a saved capsule (FR-OWN-05). The rules are in
 * docs/verification/dip47/capsule-editing.md.
 *
 * The contract changes the recipients and the delay (PATCH) apart from the content (PUT
 * /shares), so an edit of both is made in steps: first everything that takes rights away, then
 * the content, then everything that gives rights. After a failure between two steps nobody can
 * receive a content that the owner did not choose for them.
 */

type Content = Pick<CapsuleDraft, "title" | "text" | "files">;
type Access = Pick<CapsuleMeta, "recipientIds" | "releaseDelayDays">;
/** The part of an edit that is saved, or is not. */
export type EditParts = {
  content: boolean;
  removed: string[];
  added: string[];
  delay?: number;
};
/**
 * "unchanged": there was nothing to save and nothing was sent. "old-left": the edited capsule
 * is saved as a new one, but the old one may still exist.
 */
export type EditResult = "unchanged" | "saved" | "old-left";

/** Exactly what an edit left on the server, counted from the opening of the form. */
export class IncompleteEdit extends Error {
  constructor(
    public cause: unknown,
    /** Confirmed by an answer or by a reading, also in an earlier attempt. */
    public saved: EditParts,
    /** Certainly not saved. */
    public left: EditParts,
    /** Sent without an answer: it may be saved, or may still be carried out. */
    public unsure: EditParts,
    /** The same about something that an earlier attempt sent and the form shows no more. */
    public unsureBefore: boolean,
    /** An earlier attempt may have saved the new capsule of a "replace". */
    public mayHaveNewCapsule: boolean,
  ) {
    super("INCOMPLETE_EDIT");
  }
}

/** A write whose answer did not come: the server may have carried it out, or may still do it. */
type Lost = { commit?: VersionCommit; content?: Content; access?: Access };

/**
 * "narrow": fewer recipients or a longer delay, before a new content. "replace": nobody of the
 * present recipients stays, and the contract keeps no capsule without recipients.
 */
type Step = "narrow" | "content" | "access" | "replace";

const contentOf = ({ title, text, files }: CapsuleDraft): Content => ({
  title: title.trim(),
  text,
  files: [...files],
});
const sameContent = (a: Content, b: Content) =>
  a.title.trim() === b.title.trim() &&
  a.text === b.text &&
  a.files.length === b.files.length &&
  a.files.every((f, i) => f === b.files[i]);
const sameAccess = (a: Access, b: Access) =>
  a.releaseDelayDays === b.releaseDelayDays &&
  a.recipientIds.length === b.recipientIds.length &&
  a.recipientIds.every((id) => b.recipientIds.includes(id));
const sameKey = (a: VersionCommit, b: VersionCommit) =>
  a.keyVersion === b.keyVersion &&
  a.ownerWrappedKey === b.ownerWrappedKey &&
  a.encryptedTitle === b.encryptedTitle;
export const isNothing = (p: EditParts) =>
  !p.content && !p.removed.length && !p.added.length && p.delay === undefined;

export class CapsuleEdit {
  /** The capsule as this edit knows it. Without `updatedAt` after our own commit. */
  private base: CapsuleMeta;
  private content: Content;
  private lost: Lost[] = [];
  /** The new capsule of a failed "replace"; a retry uses the same ID. */
  private replacement?: {
    capsuleId: string;
    draft: CapsuleDraft;
    maybeSaved: boolean;
  };
  private wrote = false;
  /** The capsule when the form was opened: a later message still names what is saved. */
  private readonly origin: { access: Access; content: Content };

  private constructor(
    private client: CabinetApi,
    private owner: UnlockedOwner,
    meta: CapsuleMeta,
    content: Content,
  ) {
    this.base = meta;
    this.content = content;
    this.origin = { access: meta, content };
  }

  /** Reads and decrypts the capsule. Nothing is written, and an abort leaves nothing behind. */
  static async open(
    client: CabinetApi,
    owner: UnlockedOwner,
    id: string,
    options: DownloadOptions = {},
  ) {
    try {
      const { meta, bundle } = await client.open(id, options);
      try {
        const title = await client.title(meta);
        options.signal?.throwIfAborted();
        return new CapsuleEdit(client, owner, meta, {
          title,
          text: bundle.text,
          // The date never equals the one of a file chosen on the disk.
          files: bundle.files.map(
            (f) =>
              new File([f.data], f.name, { type: f.type, lastModified: 0 }),
          ),
        });
      } finally {
        bundle.files.forEach((f) => wipe(f.data));
      }
    } catch (error) {
      options.signal?.throwIfAborted();
      if (error instanceof ApiError || isConnectionError(error)) throw error;
      if (error instanceof CabinetError && error.code !== "KEY_UNAVAILABLE")
        throw error;
      throw new CabinetError("CAPSULE_UNREADABLE");
    }
  }

  /** What the form shows first, and what a comparison with the draft starts from. */
  get saved(): CapsuleDraft {
    return {
      ...this.content,
      files: [...this.content.files],
      recipientIds: [...this.base.recipientIds],
      releaseDelayDays: this.base.releaseDelayDays,
    };
  }
  /** Present recipients may stay, also when they cannot be chosen any more. */
  isRecipient(person: Pick<Person, "id">) {
    return this.base.recipientIds.includes(person.id);
  }
  /** Recipients whom the page does not know: another tab or device added them. */
  unknownRecipients(persons: Person[]) {
    return this.base.recipientIds.filter(
      (id) => !persons.some((p) => p.id === id),
    );
  }
  /** Only a new title or content needs a new key, and so k, the holders and their codes. */
  needsNewVersion(draft: CapsuleDraft) {
    return !sameContent(this.content, draft);
  }
  /** Something would be lost or stay unknown if the form were closed. */
  isDirty(draft: CapsuleDraft) {
    return this.isUnsettled || !isNothing(this.partsTo(draft));
  }
  /** An earlier attempt may have left something on the server. */
  get isUnsettled() {
    return this.lost.length > 0 || !!this.replacement;
  }
  get leavesNewCapsule() {
    return !!this.replacement;
  }
  get hasWritten() {
    return this.wrote;
  }

  async save(
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void = () => {},
  ): Promise<EditResult> {
    checkDraft(draft);
    if (
      !draft.recipientIds.length ||
      new Set(draft.recipientIds).size !== draft.recipientIds.length
    )
      throw new CabinetError("INVALID_PEOPLE");
    if (!this.isDirty(draft)) return this.result;
    const release = this.client.holdKeyUpdate();
    const mayHaveNewCapsule = !!this.replacement?.maybeSaved;
    let checked = false;
    try {
      for (;;) {
        this.adopt(await this.read());
        await this.dropReplacement(draft);
        const step = this.next(draft);
        if (!step) return this.result;
        if (!checked && (await this.checkRecipients(draft))) {
          checked = true;
          // PATCH carries no version, so nothing stands between the reading and the PATCH.
          if (step === "narrow" || step === "access") continue;
        }
        if (step === "replace") return await this.replace(draft, progress);
        try {
          await this.perform(step, draft, progress);
        } catch (error) {
          await this.settle(error, step, draft);
        }
        if (!this.next(draft)) return this.result;
        checked = false;
      }
    } catch (error) {
      const { access, content } = this.origin;
      const { left, unsure, unsureBefore } = this.unsettled(draft);
      throw new IncompleteEdit(
        error,
        parts(access, content, this.base, this.content),
        left,
        unsure,
        unsureBefore,
        mayHaveNewCapsule,
      );
    } finally {
      release();
    }
  }

  private get result(): EditResult {
    return this.wrote ? "saved" : "unchanged";
  }
  /** What the draft still needs, without the writes that have no answer. */
  private unsettled(draft: CapsuleDraft) {
    const left = this.partsTo(draft);
    const unsure: EditParts = { content: false, removed: [], added: [] };
    let unsureBefore = false;
    const sort = (wanted: boolean, note: () => void) =>
      wanted ? note() : void (unsureBefore = true);
    for (const lost of this.lost) {
      const sent = parts(
        this.base,
        this.content,
        lost.access ?? this.base,
        lost.content ?? this.content,
      );
      if (sent.content)
        sort(
          sameContent(lost.content!, draft),
          () => void (unsure.content = true),
        );
      for (const part of ["removed", "added"] as const)
        for (const id of sent[part])
          sort(left[part].includes(id), () => {
            if (!unsure[part].includes(id)) unsure[part].push(id);
          });
      if (sent.delay !== undefined)
        sort(sent.delay === left.delay, () => void (unsure.delay = sent.delay));
    }
    return { left: without(left, unsure), unsure, unsureBefore };
  }
  /**
   * Somebody may have declined since the form was opened; then nothing is sent. Returns whether
   * there was anybody to check.
   */
  private async checkRecipients(draft: CapsuleDraft) {
    const { added } = this.partsTo(draft);
    if (!added.length) return false;
    const candidates = recipientCandidates(
      await this.client.api.request<Person[]>("/persons"),
    );
    if (added.some((id) => !candidates.some((p) => p.id === id)))
      throw new CabinetError("INVALID_PEOPLE");
    return true;
  }

  private partsTo(draft: CapsuleDraft) {
    return parts(this.base, this.content, draft, draft);
  }
  private next(draft: CapsuleDraft): Step | undefined {
    const left = this.partsTo(draft);
    if (isNothing(left)) return;
    if (!left.content) return "access";
    if (left.removed.length === this.base.recipientIds.length) return "replace";
    return left.removed.length ||
      draft.releaseDelayDays > this.base.releaseDelayDays
      ? "narrow"
      : "content";
  }
  private perform(
    step: Exclude<Step, "replace">,
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void,
  ) {
    if (step === "content") return this.storeContent(draft, progress);
    progress("updating");
    return this.patch(
      step === "access"
        ? draft
        : {
            recipientIds: this.base.recipientIds.filter((id) =>
              draft.recipientIds.includes(id),
            ),
            releaseDelayDays: Math.max(
              this.base.releaseDelayDays,
              draft.releaseDelayDays,
            ),
          },
    );
  }

  private async read(): Promise<CapsuleMeta> {
    this.owner.assertOpen();
    try {
      const meta = await this.client.api.request<CapsuleMeta>(
        capsulePath(this.base.id),
      );
      this.owner.assertOpen();
      return meta;
    } catch (error) {
      if (error instanceof ApiError && error.status === 404)
        throw new CabinetError("CAPSULE_GONE");
      throw error;
    }
  }
  /**
   * The capsule on the server must be the one that this edit knows. Every change gives it
   * another `updatedAt`. The only other state that is accepted is one that a write of this
   * edit, whose answer was lost, has made.
   */
  private adopt(now: CapsuleMeta) {
    const { base } = this;
    if (
      base.updatedAt
        ? now.updatedAt === base.updatedAt && now.keyVersion === base.keyVersion
        : sameKey(now, base) && sameAccess(now, base)
    ) {
      this.base = now;
      return;
    }
    const version = sameKey(now, base)
      ? undefined
      : this.lost.find((l) => l.commit && sameKey(now, l.commit));
    const access = sameAccess(now, base)
      ? undefined
      : this.lost.find((l) => l.access && sameAccess(now, l.access));
    if (
      (!version && !sameKey(now, base)) ||
      (!access && !sameAccess(now, base)) ||
      (!version && !access && !this.lost.length)
    ) {
      if (!version && !access) throw new CabinetError("CAPSULE_CHANGED");
      // Our write is there too, only not alone.
      this.lost = this.lost.filter((l) => l !== version && l !== access);
      this.wrote = true;
      if (version?.content) this.content = version.content;
      if (access?.access) this.base = { ...base, ...access.access };
      throw new CabinetError("CAPSULE_CHANGED_TOO");
    }
    this.lost = this.lost.filter((l) => l !== version && l !== access);
    this.base = now;
    if (version || access) this.wrote = true;
    if (version?.content) this.content = version.content;
  }
  /**
   * After a failed step the server decides what is true: the capsule is read, nothing is sent
   * again. Returns when the step was carried out although no success came back.
   */
  private async settle(error: unknown, step: Step, draft: CapsuleDraft) {
    const known = !isResultUnknown(error);
    // Our own checks, and refusals that say nothing about another version.
    if (
      known &&
      !(error instanceof ApiError && [404, 409].includes(error.status))
    )
      throw error;
    let now: CapsuleMeta;
    try {
      now = await this.read();
    } catch (reading) {
      throw reading instanceof CabinetError ? reading : error;
    }
    const sealed = this.sealed;
    this.adopt(now);
    if (this.next(draft) === step) throw error;
    if (step === "content" && sealed) this.remember(sealed, now);
  }

  /** Keeps a write in `lost` until its answer comes. */
  private async send<T>(lost: Lost, write: () => Promise<T>): Promise<T> {
    const forget = () => {
      this.lost = this.lost.filter((l) => l !== lost);
    };
    this.lost.push(lost);
    try {
      const answer = await write();
      forget();
      this.wrote = true;
      return answer;
    } catch (error) {
      if (!isResultUnknown(error)) forget();
      throw error;
    }
  }

  private async patch(target: Access) {
    const { base } = this;
    const access: Access = {
      recipientIds: [...target.recipientIds],
      releaseDelayDays: target.releaseDelayDays,
    };
    const change: Partial<Access> = {};
    if (access.releaseDelayDays !== base.releaseDelayDays)
      change.releaseDelayDays = access.releaseDelayDays;
    if (
      !sameAccess(
        { ...access, releaseDelayDays: 0 },
        { ...base, releaseDelayDays: 0 },
      )
    )
      change.recipientIds = access.recipientIds;
    const now = await this.send({ access }, () =>
      this.client.api.request<CapsuleMeta>(
        capsulePath(base.id),
        "PATCH",
        change,
        true,
      ),
    ).catch((error) => {
      // Somebody declined after the check. The page has to read the persons again.
      throw error instanceof ApiError &&
        error.status === 422 &&
        change.recipientIds
        ? new CabinetError("INVALID_PEOPLE")
        : error;
    });
    this.owner.assertOpen();
    if (!sameKey(now, base) || !sameAccess(now, access)) {
      // Written, but on another state than the one that was read. Only our part is ours.
      this.base = { ...base, ...access };
      throw new CabinetError("CAPSULE_CHANGED_TOO");
    }
    this.base = now;
  }

  /** The shares of the commit on its way, to remember them after an answer or a read. */
  private sealed?: Sealed & { commit: VersionCommit };

  /** The same path as the key update: a new key, the check of the new version, one commit. */
  private async storeContent(
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void,
  ) {
    const { client, owner, base } = this;
    this.sealed = undefined;
    const [persons, settings] = await Promise.all([
      client.api.request<Person[]>("/persons"),
      client.api.request<Settings>("/activation/settings"),
    ]);
    client.trusteesForShares(persons, settings.k);
    client.recipientsForShares(persons, base.recipientIds);
    // Saving approves the holders and k, so they must be the ones on the screen.
    if (draft.split && draft.split !== splitToken(persons, settings.k))
      throw new CabinetError("SPLIT_CHANGED");
    if (!client.isApproved(persons, settings.k))
      throw new CabinetError("SPLIT_NOT_APPROVED");
    progress("encrypting");
    const content = contentOf(draft);
    let commit: VersionCommit | undefined;
    const lost: Lost = { content };
    try {
      await storeVersion(
        { client, owner, assertRunning: () => owner.assertOpen() },
        base,
        { title: utf8(content.title), container: await packContent(draft) },
        {
          progress,
          expected: draft.split,
          beforeCommit: async (next, sealed) => {
            // An upload takes minutes. The server compares only the key version, not the
            // recipients and the delay, so the capsule is read once more.
            this.adopt(await this.read());
            if (!sameKey(this.base, base) || !sameAccess(this.base, base))
              throw new CabinetError("SAVE_OVERTAKEN");
            // The new upload has replaced theirs, so earlier commits cannot come any more.
            this.lost = this.lost.filter((l) => !l.commit);
            commit = lost.commit = next;
            this.sealed = { ...sealed, commit: next };
            this.lost.push(lost);
          },
        },
      );
    } catch (error) {
      if (!isResultUnknown(error))
        this.lost = this.lost.filter((l) => l !== lost);
      throw error;
    }
    this.lost = this.lost.filter((l) => l !== lost);
    this.wrote = true;
    this.base = {
      ...base,
      ...commit!,
      updatedAt: undefined,
    };
    this.content = content;
    // Without an answer the next change of the holders makes a new key, which is always safe.
    const now = await this.read().catch((error) => {
      if (error instanceof CabinetError && error.code === "CAPSULE_GONE")
        throw error;
      return undefined;
    });
    if (this.sealed) this.remember(this.sealed, now);
    this.owner.assertOpen();
    // Too late to prevent: another tab or device wrote right before or after the commit.
    if (now && (!sameKey(now, this.base) || !sameAccess(now, this.base)))
      throw new CabinetError("CAPSULE_CHANGED_TOO");
  }
  private remember(
    { commit, split, token }: Sealed & { commit: VersionCommit },
    now?: CapsuleMeta,
  ) {
    this.client.rememberApproval(split, token);
    if (now && sameKey(now, commit))
      this.client.memory.rememberShares(now.id, split, now);
    this.sealed = undefined;
  }

  /**
   * New content for new recipients only. With PATCH first the new recipients could receive the
   * old content, with the content first the old recipients could receive the new one. So the
   * edited capsule is saved as a new one, and the old one is deleted after that.
   */
  private async replace(
    draft: CapsuleDraft,
    progress: (stage: SaveStage) => void,
  ): Promise<EditResult> {
    const { client, replacement } = this;
    try {
      if (replacement && !sameDraft(replacement.draft, draft))
        await this.assertOwnReplacement();
      await client.create(
        draft,
        progress,
        replacement && {
          capsuleId: replacement.capsuleId,
          split: replacement.draft.split,
          unchanged: sameDraft(replacement.draft, draft),
        },
      );
    } catch (e) {
      // As in the form of a new capsule: before the commit the earlier attempt counts.
      if (
        e instanceof IncompleteSave &&
        (!replacement || e.stage === "committing")
      )
        this.replacement = {
          capsuleId: e.capsuleId,
          draft,
          maybeSaved:
            e.stage === "committing" &&
            !(e.cause instanceof ApiError && e.cause.status < 500),
        };
      throw e;
    }
    this.replacement = undefined;
    this.content = contentOf(draft);
    this.wrote = true;
    progress("updating");
    try {
      // Another device may have changed the old capsule: then the owner decides.
      this.adopt(await this.read());
      await client.remove(this.base.id);
      return "saved";
    } catch (error) {
      if (error instanceof CabinetError)
        return error.code === "CAPSULE_GONE" ? "saved" : "old-left";
      try {
        await this.read();
      } catch (e) {
        if (e instanceof CabinetError && e.code === "CAPSULE_GONE")
          return "saved";
      }
      return "old-left";
    }
  }
  /**
   * The new capsule of an earlier attempt is about to be deleted. If its commit had succeeded,
   * another device may have edited it since: then it stays, and the owner decides.
   */
  private async assertOwnReplacement() {
    const { capsuleId, draft } = this.replacement!;
    let now: CapsuleMeta;
    try {
      now = await this.client.api.request<CapsuleMeta>(capsulePath(capsuleId));
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) return;
      throw error;
    }
    if (now.keyVersion < 1 || (now.keyVersion === 1 && sameAccess(now, draft)))
      return;
    this.replacement = undefined;
    throw new CabinetError("NEW_CAPSULE_CHANGED");
  }
  /** The owner chose a present recipient again after a failed "replace". */
  private async dropReplacement(draft: CapsuleDraft) {
    if (!this.replacement || this.next(draft) === "replace") return;
    await this.assertOwnReplacement();
    try {
      await this.client.remove(this.replacement.capsuleId);
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 404)) throw error;
    }
    this.replacement = undefined;
    this.wrote = true;
  }
}

function parts(
  from: Access,
  fromContent: Content,
  to: Access,
  toContent: Content,
): EditParts {
  return {
    content: !sameContent(fromContent, toContent),
    removed: from.recipientIds.filter((id) => !to.recipientIds.includes(id)),
    added: to.recipientIds.filter((id) => !from.recipientIds.includes(id)),
    ...(from.releaseDelayDays === to.releaseDelayDays
      ? {}
      : { delay: to.releaseDelayDays }),
  };
}
const without = (all: EditParts, part: EditParts): EditParts => ({
  content: all.content && !part.content,
  removed: all.removed.filter((id) => !part.removed.includes(id)),
  added: all.added.filter((id) => !part.added.includes(id)),
  ...(all.delay !== undefined && part.delay === undefined
    ? { delay: all.delay }
    : {}),
});
