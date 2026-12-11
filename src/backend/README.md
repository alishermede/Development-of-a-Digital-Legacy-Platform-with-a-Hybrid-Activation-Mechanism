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

## Modules

Each direct sub-package of `kz.dlp` is a Spring Modulith module; the names follow the components in section 7.3. A module may use only the top-level package of another module, and cycles are not allowed. `ModularityTests` checks this in every build.

| Package | Component (section 7.3) |
|---|---|
| `kz.dlp.contract` | Interfaces and models generated from the contract (open module, ADR 0002) |
| `kz.dlp.shared` | Shared kernel: clocks, errors, security, `/api/v1/health` |
| `kz.dlp.auth` | Identity & Auth |
| `kz.dlp.capsules` | Capsule Service |
| `kz.dlp.trust` | Trust Network Service |
| `kz.dlp.shares` | Share Vault |
| `kz.dlp.activation` | Activation Engine |
| `kz.dlp.notifications` | Notification Service |
| `kz.dlp.telegram` | Telegram Bot Adapter |
| `kz.dlp.audit` | Audit Log |
