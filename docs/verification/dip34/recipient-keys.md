# Recipients' keys in the Mini App of a trusted person

Task: DIP-34. Threat: T-04 ([threat model](../../14-threat-model.md)). Requirement: FR-CRY-19. Contract: v0.13.0. Checked on 29.12.2026.

## The gap

A trusted person confirms by opening their share and sealing it to the public key of each recipient. The Mini App took these keys from the server's answer. A compromised server could give its own key, collect the shares of *k* persons who confirm and read the capsules, without the help of any recipient.

## The change

- **Owner's browser.** Every sealed share now holds a list next to the share: one hash for each recipient whose key the owner verified. The hash covers the capsule, the key version, the recipient and the key. The format is in the [crypto core README](../../../src/crypto-core/README.md#formats).
- **Trusted person's Mini App.** It opens the share and compares every recipient of the task with the list. If one does not match, it sends nothing and says why, in Russian or Kazakh. A share without the list, made before this change, is refused as well.
- **Server.** It stores which recipients and keys the shares name (`share_recipient`, migration V17). A commit must name exactly the capsule's recipients with VERIFIED keys. A later change of the recipients or of their keys sets `sharesReady` to false, and the cabinet makes new shares. Until then a trusted person is not asked about a recipient whom the shares do not name, so this recipient blocks nobody else.
- **Recipient's Mini App.** Unchanged: the recipient gets the same share package as before.

A server can seal an envelope with its own key in the list, because sealed boxes are anonymous. It gains nothing: it does not know the share to put into it.

## Tests

| What | Where |
|---|---|
| A key of the server, one foreign recipient among approved ones, two recipients with swapped keys, a share moved to another capsule or key version, a share without the list | `share-envelope.test.ts` |
| The format, with a hash computed separately in Python | `share-envelope.test.ts` |
| The Mini App sends no request and explains the refusal | `mini-api.test.ts` |
| A recipient whom only the server calls verified stops the save | `cabinet-api.test.ts` |
| New shares after a recipient's new key or a late acceptance, without an upload; the question about a recipient's code after a new login | `key-update.test.ts` |
| The server refuses shares that name other recipients or keys; shares become outdated after each change | `CapsulesTests` |
| A recipient whom the shares do not name gets nothing and blocks nobody else | `ConfirmationReleaseTests` |

All suites passed on a laptop: 110 tests of the crypto core, 543 of the frontend and 550 of the backend.

## What is left

- **Old shares.** Capsules saved before this change need new shares. If a capsule has a recipient with a VERIFIED key, the cabinet makes them after the owner's next login, when the codes are compared. A release before that gives this capsule to nobody.
- **The list of recipients during an automatic update** comes from the server. A compromised server could add another person of the same owner whose code the owner compared in this session. It cannot add a key of its own. The cabinet shows the recipients of every capsule.
- **Not checked yet:** the whole way on real phones (DIP-50) and against a full stand with the real server.
