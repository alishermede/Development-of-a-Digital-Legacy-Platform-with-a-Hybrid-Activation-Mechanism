# ADR 0001. Build tool and versions

- Status: Proposed
- Date: 10.12.2026
- Task: DIP-36

## Context

Section 5.1 chose Java 21 and Spring Boot 4.1. Spring Boot 4.2.0 was published on 19.11.2026. Open-source support of 4.1.x ends on 31.07.2027 and of 4.2.x on 31.12.2027 [1]. The defense and the following maintenance fall inside 2027, so 4.1 would leave the project without free patches before the end.

The backend is built and tested by two people on Windows and in GitHub Actions, so the build must not depend on a locally installed tool.

## Decision

| Item | Version | Source of the version |
|---|---|---|
| Java | 21 (LTS), `maven.compiler.release=21` | `java.version` in `pom.xml` |
| Spring Boot | 4.2.0, parent `spring-boot-starter-parent` | Maven Central |
| Spring Framework, Spring Security, Jackson 3, Flyway, PostgreSQL JDBC, Testcontainers, JUnit | 7.1.0, 7.2.0, 3.1.8, 12.11.0, 42.7.14, 2.0.5, 6.1.3 | Managed by Spring Boot 4.2.0, not set in `pom.xml` |
| Maven | 3.9.16 through Maven Wrapper 3.3.4 (`mvnw`, `mvnw.cmd`) | Maven 4 has only release candidates |
| PostgreSQL | 18 (`postgres:18-alpine`) in tests and Docker Compose | Docker Hub |
| Container images | `eclipse-temurin:21-jdk` (build) and `eclipse-temurin:21-jre` (run), Ubuntu 26.04; Mailpit `axllent/mailpit:v1.35.1` | Docker Hub |
| OpenAPI Generator | 7.28.0 | ADR 0002 |
| Spring Modulith | 2.2.0 through `spring-modulith-bom`, the line released together with Spring Boot 4.2 [2] | Module boundaries (section 7.3) |
| ArchUnit | 1.5.1, test scope | Rule against reading the system clock (ADR 0003) |
| openapi-request-validator | 3.0.0, test scope | ADR 0002 |
| Bouncy Castle (`bcprov-jdk18on`) | 1.87, not managed by Spring Boot, so pinned in `pom.xml` | Ed25519, BLAKE2b and Argon2id on the server (DIP-37, `docs/verification/dip37/hashing.md`) |

Rules:

- Only versions that Spring Boot does not manage are written in `pom.xml`, each as a property.
- During the project only patch releases of 4.2 are taken (4.2.x). A move to a new minor line needs a new record.
- Every command in documents and CI uses `./mvnw`, never a local `mvn`.

## Checked

On 10.12.2026, with the contract v0.3.1 from PR #40:

- `./mvnw verify` passes: code generation, compilation, 4 tests, jar.
- Testcontainers 2.0.5 starts `postgres:18-alpine` (server 18.7) on Docker Desktop 29.2.1 (API 1.53) on Windows; Flyway 12.11.0 connects to it.
- The local JDK is 25; `release=21` keeps the code on the Java 21 API. GitHub Actions with Temurin 21 is the reference build.
- The same build passes in GitHub Actions (workflow `backend.yml`, Temurin 21.0.13, Docker 29.4.2, PR #41).

## Consequences

- Section 5.1, the summary table 5.5 and `src/README.md` change from 4.1 to 4.2.
- Testcontainers 2 renamed its modules: `testcontainers-postgresql`, class `org.testcontainers.postgresql.PostgreSQLContainer`.
- Spring Boot 4 starters have new names (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`); examples written for Spring Boot 3 do not apply as is.

## References

1. Spring, "Spring Boot support generations" (accessed 10.12.2026). https://api.spring.io/projects/spring-boot/generations
2. Spring, "Spring Modulith support generations" (accessed 10.12.2026). https://api.spring.io/projects/spring-modulith/generations
