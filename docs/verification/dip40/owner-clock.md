# DIP-40: verification of the owner's clock and the tester stand

Checked on 18–19.12.2026. Environment:
- Windows 10, Docker 29.2.1, Docker Compose 5.1.0, JDK 25 building for Java 21;
- PostgreSQL 18 in Testcontainers;
- Tailscale Funnel for the live run.

The design is in [ADR 0003, point 6](../../adr/0003-two-clocks.md). The contract is v0.9.0: the tag `owner-clock` in [`openapi.yaml`](../../../prototype/api/openapi.yaml). The guide for testers is in [`scripts/README.md`](../../../scripts/README.md#a-stand-for-testers).

## What it must do

Testers go through the whole cycle by themselves, from registration to the release, without the developer and without waiting for real days.

- **Time.** An owner moves only their own process: by 1–60 days, or to its next event. Other owners' processes do not move.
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

## Results

| # | Check | How | Result |
|---|---|---|---|
| 1 | Every timestamp column of the database is declared moving or fixed | `OwnerClockStoreTests.everyTimestampColumnEitherMovesOrIsDeclaredFixed`: `information_schema` against the 8 moving and 26 fixed columns | Passed. A new column fails the test until someone decides |
| 2 | A move shifts one owner's times only | `OwnerClockStoreTests.aMoveShiftsTheBusinessTimesOfOneOwnerOnly` | Passed |
| 3 | Two owners stay independent | `OwnerClockTests.movingOneOwnersProcessLeavesAnotherOwnerAsItWas`: A moves 31 days | Passed: for A `movedBy` is `P31D`, the next event is the repeated check-in, the state is `CHECK_IN_PENDING` and one Telegram message went out; B is unchanged |
| 4 | The next event walks the process up to the trusted persons | `OwnerClockTests.theNextEventWalksTheCheckInsUpToTheTrustedPersons` | Passed: repeated, final, expired, then `AWAITING_CONFIRMATION`, then 409 `NOTHING_SCHEDULED`; every history time is not later than the owner's now |
| 5 | Only the owner, only 1–60 days | `OwnerClockTests.onlyTheOwnerMovesTheProcessAndOnlyByOneToSixtyDays` | Passed: 401 without a session, 403 without CSRF, 422 `INVALID` for 0 and 61, `P2D` for 2 |
| 6 | No owner's clock without the demo profile | `ActivationProcessTests.theOwnersClockExistsOnlyInTheDemoProfile` | Passed: 404 `NOT_FOUND` |
| 7 | SMTP: a real server only over STARTTLS with a checked certificate; Mailpit gets no credentials | `SmtpSettingsTests` (2 tests) | Passed. Every connection has 10-second timeouts |
| 8 | The web server passes exactly three paths | `smoke.sh` | Passed: the owner's clock without a session is 401 (it reached the backend). `/owner-clock/../clock`, `/owner-clock/..%2Fclock`, `/owner-clock/x` and `/owner-clock/%2F..%2Fclock` are 404. The shared clock stays 404 in every spelling |
| 9 | The page `/clock` | `smoke.sh`, curl | Passed: 200 with the strict Content-Security-Policy of the other pages |
| 10 | Smoke checks never use the real mail server | `smoke.sh` with Gmail in `.env` | Passed: the confirmation email of the check arrived in Mailpit |
| 11 | The tester stand, live | `DL_DEMO_CLOCK_SPEED=1 scripts/dev-stand.sh up --demo --tunnel funnel` with the stand's Gmail in `.env` | Passed. From the internet, `/`, `/clock`, `/mini`, `/checkin` and `/api/v1/health` are 200, and health reports the demo clock. `/api/v1/dev/owner-clock` is 401, `/api/v1/dev/clock` is 404 |
| 12 | Email through Gmail, live | A registration with the stand's own address through the public address | Passed: 201. Mailpit stayed empty, and the backend logged no "An email was not sent" |
| 13 | Scripts | shellcheck, PowerShell parser | Passed. With `--demo` they print the address of `/clock` |

The full backend build: 248 tests, 8 of them new.

## Mutations

Each change was made, the tests were run, and the change was undone.

| Change | Caught by |
|---|---|
| `move` shifts `activation_process` of every owner | `aMoveShiftsTheBusinessTimesOfOneOwnerOnly`, `movingOneOwnersProcessLeavesAnotherOwnerAsItWas` |
| `step` shifts the times but does not call the engine | `theNextEventWalksTheCheckInsUpToTheTrustedPersons`, `movingOneOwnersProcessLeavesAnotherOwnerAsItWas` |

## Not checked

- **A tester in a browser.** The live run checked the routes and the email, not a whole cycle in the cabinet; the HTTP tests cover the operations.
- **Gmail limits.** Google publishes no table for sending through an app password. Third-party sources give about 500 emails a day, which is far more than a test needs. The first emails may land in spam.
- **Phones.** Opening `/clock` and the cabinet from a phone is left to the testers.

## Known limits

- The page shows and moves the time of the logged-in owner only. Trusted persons and recipients answer in the bot and the Mini App; their side follows the owner's process.
- A move does not bring back what the real clock has already ended: an invitation or a phone code expires by the security clock, as on a real stand.
- With `DL_DEMO_CLOCK_SPEED` unset, the demo clock still runs 1 day in 10 seconds. A tester then has 15 seconds of real time to answer a check-in, so `1` is the setting for testers.
