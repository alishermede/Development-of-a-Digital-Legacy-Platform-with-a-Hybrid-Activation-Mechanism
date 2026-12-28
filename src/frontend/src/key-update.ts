import type { components } from "./api.generated";
import {
  ApiError,
  fromBase64,
  isConnectionError,
  isResultUnknown,
  toBase64,
  type RequestOptions,
  type UnlockedOwner,
} from "./owner-api";
import {
  CabinetError,
  capsulePath,
  holderNames,
  shareHolders,
  splitOf,
  splitToken,
  type Activation,
  type CabinetApi,
  type CapsuleMeta,
  type Person,
  type Settings,
} from "./cabinet-api";
import type { Split } from "./split-memory";
import {
  decryptField,
  encryptField,
  generateCapsuleKey,
  splitAndSeal,
  unwrapCapsuleKey,
  wipe,
  wrapCapsuleKey,
} from "../../crypto-core/src/index";

/**
 * Automatic update of the capsule keys while the cabinet is unlocked: new keys after a
 * cancelled activation (FR-CRY-18) and a new split after a change of the trusted persons
 * or k (FR-CRY-08). The rules are in docs/verification/dip47/automatic-key-update.md.
 */

type S = components["schemas"];
export type KeySnapshot = {
  capsules: CapsuleMeta[];
  persons: Person[];
  settings: Settings;
  activation: Activation;
};
/** "rotate": a new capsule key and key version. "resplit": new shares of the current key. */
export type UpdateMode = "rotate" | "resplit";
/** Why capsules need an update; it decides what the owner loses while it is not finished. */
export type UpdateCause =
  /** Another activation cannot start (FR-CRY-18). */
  | "cancelled"
  /** The trusted persons, their keys or k changed. */
  | "shares"
  /** An upload that was never committed blocks the start of the checks. */
  | "upload";
/** Who can open the capsules together, as the owner reads it. */
export type SplitView = { k: number; names: string[] };
export type Pending = {
  cause: UpdateCause;
  /** The checks run, so they may stop; otherwise they cannot start. */
  running: boolean;
};
export type WaitReason =
  | { reason: "check-in" }
  | { reason: "not-enough"; k: number; holders: number; people: Person[] }
  /** Codes to compare, or a split that the owner has not approved, or both. */
  | {
      reason: "compare";
      people: Person[];
      split?: SplitView & { token: string };
    };
export type CapsuleWork = { meta: CapsuleMeta; mode: UpdateMode };
export type KeyPlan =
  | { kind: "idle" }
  | ({ kind: "wait" } & Pending & WaitReason)
  | ({ kind: "work"; capsules: CapsuleWork[] } & Pending)
  /** Every capsule has a new version, and the server still asks for new keys. */
  | ({ kind: "stuck" } & Pending);
export type FailureReason =
  | "connection"
  | "server"
  | "session"
  | "capsule"
  | "changed"
  | "stopped"
  | "arm";
export type KeyUpdateState =
  | { phase: "idle" }
  | ({ phase: "waiting" } & Pending & WaitReason)
  | { phase: "running"; mode: UpdateMode; current: number; total: number }
  /** Nothing is missing any more, but this cabinet changed nothing: the owner decides. */
  | { phase: "offer-arm" }
  | { phase: "arming" }
  | {
      phase: "done";
      updated: number;
      mode: UpdateMode;
      rearmed: boolean;
      split?: SplitView;
    }
  | {
      phase: "failed";
      reason: FailureReason;
      updated: number;
      total: number;
      capsules: string[];
      pending?: Pending;
    };

/** A capsule needs new keys while its version is not above this one. */
export type RotationBaseline = ReadonlyMap<string, number>;
/** What the server cannot decide for the owner; see CabinetApi. */
export type OwnerChecks = Pick<
  CabinetApi,
  "isCompared" | "isApproved" | "canResplit"
>;

/** Capsules without a committed version (SHARES_MISSING, an interrupted first save) are never touched. */
function pendingCapsules(
  { capsules, activation }: KeySnapshot,
  baseline: RotationBaseline,
) {
  return capsules.filter(
    (c) =>
      c.keyVersion > 0 &&
      (activation.rekeyRequired
        ? c.keyVersion <= (baseline.get(c.id) ?? c.keyVersion)
        : !c.sharesReady ||
          // Only a new version replaces it before the server deletes it after 24 hours.
          (activation.state === "NOT_ARMED" && c.uploadPending)),
  );
}

/** What the state needs, and what is missing for it. */
export function planKeyUpdate(
  snapshot: KeySnapshot,
  checks: OwnerChecks,
  baseline: RotationBaseline = new Map(),
): KeyPlan {
  const { capsules, persons, settings, activation } = snapshot;
  if (!["NOT_ARMED", "ACTIVE", "CHECK_IN_PENDING"].includes(activation.state))
    return { kind: "idle" };
  const { rekeyRequired } = activation;
  const running = activation.state !== "NOT_ARMED";
  // An unfinished upload blocks the start of the checks, so it is replaced first; then the
  // lowest versions, because after an interrupted run these are the ones without a new key.
  const pending = pendingCapsules(snapshot, baseline).sort(
    (a, b) =>
      Number(b.uploadPending) - Number(a.uploadPending) ||
      a.keyVersion - b.keyVersion,
  );
  if (!pending.length)
    return rekeyRequired && capsules.some((c) => c.keyVersion > 0)
      ? { kind: "stuck", cause: "cancelled", running }
      : { kind: "idle" };
  const why: Pending = {
    cause: rekeyRequired
      ? "cancelled"
      : pending.some((c) => !c.sharesReady)
        ? "shares"
        : "upload",
    running,
  };
  // The contract refuses every change of a capsule until the owner answers the check-in.
  if (activation.state === "CHECK_IN_PENDING")
    return { kind: "wait", ...why, reason: "check-in" };
  // The server accepts shares only for exactly these persons, so all of them must be compared.
  const holders = shareHolders(persons);
  if (holders.length < settings.k)
    return {
      kind: "wait",
      ...why,
      reason: "not-enough",
      k: settings.k,
      holders: holders.length,
      people: persons.filter(
        (p) =>
          p.roles.includes("TRUSTED_PERSON") &&
          p.invitation === "ACCEPTED" &&
          p.keyStatus === "UNVERIFIED" &&
          !!p.publicKey,
      ),
    };
  const people = holders.filter((p) => !checks.isCompared(p));
  const approved = checks.isApproved(persons, settings.k);
  if (people.length || !approved)
    return {
      kind: "wait",
      ...why,
      reason: "compare",
      people,
      ...(approved
        ? {}
        : {
            split: {
              ...splitView(snapshot),
              token: splitToken(persons, settings.k),
            },
          }),
    };
  return {
    kind: "work",
    ...why,
    capsules: pending.map((meta) => ({
      meta,
      mode:
        !rekeyRequired &&
        !meta.uploadPending &&
        checks.canResplit(meta, persons, settings.k)
          ? "resplit"
          : "rotate",
    })),
  };
}

/**
 * Whether the checks ran before and the server stopped them. The contract has no operation
 * that disarms, so the last transition to NOT_ARMED is always a stop by the system.
 */
export function stoppedBySystem(history: S["AuditEvent"][]) {
  return history.find((e) => e.type === "STATE_CHANGED")?.to === "NOT_ARMED";
}

/** Persons and k that a split depends on: a second attempt needs another value. */
const splitInputs = ({ persons, settings }: KeySnapshot) =>
  JSON.stringify([
    settings.k,
    shareHolders(persons).map((p) => [p.id, p.publicKey]),
  ]);

const splitView = ({ persons, settings }: KeySnapshot): SplitView => ({
  k: settings.k,
  names: holderNames(persons),
});
/** A result is out of date as soon as one of these changes. */
const processOf = ({ activation }: KeySnapshot) =>
  `${activation.state} ${activation.rekeyRequired}`;

class Stopped extends Error {}

export class KeyUpdater {
  private state: KeyUpdateState = { phase: "idle" };
  private listeners = new Set<() => void>();
  private current?: Promise<void>;
  private stopRequest = new AbortController();
  private disposed = false;
  /** After a failure only the owner or the next unlock starts another run. */
  private halted = false;
  private episode?: string;
  private baseline = new Map<string, number>();
  private checkedForRearm = false;
  /** The owner pressed the button that starts the checks. */
  private armRequested = false;
  /** The last shares that this run sealed, whether or not their commit was answered. */
  private sealed?: Split & { capsuleId: string };
  /** The state of the process that a result describes. */
  private resultOf = "";

  constructor(
    private client: CabinetApi,
    private owner: UnlockedOwner,
    /** Called after a run, so that the page reads the new state. */
    private onFinished: () => void = () => {},
  ) {}

  getState = () => this.state;
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  };
  /** Other writes are blocked from the first read to the last answer. */
  isRunning = () => !!this.current;

  /** Called with every loaded state of the cabinet. Starts at most one run. */
  consider(snapshot: KeySnapshot) {
    if (this.disposed || this.current) return;
    if (snapshot.activation.state !== "NOT_ARMED") this.checkedForRearm = false;
    this.remember(snapshot);
    const plan = this.plan(snapshot);
    const { state } = this;
    if (this.halted) {
      const arm =
        state.phase === "failed" &&
        state.reason === "arm" &&
        snapshot.activation.state === "NOT_ARMED";
      if (plan.kind !== "idle" || arm) return;
      // Finished in another tab, or the owner deleted the capsule: the failure is out of date.
      this.halted = false;
      this.set({ phase: "idle" });
    }
    if (plan.kind === "wait") this.set(waiting(plan));
    else if (
      plan.kind !== "idle" ||
      (canArm(snapshot) && !this.checkedForRearm)
    )
      this.start();
    else if (
      state.phase === "waiting" ||
      (state.phase === "offer-arm" && !canArm(snapshot)) ||
      (state.phase === "done" && this.resultOf !== processOf(snapshot))
    )
      this.set({ phase: "idle" });
  }

  /** The "Повторить" button. */
  retry() {
    if (this.disposed || this.current) return;
    this.armRequested =
      this.state.phase === "failed" && this.state.reason === "arm";
    this.halted = false;
    this.checkedForRearm = false;
    this.start();
  }

  /** The "Включить проверки снова" button. */
  armAgain() {
    if (this.disposed || this.current || this.state.phase !== "offer-arm")
      return;
    this.armRequested = true;
    this.start();
  }

  /** The owner agrees to the holders and k that the notice names. */
  approve(token: string) {
    const { state } = this;
    if (
      this.disposed ||
      this.current ||
      state.phase !== "waiting" ||
      state.reason !== "compare" ||
      state.split?.token !== token
    )
      return;
    this.client.approveSplit(token);
    if (state.people.length) this.set({ ...state, split: undefined });
    else this.start();
  }

  /** The close button of a result. */
  dismiss() {
    if (this.state.phase === "done") this.set({ phase: "idle" });
  }

  /** Stops before the next request; resolves when keys and plaintext are wiped. */
  async stop() {
    this.stopRequest.abort();
    await this.current;
  }

  /** For logout, a lock and the end of the session: no notifications after it. */
  dispose() {
    this.disposed = true;
    this.listeners.clear();
    this.state = { phase: "idle" };
    return this.stop();
  }

  private notify() {
    this.listeners.forEach((listener) => listener());
  }
  private set(state: KeyUpdateState) {
    if (this.disposed) return;
    this.state = state;
    this.notify();
  }
  private plan(snapshot: KeySnapshot) {
    return planKeyUpdate(snapshot, this.client, this.baseline);
  }
  /** A cancellation starts a new episode with a new activationId; then all versions count again. */
  private remember({ activation, capsules }: KeySnapshot) {
    if (!activation.rekeyRequired || activation.activationId !== this.episode) {
      this.baseline.clear();
      this.episode = activation.activationId;
    }
    if (!activation.rekeyRequired) return;
    for (const c of capsules)
      if (c.keyVersion > 0 && !this.baseline.has(c.id)) {
        // Done before this unlock: only the other capsules are left.
        const done = this.client.memory.rotatedVersion(this.episode, c.id);
        this.baseline.set(
          c.id,
          done !== undefined && c.keyVersion >= done ? done - 1 : c.keyVersion,
        );
      }
  }

  private start() {
    const { api } = this.client;
    // Another write is on its way; the page loads the state again after it.
    if (api.writesInFlight || this.client.isSaving) {
      this.armRequested = false;
      return;
    }
    this.stopRequest = new AbortController();
    api.keyUpdateRunning = true;
    this.current = this.run()
      .catch(() => {
        // run() turns every error into a state; this only keeps the lock from staying.
        this.fail("changed", 0, 0);
      })
      .finally(() => {
        api.keyUpdateRunning = false;
        this.current = undefined;
        this.armRequested = false;
        this.notify();
        if (!this.disposed) this.onFinished();
      });
    this.notify();
  }

  private fail(
    reason: FailureReason,
    updated: number,
    total: number,
    capsules: string[] = [],
    pending?: Pending,
  ) {
    this.halted = true;
    this.set({ phase: "failed", reason, updated, total, capsules, pending });
  }

  private assertRunning() {
    if (this.stopRequest.signal.aborted) throw new Stopped();
    try {
      this.owner.assertOpen();
    } catch {
      throw new Stopped();
    }
  }
  private get options(): RequestOptions {
    return { keyUpdate: true, signal: this.stopRequest.signal };
  }
  private async get<T>(path: string) {
    this.assertRunning();
    const value = await this.client.api.request<T>(
      path,
      "GET",
      undefined,
      false,
      this.options,
    );
    this.assertRunning();
    return value;
  }
  private async put(path: string, body: unknown, method = "PUT") {
    this.assertRunning();
    await this.client.api.request<unknown>(
      path,
      method,
      body,
      true,
      this.options,
    );
  }
  private async read(): Promise<KeySnapshot> {
    const [capsules, persons, settings, activation] = await Promise.all([
      this.get<CapsuleMeta[]>("/capsules"),
      this.get<Person[]>("/persons"),
      this.get<Settings>("/activation/settings"),
      this.get<Activation>("/activation"),
    ]);
    const snapshot = { capsules, persons, settings, activation };
    this.remember(snapshot);
    this.client.memory.keepOnly(capsules.map((c) => c.id));
    return snapshot;
  }

  private async run() {
    let updated = 0;
    let total = 0;
    let mode: UpdateMode = "resplit";
    let split: SplitView | undefined;
    let pending: Pending | undefined;
    // Per capsule: what the last attempt depended on. A repeated attempt needs a change.
    const attempts = new Map<string, string>();
    const failed = new Map<string, FailureReason>();
    try {
      let snapshot = await this.read();
      for (;;) {
        const plan = this.plan(snapshot);
        if (plan.kind === "wait") return this.set(waiting(plan));
        if (plan.kind === "idle") break;
        pending = { cause: plan.cause, running: plan.running };
        if (plan.kind === "stuck") {
          // The next attempt starts from the versions of today.
          this.baseline.clear();
          this.client.memory.forgetRotated();
          return this.fail("changed", updated, total, [], pending);
        }
        const inputs = splitInputs(snapshot);
        const next = plan.capsules.find(
          ({ meta }) =>
            !failed.has(meta.id) && attempts.get(meta.id) !== inputs,
        );
        total = updated + plan.capsules.length;
        if (!next) {
          const names = [];
          for (const { meta } of plan.capsules)
            names.push(await this.name(meta));
          const reasons = plan.capsules.map(({ meta }) => failed.get(meta.id));
          return this.fail(
            reasons.includes("capsule") ? "capsule" : "changed",
            updated,
            total,
            names,
            pending,
          );
        }
        const { id } = next.meta;
        this.set({
          phase: "running",
          mode: next.mode,
          current: Math.min(updated + failed.size + 1, total),
          total,
        });
        attempts.set(id, inputs);
        this.sealed = undefined;
        let error: unknown;
        try {
          if (next.mode === "rotate") await this.rotate(next.meta);
          else await this.resplit(next.meta);
        } catch (e) {
          this.assertRunning();
          error = e;
        }
        // The server decides whether the capsule is done, also after a lost answer, a
        // conflict with another tab or a deletion: the state is read, nothing is resent.
        const { rekeyRequired, activationId } = snapshot.activation;
        snapshot = await this.read();
        if (
          !pendingCapsules(snapshot, this.baseline).some((c) => c.id === id)
        ) {
          const now = snapshot.capsules.find((c) => c.id === id);
          if (!now) continue;
          updated++;
          if (next.mode === "rotate") mode = "rotate";
          if (rekeyRequired)
            this.client.memory.rememberRotated(
              activationId,
              id,
              now.keyVersion,
            );
          split = this.rememberSplit(snapshot, now) ?? split;
          continue;
        }
        if (!error) failed.set(id, "changed");
        else if (isCapsuleProblem(error)) failed.set(id, "capsule");
        else if (!isConflict(error)) throw error;
      }
      if (!["NOT_ARMED", "ACTIVE"].includes(snapshot.activation.state))
        return this.set({ phase: "idle" });
      this.resultOf = processOf(snapshot);
      let rearmed = false;
      if (canArm(snapshot)) {
        this.checkedForRearm = true;
        if (
          this.armRequested ||
          stoppedBySystem(
            await this.get<S["AuditEvent"][]>("/activation/history?limit=50"),
          )
        ) {
          // The stop may be old, and the owner may not think of it any more: without an
          // update that the owner has just seen, only the owner starts the checks.
          if (!updated && !this.armRequested)
            return this.set({ phase: "offer-arm" });
          this.set({ phase: "arming" });
          rearmed = await this.arm();
          if (!rearmed && this.halted) return;
          if (rearmed) this.resultOf = "ACTIVE false";
        }
      }
      this.set(
        updated || rearmed
          ? {
              phase: "done",
              updated,
              mode,
              rearmed,
              split: updated ? split : splitView(snapshot),
            }
          : { phase: "idle" },
      );
    } catch (e) {
      this.fail(
        failureReason(e, this.stopRequest.signal),
        updated,
        total,
        [],
        pending,
      );
    }
  }

  /** `sharesReady` means: the shares go to exactly these holders with this k. */
  private rememberSplit(snapshot: KeySnapshot, meta: CapsuleMeta) {
    const { persons, settings } = snapshot;
    // Another tab or the server may have changed them since; then the question comes again.
    if (!meta.sharesReady || !this.client.isApproved(persons, settings.k))
      return;
    const split = splitOf(persons, settings.k);
    // The capsules and the persons are two answers: somebody who got a share may be missing
    // from the second one. Everyone who can have a share is recorded, so that a missing person
    // leads to a new key (FR-CRY-08).
    const sealed = this.sealed?.capsuleId === meta.id ? this.sealed : split;
    this.client.memory.rememberShares(
      meta.id,
      {
        k: Math.min(split.k, sealed.k),
        holders: [
          ...sealed.holders,
          ...split.holders.filter(
            ([id, key]) =>
              !sealed.holders.some((h) => h[0] === id && h[1] === key),
          ),
        ],
      },
      meta,
    );
    this.client.rememberApproval(split, splitToken(persons, settings.k));
    return splitView(snapshot);
  }

  private async name(meta: CapsuleMeta) {
    return this.client.title(meta).catch(() => "без названия");
  }

  /** Arming in ACTIVE changes nothing, so an answer that was lost is settled by reading. */
  private async arm() {
    try {
      await this.put("/activation/arm", undefined, "POST");
      return true;
    } catch (e) {
      this.assertRunning();
      const now = await this.get<Activation>("/activation");
      if (now.state !== "NOT_ARMED") return true;
      // Something changed since the last read; the page shows what is missing. When nothing is
      // missing any more, the next loaded state offers the start again.
      if (e instanceof ApiError && e.code === "NOT_READY") {
        this.checkedForRearm = false;
        return false;
      }
      this.fail("arm", 0, 0);
      return false;
    }
  }

  /**
   * The persons are read right before the split: the keys must be the compared ones now, the
   * holders and k the approved ones, and new shares of the old key must still be enough.
   */
  private async sealFor(
    capsuleId: string,
    key: Uint8Array,
    resplitOf?: CapsuleMeta,
  ): Promise<Pick<S["ShareSet"], "k" | "n" | "scheme" | "shares">> {
    const [persons, settings] = await Promise.all([
      this.get<Person[]>("/persons"),
      this.get<Settings>("/activation/settings"),
    ]);
    const trustees = this.client.trusteesForShares(persons, settings.k);
    if (
      !this.client.isApproved(persons, settings.k) ||
      (resplitOf && !this.client.canResplit(resplitOf, persons, settings.k))
    )
      throw new CabinetError("SPLIT_CHANGED");
    const sealed = await splitAndSeal(
      key,
      settings.k,
      trustees.map((p) => fromBase64(p.publicKey!)),
    );
    this.sealed = { capsuleId, ...splitOf(trustees, settings.k) };
    return {
      k: settings.k,
      n: trustees.length,
      scheme: settings.k === 1 ? "copy" : "shamir",
      shares: sealed.map((s, i) => ({
        trustedPersonId: trustees[i].id,
        sealedShare: toBase64(s.sealedShare),
      })),
    };
  }

  /** New shares of the current key; content, title and wrapped key stay. */
  private async resplit(meta: CapsuleMeta) {
    const set = await this.client.usingCapsuleKey(meta, async (key) => {
      // The key must open this capsule before anyone gets a share of it.
      wipe(
        await decryptField(
          key,
          meta.id,
          "title",
          fromBase64(meta.encryptedTitle),
        ),
      );
      return this.sealFor(meta.id, key, meta);
    });
    await this.put(`${capsulePath(meta.id)}/shares`, {
      keyVersion: meta.keyVersion,
      encryptedTitle: meta.encryptedTitle,
      ownerWrappedKey: meta.ownerWrappedKey!,
      ...set,
    } satisfies S["ShareSet"]);
  }

  /**
   * A new key for the title and the content. The old version stays valid until PUT /shares
   * commits the new one in one transaction.
   */
  private async rotate(meta: CapsuleMeta) {
    const { api } = this.client;
    const path = capsulePath(meta.id);
    this.assertRunning();
    const response = await api.raw(
      `${path}/content`,
      "GET",
      undefined,
      false,
      { Accept: "application/octet-stream" },
      this.options,
    );
    if (response.headers.get("X-DL-Key-Version") !== String(meta.keyVersion))
      throw new CabinetError("VERSION_CHANGED");
    const stored = new Uint8Array(await response.arrayBuffer());
    this.assertRunning();
    const newKey = generateCapsuleKey();
    const opened: Uint8Array[] = [];
    try {
      await this.client.usingCapsuleKey(meta, async (key) => {
        opened.push(
          await decryptField(
            key,
            meta.id,
            "title",
            fromBase64(meta.encryptedTitle),
          ),
        );
        // The container is re-encrypted as it is; its files need no decoding.
        opened.push(await decryptField(key, meta.id, "content", stored));
      });
      const [title, container] = opened;
      const encryptedTitle = await encryptField(
        newKey,
        meta.id,
        "title",
        title,
      );
      const content = await encryptField(newKey, meta.id, "content", container);
      opened.forEach(wipe);
      const wrapped = await this.owner.withAccountKey((account) =>
        wrapCapsuleKey(newKey, account, meta.id),
      );
      await this.assertOpens(meta.id, wrapped, {
        title: encryptedTitle,
        content,
      });
      const ownerWrappedKey = toBase64(wrapped);
      this.assertRunning();
      const keyVersion = meta.keyVersion + 1;
      const answer = await api.raw(
        `${path}/content`,
        "PUT",
        new Blob([content]),
        true,
        {
          "Content-Type": "application/octet-stream",
          "X-DL-Key-Version": String(keyVersion),
        },
        this.options,
      );
      const pending = (await answer.json()) as S["PendingUpload"];
      if (
        pending.keyVersion !== keyVersion ||
        !pending.uploadId ||
        pending.sizeBytes !== content.length
      )
        throw new CabinetError("INVALID_PENDING_UPLOAD");
      const set = await this.sealFor(meta.id, newKey);
      await this.put(`${path}/shares`, {
        keyVersion,
        uploadId: pending.uploadId,
        encryptedTitle: toBase64(encryptedTitle),
        ownerWrappedKey,
        ...set,
      } satisfies S["ShareSet"]);
    } finally {
      opened.forEach(wipe);
      wipe(newKey);
    }
  }

  /** The commit deletes the old version, so the new one must open the way the owner opens it. */
  private async assertOpens(
    id: string,
    wrapped: Uint8Array,
    fields: Record<string, Uint8Array>,
  ) {
    await this.owner.withAccountKey(async (account) => {
      const key = await unwrapCapsuleKey(wrapped, account, id);
      try {
        for (const [field, ciphertext] of Object.entries(fields))
          wipe(await decryptField(key, id, field, ciphertext));
      } finally {
        wipe(key);
      }
    });
  }
}

const waiting = (plan: Extract<KeyPlan, { kind: "wait" }>): KeyUpdateState => {
  const { kind: _, ...reason } = plan;
  return { phase: "waiting", ...reason };
};
const canArm = ({ activation }: KeySnapshot) =>
  activation.state === "NOT_ARMED" && !activation.readinessIssues.length;

/** Another tab, another person's action or a deletion changed the state meanwhile. */
const isConflict = (e: unknown) =>
  e instanceof ApiError
    ? e.status === 409 || e.status === 404
    : e instanceof CabinetError &&
      [
        "VERSION_CHANGED",
        "KEY_NOT_COMPARED",
        "NOT_ENOUGH_TRUSTED_PERSONS",
        "SPLIT_CHANGED",
      ].includes(e.code);
/** Only this capsule is affected, for example its data does not decrypt: the others go on. */
const isCapsuleProblem = (e: unknown) =>
  e instanceof ApiError
    ? e.status === 422 || e.status === 413
    : !isConflict(e) && !isConnectionError(e);

function failureReason(e: unknown, signal: AbortSignal): FailureReason {
  if (e instanceof Stopped || signal.aborted) return "stopped";
  if (isConnectionError(e)) return "connection";
  if (e instanceof ApiError && !isResultUnknown(e) && e.status !== 429)
    return "session";
  return "server";
}

/**
 * Creates the updater of a mounted cabinet and returns the cleanup. Every mount gets its own:
 * a disposed updater never runs again, and React may mount a component twice.
 */
export function mountKeyUpdater(
  create: () => KeyUpdater,
  use: (updater: KeyUpdater) => void,
) {
  const updater = create();
  use(updater);
  return () => void updater.dispose();
}
