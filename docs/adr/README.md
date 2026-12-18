# Architecture decision records

Each record describes one decision about the backend: the context, the decision, what was checked before taking it and the consequences. A record is not edited after it is accepted; a later record replaces it and says so.

| No. | Decision | Status |
|---|---|---|
| [0001](0001-build-and-versions.md) | Build tool and versions | Proposed |
| [0002](0002-contract-first-code-generation.md) | Contract-first API with generated Spring interfaces | Proposed |
| [0003](0003-two-clocks.md) | Two clocks: business time and security time | Proposed |
| [0004](0004-telegram-integration.md) | Telegram integration without the webhook starter | Accepted |
| [0005](0005-data-access-jdbc.md) | Data access with JdbcClient instead of JPA | Proposed |
| [0006](0006-due-events.md) | Due events in the process table, one periodic Quartz job in memory | Proposed |
