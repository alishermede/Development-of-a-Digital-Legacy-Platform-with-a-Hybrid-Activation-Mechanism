# DIP-47: the key check by one tap and new shares after the release

23.12.2026, contract v0.10.0 (types from commit 2f516c1). FR-CRY-10, FR-CRY-15, FR-TRU-07, FR-INV-08. The server side is described in `docs/verification/dip43/invalid-shares.md`.

## What the Mini App does

**Key check (`/mini?key-check=1`).** The parameter is removed from the address, so a reload does not check again. The check runs once per opening. It never registers, replaces or reports a key.

| Result | The person sees |
|---|---|
| Passed | "Ключ на месте"; the app closes after 5 seconds. Only the time when the page is visible counts. A touch, a key or "Остаться в приложении" stops the countdown. A client that cannot close the app shows that it can be closed |
| No key on the phone, a damaged one, another one, or refused by the server | The reason, the advice to check the other phone first, and "Ключа больше нет", which opens the existing report of a loss. The report itself needs its own button |
| No connection, no answer of the storage, 429 | The reason and "Проверить ещё раз"; a loss is not suggested |
| Already reported lost, or no key yet | What to do next |

**A capsule that does not open.** The key is rebuilt before the content is downloaded. If no k shares open the title, the client reports at once. If the shares that open are fewer than k, it sends only the others; otherwise nobody can tell which are bad, and it sends all. Shares with different headers are tried separately, so one false header does not block good shares. When the capsule opens, nothing is reported.

| Answer | Text |
|---|---|
| `REQUESTED` | Trusted persons were asked; whether they answer is not known; the bot will write |
| `NOT_ENOUGH_PERSONS` | Nobody is left to ask, the capsule cannot be opened |
| 429 | New parts can be asked for once a day |
| `SHARES_CHANGED` | A new part arrived, open the capsule again |
| `KEY_NOT_VERIFIED` | The present key was not compared; if no share opens, the capsule was handed over for an earlier key |
| `REPORT_LIMIT` | Asked five times already |
| No answer, 5xx | It is not known whether the request arrived |

**A request for a new share (`SHARE_REQUESTED`).** The card names the owner, says that a new copy of the person's part is needed, that the event is not confirmed again and that nothing else changes. One button sends it. Both kinds of task have the same signature format, so the client refuses a task whose `afterRelease` differs from what the person was asked.

**Cabinet.** A person whose invitation expired has no name: the card says so and offers only the deletion. The history explains `SHARES_REQUESTED` and `SHARE_SENT`.

## Evidence

- `src/mini-shares.test.tsx` (32 tests) runs the screens against the fixture, which follows `InvalidShares` and `Confirmations` of the server and checks the signature with its own encoding. The other tests are in `mini-api`, `mini-launch`, `activation-view`, `person-actions` and `cabinet-pages`. All 446 frontend tests, `tsc -b` and the build pass.
- 27 deliberate faults, each caught. Two were missed at first and got a test: always sending only the shares that do not open, and asking for a confirmation on an old screen after the release.
- Headless Chrome with the production build, the real Telegram SDK and a simulated Telegram bridge, at 320, 390 and 412 px, in Russian and Kazakh: no horizontal overflow; one `web_app_close` event after 5 seconds; none after "Остаться в приложении".

## Not checked

- The real server and bot, and a phone: closing in Telegram for Android and iOS, SecureStorage, TalkBack and VoiceOver (5 seconds may be short for a screen reader).
- The Kazakh texts need a fluent reader.
- A capsule with a damaged title looks like a capsule with bad shares: the client asks for new shares, which cannot help.
