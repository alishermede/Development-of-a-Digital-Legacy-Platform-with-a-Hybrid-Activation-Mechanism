import type { components } from "./api.generated";
import {
  fromBase64,
  toBase64,
  type RequestOptions,
  type UnlockedOwner,
} from "./owner-api";
import {
  CabinetError,
  capsulePath,
  shareScope,
  splitOf,
  splitToken,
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

/** The next version of a saved capsule: one path for the key update and for an edit by the owner. */

type S = components["schemas"];
export type VersionWork = {
  client: CabinetApi;
  owner: UnlockedOwner;
  options?: RequestOptions;
  /** Throws when the work must not go on, for example after a lock. */
  assertRunning: () => void;
};
/** What identifies a commit in a later answer of the server: a wrapped key is never made twice. */
export type VersionCommit = Pick<
  CapsuleMeta,
  "keyVersion" | "encryptedTitle" | "ownerWrappedKey"
>;
export type Sealed = {
  /** splitToken() of the persons who got the shares. */
  token: string;
  split: Split;
  set: Pick<S["ShareSet"], "k" | "n" | "scheme" | "recipients" | "shares">;
};

/**
 * The persons are read right before the split: the keys must be the compared ones now, the
 * holders and k the approved ones (`expected`: also the ones that the form showed), and new
 * shares of an old key must still be enough. `of`: the capsule and the key version that the
 * shares belong to; its recipients with VERIFIED keys are named inside the shares (FR-CRY-19).
 */
export async function sealShares(
  { client, options, assertRunning }: VersionWork,
  key: Uint8Array,
  of: Pick<CapsuleMeta, "id" | "keyVersion" | "recipientIds">,
  { resplitOf, expected }: { resplitOf?: CapsuleMeta; expected?: string } = {},
): Promise<Sealed> {
  const get = <T>(path: string) =>
    client.api.request<T>(path, "GET", undefined, false, options);
  assertRunning();
  const [persons, settings] = await Promise.all([
    get<Person[]>("/persons"),
    get<Settings>("/activation/settings"),
  ]);
  assertRunning();
  const trustees = client.trusteesForShares(persons, settings.k);
  const recipients = client.recipientsForShares(persons, of.recipientIds);
  const token = splitToken(trustees, settings.k);
  if (
    !client.isApproved(persons, settings.k) ||
    (expected !== undefined && expected !== token) ||
    (resplitOf && !client.canResplit(resplitOf, persons, settings.k))
  )
    throw new CabinetError("SPLIT_CHANGED");
  const sealed = await splitAndSeal(
    key,
    settings.k,
    trustees.map((p) => fromBase64(p.publicKey!)),
    shareScope(of.id, of.keyVersion, recipients),
  );
  return {
    token,
    split: splitOf(trustees, settings.k),
    set: {
      k: settings.k,
      n: trustees.length,
      scheme: settings.k === 1 ? "copy" : "shamir",
      recipients,
      shares: sealed.map((s, i) => ({
        trustedPersonId: trustees[i].id,
        sealedShare: toBase64(s.sealedShare),
      })),
    },
  };
}

/**
 * Encrypts the title and the content container with a new key. The old version stays valid
 * until PUT /shares commits the new one in one transaction. Both plaintexts are overwritten.
 */
export async function storeVersion(
  work: VersionWork,
  meta: CapsuleMeta,
  plain: { title: Uint8Array; container: Uint8Array },
  hooks: {
    progress?: (stage: "uploading" | "committing") => void;
    /** splitToken() that the owner saw. */
    expected?: string;
    /** The last step before the commit is sent; an error here leaves the old version. */
    beforeCommit?: (commit: VersionCommit, sealed: Sealed) => unknown;
  } = {},
): Promise<void> {
  const { client, owner, options, assertRunning } = work;
  const path = capsulePath(meta.id);
  const newKey = generateCapsuleKey();
  try {
    const encryptedTitle = await encryptField(
      newKey,
      meta.id,
      "title",
      plain.title,
    );
    const content = await encryptField(
      newKey,
      meta.id,
      "content",
      plain.container,
    );
    wipe(plain.title);
    wipe(plain.container);
    const wrapped = await owner.withAccountKey((account) =>
      wrapCapsuleKey(newKey, account, meta.id),
    );
    await assertOpens(owner, meta.id, wrapped, {
      title: encryptedTitle,
      content,
    });
    const commit = {
      keyVersion: meta.keyVersion + 1,
      encryptedTitle: toBase64(encryptedTitle),
      ownerWrappedKey: toBase64(wrapped),
    };
    assertRunning();
    hooks.progress?.("uploading");
    const answer = await client.api.raw(
      `${path}/content`,
      "PUT",
      new Blob([content]),
      true,
      {
        "Content-Type": "application/octet-stream",
        "X-DL-Key-Version": String(commit.keyVersion),
      },
      options,
    );
    const pending = (await answer.json()) as S["PendingUpload"];
    if (
      pending.keyVersion !== commit.keyVersion ||
      !pending.uploadId ||
      pending.sizeBytes !== content.length
    )
      throw new CabinetError("INVALID_PENDING_UPLOAD");
    assertRunning();
    hooks.progress?.("committing");
    const sealed = await sealShares(
      work,
      newKey,
      { ...meta, keyVersion: commit.keyVersion },
      { expected: hooks.expected },
    );
    await hooks.beforeCommit?.(commit, sealed);
    assertRunning();
    await client.api.request<unknown>(
      `${path}/shares`,
      "PUT",
      {
        ...commit,
        uploadId: pending.uploadId,
        ...sealed.set,
      } satisfies S["ShareSet"],
      true,
      options,
    );
  } finally {
    wipe(plain.title);
    wipe(plain.container);
    wipe(newKey);
  }
}

/** The commit deletes the old version, so the new one must open the way the owner opens it. */
async function assertOpens(
  owner: UnlockedOwner,
  id: string,
  wrapped: Uint8Array,
  fields: Record<string, Uint8Array>,
) {
  await owner.withAccountKey(async (account) => {
    const key = await unwrapCapsuleKey(wrapped, account, id);
    try {
      for (const [field, ciphertext] of Object.entries(fields))
        wipe(await decryptField(key, id, field, ciphertext));
    } finally {
      wipe(key);
    }
  });
}
