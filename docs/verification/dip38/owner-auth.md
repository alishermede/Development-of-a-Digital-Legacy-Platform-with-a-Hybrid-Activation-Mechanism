# DIP-38: verification of owner registration and login

Checked on 15.12.2026. Environment:
- Windows 10, JDK 25 building for Java 21, Spring Boot 4.2.0;
- PostgreSQL 18 in Testcontainers;
- Docker 29.2.1, Docker Compose 5.1.0;
- CI: Ubuntu with Temurin 21.

The code is the `auth` module of the backend ([`src/backend/src/main/java/kz/dlp/auth`](../../../src/backend/src/main/java/kz/dlp/auth/)), migration `V2__pending_registration.sql` and the email sender of the `notifications` module. It implements the 11 operations of `AuthApi` in contract v0.4.0:
- `prelogin`, `register`, `confirm-email`, `confirm-email/resend`;
- `login`, `logout`, `session`;
- `password`, `recovery/start`, `recovery/complete`;
- `DELETE /account`.

## Rules and their tests

The tests are in [`AuthTests`](../../../src/backend/src/test/java/kz/dlp/auth/AuthTests.java). They send real HTTP requests to the running application and check every answer against the contract. The security clock stands still until a test moves it, and emails are recorded instead of sent.

| Rule | Source | Tests |
|---|---|---|
| An account exists only after the link in the email is opened. Before that, login gets 401 | FR-OWN-01 | `registrationBecomesAnAccountOnlyAfterTheLink` |
| The link works once and for 24 hours of the real clock. A resend makes the previous link invalid and does not extend the 24 hours | Contract, `register`, `confirm-email` | `aNewLinkReplacesTheOldOne`, `aLinkExpiresAfter24HoursAndResendDoesNotExtendIt` |
| An owner ID goes to the first address that confirms; the other registration gets 410 and is deleted | Contract, `register` | `anOwnerIdGoesToTheFirstAddressThatConfirms` |
| The same answers whether or not an address has an account: `register` 201, `resend` 204 and `login` 401. `prelogin` and `recovery/start` give values of the same shape, stable for one address and different for another | NFR-SEC-13 | `registeringAnAddressWithAnAccountChangesNothingAndTellsTheOwner`, `preloginAnswersTheSameWayForAnyAddress`, `recoveryStartAnswersTheSameWayForAnyAddress`, `resendAndLoginAnswerTheSameWayForAnyAddress` |
| Registering an address that has an account changes nothing; its owner gets an email without a link | NFR-SEC-13 | `registeringAnAddressWithAnAccountChangesNothingAndTellsTheOwner` |
| Email: spaces around the address are removed and the domain is not case-sensitive, but the part before `@` is | Contract, "Conventions" | `preloginAnswersTheSameWayForAnyAddress` |
| Values the schema cannot check get 422 and no email: an owner ID that is not UUID v4, a key that is not 32 bytes, a salt that is not 16 bytes, an unknown time zone; a non-ASCII address is refused by the schema | Contract | `valuesTheSchemaCannotCheckAreInvalid` |
| Cookies: `DL_SESSION` with `Path=/api/v1`, `Secure`, `HttpOnly`, `SameSite=Strict`; `DL_CSRF` with `Path=/`, `Secure`, `SameSite=Strict`, readable by the page | Contract, "Authentication" | `loginSetsTheTwoCookiesOfTheContract` |
| A session ends 30 minutes after its last request and 12 hours after login, even when it is used | NFR-SEC-12 | `aSessionEndsAfter30MinutesWithoutARequest`, `aSessionEndsAt12HoursAfterLoginEvenWhenUsed` |
| Every POST, PUT and DELETE with a session needs the CSRF token of that session; without it, or with the token of another session, the answer is 403 `CSRF` | Contract, "Authentication" | `changesWithASessionNeedItsCsrfToken`, `theSessionAndLogout` |
| Requests without a session need an `Origin` of the web application, or get 403 `FORBIDDEN`, also when the path is spelled with an encoded letter (`/auth/%6Cogin`). A stale session cookie does not stop a login | Contract, "Authentication" | `requestsWithoutASessionNeedTheOriginOfTheWebApplication` |
| Logout ends the session and clears both cookies; without a valid session it still clears them | Contract | `theSessionAndLogout` |
| 10 failed logins a minute block the account and the client address. Correct logins do not count. 429 carries `Retry-After` | NFR-SEC-05 | `tenFailedLoginsBlockTheAccountForTheRestOfTheMinute`, `tenFailedLoginsBlockTheClientButCorrectLoginsDoNotCount` |
| At most 3 registration emails per address in 10 minutes | NFR-SEC-05 | `registrationEmailsAreLimitedPerAddress` |
| The client address is the right-most address in `X-Forwarded-For` that is not private, so an address the client writes itself is not used | NFR-SEC-05 | `theForwardedAddressWrittenByTheClientIsNotUsed` |
| A password change checks the current key. It ends the other sessions and replaces the CSRF token of this one; the old key stops working | FR-CRY-03, NFR-SEC-12 | `passwordChangeEndsOtherSessionsAndReplacesTheCsrfToken` |
| Recovery checks the recovery authentication key, sets the new password and ends every session | FR-CRY-09, NFR-SEC-12 | `recoverySetsANewPasswordAndEndsEverySession` |
| Account deletion checks the key and deletes the account with its sessions | FR-OWN-11 (account and sessions only, see below) | `deletingTheAccountNeedsTheKeyAndRemovesEverything` |
| The database holds no key and no token in plaintext, in hexadecimal, in Base64 or in Base64url. Key hashes are Argon2id | NFR-SEC-01, FR-CRY-12 | `theDatabaseHasNoKeyAndNoTokenInPlaintext` |
| A database error names the constraint but has no value of the row, so an unexpected error writes no address into the log | NFR-SEC-07 | `DatabaseMigrationTests.emailIsUnique` (the driver option `logServerErrorDetail=false`; with the option on, the test fails) |
| `pending_registration` has the same checks as `owner`, one registration per address, a unique 32-byte token hash and a valid lifetime | V2 | `DatabaseMigrationTests` (16 new cases) |
| A login checked with a key that a recovery or password change replaced before its session is created gets 401 and creates no session: login, password change and recovery lock the owner's row, and login checks the key's hash again under the lock (review of #52) | FR-CRY-09, NFR-SEC-12 | `aLoginCheckedBeforeARecoveryCreatesNoSession` |
| A JSON value of another type than the schema says is 422 `INVALID`, never converted: a number for a string or a token, a string, fraction or boolean for an integer, an array for a Base64 value, a number for an enum | Contract, "Conventions" | `valuesOfAWrongJsonTypeAreInvalid`; every Java type of the generated models in `StrictJsonTests` |
| `null` inside an array is 422 `INVALID`, like an explicit `null` for a field, which the generated models already refuse | Contract, "Conventions" | `StrictJsonTests` (strings, enums and objects in lists and sets) |
| A JSON string with NUL (U+0000) is 422 `INVALID`, not 500 | Contract, "Conventions" | `aStringWithNulIsInvalid`, `StrictJsonTests` |
| A path under `/api/v1` that the contract does not have, or a method that a path does not have, is 404 `NOT_FOUND` with or without a session, never 401, 403 or 405, and without an `Allow` header. Methods that the firewall refuses (`PROPFIND`) and TRACE, which Tomcat refuses, are 404 too | Contract, "Conventions" | `SecurityTests.unknownPathsAndMethodsAreNotFound`, `withASessionAnUnknownPathOrMethodIsNotFound` |
| HEAD is answered where GET is, with the authentication of GET; OPTIONS on a path answers with `Allow` and needs what every operation of the path needs. The operations themselves keep their authentication, and an operation that no rule lists is still refused | Contract, "Conventions" | `SecurityTests.headIsAnsweredWhereGetIs`, `SecurityTests.optionsOnAnOpenPathListsItsMethods`, `headAndOptionsNeedTheSessionOfThePath`, `SecurityTests.operationsWithASessionAndEverythingUnlistedAreUnauthenticated` |

### Rate limits

| Operation | Counted | Limit |
|---|---|---|
| Login | Failures per address and per client | 10 a minute |
| Password change, account deletion | Failures of the current key per owner | 10 a minute |
| Recovery, `complete` | Failures per address and per client | 10 a minute |
| `confirm-email` | Failures per client | 10 a minute |
| `prelogin`, recovery `start` | Every request per client | 30 a minute |
| `register`, `resend` | Every request per client; valid requests per address | 10 a minute; 3 in 10 minutes |

An attempt is counted before the work and taken back after a success. Parallel wrong requests therefore cannot pass the limit together.

### Do the tests catch mistakes?

Nine changes were made on purpose and the tests run again:

| Change | Tests that failed |
|---|---|
| CSRF token not checked | `changesWithASessionNeedItsCsrfToken`, `passwordChangeEndsOtherSessionsAndReplacesTheCsrfToken`, `theSessionAndLogout` |
| A correct login not taken back from the client's count | `tenFailedLoginsBlockTheClientButCorrectLoginsDoNotCount` |
| 60 minutes of inactivity instead of 30 | `aSessionEndsAfter30MinutesWithoutARequest` |
| Login does not check the key's hash again under the owner lock | `aLoginCheckedBeforeARecoveryCreatesNoSession` |
| Operations without a body check `Accept` again (`NoBodyOperations` off) | 24 of 24 in `AuthTests` (406 instead of 201, 204 or 422), `operationsWithoutABodyDoNotCheckAccept` |
| Jackson's own conversions (`StrictJson` off) | `valuesOfAWrongJsonTypeAreInvalid` (201 instead of 422), `aStringWithNulIsInvalid` (410 instead of 422) |
| `null` allowed inside arrays (Jackson's default) | `StrictJsonTests`: `[null]` and `["a", null]` in a list of strings, `[null]` in a list of objects |
| Every request that no rule lists refused again (`anyRequest().denyAll()`) and 405 written as Spring writes it | `SecurityTests`: 13 cases (401 instead of 404, HEAD and OPTIONS refused), `withASessionAnUnknownPathOrMethodIsNotFound`, `headAndOptionsNeedTheSessionOfThePath`, `ApiExceptionHandlerTests.protocolErrorsHaveGenericCodes` |
| Methods refused by the firewall answered with its 400 (no `RequestRejectedHandler`) | `SecurityTests.unknownPathsAndMethodsAreNotFound` for `PROPFIND` and `FOO` (422 instead of 404) |

### In Docker, through the web server

[`tests/docker/smoke.sh`](../../../tests/docker/smoke.sh) builds the backend and the web server and goes through the stand's address `http://127.0.0.1:8088` (CI runs it too). The flow:
1. A registration without `Origin` gets 403.
2. With `Origin` it gets 201.
3. The confirmation email arrives in Mailpit with the Kazakh subject intact and a link to `http://127.0.0.1:8088/#confirm-email=…`.
4. The link creates the account.
5. Login sets both cookies with the attributes above.

The run passed.

## Found and fixed

**Wrong JSON types were converted, and NUL ended in 500 (API testers, 20.12).** Jackson turned `5` into `"5"` for a string, `"3"` into 3 and cut `3.5` to 3 for an integer, read an array of numbers as Base64 bytes and a number as a date-time. A string with U+0000 reached PostgreSQL, which cannot store it in `text`, and the answer was 500. Now `kz.dlp.shared.web.StrictJson` sets the request mapper: no scalar conversions, a Base64 value and a date-time only from a JSON string, and a string with U+0000 is refused. All of these are 422 `INVALID` without the value. What the cabinet, the Mini App and the check-in page send (typed by the contract) does not change.

**`null` inside an array was read as a value (final review, 22.12).** The generated models refuse an explicit `null` for a field, but Jackson still put `null` into lists and sets. Later code either failed on it with 500 or dropped it silently. `StrictJson` now refuses `null` inside every array of a request body with 422 `INVALID`. The endpoints with arrays come with their modules and have their own tests.

**`smoke.sh` still expected 401 for static files (final review, 22.12).** It asks the main port for `/`, `/index.html` and `/mini.html` to prove that the backend serves no files (NFR-SEC-08). These paths are outside the contract, so they are 404 now, and the script checks for 404.

**A path outside the contract got 401 or 403, a wrong method 405 (API testers, 20.12).** Deny by default refused every request that no rule listed, so a missing path looked like a closed one, and HEAD and OPTIONS were refused even on open paths. Now the last rule of the chain (`kz.dlp.shared.security.UnmappedRequests`) asks Spring MVC whether an operation has the path and method. If none has, the request goes on to the 404 of Spring MVC, with or without a session; a 405 is written as 404 `NOT_FOUND` without `Allow`, and `METHOD_NOT_ALLOWED` is gone. HEAD follows the rule for GET, OPTIONS the rules of every operation of its path. An operation that exists but that no rule lists is still refused, and `/dev/clock` stays 401 on the main port with or without the demo profile. A POST, PUT, PATCH or DELETE with a session but without its CSRF token still gets 403 `CSRF` first, also on a path outside the contract.

**The cabinet got 406 on registration (found on the stand, 19.12).** The generated interfaces put every media type of an operation's responses into `produces`. When the success has no body, only `application/problem+json` of the errors is left, and Spring MVC refused a request with `Accept: application/json`, which the cabinet sends, before `register` ran. Tests and the smoke check sent no `Accept` and passed. 19 of the 60 operations of contract v0.8.0 answer without a body. Now an operation without a body drops the `produces` condition (`kz.dlp.shared.web.NoBodyOperations`): RFC 9110, section 12.5.1, lets a server disregard `Accept` instead of answering 406, and with no body there is nothing to choose. Errors are still `application/problem+json`. `TestHttp` and `smoke.sh` now send `Accept: application/json` like the cabinet, so every test goes through this path.

**The `Origin` check could be skipped with an encoded path.** The check first compared the raw request URI with the list of paths without a session. Spring MVC decodes the path before it chooses the method, so `POST /api/v1/auth/%6Cogin` reached login without the check and got 200. The check now uses the decoded path that Spring Security and Spring MVC match. The test sends this request and gets 403.

## Decisions made in the code

- **Logout needs no session.** It ends the session if there is a valid one and clears the cookies in any case, so a page with an expired session can still log out. With a valid session it needs the CSRF token like any other change.
- **A wrong key in a password change or deletion gets 401 `UNAUTHENTICATED`**, as the contract says. The web application must not take this 401 for the end of the session: after it, `GET /auth/session` is still 200.
- **Keys of the wrong length get 422 before any lookup.** The answer then does not depend on whether the account exists.
- **Concurrent slow hashes.** Each Argon2id hash holds 19 MiB while it runs. Rate limits bound the hashes per client and per account, but not in total, so at most one hash per processor runs at a time and the other requests wait.
- **Client address.** The stand's web server trusts private addresses (`trusted_proxies static private_ranges` in Caddy) and keeps their `X-Forwarded-For`. The backend takes the right-most address that is not private. Through a tunnel this is the address the tunnel added. A value written by the client stays to the left of it and is ignored.
- **The public address of the stand.** When a tunnel is opened, `scripts/dev-stand.sh` and `.ps1` restart the backend with `DL_WEB_ORIGINS=<public address>,http://127.0.0.1:8088`. Login then accepts the phone's `Origin`, and emails link to the public address.

## Known limits

- **Timing of `register`.** Both slow hashes run in every case, and emails leave after the answer. For a new address the server writes one row more. That costs about a millisecond, far less than the hashes.
- **`ownerId` from `recovery/start`** reveals that an account exists when it is used in a registration. This limit is already written in the contract README.
- **Counters in memory.** They start again when the backend restarts, and there is only one instance.
- **Account deletion** removes the account and its sessions only. Capsules, persons and the notices to trusted persons (FR-OWN-11) come with their modules.
- **Email texts** in Russian and Kazakh are written by the developer. A native speaker should read the Kazakh text.
- **TOTP** is not available. `totp` in the requests is ignored, and the contract says so.

## Through Tailscale Funnel

The stand was started with Funnel on 15.12.2026 ([DIP-40 report](../dip40/stand.md)) and checked through `https://<machine>.<tailnet>.ts.net`:
- `prelogin` with the public `Origin` and with `http://127.0.0.1:8088` gets 200, with another origin 403;
- a registration gets 201, and its email links to the public address.

The proxy of Tailscale replaces `X-Forwarded-For` with the client's address, so the rate limits count the real client.

## Not checked yet

- **The web application.** Registration and login from the cabinet of PR #46 are not checked. The cabinet must read `#confirm-email=` from the address, send it to `POST /auth/confirm-email` and remove it from the address bar.
