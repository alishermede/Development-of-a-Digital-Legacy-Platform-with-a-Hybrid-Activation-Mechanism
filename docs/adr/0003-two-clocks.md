# ADR 0003. Two clocks: business time and security time

- Status: Proposed
- Date: 10.12.2026
- Task: DIP-36

## Context

The full activation process takes weeks: missed check-ins, escalation, confirmations by trusted persons and the waiting period. To show it in a few minutes the `demo` profile runs time faster: 1 day = 10 seconds (contract v0.3.1, "Two clocks" and "Demo mode").

If all code used one accelerated clock, security checks would break: a session would end in seconds, a Mini App `initData` signed a minute ago would look days old, and an invitation token would expire before the person opens it. In the other direction, a check that trusts accelerated time could accept old signatures. Security time must therefore never be accelerated.

## Decision

1. **Two types, not two `Clock` beans.** The package `kz.dlp.shared.clock` (a named interface of the module `shared`) defines two interfaces, `BusinessClock` and `SecurityClock`, each with `Instant now()` and `Clock clock()`; `BusinessClock` also tells whether it is the demo clock (`demo()`, shown in `/health`). Because they are different types, the wrong clock cannot be injected by mistake, which two beans of type `java.time.Clock` with qualifiers would allow.

2. **What each clock drives** (from the contract):

   | `BusinessClock` (accelerated in `demo`) | `SecurityClock` (never accelerated) |
   |---|---|
   | Check-in schedule and escalation stages | `auth_date` of Mini App `initData` (1 hour) |
   | Answer windows for check-ins, confirmations and cancellation | Sessions and CSRF tokens |
   | Waiting period | Invitation and check-in token expiry |
   | Capsule release delay | Key-check challenges, `issuedAt` of confirmations |
   | Times in `ActivationState`, `CheckInPage`, `AuditEvent`, `RecipientCapsule.availableFrom` | Pending upload expiry (24 hours), rate limits |

   The contract calls the second clock the *real clock*; in code it is `SecurityClock`.

3. **Implementations.**
   - `SecurityClock`: the system UTC clock in every profile (`SystemSecurityClock`).
   - `BusinessClock` outside `demo`: the same time as `SecurityClock` (`RealBusinessClock`).
   - `BusinessClock` in `demo` (`DemoBusinessClock`): starts at the current time and runs at speed 8640 (1 day = 10 seconds; property `dl.demo.clock-speed`). The speed is a decimal from 1 to 86400, as in the contract, and the arithmetic is exact, so long runs do not drift or overflow. `/dev/clock` changes the speed without a jump in time, and `/dev/clock/advance` moves it forward, but never past 9999-12-31T23:59:59Z (later times need more than four year digits in ISO 8601); a larger step is rejected with 422. Every answer window lasts at least 15 seconds of `SecurityClock` time, so a person can still press the button.
   - Tests use a manually moved clock (`MutableSecurityClock` in the test sources).

4. **Rule.** An ArchUnit test (`ClockRuleTests`) fails the build if any class except `SystemSecurityClock` reads the system clock: `now()` of any `java.time` type without a `Clock` argument (for example `Instant.now()` or `LocalDate.now(zone)`), `Clock.system*()`, `System.currentTimeMillis()` or `new Date()`. `now(clock)` with one of the two clocks is allowed. The generated contract code is checked too.

5. **The demo endpoints** exist only in the `demo` profile and only on a second connector (property `dl.demo.dev-port`, 8081 by default) that is reachable only from this machine. It listens on `127.0.0.1`. In Docker it listens on `0.0.0.0` inside the container, because a port bound to the container's own loopback cannot be published, and `compose.demo.yaml` publishes it on `127.0.0.1` of the host; any other address (`dl.demo.dev-address`) stops the start-up. They need the demo token in the header `X-DL-Demo-Token`: `DL_DEMO_TOKEN` in `.env`, at least 32 characters; without it the application does not start. The port alone is not enough, because a web page open in the presenter's browser can also send requests to `127.0.0.1`; it cannot add the header without a CORS preflight, which the server never allows. The dev port serves nothing but `/api/v1/dev/**`. On the main port `/dev` gets the same 401 as without the profile, so the outside cannot tell that the profile is on. The tunnels (Tailscale Funnel, Cloudflare Quick Tunnel) point only to the web server of the development stand (`compose.stand.yaml`, DIP-40). It passes `/api/v1` to the main port and answers `/api/v1/dev/**` with 404 itself, whatever the profile.

6. **The owner's clock** (contract v0.9.0, DIP-40). Testers of one stand cannot use the shared demo clock: it is reachable only from the stand's machine, and a jump would move every owner's process at once. So in the `demo` profile an owner can move only their own process, through the public address with the owner session and CSRF (`/dev/owner-clock`, the page `/clock`). A move does not touch either clock. It shifts the stored business times of that owner's process back: the schedule, the last answer, the waiting period, the confirmations, the release times and the recipients' notices (`OwnerClockStore.MOVED`). The events that fall within a move are processed one by one, each at its own moment, under the same locks as the periodic job. Real-clock values never move. A test lists every timestamp column of the database and fails until a new one is declared moving or fixed. The shared `/dev/clock` keeps the rules of point 5.

## Checked

Implemented in DIP-36 (11.12.2026): points 1–4 with the clocks, point 5 with the security configuration. Tests: the demo clock (1 day in 10 seconds, speed change without a jump, exact fractional speed, 30 days at the maximum speed, values outside the contract and steps past the latest time rejected), the beans in both profiles, and the rule, which finds all five ways of reading the system clock in a test fixture and accepts `now(clock)`. Point 5 is tested over real HTTP (`DemoAccessTests`): the dev connector listens on `127.0.0.1` only, `/dev/clock` needs the right token, the main port answers 401 even with the token, the dev port serves nothing else, and a wrong speed or duration gives 422. In Docker (`tests/docker`, also in CI) every published port is bound to `127.0.0.1`, and over HTTP from the host `/dev/clock` answers only on port 8081 and only with the token. On 14.12.2026 ports 8080, 8081 and 8025 answered on `127.0.0.1` and refused connections on the machine's network address.

One point found while writing it: a check of the client address is not enough for "localhost only". Both tunnels run on the same machine and forward requests from `127.0.0.1`, so a request from the internet would look local. Hence the separate port in point 5.

## Consequences

- Quartz fires triggers by real time. Business events therefore must not become Quartz triggers at business times. Instead one periodic job processes all events whose business time has come (`dueAt <= businessClock.now()`), and `/dev/clock/advance` runs the same processing at once. The details belong to the activation engine (DIP-38).
- Because of the 15-second minimum the demo is only a visual check. Timings are compared with the Monte Carlo model through `/dev/clock/advance`, as the contract says.
