# ADR 0002. Contract-first API with generated Spring interfaces

- Status: Proposed
- Date: 10.12.2026
- Task: DIP-36

## Context

`prototype/api/openapi.yaml` is the only source of truth for the API. The web application and the Mini App will generate their TypeScript types from it (section 5.6); the frontend does not call the API yet. If the backend described the API by hand, the two sides could drift apart without anyone noticing.

## Decision

1. **Generation.** `openapi-generator-maven-plugin` 7.28.0, generator `spring`, runs in every build from `../../prototype/api/openapi.yaml` (property `dl.openapi.spec`). The output stays in `target/` and is never committed. Packages: `kz.dlp.contract.api` and `kz.dlp.contract.model`.

2. **Options.**

   | Option | Value | Reason |
   |---|---|---|
   | `interfaceOnly` | true | Only interfaces and models; controllers are ours |
   | `useSpringBoot4`, `useJackson3` | true | Spring Boot 4.2 uses Jackson 3 |
   | `useTags` | true | One interface per tag: `AuthApi`, `CapsulesApi`, `SystemApi` and so on |
   | `requestMappingMode` | `api_interface` | The base path `/api/v1` comes from `servers` in the contract |
   | `skipDefaultInterface` | true | A controller that implements an interface must implement every operation, or the build fails. Interfaces without a controller are not mapped at all. No example payloads from the contract reach the server |
   | `useBeanValidation` | true | Limits from the contract (`minimum`, `pattern`, `maxLength`) are checked before the controller |
   | `generateJsonIncludeAnnotations`, `optionalNonNullPropertyJsonInclude` | true, `NON_NULL` | The contract has no nullable fields; an absent optional field is left out of the response instead of being sent as `null` |
   | `generateJsonSetterNullsAnnotations`, `optionalNonNullPropertyJsonSetterNulls` | true, `FAIL` | An explicit `null` in a request is rejected with 422 `INVALID` (the error handler turns every 400 into 422, as the contract says) |
   | `useJspecify` | true | `org.springframework.lang.Nullable` is deprecated in Spring Framework 7 |
   | `hideGenerationTimestamp` | true | The same contract gives the same code |
   | `openApiNullable`, `documentationProvider`, `annotationLibrary` | false, none, none | No extra libraries; the contract file itself is the documentation |

3. **Controllers.** One controller per tag implements the generated interface. A controller does not add paths that are not in the contract.

   Exception: `FileExportController` maps the contracted `file-exports` endpoints directly. A generated binary-body parameter would be materialized before authorization, size/capacity checks and the total upload deadline. POST therefore uses servlet nonblocking `ReadListener`/`AsyncContext` instead; paths, request/response shapes and status codes stay defined in OpenAPI and covered by HTTP tests. The capability GET/HEAD/DELETE are in the same small controller.

4. **Contract tests.** `openapi-request-validator-mockmvc` 3.0.0 (test scope) checks real responses against the same file. Each endpoint gets at least one such test when it is implemented.

5. **Order of work.** An API change is first a pull request to `openapi.yaml`, then code. Because the interfaces are generated in every build, code that does not match the contract does not compile.

## Checked

On 10.12.2026 with contract v0.3.1 (42 paths, 53 operations): 9 interfaces and 50 models are generated without errors, compile without warnings and serve `GET /api/v1/health` through `SystemApi`. The validator accepts the response and rejects a path that is not in the contract (`validation.request.path.missing`).

What the generator produces for the less common parts of the contract:

- Base64 fields (`format: byte`) become `byte[]`; `equals` uses `Arrays.equals`.
- Capsule content (`application/octet-stream`, `format: binary`) becomes `org.springframework.core.io.Resource`, which Spring reads as a stream, not as one 50 MB array.
- The Telegram webhook body (`type: object`) becomes `Object`; the controller converts it to the Telegram `Update` type (ADR 0004).
- Jackson 3 keeps its annotations in `com.fasterxml.jackson.annotation`; the generated imports are correct.

## Consequences

- The backend compiles only against contract v0.3.1. Contract v0.1.0 had no `SystemApi`, so the backend was merged after PR #40.
- Because operations are grouped by tag, the tag decides which controller implements an operation. The demo clock endpoints were first tagged `system` together with `/health`; one controller would then have had to implement both in every profile. They now have their own tag `dev` (PR #40), so `DevApi` is implemented by a controller that exists only in the `demo` profile (ADR 0003).
- The validator 3.0.0 uses Jackson 2 inside (for the OpenAPI parser). It is only on the test class path, next to Jackson 3, and does not reach the application.
