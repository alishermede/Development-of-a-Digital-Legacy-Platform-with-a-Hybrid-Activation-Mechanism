# Digital Legacy Platform with a Hybrid Activation Mechanism Based on Shamir's Secret Sharing

> RU: Разработка платформы цифрового наследия с гибридным механизмом активации на основе схемы разделения секрета Шамира
> KZ: Шамирдің құпияны бөлу схемасына негізделген гибридті іске қосу механизмі бар цифрлық мұра платформасын әзірлеу

Bachelor diploma project, Software Engineering, Astana IT University, 2026–2027.

A digital legacy platform that transfers the owner's encrypted data to chosen recipients only after a confirmed event, without trust in the provider and with protection against false activation.

The owner decides in advance who receives their important digital data — account credentials, instructions ("where the documents are", "which subscriptions to cancel"), files and photos, personal messages and business access (domain, hosting, business social media) — if something happens to them. Data is encrypted on the owner's device; the server stores only ciphertext and cannot read it. Access is released only by a **hybrid activation mechanism**: *k* of *n* trusted persons confirm the event (Shamir's Secret Sharing; the owner chooses *k*, 2 by default), and then a waiting period passes in which the owner can cancel. The trusted persons are asked when the owner misses the check-ins, or at once when one of them reports the event; silence alone releases nothing. Trusted persons and recipients need no registration: they take part through a Telegram bot and Mini App, and their keys never leave their phones.

## Problem statement

People accumulate critical digital assets but have no safe, practical way to hand them over. Existing options are either limited to one ecosystem (Google Inactive Account Manager, Apple Legacy Contact), let any single emergency contact obtain access after a waiting time (Bitwarden) or offer no built-in mechanism at all (1Password), rely on a single trigger that causes false activations or requires trusting one person or the provider (dead man's switch services), or are not designed for digital credentials at all (notarial will). No such service targets Kazakhstan: Kazakh/Russian interface and local legal context (inheritance law, personal data localization).

## Target users

- **Owners** — adults who want to leave digital assets and instructions to relatives or partners; small business owners with business accounts.
- **Trusted persons (trustees)** — relatives or friends who hold a key share and confirm the event via Telegram, without registration; always free of charge.
- **Recipients** — people who receive a capsule after activation via Telegram, without registration.

## Expected outcomes

- Web application for owners and a Telegram bot with Mini App for trusted persons and recipients, with client-side encryption (AES-256-GCM, Argon2id).
- Cryptographic core: key splitting with Shamir's Secret Sharing (k-of-n), encrypted share distribution to trustees (keys stored in Telegram SecureStorage on their devices), owner recovery key.
- Hybrid activation state machine: missed check-ins or a trusted person's report → k-of-n trustee confirmation → waiting period with owner cancellation.
- Threat model and protocol specification.
- Evaluation against a single-trigger dead man's switch baseline (false activations, unauthorized access, usability).

## Team

| Member | Group | Responsibilities |
|---|---|---|
| Alisher Medebaev | SE-2414 | Backend, cryptographic core (client-side encryption, Shamir secret sharing, recovery protocol), hybrid activation mechanism, threat model, repository and YouTrack administration |
| Aibyn Samat | SE-2415 | Frontend and platform: owner web application, Telegram bot and Mini App for trusted persons and recipients, check-ins, notifications (email, SMS, Telegram), user research, literature review, existing system comparison, mockups, usability evaluation |

**Supervisor:** Tutkyshbayeva Sh.S.

Full responsibility matrix: `docs/10-project-management.md`.

## Project scope

**In scope:** credentials, text instructions, files and photos, personal messages, business access; client-side encryption; k-of-n trustee confirmation; check-ins via SMS and Telegram; invitations for trusted persons and recipients by SMS and Telegram without registration; waiting period and cancellation; Kazakh and Russian UI.

**Out of scope:** banking access and crypto wallets; legal transfer of property; native mobile apps (responsive web and Telegram Mini App only); custom cryptographic algorithms (only vetted libraries are used); offline data recovery without the service.

## Current status

**Stage: analysis and design (pre-defense 1, 24 October 2026).** All analysis and design deliverables for pre-defense 1 are in the repository. Application implementation starts with milestone M8; a standalone pre-defense model is available in tests/simulation (see the [project management document](docs/10-project-management.md)).

| Deliverable | Location | Status |
|---|---|---|
| Explanatory note (all chapters and appendices in one document) | [docs/thesis/out/thesis.pdf](docs/thesis/out/thesis.pdf), [Word](docs/thesis/out/thesis.docx); separate files in [docs/thesis/](docs/thesis/) | Working version, 26.12.2026 (DIP-55); the statement on the use of AI tools, the approved template and the final abstract are open |
| Abstract (Kazakh, Russian, English) and keywords | [docs/00-abstract.md](docs/00-abstract.md) | Working version, 19.12.2026 (DIP-52); final version after the results |
| Project proposal and scope | [docs/01-proposal.md](docs/01-proposal.md) | Done for pre-defense 1 |
| Evidence of relevance (interviews) | [docs/02-relevance-evidence/](docs/02-relevance-evidence/) | Done for pre-defense 1: 3 interviews; expert interview planned (M7) |
| Literature review | [docs/03-literature-review.md](docs/03-literature-review.md) | Done for pre-defense 1 |
| Existing system comparison | [docs/04-existing-systems.md](docs/04-existing-systems.md) | Done for pre-defense 1 |
| Technology comparison | [docs/05-technology-comparison.md](docs/05-technology-comparison.md) | Done for pre-defense 1 |
| Requirements and acceptance criteria | [docs/06-requirements.md](docs/06-requirements.md) | Done for pre-defense 1 |
| Architecture and diagrams | [docs/07-architecture.md](docs/07-architecture.md), [diagrams/](diagrams/) | Done for pre-defense 1: context, use case, component (draft) and state machine diagrams |
| UX prototype and API examples | [docs/08-prototype.md](docs/08-prototype.md), [prototype/](prototype/) | Done for pre-defense 1: Figma mockups (8 scenarios), OpenAPI draft |
| Verification and evaluation plan | [docs/09-verification-plan.md](docs/09-verification-plan.md) | Done for pre-defense 1 |
| Project management and risks | [docs/10-project-management.md](docs/10-project-management.md) | Done for pre-defense 1; milestones aligned with the pre-defense stages of the guidelines (19.12.2026) |
| Weekly assignments: thesis documentation and schedule (week 1) | [docs/weekly/](docs/weekly/) | Week 1 done, 19.12.2026 (DIP-52) |
| Supervisor feedback | [docs/11-supervisor-feedback.md](docs/11-supervisor-feedback.md) | Done for pre-defense 1: round 1 (24.10.2026) processed; legal analysis ([docs/12](docs/12-legal-analysis.md)) and notification specification ([docs/13](docs/13-notification-reliability.md)) prepared; expert interview and live tests pending |
| Threat model | [docs/14-threat-model.md](docs/14-threat-model.md), [diagrams/](diagrams/) | DIP-28: STRIDE threat model with OWASP risk rating, data flow diagram, 33 threats, 10 new or amended requirements, 7 residual risks |
| Quality attributes and metrics | [docs/15-quality-attributes.md](docs/15-quality-attributes.md), [diagrams/](diagrams/) | Targets, six scenarios, trade-offs, architecture risks and scorecard; the document marks what is not measured yet |
| Source code and tests | [src/](src/), [tests/](tests/) | Client-side crypto core implemented and tested ([src/crypto-core](src/crypto-core/), DIP-29, 90 tests; the same test vectors are checked in Java, DIP-37); backend with modules, two clocks, security and error format (DIP-36) and owner registration, login and sessions (DIP-38), capsules, persons and shares (DIP-39), invitations through the bot and the Mini App (DIP-41), the person's key and the SMS emulator (DIP-42), the activation engine from check-ins to the release (DIP-43) ([src/backend](src/backend/), 240 tests; runs in Docker Compose); development stand with one HTTPS address for phones and Telegram ([scripts](scripts/), DIP-40); endpoints and application integration pending; standalone model and recorded results available |

## Selected technologies (preliminary, justified in [docs/05](docs/05-technology-comparison.md))

| Area | Choice |
|---|---|
| Client-side encryption | WebCrypto API (AES-256-GCM, HKDF), libsodium.js (`libsodium-wrappers-sumo`: Argon2id, Ed25519 signatures, X25519 sealed boxes for share delivery) |
| Key derivation | Argon2id (libsodium.js) |
| Secret sharing | `shamir-secret-sharing` (audited by Cure53 and Zellic) for *k* ≥ 2 |
| Trusted person and recipient client | Telegram Bot API + Telegram Mini App, keys in SecureStorage |
| Frontend | React, TypeScript, Vite (single-page application) |
| Backend | Java 21, Spring Boot 4.2, Quartz Scheduler |
| Database | PostgreSQL (metadata, encrypted shares and encrypted capsule files) |
| Notifications | SMS (SMSC.kz), email (Resend), Telegram Bot API (TelegramBots library) |
| Infrastructure | Docker, GitHub Actions |

## Links

- Additional interactive prototype (Figma Make, AI-assisted): [Capsule](https://www.figma.com/make/4u0Ub4pIQ9f5iPrhTgmakU/Capsule?t=KBUNM5ZIrf0FA1Tj-1). This is a UI demonstration; it is not evidence of implemented encryption, legal compliance or reliable delivery.
- [Kazakhstan legal analysis](docs/12-legal-analysis.md) and [notification reliability specification](docs/13-notification-reliability.md), prepared 24.10.2026.
- **YouTrack project:** <https://diplom-digital-legacy.youtrack.cloud/projects/DIP>
- **Documentation (Word, formatted version):** https://astanait-my.sharepoint.com/:w:/g/personal/242551_astanait_edu_kz/IQA0Auwqv1QSS4dFHn9q1cK0AbuxJlQ6kyQyDXWBEQA3vsM?e=3PXiQ7
- **Documentation (Word, this version):** [docs/submissions/Project-Documentation-pre-defense-1.docx](docs/submissions/Project-Documentation-pre-defense-1.docx)
- **Documentation index:** [docs/](docs/)

## Repository structure

```
docs/            proposal, evidence, literature review, comparisons, requirements, architecture, plans
  submissions/   pre-defense submission summaries
  weekly/        weekly graduation project assignments (Markdown and submitted PDF)
  usability/     usability test materials
diagrams/
  src/           editable diagram sources (PlantUML)
  export/        readable exports (PNG / SVG)
prototype/
  mockups/       exported mockup screens
  api/           OpenAPI draft and example payloads
src/
  crypto-core/   client-side cryptography and Shamir protocol
  backend/       API, activation state machine, notifications
  frontend/      web application and Telegram Mini App
tests/           automated tests and test materials
config/          configuration examples (no secrets)
```

## Setup, execution and testing

Run the standalone model with `node tests/simulation/pre-defense-model.cjs`. See [tests/README.md](tests/README.md) for scope and [recorded model results](docs/verification/pre-defense-model-results.md).

Crypto core: `npm ci && npm test` in `src/crypto-core` (Node.js 22 or later, see [its README](src/crypto-core/README.md)). Backend: `./mvnw verify` in `src/backend` (JDK 21 or later and Docker), or `docker compose up --build` in the repository root after `cp config/.env.example .env` (Docker only); see [its README](src/backend/README.md). The whole development stand, with the web application and an HTTPS address for phones and Telegram: `scripts/dev-stand.sh up` or `scripts\dev-stand.ps1 up` ([guide](scripts/README.md)).

