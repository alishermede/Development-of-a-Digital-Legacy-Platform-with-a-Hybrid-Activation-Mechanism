import { localStore } from "./web-storage";

/** One holder of a key share: the ID of the person and the public key the share is sealed to. */
export type Holder = readonly [personId: string, publicKey: string];
export type Split = { k: number; holders: Holder[] };
/** The state of a capsule right after its shares were stored; every later commit changes it. */
export type CapsuleVersion = { keyVersion: number; updatedAt?: string };
type Stored = {
  approved?: Split;
  capsules?: Record<string, Split & CapsuleVersion>;
  rotated?: { activationId: string; versions: Record<string, number> };
};
export type TextStorage = Pick<Storage, "getItem" | "setItem" | "removeItem">;

const storageKey = (ownerId: string) => `mura-key-shares:${ownerId}`;

const isSplit = (value: unknown): value is Split => {
  const split = value as Split | undefined;
  return (
    !!split &&
    Number.isInteger(split.k) &&
    Array.isArray(split.holders) &&
    split.holders.every(
      (h) =>
        Array.isArray(h) &&
        h.length === 2 &&
        h.every((part) => typeof part === "string"),
    )
  );
};
const own = <T>(record: Record<string, T> | undefined, key: string) =>
  record && Object.prototype.hasOwnProperty.call(record, key)
    ? record[key]
    : undefined;

/**
 * What this browser remembers about the shares of one owner, because the server is not
 * trusted to say who may open the capsules: the k and the holders that the owner approved
 * last, the shares of each capsule, and the capsules that already have new keys after a
 * cancellation. Only IDs, public keys and numbers; no secret and no name.
 */
export class SplitMemory {
  /** Used instead of the storage when the browser does not keep data. */
  private local?: Stored;
  constructor(
    private ownerId: string,
    private storage: TextStorage | undefined = localStore(),
  ) {}

  private read(): Stored {
    if (this.local || !this.storage) return this.local ?? {};
    try {
      const value: unknown = JSON.parse(
        this.storage.getItem(storageKey(this.ownerId)) ?? "{}",
      );
      return value && typeof value === "object" ? (value as Stored) : {};
    } catch {
      return {};
    }
  }
  private write(change: Partial<Stored>) {
    const next = { ...this.read(), ...change };
    try {
      if (!this.storage) throw new Error("NO_STORAGE");
      this.storage.setItem(storageKey(this.ownerId), JSON.stringify(next));
    } catch {
      this.local = next;
    }
  }

  approved() {
    const { approved } = this.read();
    return isSplit(approved) ? approved : undefined;
  }
  /** The owner approved this split, and at least one capsule has it now. */
  approve(split: Split) {
    this.write({ approved: split });
  }

  /** The owner took the shares away from this person: a new share for them is a question again. */
  disapprove(personId: string) {
    const known = this.approved();
    if (known?.holders.some(([id]) => id === personId))
      this.approve({
        ...known,
        holders: known.holders.filter(([id]) => id !== personId),
      });
  }

  /** The shares of a capsule, if nothing changed it since this browser stored them. */
  sharesOf(id: string, { keyVersion, updatedAt }: CapsuleVersion) {
    const stored = own(this.read().capsules, id);
    return isSplit(stored) &&
      stored.keyVersion === keyVersion &&
      stored.updatedAt === updatedAt
      ? stored
      : undefined;
  }
  rememberShares(
    id: string,
    { k, holders }: Split,
    { keyVersion, updatedAt }: CapsuleVersion,
  ) {
    this.write({
      capsules: {
        ...this.read().capsules,
        [id]: { k, holders, keyVersion, updatedAt },
      },
    });
  }

  /** The version that a capsule got after this cancellation. */
  rotatedVersion(activationId: string | undefined, id: string) {
    const { rotated } = this.read();
    if (!activationId || rotated?.activationId !== activationId) return;
    const version = own(rotated.versions, id);
    return typeof version === "number" ? version : undefined;
  }
  rememberRotated(
    activationId: string | undefined,
    id: string,
    version: number,
  ) {
    if (!activationId) return;
    const { rotated } = this.read();
    this.write({
      rotated: {
        activationId,
        versions: {
          ...(rotated?.activationId === activationId ? rotated.versions : {}),
          [id]: version,
        },
      },
    });
  }
  forgetRotated() {
    this.write({ rotated: undefined });
  }

  /** Drops the records of deleted capsules. */
  keepOnly(ids: string[]) {
    const { capsules } = this.read();
    if (!capsules || Object.keys(capsules).every((id) => ids.includes(id)))
      return;
    this.write({
      capsules: Object.fromEntries(
        Object.entries(capsules).filter(([id]) => ids.includes(id)),
      ),
    });
  }
  /** With the account. */
  clear() {
    this.local = undefined;
    try {
      this.storage?.removeItem(storageKey(this.ownerId));
    } catch {
      /* nothing was kept */
    }
  }
}
