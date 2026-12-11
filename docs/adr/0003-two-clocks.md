# ADR 0003. Two clocks: business time and security time

- Status: Proposed
- Date: 10.12.2026
- Task: DIP-36

## Context

The full activation process takes weeks: missed check-ins, escalation, confirmations by trusted persons and the waiting period. To show it in a few minutes the `demo` profile runs time faster: 1 day = 10 seconds (contract v0.3.1, "Two clocks" and "Demo mode").

If all code used one accelerated clock, security checks would break: a session would end in seconds, a Mini App `initData` signed a minute ago would look days old, and an invitation token would expire before the person opens it. In the other direction, a check that trusts accelerated time could accept old signatures. Security time must therefore never be accelerated.

## Decision

1. **Two types, not two `Clock` beans.** The module `shared` defines two interfaces, `BusinessClock` and `SecurityClock`, each with `Instant now()` and `Clock clock()`. Because they are different types, the wrong clock cannot be injected by mistake, which two beans of type `java.time.Clock` with qualifiers would allow.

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
   - `SecurityClock`: the system UTC clock in every profile.
   - `BusinessClock` outside `demo`: the same time as `SecurityClock`.
   - `BusinessClock` in `demo`: starts at the current time and runs at speed 8640 (1 day = 10 seconds); `/dev/clock` changes the speed and `/dev/clock/advance` moves it forward. Every answer window lasts at least 15 seconds of `SecurityClock` time, so a person can still press the button.
   - Tests use a fixed or manually moved clock for each type.

4. **Rule.** An ArchUnit test fails the build if code outside the clock implementations calls `Instant.now()`, `LocalDate.now()`, `LocalDateTime.now()`, `OffsetDateTime.now()`, `ZonedDateTime.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()` or `Clock.systemDefaultZone()`.

5. **The demo endpoints** exist only in the `demo` profile and only on a second connector bound to `127.0.0.1` (a separate port), and need the demo token. The tunnels (Tailscale Funnel, Cloudflare Quick Tunnel) point only to the main port.

## Checked

Nothing is implemented yet; this record fixes the design before step 4 of DIP-36.

One point found while writing it: a check of the client address is not enough for "localhost only". Both tunnels run on the same machine and forward requests from `127.0.0.1`, so a request from the internet would look local. Hence the separate port in point 5.

## Consequences

- Quartz fires triggers by real time. Business events therefore must not become Quartz triggers at business times. Instead one periodic job processes all events whose business time has come (`dueAt <= businessClock.now()`), and `/dev/clock/advance` runs the same processing at once. The details belong to the activation engine (DIP-38).
- Because of the 15-second minimum the demo is only a visual check. Timings are compared with the Monte Carlo model through `/dev/clock/advance`, as the contract says.
