# Tests

Automated tests and test materials. The test levels, metrics M1–M12 (including M1b) and evaluation scenarios E1–E11 are defined in `docs/09-verification-plan.md`; usability materials are in `docs/usability/`.

Unit and integration tests live next to the code they test; this folder holds the tests and models that stand apart from it.

| Location | Content | Task |
|---|---|---|
| [`src/crypto-core/test/`](../src/crypto-core/test/) | Unit tests and known test vectors of the Crypto Core (`npm test` in `src/crypto-core`) | DIP-29 |
| [`src/backend/src/test/`](../src/backend/src/test/) | Backend tests: modules, clocks, security, error format, migrations on PostgreSQL with Testcontainers (`./mvnw verify` in `src/backend`); see the [report](../docs/verification/dip36/backend-skeleton.md) | DIP-36 |
| [`src/backend/src/test/java/kz/dlp/activation/`](../src/backend/src/test/java/kz/dlp/activation/) | Evaluation on the real engine, the proposed system against the baseline (and, in E1–E3 and M1b, against a timer with the same waiting period): scenarios E1–E5 and E7–E11 (`EvaluationScenariosTests`, `EvaluationRestartTests`) and M1b (`FalseActivationSimulationTests`); see the [report](../docs/verification/dip43/evaluation-scenarios.md) | DIP-43 |
| [`telegram-compat/`](telegram-compat/) | TelegramBots with Spring Boot 4.2 against a local stand-in for the Bot API (ADR 0004); run by hand before updates | DIP-36 |
| [`docker/`](docker/) | Docker Compose publishes ports only on `127.0.0.1`; the development stand (backend and web server) starts with the demo profile; through the web server an owner registers, logs in, invites a person, creates a capsule and uploads 5 MB; the pages work in Chrome under their Content-Security-Policy | DIP-36, DIP-40 |
| [`notifications/`](notifications/) | Analyser of notification delivery measurements | DIP-27 |
| [`simulation/`](simulation/) | Pre-defense design model; Monte Carlo sensitivity model and proposed H1 (`dip32/`); 20 scenarios of the models for the backend (`dip49/`) | DIP-32, DIP-49 |
| [`formal/activation/`](formal/activation/) | TLA+ model of the activation process, properties S1-S5 and broken variants, checked with TLC (`run.sh`); see the [report](../docs/verification/dip30/tla-activation.md) | DIP-30 |
| [`load/`](load/) | The whole server with 1,000 concurrent owners, with killed processes, and restored from an encrypted backup; run by hand, see the [results](../docs/verification/load-and-recovery.md) | — |
| `e2e/` (planned) | Playwright scenarios S1–S8 | — |

## Pre-defense design model

Run `node tests/simulation/pre-defense-model.cjs` from the repository root. It creates `docs/verification/pre-defense-model-results.md`: seeded M1b sensitivity cells and notification outage/recovery/cancellation guard checks. This standalone design model is not the backend implementation, a cryptographic proof, a gateway integration test or a performance benchmark.
