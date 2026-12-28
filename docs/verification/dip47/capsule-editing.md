# DIP-47: editing a saved capsule in the cabinet

Date: 23 December 2026. Requirement: FR-OWN-05 (also FR-OWN-04, FR-CRY-08, FR-CRY-17). Contract: v0.9.0, not changed.

## What was built

Every saved capsule has the button "Изменить" next to "Удалить", with the same rules of availability. It downloads and decrypts the capsule and opens the form of a new capsule with the saved title, message, files, recipients and delay. The loading shows its progress and can be cancelled. A capsule that does not decrypt gives a message, and nothing changes. The logic is in `src/frontend/src/capsule-edit.ts`, the loading in `CapsuleEditor.tsx`, and the step to a new version in `capsule-version.ts`, which the automatic key update uses too.

## Rules

| Change | Requests |
| --- | --- |
| None | None. The page says that nothing changed |
| Recipients or delay | One `PATCH` with the changed fields. No new key, so no compared codes and no approval of k are needed. Changed recipients need new shares afterwards, which the automatic key update makes (FR-CRY-19) |
| Title, message or files | New key: `PUT /content` with the next version, then `PUT /shares`. The old version stays valid until the commit |
| Both, at least one present recipient stays | 1. `PATCH`: removed recipients and a longer delay. 2. The new version. 3. `PATCH`: added recipients and a shorter delay |
| Both, no present recipient stays | A new capsule is saved, then the old one is deleted |

- **Order.** What takes rights away comes before the new content, what gives rights comes after it. So a failure between two steps leaves no removed recipient with the new content, no new recipient with the old content, and neither content earlier than its delay.
- **All recipients replaced.** The contract keeps no capsule without recipients, and it cannot change recipients and content in one request. Either order would give one of the contents to the wrong persons after a failure. A new capsule avoids this. Its ID is new, and with 20 capsules the server refuses it; the old capsule then stays as it was. The message about the limit explains this. If the deletion is not confirmed, the page says that the old capsule may still be in the list. When a retry has to delete the new capsule of an earlier attempt, it is read first: if another device has changed it, it stays, and the owner is told.
- **Every step is computed from the state of the server.** The capsule is read before each step and after a failed one. A retry continues from what is already saved, also after another edit in the form.
- **Failures.** The message lists what is saved since the form was opened, what is not, and what is unknown. Everything sent without an answer is unknown until a reading shows it, also when the capsule could be read and still had the old state: the server may carry the request out later. "Not saved" is said only about something that was not sent or was refused. A lost answer is settled by reading; nothing is sent again without that. New content is never sent while a removal is not confirmed.
- **A write that met another write.** If the answer to a `PATCH`, or the reading right after the commit, shows a change of another tab or device next to our own, the message names our part as saved, says that the capsule was changed at the same time, and closes the form for saving.
- **Another tab or device.** `keyVersion` and `updatedAt` must be the ones that the form was opened with, or the result of an own write whose answer was lost. They are compared before the first request and again between the upload and the commit. Before a `PATCH` that adds somebody, the persons are checked first and the capsule is read after that, so only the `PATCH` itself follows the reading. After a foreign change or deletion nothing more is written, the form keeps the text so that it can be copied, and saving stays disabled.
- **k, holders and codes.** As for a new capsule, but only when a new version is needed. The persons are read again right before the split, and they must be the ones that the form showed. If a code is missing, the form says at once that only recipients and the delay can be changed.
- **The automatic key update waits** from the click on "Изменить" until the form is closed; then the state is considered again. The other way round, the button is disabled while an update runs. A new version made by the edit also counts as the new key after a cancellation.
- **A recipient whom this page does not know** was added in another tab or on another device after the page had read its data. The page reads its data again before the form is shown. If the person is still unknown, the form shows "Неизвестный получатель", ticked. Only the owner can remove them.
- **A recipient who declined** stays in the form until the owner removes them, and cannot be chosen again.
- **Plaintext.** Only in the memory of the open form. The decrypted container and the arrays of the files are overwritten after use; nothing is written to a web storage. Strings and `File` objects cannot be overwritten in JavaScript, they are dropped with the form.

## How it was checked

- `capsule-edit.test.tsx` (87): the real form and client on the contract fixture. Every kind of change; the order of a mixed change and a failure at each step, with the two invariants checked after every request of the complete change; the replacement of all recipients; two lost answers with an edit between them; changes from another tab before the save, during the upload and right before the commit; another k, a lost key; a cancelled load and damaged data.
- The recipient's view through crypto-core: trusted persons seal their shares again, the recipient rebuilds the key and opens the new content. The old key and the old shares do not open it.
- `cabinet-pages.test.tsx` (+10): availability in each state, focus, Back, `beforeunload`, and the key update that starts after the form is closed.
- `mock-rules.test.ts`: the fixture follows the backend for `PATCH /capsules/{id}`.
- Thirty-two deliberate faults, each now makes a test fail: the order of the steps, the comparison of versions, the lost answers, the approval and the persons of the split, the abort of a load, the wait of the key update and the form. Eight of them were not noticed at first and got their own tests; one is caught by `key-update.test.ts`, because the code is shared.
- Review round 1: each finding was first reproduced as a failing test. Thirty-six more deliberate faults were put into the changed code. Five of them were not noticed at first and got four more tests; now each makes a test fail.
- Chrome on the fixture at 320, 390 and 1440 px: loading and its cancellation, the filled form, no change, a partial failure and the retry, the question before closing, a change from another tab, missing codes after a new login, a damaged capsule, disabled buttons during the process, focus, no horizontal overflow, no text under 12 px at 320 and 390 px, no plaintext in the storages. It was repeated after review round 1, with the unknown recipient at 320 and 1440 px.

The fixture is not the backend.

## On the real server

Commit 783451a (before review round 1) passed five scenarios on a local stand with the real backend, PostgreSQL and a simulated Telegram: a new content, a mixed change, all recipients replaced, a conflict of two tabs, and a commit whose answer was lost. The later commits were not run there.

## Limits

- `PATCH` and `DELETE` have no version in the contract. A change from another device in the moment between the last read and the write is not noticed. New content cannot reach a recipient whom another device added back in that moment: the shares do not name them, so the server refuses the commit (FR-CRY-19). Only a precondition in the contract could prevent the rest. After a `PATCH` or a commit the cabinet notices it and tells the owner.
- After a `PATCH` the record of the shares in this browser no longer matches `updatedAt`, so the next change of the trusted persons makes a new key instead of new shares. This is safe, only slower.
- A failed edit can leave an unfinished upload. It changes nothing for recipients; the key update replaces it when it blocks the start of the checks.
- The automatic update of another tab can replace a version that is being edited here. The edit is then refused as changed elsewhere.
- An open form sends no request, so the session can end after 30 minutes without activity, and the text is lost with it. This is the same for a new capsule.
- The form of a new capsule, when a retry changes the draft, still deletes the capsule of the earlier attempt without looking whether another device has changed it.
- Not checked: a real phone, and a capsule close to 50 MB on a phone.
