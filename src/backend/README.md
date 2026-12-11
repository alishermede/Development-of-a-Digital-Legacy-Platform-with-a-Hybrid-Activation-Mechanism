# Backend

Spring Boot 4.2 modular monolith (Java 21): REST API, Identity & Auth, Capsule Service, Trust Network Service, Share Vault, Activation Engine (state machine + Quartz), Notification Service, Telegram Bot Adapter, Audit Log.

Requirements: FR-ACT, FR-INV, FR-NOT, NFR-SEC, NFR-REL. Responsible: Alisher Medebaev.

Decisions: [`docs/adr/`](../../docs/adr/).

## Build

Requires JDK 21 or later and Docker (tests start PostgreSQL 18 with Testcontainers). Maven comes with the wrapper.

```sh
./mvnw verify        # Windows: mvnw.cmd verify
```

The build generates the Spring interfaces and models from [`prototype/api/openapi.yaml`](../../prototype/api/openapi.yaml) into `target/generated-sources/openapi` (ADR 0002). Controllers implement these interfaces; the generated code is never edited or committed.

## Layout

| Package | Content |
|---|---|
| `kz.dlp.contract.api`, `kz.dlp.contract.model` | Generated from the contract |
| `kz.dlp.shared` | Clocks, errors, security, `/api/v1/health` |
