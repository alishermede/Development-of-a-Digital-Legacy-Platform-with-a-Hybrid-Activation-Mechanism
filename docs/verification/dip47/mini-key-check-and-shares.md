# DIP-47: the key check by one tap and new shares after the release

23.12.2026, contract v0.10.0 (types from commit 25c2537). FR-CRY-10, FR-CRY-15, FR-TRU-07, FR-INV-08. The server side is described in `docs/verification/dip43/invalid-shares.md`.

## What the Mini App does

**Key check (`/mini?key-check=1`).** The parameter is removed from the address, so a reload does not show the check again. It never registers, replaces or reports a key.

| Result | The person sees |
|---|---|
| Passed | "Ключ на месте"; the app closes after 5 seconds. The result is shown only after the screen is loaded: when an invitation or a request waits for an answer there, or the screen could not be loaded, there is no countdown. Only the time when the page is visible counts. A touch, a key or "Остаться в приложении" stops the countdown. A client that cannot close the app shows that it can be closed |
| No key on the phone, a damaged one, another one, or refused by the server; the same without the button | The reason, the advice to check the other phone first, and "Ключа больше нет", which opens the existing report of a loss. The report itself needs its own button |
| No connection, no answer of the storage, 409, 410, 429, a phone where the cryptography does not run | The reason and "Проверить ещё раз"; a loss is not suggested |
| Telegram can restore the key | Do not report a loss; the app cannot restore the key itself |
| Already reported lost, or no key yet | What to do next |

**Every opening is a check (FR-CRY-10).** Without the parameter the same check runs once, in the background, after the first successful load, if a key is registered and not reported lost. It holds neither the screen nor an action; "Проверить ключ" joins a running check, because a new challenge makes the former one invalid. The card appears only for a fault of the key itself, and the app is never closed. Other failures stay silent. The server has no limit for challenges, so one check per opening is safe. The owners get a message only after a wrong signature (at most once in 24 hours). Therefore the client compares the key with the registered one and verifies its own signature first, and sends nothing if either fails. If a fresh key signs well on the same phone, the stored key is damaged; otherwise the phone is at fault. A loss or a replacement drops a running check: it sends nothing afterwards, because a late challenge may already belong to the new key.

**An unfinished replacement.** The check first finishes a replacement whose answer was lost. A damaged remainder of a replacement does not matter while the registered key is on the phone; it is not deleted. After a reported loss the server has no key, so the leftover is of no use: "Создать и зарегистрировать новый ключ" deletes it, if it is unreadable, and makes a new key. It is kept while the server has a key, when the phone cannot run the cryptography, and when Telegram can restore it.

**A capsule that does not open.** The key is rebuilt before the content is downloaded. If no k shares open the title, the client reports at once. If the shares that open are fewer than k, it sends only the others; otherwise nobody can tell which are bad, and it sends all. Shares with different headers are tried separately, so one false header does not block good shares. When the capsule opens, or its title has a newer format, nothing is reported.

| Answer | Text |
|---|---|
| `REQUESTED` | Trusted persons were asked; whether they answer is not known; the bot will write |
| `NOT_ENOUGH_PERSONS` | Nobody is left to ask, the capsule cannot be opened |
| 429 | New parts can be asked for once a day |
| `SHARES_CHANGED` | A new part arrived, open the capsule again |
| `KEY_NOT_VERIFIED` | The present key was not compared; if no share opens, the capsule was handed over for an earlier key |
| `REPORT_LIMIT` | Asked five times in the last 30 days |
| No answer, 5xx | It is not known whether the request arrived |

**A request for a new share (`SHARE_REQUESTED`).** The card names the owner and leaves the decision to the person: their part is needed, this is not a confirmation of the event, the capsule may open with it, and it should not be sent if the owner is in touch. Persons who never confirmed are asked too, so the text does not speak of a new copy. One button sends it. If only the refresh after it fails, the screen says that the part was sent. Both kinds of task have the same signature format, so the client refuses a task whose `afterRelease` differs from what the person was asked.

**Cabinet.** A person whose invitation expired has no name: the card says so and offers only the deletion. The history explains `SHARES_REQUESTED` and `SHARE_SENT`.

## Evidence

- `src/mini-shares.test.tsx` (80 tests) runs the screens against the fixture, which follows `InvalidShares` and `Confirmations` of the server and checks the signature with its own encoding. The other tests are in `mini-api`, `mini-launch`, `activation-view`, `person-actions` and `cabinet-pages`. All 498 frontend tests, `tsc -b` and the build pass.
- 77 deliberate faults, each caught. They include the 11 that the tests of the first version missed in the review.
- `src/mini-no-crypto.test.ts` replaces the start of libsodium by a failure: a good key is not called damaged.
- Headless Chrome with the production build, the real Telegram SDK and a simulated Telegram bridge, at 320, 390 and 412 px, in Russian and Kazakh: no horizontal overflow; one `web_app_close` event after 5 seconds; none after "Остаться в приложении", with a waiting request, or without the parameter.

## Not checked

- The real server and bot, and a phone: closing in Telegram for Android and iOS, SecureStorage, TalkBack and VoiceOver (5 seconds may be short for a screen reader).
- Restoring a key: Telegram offers `web_app_secure_storage_restore_key`, the app does not use it yet.
- The Kazakh texts need a fluent reader.
- A capsule with a damaged title looks like a capsule with bad shares: the client asks for new shares, which cannot help.
