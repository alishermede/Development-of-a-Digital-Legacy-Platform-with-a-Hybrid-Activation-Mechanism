# 1. Analytical Review

The review answers three questions: which solutions exist, why they do not fully solve the problem, and which facts support the design of our own solution. The complete comparison of systems and technologies is in Appendices B and C.

## 1.1. Search protocol

Table @tbl:protocol describes how the sources were found and selected.

Table: Protocol of the literature search {#tbl:protocol}

| Element | Description |
|---|---|
| Topics | Secret sharing; password-based key derivation; authenticated encryption; end-to-end encrypted services; recovery with the help of other people; dead man's switch; digital legacy; usability of encryption; inheritance and personal data law of Kazakhstan |
| Where | Search engines and publisher pages (ACM, IEEE, Springer, USENIX, IACR ePrint), official legal database adilet.zan.kz |
| Languages | English and Russian; no scientific source in Kazakh was found |
| Dates of the search | 22.10.2026, repeated for products and news on 26.12.2026 |
| Period of publication | Not limited for foundational works; preferably 2021 or later for the others |
| Inclusion | The source bears on a decision of the proposal or of the requirements; peer-reviewed works, standards, books, dissertations and official legal texts; vendor pages only for facts about the vendor's own product |
| Exclusion | Marketing texts used as evidence of security, blogs without a verifiable source, works without a link to a requirement |
| Duplicates | A preprint and its published version count as one source; the published version is cited when it exists |
| Quality check | Type of the source, method and size of the sample; limits are recorded for each source (Appendix A) |

The protocol has a limit that must be stated: a systematic query of Scopus and Web of Science with recorded numbers of hits was not carried out, so relevant works may be missing, especially early works on timed release.

## 1.2. Existing systems

Eight products that hand over personal data after death or long inactivity were studied. They form four groups:

- *tools of a platform*: Google Inactive Account Manager [@google] and Apple Legacy Contact [@apple];
- *a password manager*: Bitwarden Emergency Access [@bitwarden];
- *timer services*: Cipherwill [@cipherwill], Just In Case [@justincase] and The Digital Heir [@digitalheir];
- *services with secret sharing*: Vault12 Guard [@vault12] and Inheriti [@inheriti].

Table @tbl:systems compares them by the three properties that matter most for the problem: what starts the release, how many people must agree, and whether the owner can stop it.

Table: Comparison of existing systems {#tbl:systems}

| System | What starts the release | Several people must agree | Owner can stop it | Provider cannot read the data |
|---|---|---|---|---|
| Google | 3–18 months of inactivity | No, every contact gets a link | By using the account | No (our conclusion) |
| Apple | Request with an access key and a death certificate | No, one contact is enough | No waiting period is described | Not by default |
| Bitwarden | Request of a contact | No, one contact is enough | Yes, during the waiting time | Yes, if the server is honest |
| Cipherwill | About 100 days without activity | No | By any activity | Claimed |
| Just In Case | Inactivity, then email, SMS, call | Not stated | “Cooling period”; cancelling is not described | Claimed |
| The Digital Heir | Unanswered checks | No such role is described | By answering a check | Claimed |
| Vault12 Guard | Request of a beneficiary | Yes, a minimum number of Guardians | Yes, a veto within a set time | Claimed |
| Inheriti | A special person, then a timer | Shares of the beneficiaries are needed | Yes | Claimed |
| **This project** | **Unanswered check-ins or the report of a trusted person** | **Yes, *k* of *n*** | **Yes, at every step before the release** | **Yes, with the limits of Section 2.7** |

The analysis shows the following shortcomings of the analogues:

1. **One signal decides.** In the timer services a long trip, a lost phone and a death look the same. In Bitwarden and Apple a single contact is enough.
2. **One ecosystem.** Google and Apple hand over only the data of their own accounts, and Apple does not include passwords from the Keychain.
3. **Barriers for relatives.** Several services require an account, a separate application or a device from the people who have to help.
4. **No local solution.** None of the interfaces that we could check offers Kazakh and Russian together, and none addresses the storage of personal data in Kazakhstan.

Vault12 and Inheriti are the closest in technology, because both divide a secret between several participants. They come from the field of cryptocurrency. In the descriptions we found, Vault12 starts with the request of the beneficiary, while Inheriti relies on a special person and a timer. No system combines a regular check of the owner, a confirmation by *k* independent persons that any of them can initiate, and a waiting period with cancellation.

## 1.3. Literature

**Secret sharing.** Shamir's scheme hides a secret in the constant term of a random polynomial of degree *k* − 1 [@shamir]. Any *k* points restore it, and *k* − 1 points give no information even to an attacker with unlimited computing power. The scheme does not tell whether a share is correct, and with *k* = 1 the polynomial is a constant. For this reason the platform checks a restored key against the ciphertext and treats *k* = 1 as a separate case. Schemes for more general access structures need larger shares [@beimel] and are not required here. Proactive schemes renew the shares without the owner [@herzberg], but the holders must run a protocol together, which cannot be expected from relatives. The platform uses the simpler way: the owner divides the key again.

**Keys and encryption.** Argon2 is a memory-hard function that makes guessing a password expensive on special hardware [@argon2], and RFC 9106 recommends the variant Argon2id [@rfc9106]. AES-GCM provides confidentiality and integrity, but requires a unique initialization vector for each encryption under one key [@gcm]. Both are standard and available in reviewed libraries, so no own algorithm is needed.

**Trust in the provider.** Scarlata et al. tested the “zero-knowledge” claims of three password managers against a malicious server and found 12 attacks on Bitwarden, 7 on LastPass and 6 on Dashlane [@scarlata]. The attacks used account recovery, sharing, missing integrity protection and old cryptographic code. Three of these areas exist in our system too. The study led to concrete requirements: a version and a context are bound to every ciphertext, weak parameters from the server are refused, and the public keys of people are compared outside the system.

**Recovery with the help of other people.** Wallets for digital assets let a threshold of guardians approve a recovery that takes effect after a delay [@sok; @composability]. This is the closest working analogue of confirmations with a waiting period. The difference is who is absent: guardians help a living owner, while our trusted persons act when the owner may be dead. A missing veto is then the normal outcome and not a warning.

**Dead man's switch.** A recent preprint defines the dead man's switch as a cryptographic primitive with release and deletion [@dms]. Its abstract does not describe how the death is established. This is exactly the part that the present project works on.

**People.** Relatives experience the data of a deceased person as a responsibility and not only as property [@brubaker]. People see the value of planning and still avoid it, and the usual advice to tell nobody the master password works against a handover [@holt]. The privacy interest of the deceased deserves protection [@edwards]. Users of encrypted services lose recovery codes and misunderstand them [@holtervennhoff], and public-key tools were hard for non-specialists long ago [@whitten]. The interface therefore explains keys in plain words and never requires a trusted person to manage a password.

**Law.** By the Civil Code the estate includes property and the rights and obligations that do not end with death [@civilcode]. The sources do not settle whether an online account belongs to it. Works on Russian law consider the question open as well [@zakirov; @zhanabilova]. In November 2026 the responsible ministry stated that the legislation of Kazakhstan has no separate concept of digital inheritance [@kazinform]. The Law on Personal Data requires storage in a database located in Kazakhstan [@personaldata]. The platform is therefore described as a technical transfer of information, and a pilot with real people requires hosting in the country (Appendix H).

Table @tbl:approaches summarises who decides about the event in the approaches found.

Table: Approaches to deciding that the event has happened {#tbl:approaches}

| Approach | Example | Advantage | Weakness |
|---|---|---|---|
| Timer | Cipherwill, formal dead man's switch [@dms] | Works without other people | Silence looks like death |
| One contact | Apple, Bitwarden | Simple and fast | One person can abuse it or be mistaken |
| Threshold of people | Wallet guardians [@sok], Vault12 | No single point of trust | Works only if enough people act |
| Hybrid | This project | The timer notices what people miss, people correct the timer, the owner has a veto | More steps; depends on phones and messages |

## 1.4. Interviews with potential users

Three adults over 40 who live in Kazakhstan were interviewed on 21 October 2026 (Appendix I). All three had met a situation in which someone else's data was needed and the person could not give access. They named two to four close people as possible trusted persons, accepted SMS as a channel, and wanted to reveal data only in part. They would confirm an event but would not take responsibility for passwords. The desired reaction time differed from 2 to about 10 days, and the pause after a confirmation from 2 days to about a month. For this reason the interval and the waiting period are settings and not constants. Three interviews show that the problem exists; they do not prove demand, and an interview with a lawyer or notary has not taken place yet.

## 1.5. Technologies

Every important technology was compared with at least two alternatives by criteria derived from the requirements (Appendix C). Table @tbl:technologies shows the decisions.

Table: Chosen technologies {#tbl:technologies}

| Area | Choice | Alternatives | Main reason |
|---|---|---|---|
| Server | Java 21, Spring Boot 4.2 | Node.js with NestJS, Python with FastAPI | Transactions, scheduler and tests in one ecosystem; experience of the team |
| Data | PostgreSQL, also for encrypted files | Files on the server, S3-compatible storage | The state, its timer and the shares change in one transaction |
| Symmetric encryption | AES-256-GCM in WebCrypto | XChaCha20-Poly1305 (libsodium), node-forge | Built into browsers, hardware support |
| Password | Argon2id in libsodium | argon2-browser, PBKDF2 | Memory-hard, recommended by RFC 9106 |
| Secret sharing | `shamir-secret-sharing` | `secrets.js-grempe`, own implementation | Independent audits, no dependencies |
| Key of a relative | Telegram SecureStorage | Telegram CloudStorage, IndexedDB of a browser | Protected storage of the phone, no registration |
| Client | React, TypeScript, Vite | Next.js, Vue | One code base for the web application and the Mini App |
| Interface between them | REST with OpenAPI, contract first | GraphQL, tRPC | Server interfaces and client types are generated from one file |
| Timers | Due events in PostgreSQL, one periodic Quartz job | JobRunr, Spring `@Scheduled` | The timer changes in the same transaction as the state |

## 1.6. Conclusions of Chapter 1

1. The analogues decide by one signal or one person, or they require special knowledge and devices from relatives. The combination needed for the problem was not found.
2. The requirements follow from this: two independent ways to notice the event (the silence of the owner and the report of a trusted person), a confirmation by *k* of *n* persons, a waiting period with a veto, encryption on the owner's device, and participation without registration.
3. The criteria for technologies are proven cryptographic libraries, transactional storage of the state together with its timer, and a protected key storage on ordinary phones.
4. Secret sharing solves only the question of who can open the data. It does not answer when it may be opened. The contribution of the project is the mechanism that answers this second question, and its evaluation against a timer.
