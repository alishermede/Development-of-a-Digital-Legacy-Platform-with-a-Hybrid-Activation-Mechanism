# ADR 0005. Data access with JdbcClient instead of JPA

- Status: Proposed
- Date: 11.12.2026
- Task: DIP-36; checks 1 and 2 in DIP-39 (15.12.2026)

## Context

Sections 5.1 and 5.5 named Spring Data JPA for data access. The backend skeleton was built with `spring-boot-starter-jdbc` and Flyway, without JPA, and the first migration and its tests use `JdbcClient`. This record states the choice, the reasons and what must be checked before it is accepted.

Facts of the project that matter here:

- **The server does not understand the secret data.** By NFR-SEC-01 and the contract it stores opaque bytes: ciphertext, sealed shares, wrapped keys, signatures. The rest is an ordinary relational model in plain form: owners, sessions, persons with names and phone numbers, roles, invitations, activations, check-ins, confirmations and the audit log. The model is not deep, and most of its changes are transitions of the state machine (section 7.5).
- **Large values in the same database.** Capsule content is stored in `bytea` (section 5.2). The contract allows up to 50,000,029 bytes of ciphertext (`PUT /capsules/{id}/content` answers 413 above that).
- **Compare-and-write operations.** `PUT /capsules/{id}/shares` commits content, title, wrapped key and shares in one transaction, only if `keyVersion` and `uploadId` match the pending upload. A re-split of the current key (`keyVersion` equal to the current one, no `uploadId`) has no `uploadId` to compare.
- **Due events in a fixed order.** Business-time events are processed by one periodic job and by `/dev/clock/advance` (ADR 0003). For `advance` the contract requires processing in the calling thread, by due time, then by owner ID, then by event type, so that every run gives the same sequence.
- **The schema is managed by Flyway**, not generated from entities.

## Options

| Option | For | Against |
|---|---|---|
| Spring Data JPA (Hibernate) | Mapping and change tracking; `@Version`, locks and native queries; `ddl-auto=validate` compares the mapping with the schema at start-up | Hidden behaviour: flush at unexpected moments, N+1 queries, lazy loading errors outside a transaction. A `byte[]` field is loaded with its entity unless bytecode enhancement or a separate entity is used |
| Spring Data JDBC with `JdbcClient` | Ready repositories for simple tables | An aggregate is always read whole, with all columns; there is no lazy loading. Two styles of data access in one project |
| `JdbcClient` only | One style; every query is visible in the code; already in the project | More hand-written code |
| jOOQ | Type-safe SQL checked at compile time | One more code generation step next to the contract generation (ADR 0002) |

## Decision

1. Data access uses `JdbcClient` (Spring Framework, from `spring-boot-starter-jdbc`) with explicit SQL. No JPA and no Spring Data repositories.
2. The schema changes only through Flyway migrations in `src/main/resources/db/migration`.
3. Capsule content is not read together with the capsule. It is read and written only through the `FileStorage` interface (section 5.2), so a list of capsules never loads content.
4. Every change of an owner's configuration (capsules, persons, settings, uploads and shares) first locks the owner's row with `select id from owner where id = ? for update` and then compares and writes. Two commits of the same upload, two re-splits, or a commit and a change of k therefore run one after the other, and each sees what the other wrote. This was chosen in DIP-39 after check 2 below.
5. Due events are processed under mutual exclusion: at any moment only one caller (the periodic job or `/dev/clock/advance`) processes events, in the order the contract gives, for example under one PostgreSQL advisory lock. `FOR UPDATE SKIP LOCKED` is not used for this, because it would let the job and `advance` share out the events between them and the order would change from run to run.

## Reasons

Facts:

- The secret data is opaque bytes, so the main benefits of JPA (object graphs, change tracking, cascades) apply only to the plain part of the model.
- The two hard places in the contract, compare-and-write and ordered processing of due events, are single SQL statements or locks that are easiest to write and review as SQL.
- `JdbcClient` is already in the project, so nothing is added.

Judgments:

- Every query is visible in the code, so a review can check that each query on owner data has `owner_id = ?` in its `WHERE` (NFR-SEC-10).
- There is less hidden behaviour: no flush at an unexpected moment, no N+1 queries, no lazy loading outside a transaction.

The size of capsule content alone does not decide between JPA and JDBC: with Spring Data JDBC a content column in an aggregate would be read whole as well. It is a reason for point 3 and for `JdbcClient` only over Spring Data JDBC.

## Downsides

- More hand-written code: SQL text and mapping of rows to objects.
- Mistakes in SQL and mapping are found by tests, not by the compiler, and there is no start-up check like `ddl-auto=validate`. The tests run on PostgreSQL 18 with Testcontainers, which reduces this risk.
- JPA can do points 4 and 5 too (`@Version`, locks, native queries). The choice is about which is simpler for these tasks, not about what JPA cannot do.

## To check before Accepted

Three checks on Testcontainers. Owner registration and login (DIP-38) use none of them. Checks 1 and 2 were made in DIP-39 on 15.12.2026, check 3 in DIP-43 on 17.12.2026.

1. **Writing and reading 50 MB of `bytea` through `JdbcClient`: memory used per request, and whether the PostgreSQL JDBC driver can return `bytea` as a stream.** Result: the driver writes from a stream without a copy (`setBinaryStream` with the length: 0 MiB allocated for 50,000,029 bytes), but reads the whole value into memory even through `getBinaryStream` (143 MiB allocated). So `DatabaseFileStorage` reads the content in slices of 1 MiB with `substring`, each in its own short query, and the column is stored outside the row without compression (`STORAGE EXTERNAL`), so a slice fetches only its own chunks. The upload is counted into a temporary file and then written from a stream. A test uploads and downloads 50,000,029 bytes, and the server threads allocate less than 16 MiB for the upload. The measurements are in the [DIP-39 report](../verification/dip39/capsules.md#measurements-for-adr-0005-check-1).
2. **Committing shares: of two concurrent commits with the same `uploadId` exactly one succeeds; of two concurrent re-splits of the current key exactly one succeeds.** Result: with the owner lock of point 4, of two commits of the same upload one gets 204 and the other 409 `STALE_UPLOAD`. Two re-splits of the current key both get 204: they run one after the other, and each replaces the whole share set, so the stored set is one of the two and never a mix. Refusing the second re-split would protect nothing, because both are valid splits of the same key for the same holders. The test is `CapsulesTests.concurrentCommitsNeverMixTwoShareSets`.
3. Due events: the periodic job and `/dev/clock/advance` never process events at the same time, and the order is the same from run to run. Result: each event is processed in its own transaction under one advisory lock and is always the first in the order of the contract (ADR 0006). Two callers at once processed the check-ins of five owners, each exactly once (`ActivationProcessTests.twoProcessorsAtOnceSendEveryCheckInOnce`).

## Consequences

- Section 5.1 (rationale) and the summary table 5.5 name `JdbcClient` instead of Spring Data JPA; the component diagram (section 7.3) shows PostgreSQL with `JdbcClient` and Flyway.
- `V1__owner_and_session.sql`, `V2__pending_registration.sql` and their tests (`DatabaseMigrationTests`) already follow this record, and so does the `auth` module (DIP-38).
- `V3__capsules_persons_shares.sql` and the modules `capsules`, `trust`, `shares` and `activation` (DIP-39) follow it too. The owner lock is `kz.dlp.shared.data.OwnerLock`.
