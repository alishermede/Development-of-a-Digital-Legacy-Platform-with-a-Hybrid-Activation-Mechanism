# DIP-47: automatic update of capsule keys in the cabinet

Date: 22 December 2026. Requirements: FR-CRY-08, FR-CRY-17, FR-CRY-18. Contract: v0.9.0.

## What was built

After a cancelled activation the capsules need new keys, and after a change of the trusted persons or of k they need new shares. The unlocked cabinet now does both by itself. The logic is in `src/frontend/src/key-update.ts`; the React component only shows its state.

| Server state | What the cabinet does |
| --- | --- |
| `rekeyRequired` | New key for each capsule: download, decrypt, encrypt title and content with a new key, upload with the next key version, `PUT /shares` with `uploadId` |
| A committed capsule without current shares (`SHARES_OUTDATED`) | New key as above, or only new shares of the current key, see "New key or new shares" |
| A committed capsule with an unfinished upload in NOT_ARMED (`UPLOAD_PENDING`) | New key as above; the new upload replaces the old one, which would block the start for up to 24 hours |
| `SHARES_MISSING`, an interrupted first save | Nothing; the readiness list says to delete the capsule and create it again |
| `CHECK_IN_PENDING` | Nothing until the owner answers: the server refuses capsule changes with `409 ACTIVATION_IN_PROGRESS` |
| `AWAITING_CONFIRMATION`, `WAITING_PERIOD`, `RELEASED` | Nothing |

Rules:

- **Recipients of shares.** Exactly the trusted persons who accepted and whose keys are VERIFIED, as the server requires. The owner must have compared the code of each of them in this session, with the key that the server returns now. The persons are read again right before the split. If a comparison is missing, the cabinet names the persons and continues after the comparison. Persons without a VERIFIED key get no share and do not block the others while at least k remain.
- **Recipients of the capsule (FR-CRY-19).** Each share names the capsule's recipients whose keys are VERIFIED, and trusted persons can seal it only to them. So a new or removed recipient and a new key of a recipient also need new shares, without an upload when this browser remembers the last ones. The owner must have compared these codes in this session too.
- **A new key that waits.** When the update went on without a trusted person whose key was lost, everything is up to date, so nothing else would mention the new key of this person. While there is no other notice, the cabinet offers "Сверить код: <name>" for every trusted person with an uncompared key.
- **Approval of k and the holders.** k, the roles and `sharesReady` come from the server, which is not trusted for confidentiality. The cabinet remembers the k and the holders (person ID and public key) that the owner approved last: with a saved capsule and with each finished update. A person whom the owner removed, or whose trusted role the owner took away, leaves this list at once. When k is lower or a holder is new, and the owner did not make this change in this session, or nothing is remembered, the notice shows "k из n: names" and waits for one click. The click approves only what was shown, and the same check runs again right before the split. A change counts as the owner's only if the owner changed the value itself: saving another setting is not a decision about k. An approval or a change of k in this session ends as soon as another k or another split is saved or shown by the server. A larger k that the owner saves here goes into the remembered approval at once, so a lower k later is a question unless the owner chooses it here. A larger k from another device counts only after this browser stored shares with it. A replaced key of a known holder is a new holder. The result always names k, n and the persons.
- **A new capsule is not a silent approval.** The capsule form shows the same question as the notice, with k, n and the names, and saves only after the click "Подтвердить: k из n" there. The click counts as the approval, also for the other capsules. The client checks it again with fresh data before it sends anything (`SPLIT_NOT_APPROVED`).

  | What this browser remembers | Saved capsules on the server | The form |
  | --- | --- | --- |
  | An approval that covers the present k and holders, or the owner made the change in this session | any | No question |
  | An approval that does not cover them | any | Question |
  | Nothing | At least one | Question: k and the holders were chosen before, and this browser cannot tell whether they are the same |
  | Nothing | None, but a save without an answer had another k or other holders | Question: the server may have stored that save, so the first choice exists already |
  | Nothing | None, for example a new owner | No question: nothing was chosen before, and the form names k and the holders |

  A capsule whose first save has not finished, and the capsule that the form itself retries, do not count as saved.
- **New key or new shares (FR-CRY-08).** New shares of the same key are made only when this browser stored the present shares of that capsule, every person who got one still holds a share with the same key, and k is not higher. The record names the persons for whom this browser sealed shares, not only those whom the server lists after the commit. In every other case the capsule gets a new key, so the share of a removed person opens no new version. The record contains the capsule's `keyVersion` and `updatedAt`; if another device stored shares meanwhile, they differ and the capsule gets a new key.
- **No loss.** The old version stays valid until `PUT /shares` commits. Before the upload the new wrapped key is unwrapped with the account key, and the new title and content are decrypted with it. One capsule is processed at a time. Key and plaintext buffers of the update are overwritten after use; crypto-core also wipes the plain shares.
- **Unknown results.** After every capsule the state is read again, and the server's answer decides whether the capsule is done. This covers lost answers, `STALE_VERSION`, `STALE_UPLOAD` and changes in another tab. A second attempt in the same run is made only when the persons or k have changed.
- **Failures.** A connection or server error ends the run. A capsule that does not decrypt is skipped and named, with the way out: another device or deletion. After a failure only the button "Повторить" or the next unlock starts another run. After a cancellation the versions that are already new are remembered with the `activationId`, so the next unlock repeats only the capsules that failed.
- **What the owner is told.** While keys or shares are not updated, the notice says the consequence: after a cancellation the transfer does not start even if the owner stops answering; with outdated shares the checks may stop, or cannot start.
- **One run.** Refreshes and renders cannot start a second one. Other writes are refused in `OwnerApi` during the run; reading works. A lock, a logout or an account deletion stops the run before its next request.
- **Starting the checks again.** The first start is always the owner's button. The cabinet calls `POST /activation/arm` by itself only when this run updated a capsule, the state is NOT_ARMED, no readiness issue is left, and the last `STATE_CHANGED` in the history goes to NOT_ARMED. The contract has no operation that disarms, so such a transition is always a stop by the system. When the run updated nothing, the notice offers the button "Включить проверки снова".
- **Old results.** A result message on the pages and in the notice disappears when `state` or `rekeyRequired` changes, and has a close button.

### What the browser keeps

`localStorage`, key `mura-key-shares:<ownerId>`: the approved k and holders, the shares record of each capsule (k, holders, `keyVersion`, `updatedAt`), and the new versions after the last cancellation. These are IDs, public keys and numbers; there are no names, titles or secrets. It stays after a logout and is deleted with the account. If the browser does not keep it, the owner is asked once more and the capsules get new keys.

## How it was checked

- Unit tests on the contract fixture, `key-update.test.ts` (65): rotation, re-split, missing comparison, all waiting states, partial failure and resume, lost answers, two tabs, a key replaced during the upload, a lock and a stop during the run, blocked writes, restart only after a stop by the system.
- The rotation test opens the new version with k new shares through crypto-core. It also rebuilds the old key from the old shares and shows that this key does not open the new ciphertext. With k = 1 the share of a removed person does not open the new version.
- The dishonest answers found in the review (k = 1, a compared recipient listed as a trusted person) lead to a question and to no request that changes a capsule.
- `capsule-save.test.tsx` (24): the real form with the real client. An edit between two lost answers is stored, and the question about k and the holders is asked in each case of the table above.
- `mock-rules.test.ts` (11): the fixture follows the backend for the default k (1 with one trusted person, otherwise 2, fixed by the first commit of shares), confirmations with the k of the stored shares, the stop when too few persons with current shares remain, refusals during the process, the history limit, the 24 hours of an upload, and the limits; persons who declined and confirmations without a share of every capsule do not count.
- Ten more in the end of an old approval (a changed, lost or refused k, an older answer of the server, a stored split, a retry after a lost first save): the tests catch all of them.
- Sixteen deliberate faults, each made the tests fail: six in the approval (for example any lower k accepted, any settings save taken as a decision about k, no second check before the split), four in the choice between a new key and new shares, and six in the rest (forgotten versions, start without an update, no check of the new version, no new offer after `NOT_READY`, an old result kept, a leftover upload ignored).
- Chrome on the fixture at 390 and 1440 px: messages that disappear with the next state and by the close button, a capsule that fails and the retry, codes and approval in one notice after the browser data was cleared, removal with the true k, automatic and offered restart, focus after every button of the notice, no name in the storage, an empty storage after the account deletion, no horizontal overflow.

The fixture is not the backend.

## Still to be checked on a live backend

- The whole path with PostgreSQL and real bots: cancel, rotation, a second activation, release, and opening in the Mini App.
- A capsule close to 50,000,000 bytes: time and memory on a phone, and the upload through the tunnel. The check before the commit needs one more copy of the content in memory.
- A stop caused by a lost key and by a declined role.
- Two real tabs or devices of one owner.

## Known limits

- The server does not say which capsules already have new keys. Another browser does not know it either: it starts with the lowest key version, and a capsule may be rotated twice, which is harmless.
- A dishonest server can hide that other shares of the same key were stored from another device. Then a re-split may keep a key of which a removed person has a share.
- A browser that remembers nothing learns only from the server that saved capsules exist. A dishonest server can hide them; then the form asks no question, but still names k and the holders.
- An unfinished upload in ACTIVE is left alone, because it blocks nothing there.
- Without `AbortSignal.any` (Safari before 17.4) a stop does not interrupt a running request; the next one is not sent.
