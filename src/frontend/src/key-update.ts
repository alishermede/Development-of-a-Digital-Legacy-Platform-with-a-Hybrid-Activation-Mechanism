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
  shareHolders,
  type Activation,
  type CabinetApi,
  type CapsuleMeta,
  type Person,
  type Settings,
} from "./cabinet-api";
import {
  decryptField,
  encryptField,
  generateCapsuleKey,
  splitAndSeal,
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
export type WaitReason =
  | { reason: "check-in" }
  | { reason: "not-enough"; k: number; holders: number; people: Person[] }
  | { reason: "compare"; people: Person[] };
export type KeyPlan =
  | { kind: "idle" }
  | ({ kind: "wait" } & WaitReason)
  | { kind: "work"; mode: UpdateMode; capsules: CapsuleMeta[] }
  /** Every capsule has a new version, and the server still asks for new keys. */
  | { kind: "stuck" };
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
  | ({ phase: "waiting" } & WaitReason)
  | { phase: "running"; mode: UpdateMode; current: number; total: number }
  | { phase: "arming" }
  | { phase: "done"; updated: number; mode: UpdateMode; rearmed: boolean }
  | {
      phase: "failed";
      reason: FailureReason;
      updated: number;
      total: number;
      capsules: string[];
    };

/** The key version of each capsule when this cabinet first saw that new keys are required. */
export type RotationBaseline = ReadonlyMap<string, number>;

/**
 * What the state needs. Capsules without a committed version (SHARES_MISSING, an
 * interrupted first save) are never touched.
 */
export function planKeyUpdate(
  { capsules, persons, settings, activation }: KeySnapshot,
  isCompared: (person: Person) => boolean,
  baseline: RotationBaseline = new Map(),
): KeyPlan {
  if (!["NOT_ARMED", "ACTIVE", "CHECK_IN_PENDING"].includes(activation.state))
    return { kind: "idle" };
  const committed = capsules.filter((c) => c.keyVersion > 0);
  const mode: UpdateMode = activation.rekeyRequired ? "rotate" : "resplit";
  const pending = activation.rekeyRequired
    ? committed
        .filter((c) => c.keyVersion <= (baseline.get(c.id) ?? c.keyVersion))
        // The server does not say which capsules already have new keys. An unfinished upload
        // blocks the start of the checks, so it is replaced first; then the lowest versions,
        // because after an interrupted run these are the ones without a new key.
        .sort(
          (a, b) =>
            Number(b.uploadPending) - Number(a.uploadPending) ||
            a.keyVersion - b.keyVersion,
        )
    : committed.filter((c) => !c.sharesReady);
  if (!pending.length)
    return activation.rekeyRequired && committed.length
      ? { kind: "stuck" }
      : { kind: "idle" };
  // The contract refuses every change of a capsule until the owner answers the check-in.
  if (activation.state === "CHECK_IN_PENDING")
    return { kind: "wait", reason: "check-in" };
  // The server accepts shares only for exactly these persons, so all of them must be compared.
  const holders = shareHolders(persons);
  if (holders.length < settings.k)
    return {
      kind: "wait",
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
  const people = holders.filter((p) => !isCompared(p));
  if (people.length) return { kind: "wait", reason: "compare", people };
  return { kind: "work", mode, capsules: pending };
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
    if (this.halted) {
      // Finished in another tab: the failure is out of date.
      const arm =
        this.state.phase === "failed" &&
        this.state.reason === "arm" &&
        snapshot.activation.state === "NOT_ARMED";
      if (plan.kind === "idle" && !arm) {
        this.halted = false;
        this.set({ phase: "idle" });
      }
      return;
    }
    if (plan.kind === "wait") this.set(waiting(plan));
    else if (
      plan.kind === "work" ||
      plan.kind === "stuck" ||
      (canArm(snapshot) && !this.checkedForRearm)
    )
      this.start();
    else if (this.state.phase === "waiting") this.set({ phase: "idle" });
  }

  /** The "Повторить" button. */
  retry() {
    if (this.disposed || this.current) return;
    this.halted = false;
    this.checkedForRearm = false;
    this.start();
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
    return planKeyUpdate(
      snapshot,
      (p) => this.client.isCompared(p),
      this.baseline,
    );
  }
  /** A cancellation starts a new episode with a new activationId; then all versions count again. */
  private remember({ activation, capsules }: KeySnapshot) {
    if (!activation.rekeyRequired || activation.activationId !== this.episode) {
      this.baseline.clear();
      this.episode = activation.activationId;
    }
    if (activation.rekeyRequired)
      for (const c of capsules)
        if (c.keyVersion > 0 && !this.baseline.has(c.id))
          this.baseline.set(c.id, c.keyVersion);
  }

  private start() {
    const { api } = this.client;
    // Another write is on its way; the page loads the state again after it.
    if (api.writesInFlight || this.client.isSaving) return;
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
  ) {
    this.halted = true;
    this.set({ phase: "failed", reason, updated, total, capsules });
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
    return snapshot;
  }

  private async run() {
    let updated = 0;
    let total = 0;
    let mode: UpdateMode = "resplit";
    // Per capsule: what the last attempt depended on. A repeated attempt needs a change.
    const attempts = new Map<string, string>();
    const failed = new Map<string, FailureReason>();
    try {
      let snapshot = await this.read();
      for (;;) {
        const plan = this.plan(snapshot);
        if (plan.kind === "wait") return this.set(waiting(plan));
        if (plan.kind === "stuck") {
          // The next attempt starts from the versions of today.
          this.baseline.clear();
          return this.fail("changed", updated, total);
        }
        if (plan.kind === "idle") break;
        const inputs = splitInputs(snapshot);
        const next = plan.capsules.find(
          (c) => !failed.has(c.id) && attempts.get(c.id) !== inputs,
        );
        total = updated + plan.capsules.length;
        if (!next) {
          const names = [];
          for (const c of plan.capsules) names.push(await this.name(c));
          const reasons = plan.capsules.map((c) => failed.get(c.id));
          return this.fail(
            reasons.includes("capsule") ? "capsule" : "changed",
            updated,
            total,
            names,
          );
        }
        mode = plan.mode;
        this.set({
          phase: "running",
          mode,
          current: Math.min(updated + failed.size + 1, total),
          total,
        });
        attempts.set(next.id, inputs);
        let error: unknown;
        try {
          if (plan.mode === "rotate") await this.rotate(next);
          else await this.resplit(next);
        } catch (e) {
          this.assertRunning();
          error = e;
        }
        // The server decides whether the capsule is done, also after a lost answer, a
        // conflict with another tab or a deletion: the state is read, nothing is resent.
        snapshot = await this.read();
        if (!this.needs(snapshot, next.id)) {
          if (snapshot.capsules.some((c) => c.id === next.id)) updated++;
          continue;
        }
        if (!error) failed.set(next.id, "changed");
        else if (isCapsuleProblem(error)) failed.set(next.id, "capsule");
        else if (!isConflict(error)) throw error;
      }
      if (!["NOT_ARMED", "ACTIVE"].includes(snapshot.activation.state))
        return this.set({ phase: "idle" });
      let rearmed = false;
      if (canArm(snapshot)) {
        this.checkedForRearm = true;
        if (
          stoppedBySystem(
            await this.get<S["AuditEvent"][]>("/activation/history?limit=50"),
          )
        ) {
          this.set({ phase: "arming" });
          rearmed = await this.arm();
          if (!rearmed && this.halted) return;
        }
      }
      this.set(
        updated || rearmed
          ? { phase: "done", updated, mode, rearmed }
          : { phase: "idle" },
      );
    } catch (e) {
      this.fail(failureReason(e, this.stopRequest.signal), updated, total);
    }
  }

  private needs(snapshot: KeySnapshot, id: string) {
    const c = snapshot.capsules.find((c) => c.id === id);
    if (!c) return false;
    return snapshot.activation.rekeyRequired
      ? c.keyVersion <= (this.baseline.get(id) ?? c.keyVersion)
      : !c.sharesReady;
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
      // Something changed since the last read; the page shows what is missing.
      if (e instanceof ApiError && e.code === "NOT_READY") return false;
      this.fail("arm", 0, 0);
      return false;
    }
  }

  /** The persons are read right before the split: the keys must be the compared ones now. */
  private async sealFor(
    key: Uint8Array,
  ): Promise<Pick<S["ShareSet"], "k" | "n" | "scheme" | "shares">> {
    const [persons, settings] = await Promise.all([
      this.get<Person[]>("/persons"),
      this.get<Settings>("/activation/settings"),
    ]);
    const trustees = this.client.trusteesForShares(persons, settings.k);
    const sealed = await splitAndSeal(
      key,
      settings.k,
      trustees.map((p) => fromBase64(p.publicKey!)),
    );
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
      return this.sealFor(key);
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
      const encryptedTitle = toBase64(
        await encryptField(newKey, meta.id, "title", title),
      );
      const content = await encryptField(newKey, meta.id, "content", container);
      opened.forEach(wipe);
      const ownerWrappedKey = await this.owner.withAccountKey(async (account) =>
        toBase64(await wrapCapsuleKey(newKey, account, meta.id)),
      );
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
      const set = await this.sealFor(newKey);
      await this.put(`${path}/shares`, {
        keyVersion,
        uploadId: pending.uploadId,
        encryptedTitle,
        ownerWrappedKey,
        ...set,
      } satisfies S["ShareSet"]);
    } finally {
      opened.forEach(wipe);
      wipe(newKey);
    }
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
