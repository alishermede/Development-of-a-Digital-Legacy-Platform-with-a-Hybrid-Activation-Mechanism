# DIP-36: backend skeleton

Updated 14 December 2026. Owner: Alisher Medebaev. Code: [`src/backend`](../../../src/backend/); architecture: section 7.3; decisions: [ADR 0001–0005](../../adr/).

## Environment

| Item | Local (Windows) | GitHub Actions (`backend.yml`) |
|---|---|---|
| JDK | 25.0.2, compiled with `release=21` | Temurin 21.0.13 |
| Docker | Docker Desktop 4.65.0, Engine 29.2.1 | Engine 29.4.2 |
| PostgreSQL in tests | 18.7 (`postgres:18-alpine`, Testcontainers 2.0.5) | 18.7 |
| Build | `./mvnw clean verify` (Maven 3.9.16 through the wrapper) | `./mvnw -B -ntp verify` |

## Risk checks before the code (10.12.2026)

| Risk | Result | Record |
|---|---|---|
| Spring interfaces generated from `openapi.yaml` compile with Spring Boot 4.2 and Jackson 3 | OpenAPI Generator 7.28.0 produces 9 interfaces and 50 models from contract v0.3.1 without warnings; `/api/v1/health` is served through the generated `SystemApi` | ADR 0002 |
| Testcontainers with PostgreSQL works locally and in GitHub Actions | PostgreSQL 18.7 starts in both places; Flyway connects to it | ADR 0001 |
| TelegramBots works with Spring Boot 4 | Version 10.4.0 passes 4 of 4 tests against a local stand-in for the Bot API ([`tests/telegram-compat`](../../../tests/telegram-compat/)). The webhook starter is not used because of its design, not because of compatibility | ADR 0004 |
| The response validator works with Spring Boot 4 | `openapi-request-validator` 3.0.0 accepts the health response and rejects a path that is not in the contract | ADR 0002 |

## Tests in the build

92 tests, all passed on 14.12.2026 (`./mvnw clean verify`). The tests that need a database share one PostgreSQL container, and Flyway applies the migrations to it once.

| Test class | Tests | What it checks |
|---|---|---|
| `ModularityTests` | 2 | The ten modules of section 7.3 exist; no module uses classes outside the top-level package of another module; there are no cycles |
| `ClockRuleTests` | 3 | No production class except `SystemSecurityClock` reads the system clock; the rule finds all five ways of reading it in a test fixture and accepts `now(clock)` |
| `ClockConfigurationTests` | 2 | Outside the `demo` profile business time is real time; the `demo` profile accelerates only business time |
| `DemoBusinessClockTests` | 10 | 1 day passes in 10 seconds at the default speed; a speed change does not move time; fractional speeds are exact; `advance` moves only business time and never past 9999-12-31T23:59:59Z; 30 days at the maximum speed do not overflow; values outside the contract are rejected |
| `SystemControllerTests` | 2 | `/health` reports whether the business clock is the demo clock; the version is the commit ID, or the project version for a build outside git |
| `ApplicationTests` | 2 | The application connects to PostgreSQL 18; `/health` is served through the generated interface and shows the commit the build came from, or the project version for a build outside git |
| `ContractValidationTests` | 3 | The health response and the 401 problem for an unknown session match the contract; the validator rejects a path that is not in the contract |
| `ApiExceptionHandlerTests` | 10 | Every error is `application/problem+json` with `type`, `status` and `code`; malformed JSON, wrong types, explicit `null` and out-of-range values give 422 `INVALID` and name only the fields; an unexpected error reveals nothing; HTML clients also get problem JSON |
| `SecurityTests` | 10 | Over real HTTP: only `GET /api/v1/health` is open, with `nosniff` and `no-store` and without cookies; other paths, unknown paths and `/error` get 401; `/dev/clock` does not exist without the `demo` profile; a URL rejected by the firewall gives 422 |
| `DevConnectorTests` | 7 | The dev connector listens on `127.0.0.1`, or on `0.0.0.0` for a container; any other address (another IP, a host name, IPv6, empty) stops the start-up |
| `DemoTokenTests` | 2 | The application does not start with a missing or short demo token; only the same token matches |
| `DemoAccessTests` | 19 | In the `demo` profile over real HTTP: the dev connector listens on `127.0.0.1` only; `/dev/clock` needs the right token; the main port answers 401 even with the token; the dev port serves nothing else; a wrong speed or duration gives 422 |
| `DatabaseMigrationTests` | 20 | The migrations apply; email is unique, and a different case before `@` is another account; the `owner` table rejects 15 values outside the contract (KDF parameters, salt and key lengths, language, emails with spaces, non-ASCII, two `@`, an upper-case domain, empty or missing values); a session keeps only 32-byte hashes and must end after it starts; deleting an owner deletes their sessions |

## Docker (14.12.2026)

Docker Desktop 4.65.0 (Engine 29.2.1) on Windows; the same scripts run in GitHub Actions (job `docker` of `backend.yml`; since DIP-40 the workflow `docker.yml`).

| Check | Result |
|---|---|
| `tests/docker/check-ports.sh` | Compose with the demo file publishes 8080, 8081 and 8025, all on `127.0.0.1`. With one port changed to `"8025:8025"` the script fails, as it should |
| `tests/docker/smoke.sh` | The image builds; PostgreSQL, Mailpit and the backend become healthy; `/health` answers `{"status":"UP","version":"0beb36d","clock":{"demo":true}}`; `/auth/session` gets 401; `/dev/clock` gets 401 on port 8080 with the token, 401 on port 8081 without it and 200 with it. It runs as the Compose project `digital-legacy-smoke`; afterwards none of its containers or volumes are left |
| Build without `.git` (only the build context copied, as from a source archive) | The image builds and `/health` shows the project version `0.1.0-SNAPSHOT`; `ApplicationTests` and `SystemControllerTests` pass |
| Network address of the machine | With the demo profile running, ports 8080, 8081 and 8025 answered on `127.0.0.1` and refused connections on the Wi-Fi address of the same machine |
| Container user | The backend runs as `app` (uid 999), not as root |

## What is not checked yet

- No endpoint of the owner, the Mini App or the bot is implemented; they answer 401. Registration and login come with DIP-38.
- The network check was made from the same machine on its own network address, not from a second computer.
- Docker Engine on Linux older than 28.3.3 is not supported (see the backend README); it was not tested.
- The checks of ADR 0005 (50 MB `bytea`, concurrent commits of shares, order of due events) run at the start of DIP-38.
- `tests/telegram-compat` is not part of the CI build; it is run by hand before an update of Spring Boot or TelegramBots.
