# DIP-40: verification of the owner's clock and the tester stand

Checked on 18–19.12.2026. Environment:
- Windows 10, Docker 29.2.1, Docker Compose 5.1.0, JDK 25 building for Java 21;
- PostgreSQL 18 in Testcontainers;
- Tailscale Funnel for the live run.

The design is in [ADR 0003, point 6](../../adr/0003-two-clocks.md). The contract is v0.9.0: the tag `owner-clock` in [`openapi.yaml`](../../../prototype/api/openapi.yaml). The guide for testers is in [`scripts/README.md`](../../../scripts/README.md#a-stand-for-testers).

## What it must do

Testers go through the whole cycle by themselves, from registration to the release, without the developer and without waiting for real days.

- **Time.** An owner moves only their own process: by 1–60 days, or to its next event. Other owners' processes do not move. With nothing scheduled both operations answer 409 `NOTHING_SCHEDULED` and record no move. The daily repeat of a request that reached no trusted person is not an event of the process, so the owner's clock does not wait for it and cannot jump to it.
- **Who may move it.** Only an owner with a session and the CSRF token. The operations exist only in the `demo` profile; without it an owner gets 404.
- **What stays closed.** The shared demo clock stays reachable only from the stand's machine (ADR 0003, point 5).
- **Email.** It reaches the testers' own mailboxes, and the SMTP password never travels in the clear.

## How a move works

A move changes neither clock. `OwnerClockStore` shifts the stored business times of one owner back by the length of the move. There are eight such columns:
- `activation_process`: `last_answer_at`, `due_at`, `waiting_ends_at`;
- `audit_event.at`;
- `confirmation.received_at`;
- `released_capsule`: `available_at`, `next_notice_at`;
- `released_recipient.notified_at`.

For the process, this looks as if the time had passed.

`OwnerClocks` processes the events that fall within a move one by one, each at its own moment:
1. take the lock of due events, then the owner lock;
2. find the owner's next event;
3. shift the times up to it;
4. let the activation engine process it, as the periodic job would.

A move processes at most 100 events. Values of the security clock (sessions, invitations, codes, `created_at`) never move.

**Nothing scheduled (found by QA, 20.12).** `advance` used to add the days even when the owner had no next event, for example before arming or while the process waits for confirmations. On `/clock` every "+N days" answered "Готово" and `movedBy` grew from 0 to 1, 8 and 38 days while nothing happened. Now `advance` answers 409 `NOTHING_SCHEDULED`, like `next-event` (contract v0.9.0), and the move counter does not change. A move that starts with an event and processes the last one still adds the rest of its days, as before.

**The refusal and the first move are one step (review of 20.12).** The first fix checked for a next event in one transaction and moved in later ones. Something that took the schedule away in between left `advance` to add the whole move to a process that waited for nothing. Three things end a schedule: the process stops because too few trusted persons who can confirm remain, the final check-in expires (the process then waits for confirmations, or, after a cancellation without new capsule keys, for an answer to the check-in), or the last capsule of a released owner becomes available. (An answer or a cancellation does not: both schedule the next check-in.) Now each step of `OwnerClocks` takes the lock of due events, then the owner lock, and in that one transaction either refuses (first step, nothing scheduled), processes the next event, or moves by the rest of the days. `step` returns which of the three it did, so "nothing scheduled" is no longer the same answer as "no event within the days".

## Errors of the contract

**Operations returned errors that the contract did not declare (final review, 22.12).** For example, `DELETE /capsules/{id}` answers 409 during a check-in, and ten wrong keys turn `PUT /auth/password` and `DELETE /account` into 429, but none of the three was in `openapi.yaml`, so the generated client did not know them. All operations were compared with the code, and the missing responses were added (contract README, corrections 11–15). [`ContractErrorsTests`](../../../src/backend/src/test/java/kz/dlp/ContractErrorsTests.java) now reads the operations from `openapi.yaml` and sends each one a request without credentials, without the CSRF token or `Origin`, with a wrong path parameter and with a broken body; every answer must be declared. The conflicts and limits of single operations are checked in `ActivationProcessTests` and `AuthTests`. Not covered by it: `/dev/clock`, which is on another port, and the parameters of the owner's clock, which needs the demo profile.

## The web server's pages

- **`/clock`** follows the look of the cabinet (`src/frontend` on the client branch: colors, card, buttons, the MURA wordmark with the leaf). The font is the cabinet's when the browser has it, otherwise the cabinet's own fallbacks: the page loads nothing from other origins. When nothing is scheduled the page reads the state of the process and says what it waits for: to start the checks (NOT_ARMED), an answer to the final check-in, the confirmations of the trusted persons, or nothing more after the release. It also turns the four buttons off; a 409 `NOTHING_SCHEDULED` from either button shows its message and reloads the clock.
- **`/favicon.ico`.** Browsers ask for it on every page, and it was a 404 in every console. The web server now has its own icon, `deploy/web/static/favicon.ico` (32×32, the leaf on the cabinet's green). The image copies `deploy/web/static/` before the frontend's `dist`, so a frontend file with the same name (its own `favicon.ico`, say) wins.
- **404 page.** A path that is not a file was an empty 404, and the browser showed its own error page. Caddy's `handle_errors 404` now answers with `404.html` (status 404, the same Content-Security-Policy and headers as the other pages). Only errors of the file server come there: the backend's answers, also its problem+json 404s, and the 404s that the Caddyfile writes for `/api/*` and `/api/v1/dev/*` are responses, not errors.

## Results

| # | Check | How | Result |
|---|---|---|---|
| 1 | Every timestamp column of the database is declared moving or fixed | `OwnerClockStoreTests.everyTimestampColumnEitherMovesOrIsDeclaredFixed`: `information_schema` against the 8 moving and 26 fixed columns | Passed. A new column fails the test until someone decides |
| 2 | A move shifts one owner's times only | `OwnerClockStoreTests.aMoveShiftsTheBusinessTimesOfOneOwnerOnly` | Passed |
| 3 | Two owners stay independent | `OwnerClockTests.movingOneOwnersProcessLeavesAnotherOwnerAsItWas`: A moves 31 days | Passed: for A `movedBy` is `P31D`, the next event is the repeated check-in, the state is `CHECK_IN_PENDING` and one Telegram message went out; B is unchanged |
| 4 | The next event walks the process up to the trusted persons | `OwnerClockTests.theNextEventWalksTheCheckInsUpToTheTrustedPersons` | Passed: repeated, final, expired, then `AWAITING_CONFIRMATION`, then 409 `NOTHING_SCHEDULED`; every history time is not later than the owner's now |
| 5 | Only the owner, only 1–60 days, only with something scheduled | `OwnerClockTests.onlyTheOwnerMovesTheProcessByOneToSixtyDaysAndOnlyWhenSomethingIsScheduled`; `theNextEventWalksTheCheckInsUpToTheTrustedPersons` | Passed: 401 without a session, 403 without CSRF, 422 `INVALID` for 0 and 61; with nothing scheduled 409 `NOTHING_SCHEDULED` for 1, 7 and 30 days, `movedBy` stays `P0D` and no row is written; in `AWAITING_CONFIRMATION` 409 for 7 days and `movedBy` unchanged |
| 5a | A schedule taken away just before the move | `OwnerClocksTests.aProcessUnscheduledJustBeforeTheMoveIsRefusedAndNotMoved`: a test hook in `OwnerClocks` clears the next event after the request and before the first step takes its locks | Passed: 409 `NOTHING_SCHEDULED`, no row in `owner_clock` |
| 6 | No owner's clock without the demo profile | `ActivationProcessTests.theOwnersClockExistsOnlyInTheDemoProfile` | Passed: 404 `NOT_FOUND` |
| 7 | SMTP: a real server only over STARTTLS with a checked certificate; Mailpit gets no credentials | `SmtpSettingsTests` (2 tests) | Passed. Every connection has 10-second timeouts |
| 8 | The web server passes exactly three paths | `smoke.sh` | Passed: the owner's clock without a session is 401 (it reached the backend). `/owner-clock/../clock`, `/owner-clock/..%2Fclock`, `/owner-clock/x` and `/owner-clock/%2F..%2Fclock` are 404. The shared clock stays 404 in every spelling |
| 9 | The page `/clock` | `smoke.sh`, curl | Passed: 200 with the strict Content-Security-Policy of the other pages |
| 9a | `/clock` with nothing scheduled, its new look, the icon and the 404 page | A throwaway Caddy 2.11.9 container on another port with the Caddyfile and the static files (`caddy validate`, curl); headless Chrome with the owner's clock answered by a stub | Passed: "Valid configuration". `/favicon.ico` 200 `image/vnd.microsoft.icon`; `/no-such-file` and `/deep/x/y` 404 `text/html` with the 404 page and the CSP; `/api/other` and `/api/v1/dev/clock` stay empty 404s. With no next event the line is shown and all four buttons are off; a 409 shows its message. No console errors except the 409 and 404 answers themselves. `smoke.sh` now checks these against the real backend (`/api/v1/not-in-contract` with and without a session is a problem+json 404; `advance` with nothing scheduled is 409 and `movedBy` stays `P0D`), and `csp-check.mjs` opens `/clock`; it runs in CI, not locally, because the stand was running on the same ports |
| 9b | `/clock` names what the process waits for, and its buttons stay off when nothing is scheduled, after a successful move and after a 409; a 503 leaves them on while something is scheduled | `node --test tests/docker/clock-page.test.mjs`: headless Chrome, answers of the backend stubbed; part of the workflow `docker.yml` | Passed (3 tests) |
| 10 | Smoke checks never use the real mail server | `smoke.sh` with Gmail in `.env` | Passed: the confirmation email of the check arrived in Mailpit |
| 11 | The tester stand, live | `DL_DEMO_CLOCK_SPEED=1 scripts/dev-stand.sh up --demo --tunnel funnel` with the stand's Gmail in `.env` | Passed. From the internet, `/`, `/clock`, `/mini`, `/checkin` and `/api/v1/health` are 200, and health reports the demo clock. `/api/v1/dev/owner-clock` is 401, `/api/v1/dev/clock` is 404 |
| 12 | Email through Gmail, live | A registration with the stand's own address through the public address | Passed: 201. Mailpit stayed empty, and the backend logged no "An email was not sent" |
| 13 | Scripts | shellcheck, PowerShell parser | Passed. With `--demo` they print the address of `/clock` |
| 14 | Deleting the account leaves no row of the owner (FR-OWN-11; API testing of 20.12, B6) | `ConfirmationReleaseTests.deletingTheAccountDeletesEveryRowOfTheOwner`: a RELEASED owner with a person of both roles still invited, trusted persons and two recipients with keys, a capsule with content, shares, a confirmation and a release notice still due, owner channels, a phone code, the owner's clock and a re-key baseline; the tables come from `information_schema` (every column `owner_id`, `person_id`, `recipient_id`, `capsule_id`, and `id` of `owner`, `person`, `capsule`) | Passed: 204, and none of these tables keeps a row of the owner, its persons or its capsules. Before the deletion each of them held one, except `pending_registration`. Every foreign key of V5–V10 already deletes by cascade, so no migration changed; `contact` and its rows (`lost_key`, `key_change`) belong to the Telegram user, not to the owner, and stay |

The full backend build: 248 tests, 8 of them new. After the fixes of 20.12 (nothing scheduled, the shutdown of the bots): 254 tests, all green. After the API testing fixes of 20–21.12: 320 tests. After the final review of 22.12: 334 tests, all green. After the fixes of the evening of 22.12 (confirmations by the stored shares, declined persons): 347 tests, all green.

## Mutations

Each change was made, the tests were run, and the change was undone.

| Change | Caught by |
|---|---|
| `move` shifts `activation_process` of every owner | `aMoveShiftsTheBusinessTimesOfOneOwnerOnly`, `movingOneOwnersProcessLeavesAnotherOwnerAsItWas` |
| `step` shifts the times but does not call the engine | `theNextEventWalksTheCheckInsUpToTheTrustedPersons`, `movingOneOwnersProcessLeavesAnotherOwnerAsItWas` |
| `advance` skips the check for nothing scheduled | `onlyTheOwnerMovesTheProcessByOneToSixtyDaysAndOnlyWhenSomethingIsScheduled` (200 with `P1D`), `theNextEventWalksTheCheckInsUpToTheTrustedPersons` |
| The first step of `advance` allowed to move a process with nothing scheduled (the check apart from the move) | `aProcessUnscheduledJustBeforeTheMoveIsRefusedAndNotMoved` (no exception, the move recorded) |
| The contract before the corrections of 22.12 | `ContractErrorsTests` (all 4 tests), `tenWrongCurrentKeysBlockThePasswordChangeAndTheDeletion`, `changesWaitUntilTheOwnerAnswersAndTooFewTrustedPersonsStopTheProcess` (status not defined) |
| The key from `capsule_recipient` to `person` checked at once (V3, before 57868da) | `deletingTheAccountDeletesEveryRowOfTheOwner` (`DELETE /account` is 500 on `capsule_recipient_person_id_fkey`) |
| The key from `released_recipient` to `person` without `on delete cascade` (V9) | `deletingTheAccountDeletesEveryRowOfTheOwner` (500 on `released_recipient_person_id_fkey`) |

## Not checked

- **A tester in a browser.** The live run checked the routes and the email, not a whole cycle in the cabinet; the HTTP tests cover the operations.
- **Gmail limits.** Google publishes no table for sending through an app password. Third-party sources give about 500 emails a day, which is far more than a test needs. The first emails may land in spam.
- **Phones.** Opening `/clock` and the cabinet from a phone is left to the testers.

## Known limits

- The page shows and moves the time of the logged-in owner only. Trusted persons and recipients answer in the bot and the Mini App; their side follows the owner's process.
- A move does not bring back what the real clock has already ended: an invitation or a phone code expires by the security clock, as on a real stand.
- With `DL_DEMO_CLOCK_SPEED` unset, the demo clock still runs 1 day in 10 seconds. A tester then has 15 seconds of real time to answer a check-in, so `1` is the setting for testers.
