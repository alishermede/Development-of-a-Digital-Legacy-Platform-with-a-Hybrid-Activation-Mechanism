# DIP-34: attack tests for the threat model

Checked on 26.12.2026 on commit `3e10405` of the branch `DIP-34-attack-tests`. All CI workflows of this commit passed: Backend, Frontend, Docker, OWASP ZAP and End to end. The crypto core is not changed here, so its workflow did not run. All tests use invented data.

**Question:** which tests cover the threats marked DIP-34 in [section 14.4 of the threat model](../../14-threat-model.md#144-threat-catalogue), and what do they leave open? The threats are T-02, T-04, T-09, T-13, T-15, T-16, T-17, T-19, T-23, T-24, T-28 and T-31.

**Result:** every one of the twelve threats has tests. None of them is covered completely. Two countermeasures were missing or incomplete and were [fixed](#found-and-fixed). Four findings need a decision:

1. **T-04.** A trusted person's Mini App does not check the recipients' keys that the server gives it. A malicious server could use this to read capsules.
2. **T-13, T-16, T-23.** A thief of enough Telegram accounts cannot cause a release, but can prevent it for good when the owner is dead.
3. **T-24.** A stranger who knows the owner's email address can keep the owner from logging in.
4. **T-19.** The signature of a confirmation is deleted with a withdrawal or a cancellation.

Details are in [Open points](#open-points). In the [threat model](../../14-threat-model.md#147-residual-risks) they are the residual risks RR-9 to RR-12; RR-9 is not accepted for real use. The threats without the mark DIP-34 are not part of this report. The stolen database (T-01) has [its own report](stolen-database.md).

## Coverage

Names of test classes and files stand for these places:

| Name | Place |
|---|---|
| Java classes, such as `StolenAccountTests` | [`src/backend/src/test/java/kz/dlp/`](../../../src/backend/src/test/java/kz/dlp/), in the packages `telegram`, `auth`, `trust`, `capsules`. `ForeignObjectsTests` and `StolenAccountTests` are new in this task |
| `identity.test.ts`, `kdf-account.test.ts` | [`src/crypto-core/test/`](../../../src/crypto-core/test/) |
| `cabinet-api.test.ts`, `key-update.test.ts`, `account-security.test.ts` | [`src/frontend/src/`](../../../src/frontend/src/). They use a simulated server that can also lie |
| `smoke.sh`, `integrity-check.mjs`, `csp-check.mjs` | [`tests/docker/`](../../../tests/docker/) |
| `stolen-database.test.mjs` | [`tests/e2e/stolen/`](../../../tests/e2e/stolen/) |

| Threat | Tests | What they show | Not covered |
|---|---|---|---|
| **T-02** Offline guessing of the master password | `AuthKeyHasherTests`: `storesArgon2idWithItsParameters`, `aHashWithWeakerParametersIsReplaced`<br>`AuthTests.theDatabaseHasNoKeyAndNoTokenInPlaintext`<br>`kdf-account.test.ts`: "rejects server-supplied parameters below the minimum (T-05)"<br>`account-security.test.ts`: "refuses a new password shorter than 12 characters before any request"<br>`stolen-database.test.mjs`: control "the right master password as the only guess" | The server stores the authentication key only as Argon2id with its own salt (19 MiB, 2 iterations). A weaker stored hash is recognised. The client refuses less than 19 MiB or 2 iterations. A short new password is refused in the browser. A right guess opens a stolen database, so guessing is a real attack | How long guessing takes. The strength of a password beyond its length. The accepted minimum is weaker than the default of the client (64 MiB, 3 iterations) |
| **T-04** The server replaces a verified key | `PersonsTests.theOwnerVerifiesOnlyTheCurrentKey`<br>`PersonKeyTests.aLostKeyIsLostForEveryOwnerAndNeverComesBack`<br>`CapsulesTests.sharesGoExactlyToTheTrustedPersonsWithVerifiedKeys`<br>`cabinet-api.test.ts`: "does not trust server VERIFIED without an owner-side code comparison", "rejects a public key replaced after comparison before sending a share"<br>`key-update.test.ts`: "seals nothing to a key that was replaced during the upload" | Honest server: a changed key becomes `UNVERIFIED`, the owner is told of a new key by email, and shares for a person with an unverified key are refused. Malicious server: the owner's browser compares the key with the one whose code the owner compared, and sends no share to another key | The recipients' keys in the Mini App of a trusted person: [open point 1](#1-the-recipients-keys-are-not-checked-by-trusted-persons-t-04) |
| **T-09** Modified JavaScript | `smoke.sh`: the Content Security Policy of `/`, `/mini`, `/clock` and the 404 page; the backend serves no page<br>`integrity-check.mjs`<br>`csp-check.mjs` | The policy allows scripts of this origin only, no inline scripts and no `eval` of JavaScript. The hashes in `/`, `/mini` and `/checkin` are those of the served files. `/`, `/mini` and `/clock` work in Chrome under the policy and with the hashes they have | A compromised server (RR-2). No test changes a file and watches the browser refuse it. The hashes of a release are not published |
| **T-13** A trusted person's Telegram account is hijacked | `StolenAccountTests`: `withoutThePhoneTheThiefCannotConfirm`, `aKeyOfTheThiefCountsForNothing`, `theThiefCanTakeAConfirmationBackAndThePersonCanGiveItAgain`<br>`identity.test.ts`: "a hijacked account on a new device cannot produce a valid signature (T-13)" | With valid `initData` of every trusted person but without their phones, no confirmation counts. A new key of the thief is `UNVERIFIED`: it gets no task, and a confirmation signed with it is refused with 404. The owner gets an email about the lost and the new key. The thief can take a confirmation back; the person can give it again | That SecureStorage really stays on one phone: Telegram promises this, the tests assume it. Harm to availability: [open point 2](#2-a-thief-of-accounts-can-block-a-release-t-13-t-16-t-23) |
| **T-15** Replay of `initData` | `InitDataVerifierTests`: `initDataIsValidForOneHourOfTheRealClock`, `anyChangedFieldOrAnotherBotTokenIsRefused`, `malformedInitDataIsRefused`<br>`InvitationsTests.theMiniAppNeedsFreshInitDataSignedForThisBot` | `initData` older than one hour, more than one minute ahead, changed, malformed or signed for another bot is refused. Over HTTP the answer is 401 | A replay within the hour works. The constant-time comparison (`MessageDigest.isEqual`) was seen in the code, not measured. That `initDataUnsafe` is not used was checked by a text search of `src/`, not by a test |
| **T-16** The bot token leaks | `StolenAccountTests.withoutThePhoneTheThiefCannotConfirm`, `aKeyOfTheThiefCountsForNothing`<br>`ConfirmationReleaseTests.aConfirmationCountsOnlySignedRecentAndExact`<br>`InitDataVerifierTests.anyChangedFieldOrAnotherBotTokenIsRefused` | For the server a forged login looks like a stolen account, so the result is that of T-13: no signature, no confirmation. `initData` signed with another token is refused, so it stops working after the token is replaced | The replacement of the token on a running stand. What the token allows in Telegram itself, such as writing to people as the bot. The harm of T-13, but for all users at once |
| **T-17** A forwarded invitation link | `InvitationsTests`: `aContactCountsOnlyIfItIsTheSendersOwnWithTheInvitedNumber`, `aBoundInvitationIsGoneForAnyOtherTelegramUser`, `anUnknownReplacedOrExpiredLinkIsRefused`, `theOwnContactBindsTheInvitationAndTheMiniAppAccepts`, `aDeclineNeedsNoContactAndDeletesTheNameAndPhone` | Only the sender's own contact with the invited number binds the invitation. After that, the link is dead for everybody else. It is also dead after acceptance, a resend or 14 days | Until the link is bound, whoever has it can open the invitation, which names the owner and the role, and can decline it. The owner is told and has to invite again |
| **T-19** A trusted person denies a confirmation | `StolenAccountTests.theConfirmationOfOnePersonIsNotTheConfirmationOfAnother`<br>`ConfirmationReleaseTests.everyStoredSignatureCanBeCheckedAlsoAfterAPartialSecondAnswer`<br>`identity.test.ts`: "fails if any signed field or any item metadata changes" | A confirmation is bound to its sender and to every signed field. The signatures that the server keeps can be checked against the stored data | Deleted signatures: [open point 4](#4-signatures-do-not-outlive-a-cancellation-t-19). A signature proves the key, not who held the phone |
| **T-23** Too few shares remain | `KeyCheckReminderTests.aRequestAReminderAndANoticeToEveryOwnerThenSilenceForTheRestOfThePeriod`<br>`PersonKeyTests.aKeyCheckProvesTheKeyAndUsesUpTheChallenge`, `aFailedKeyCheckNotifiesEveryOwnerOnceADay`<br>`ActivationProcessTests.aPersonWithAReplacedKeyCountsOnlyWithANewShare`<br>`key-update.test.ts`: "splits the current key again without an upload" | A person is asked after 180 days, reminded after 7 days, and the owner is told 7 days later. A failed check is told at once. A replaced key does not count without a new share. With too few persons left the checks stop. The owner's browser can split a key again | A loss that nobody notices between two checks. A loss after the owner's death: nobody can split the key again. `ConfirmationReleaseTests.theProcessWaitsForTheOwnerWhenTooFewPersonsCanStillConfirm` shows that the process then waits |
| **T-24** Guessing and flooding | `AuthTests`: `tenFailedLoginsBlockTheAccountForTheRestOfTheMinute`, `tenFailedLoginsBlockTheClientButCorrectLoginsDoNotCount`, `tenWrongCurrentKeysBlockThePasswordChangeAndTheDeletion`, `theForwardedAddressWrittenByTheClientIsNotUsed`<br>`StolenAccountTests`: `confirmationsAreLimitedToTwentyAnHourForEachTelegramUser`, `checkInLinksCannotBeGuessed` | 10 failed logins a minute block an account or an address. A forged `X-Forwarded-For` does not help. A Telegram user can send 20 confirmations an hour; others are not affected. While a check-in waits for its answer, 30 random links from one address change nothing (410). After them even the right link gets 429 from this address, and works from another one | Flooding: there is no general limit of requests, and no load test was made. Opening a check-in link has no limit, only answering it. The lock of a login used against the owner: [open point 3](#3-a-stranger-can-lock-the-owner-out-t-24) |
| **T-28** Objects of another owner | `ForeignObjectsTests`, all eight tests<br>`CapsulesTests.anotherOwnersCapsuleIsNotFound`<br>`PersonsTests.anotherOwnersPersonIsNotFound` | See [below](#t-28-in-detail) | Operations with a token instead of an ID: they are tested under T-17 and T-24 |
| **T-31** Interception on the network | `smoke.sh`: HSTS on six paths and on the 502 without the backend; the login cookies are `Secure` and `SameSite=Strict`, the session cookie also `HttpOnly` | Behind HTTPS, a page, the Mini App, the 404 page and answers of the API have exactly one HSTS value. Over plain HTTP they have none | TLS itself, see [Limits](#limits) |

### T-28 in detail

`ForeignObjectsTests` reads the contract `openapi.yaml`. Every operation with an ID in its path must be in the test, or `everyOperationWithAnIdHasALineHere` fails. Today these are 18 operations: 10 of the cabinet and 8 of the Mini App. The check found the eighth one, the report of the event (FR-ACT-17), when `main` was merged on 28.12.2026.

| Test | What it shows |
|---|---|
| `anotherOwnerReachesNothing` | Another owner gets 404 for each of the 10 operations, the same answer as for an ID that does not exist. The same requests work for the right owner |
| `idsOfAnotherOwnerInABodyAreRefused`, `anUploadOfAnotherOwnerIsNotCommitted` | Foreign persons, capsules and uploads in the body of a request are refused, also an item for a foreign capsule in a signed confirmation |
| `onlyATrustedPersonOfTheOwnerReportsTheEvent` | Strangers, persons of another owner and the owner's recipient cannot report the event: 404, and the process does not start. The trusted person can |
| `whileConfirmationsAreAskedOnlyTheTrustedPersonReachesTheTask` | Before the release, strangers, persons of another owner and the owner's own persons in the wrong role get 404 |
| `afterTheReleaseOnlyTheRecipientReachesTheCapsule` | After the release, only the recipient of the capsule gets the shares and the content. The trusted person and another recipient of the same owner get 404 |
| `oneKindOfLoginIsNotTheOther` | `initData` does not open the cabinet, and the owner's session does not open any operation of the Mini App |

After the refused requests the tests compare all tables of the database, except the tables of the scheduler and the end of a session, which moves with every request. Nothing had changed.

IDs in a body have their own tests, which name the fields. No test finds a new field of this kind by itself.

The threat model also names OWASP ZAP for T-24 and T-28. ZAP does not know whose object an ID names, and it does not check the limits. So for these two threats the evidence is the tests above, not the scan.

## Found and fixed

**(a) HSTS was missing on the web application (NFR-SEC-04).** Behind HTTPS, the backend already sent the header with its answers under `/api/v1`, with `includeSubDomains`. The pages and files of the web server had none. Now [`deploy/web/Caddyfile`](../../../deploy/web/Caddyfile) sends exactly one value, `max-age=31536000`, on every answer when `X-Forwarded-Proto` is `https`, also with its own errors, such as the 502 when the backend is down. It replaces the value of the backend. `includeSubDomains` is left out, because the other names of a shared domain are not ours. `smoke.sh` checks this.

**(b) Subresource Integrity was missing (NFR-SEC-08).** It was required, but the build had no hashes. Now [`src/frontend/dev/integrity.mjs`](../../../src/frontend/dev/integrity.mjs) adds a SHA-384 hash to every script, preloaded module and style in the built pages. [`integrity-check.mjs`](../../../tests/docker/integrity-check.mjs) downloads `/`, `/mini` and `/checkin` with their files and compares the hashes.

What the hashes do not do:
- **They do not stop a compromised server.** The page and the files come from the same server. Whoever can change a file there can change its hash in the page too. This stays residual risk RR-2. The hashes only catch a file that differs from the page.
- Fonts have no hashes, because they are loaded from a style.
- The demo page `/clock` is not part of the web application and has no hashes.

## OWASP ZAP

ZAP 2.17.1 scans a fresh stand on the CI runner, never another address ([`tests/zap/`](../../../tests/zap/)). It works through three views: the pages, the API without a login, and the API with the session of an owner who has a capsule and two persons.

| | Pages | API without login | API with a session |
|---|---|---|---|
| Sent | 37 addresses found | 60 operations of the contract | 53 operations; those that delete objects or end the session are left out |
| Active attack | No, there is only static content | Yes, 4 min 24 s, ended before the limit of 10 minutes | Yes, 4 min 18 s, ended before the limit of 10 minutes |
| High, medium or low risk | 0 | 0 | 0 |
| Informational | 3 kinds | 1 kind | 1 kind |

The informational alerts need no change:
- `clock.js` has a comment with the word "from";
- the pages are built with scripts;
- the pages are sent with `no-cache`, so the browser asks again on every load;
- in the active scan a few answers changed when ZAP repeated a request with another browser name (User Agent Fuzzer). The backend does not read this header. The likely reason is the rate limit of these operations: they send an email, an SMS or a link. This was not checked further.

**Is the zero real?** Before and after the attack ZAP itself asks for a capsule and for the data of the Mini App. Without a login it must get 401, with the session 200, and a change of the account with the session and the CSRF token must be accepted. A wrong answer fails the run. At the end the session must still work.

**What the scan does not show:** ZAP cannot make valid signatures or ciphertexts, so many attacks end at the check of the body. The rate limits stay on, so part of the attacks get 429. It looks for known patterns, such as SQL injection and cross-site scripting, not for errors in the rules of the product.

## Open points

### 1. The recipients' keys are not checked by trusted persons (T-04)

When a trusted person confirms, the Mini App opens their share and seals it to each recipient's public key. It takes these keys from the server's answer (`MiniClient.confirm` in [`mini-api.ts`](../../../src/frontend/src/mini-api.ts)). An honest server gives only keys that the owner verified. But nothing in the answer proves it: the owner does not sign the recipients' keys, and the Mini App shows no code to compare.

So a malicious server can put its own key there. If *k* trusted persons then confirm, it can open *k* shares, rebuild the capsule keys and read the capsules. It also decides when it asks them.

This was found by reading the code; no test shows it. It contradicts two statements:
- section 14.1: the server must not be able to "substitute keys unnoticed";
- [section 7](../../07-architecture.md): "A compromised server alone still cannot decrypt anything".

T-03 and T-04 name the safety code as the countermeasure, but it protects only the owner's browser. A possible fix is that the owner's browser puts the verified recipient keys, or their hashes, next to each share before sealing it. Until then this belongs in the residual risks.

### 2. A thief of accounts can block a release (T-13, T-16, T-23)

With a stolen Telegram account, and without the phone, a thief can:
- withdraw a confirmation until the waiting period starts (`theThiefCanTakeAConfirmationBackAndThePersonCanGiveItAgain`);
- report the key lost (`aKeyOfTheThiefCountsForNothing`). A lost key is never accepted again;
- give up the role (`decliningARoleEndsItWithOneOwnerOnly` in `PersonKeyTests`; the request needs only `initData`).

None of this causes a release. A withdrawal only delays one. The other two last: only the owner can repair them, with a new comparison or invitation and new shares. If the owner is dead and fewer than *k* usable keys remain, the capsules are never released. With a leaked bot token this is possible for all owners at once.

The threat model describes T-13 and T-16 only as attempts to confirm. Goal B of its attack trees does not name this path, and no residual risk covers it.

### 3. A stranger can lock the owner out (T-24)

`tenFailedLoginsBlockTheAccountForTheRestOfTheMinute` also shows the other side: after ten wrong logins from other addresses the owner's right key gets 429 too. Whoever knows the email address can repeat this every minute. The owner needs the cabinet to cancel a release, so this matters most in the waiting period. A session that is already open goes on and can still cancel, because the check of the key there is counted separately.

### 4. Signatures do not outlive a cancellation (T-19)

A withdrawal and a cancellation delete the confirmation with its signature (`aCancellationDeletesTheConfirmationsTellsTrustedPersonsAndNeedsNewKeys` checks that its shares are gone). The history keeps a line that the person confirmed, but no proof. So a person can still deny a false confirmation after the owner cancelled it, which is when the owner would ask. The deletion of the account or of the person removes the signatures as well.

## Limits

- **TLS was not measured.** The tunnel provider (Tailscale Funnel) ends TLS. Its TLS versions and the redirect from HTTP to HTTPS were not checked here, so this part of NFR-SEC-04 is open. `smoke.sh` sets `X-Forwarded-Proto` itself; HSTS on the public address was not checked either.
- **The hashes of a release are not published.** NFR-SEC-08 requires them in the repository. There is no release yet, so this part is open.
- **`initData` can be replayed for up to one hour.** Whoever captures it can do for that time what a thief of the account can do. They cannot confirm.
- **Rate-limit counters are in memory.** They start from zero when the backend restarts, and several backends would not share them. The limits of lost and new keys, of invitations and of reports of invalid shares per day are kept in the database.
- **Telegram is simulated.** The backend tests sign `initData` with a test token, by the method that Telegram documents. No real account was taken over and no phone was used.
- **The tests check known attacks.** They do not prove that no other attack exists. This is not an external audit.

## How to repeat

The commands start in the repository root. The backend tests and the stand need Docker; `smoke.sh`, the end-to-end tests and ZAP also need Bash.

```sh
# Backend: T-02, T-04, T-13, T-15, T-16, T-17, T-19, T-23, T-24, T-28
(cd src/backend && ./mvnw verify)
(cd src/backend && ./mvnw test -Dtest='ForeignObjectsTests,StolenAccountTests')   # only the new ones

# Crypto core and frontend: T-02, T-04, T-13, T-19, T-23
npm ci --prefix src/crypto-core && npm test --prefix src/crypto-core
npm ci --prefix src/frontend && npm test --prefix src/frontend

# Web server: T-09, T-31. Needs Chrome and the values of .env named in the script
npm ci --prefix tests/docker
bash tests/docker/smoke.sh

# Stolen database: T-02. Needs Chrome
bash tests/e2e/stolen/run.sh

# OWASP ZAP. Needs Docker on Linux and about 4 GB of free memory
npm ci --prefix tests/zap
bash tests/zap/run.sh passive
bash tests/zap/run.sh active
```

CI runs all of them, each when its part of the repository changes.
