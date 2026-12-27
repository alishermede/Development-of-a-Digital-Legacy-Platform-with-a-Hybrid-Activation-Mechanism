# Week 1. Initial Thesis Documentation and Project Planning

Task: DIP-52. Responsible: Alisher Medebaev. Reviewer: Aibyn Samat. Prepared 19.12.2026; status of the work as of 18.12.2026.

Submitted file: [Week1_Medebaev_SE-2414.pdf](Week1_Medebaev_SE-2414.pdf) (title page, abstract in Kazakh, Russian and English, keywords, overview, aim and objectives, expected results, schedule). The abstract is kept in [00-abstract.md](../00-abstract.md). The formatting follows section 3.1 of the methodological guidelines of the School of Software Engineering (Protocol No. 5 of 10.11.2026): Times New Roman 14 pt, single line spacing, margins 3 / 1.5 / 2 / 2 cm, first-line indent 1.25 cm.

## Title page data

| Field | Value |
|---|---|
| University | Astana IT University |
| School | School of Software Engineering |
| Educational programme | 6B06102 Software Engineering |
| Title | Development of a Digital Legacy Platform with a Hybrid Activation Mechanism Based on Shamir's Secret Sharing |
| Students | Medebaev Alisher Muratovich (SE-2414); Samat Aibyn Erzhanuly (SE-2415) |
| Supervisor | Tutkyshbayeva Sh.S. |
| City and year | Astana, 2026 |

## 1. Project overview

### 1.1 Type of work

The work is a graduation project (applied engineering project) in the sense of section 2 of the guidelines: its main result is a working software system whose quality is confirmed by requirements, demonstrated scenarios, test results and measurements. The project is carried out by a team of two; the contribution of each member is recorded in this repository (each member commits under his own account), in pull requests and in the YouTrack project DIP.

### 1.2 Applied problem and target users

Existing digital legacy tools either work only inside one ecosystem, release data after a single timer or to a single contact, or require trust in the provider; none of them is adapted to Kazakhstan. Target users:

- **Owners** – adults and small business owners who want to leave credentials, instructions, files and personal messages to chosen people.
- **Trusted persons** – relatives or friends who hold a key share and confirm the event through a Telegram bot and Mini App, without registration and free of charge.
- **Recipients** – people who receive a capsule after activation through Telegram, without registration.

### 1.3 Product and scope

The product is a web application for owners and a Telegram bot with Mini App for trusted persons and recipients. Capsules are encrypted on the owner's device, and the server stores only ciphertext. Data is released only by the hybrid activation mechanism: missed check-ins or the report of a trusted person start the process, *k* of *n* trusted persons must confirm the event, and a waiting period follows during which the owner can cancel. The full scope is in [01-proposal.md](../01-proposal.md), section 1.8.

## 2. Aim and objectives

**Aim.** To develop a digital legacy platform that transfers the owner's encrypted data to chosen recipients only after a confirmed event, without trust in the provider and with protection against false activation.

**Objectives.** The nine objectives of [01-proposal.md](../01-proposal.md), section 1.6, are grouped into five, as the assignment requires 3–5:

1. Analyse existing digital legacy solutions, the literature on secret sharing, encryption and activation, and the Kazakhstan personal-data and inheritance law, and derive traceable requirements from user interviews (proposal objectives 1, 2, 8).
2. Design the cryptographic protocol, the key lifecycle and a STRIDE threat model in which the server stores only ciphertext and no single trusted person can open a capsule (objective 3).
3. Implement the client-side cryptographic core (AES-256-GCM, Argon2id, *k*-of-*n* Shamir's Secret Sharing, encrypted share delivery, owner recovery key) and the hybrid activation state machine (start by missed check-ins or by a report, *k* distinct confirmations, cancellable waiting period) (objectives 4, 5).
4. Develop the owner web application and the Telegram bot and Mini App for trusted persons and recipients, with Kazakh and Russian interfaces and notifications (objectives 6, 9).
5. Evaluate false activation, confidentiality, performance and usability of the platform against a timer-only dead man's switch baseline (objective 7).

Division of work: Alisher Medebaev – objectives 2, 3 and the protocol and performance part of 5; Aibyn Samat – objectives 1, 4 and the usability part of 5. Every task has one responsible member and is reviewed by the other through a pull request ([10-project-management.md](../10-project-management.md), section 10.1).

## 3. Expected results

- **Working platform:** owner web application (React, TypeScript) and Telegram bot with Mini App; keys of trusted persons stay in Telegram SecureStorage; deployment instructions and a demonstration stand.
- **Cryptographic core:** client-side encryption, *k*-of-*n* key splitting, share delivery sealed under each trusted person's key, owner recovery key; known-answer test vectors shared by TypeScript and Java.
- **Hybrid activation engine:** backend state machine (Java 21, Spring Boot, PostgreSQL) with configurable *k*, *n*, check-in interval and waiting period.
- **Protocol specification and threat model:** [14-threat-model.md](../14-threat-model.md).
- **Evaluation report and documentation:** results against the criteria below, the explanatory note (thesis) and the defence presentation.

### 3.1 Verifiable success criteria

Targets and methods are taken from [09-verification-plan.md](../09-verification-plan.md).

| Criterion | Target | Method | Metric | Status on 18.12.2026 |
|---|---|---|---|---|
| False activation | No release in the specified living-owner scenarios with honest trusted persons; fewer false releases than the timer-only baseline (lower bound of the 95% CI of the paired reduction > 0) | Scenario tests E1–E11 on the same activation engine; Monte Carlo model | M1, M1b, H1 | Model results recorded; backend tests pending |
| Unauthorized access | No key reconstruction with any *k*−1 shares for 2 ≤ *k* ≤ *n* ≤ 5; no capsule decrypted from a full copy of the server database | Automated tests; stolen-database scenario E6 | M2 | Crypto-core tests done; database scenario pending |
| Activation safety | Properties S1–S4 hold; deliberately broken variants are detected | TLA+/TLC | M14 | Planned (DIP-30) |
| Performance | 10 MB capsule encryption and 2-of-3 splitting ≤ 3 s; Argon2id ≤ 2 s (medians of 10 runs) | Benchmark page | M10, M11 | Met in browsers on 3 phones and a laptop ([report](../verification/dip29/device-benchmark-report.md)); Mini App runs pending |
| Usability | SUS ≥ 70; key tasks completed | Moderated test, 8 participants | Section 9.5 | Plan and materials ready |

## 4. Project schedule

The stages follow the three pre-defense stages of the guidelines (table 4.1): approbation period (September–October), readiness assessment (December–January) and final pre-defense (by the academic calendar). Exact pre-defense dates are set by the School and will be added when announced.

| # | Stage | Deadline | Planned tasks | Deliverables | Status |
|---|---|---|---|---|---|
| 1 | Literature review and subject-area analysis | 10.10.2026 – 23.10.2026; update by 31.01.2027 | Sources on secret sharing, authenticated encryption, Argon2id, dead man's switch designs, digital legacy and Kazakhstan law; critical analysis and research gap; search protocol (databases, queries, period, search dates, inclusion and exclusion criteria); at least 20 verified sources in IEEE style, no more than 30% internet sources | [03-literature-review.md](../03-literature-review.md); search protocol | Done; protocol to add |
| 2 | Analysis of existing solutions | 15.10.2026 – 22.10.2026; update by 31.01.2027 | Comparison of platform tools, password managers and dedicated services by common criteria; verification of cryptographic properties; three user interviews (DIP-4–DIP-6, DIP-10, DIP-11) | [04-existing-systems.md](../04-existing-systems.md), [02-relevance-evidence/](../02-relevance-evidence/) | Done |
| 3 | Requirements definition | 15.10.2026 – 24.10.2026; 01.12.2026 – 09.12.2026; expert interview by 28.02.2027 | FR and NFR with IDs and acceptance criteria; legal analysis; notification reliability specification; security requirements from the threat model; notary or lawyer interview (DIP-14, DIP-15, DIP-26, DIP-27, DIP-28, DIP-44) | [06-requirements.md](../06-requirements.md), [12-legal-analysis.md](../12-legal-analysis.md), [13-notification-reliability.md](../13-notification-reliability.md) | Done; expert interview pending |
| 4 | System design and architecture | 20.10.2026 – 23.10.2026; 01.12.2026 – 18.12.2026; remaining diagrams by 15.01.2027; TLA+ by 20.01.2027 | Context, use case, component, state machine and data flow diagrams (done); STRIDE threat model, ADR 0001–0005, API contract v0.8.0 (done); deployment, sequence, ER and domain diagrams with explanations (table 2.3 of the guidelines); TLA+/TLC model (DIP-30) | [07-architecture.md](../07-architecture.md), [14-threat-model.md](../14-threat-model.md), [openapi.yaml](../../prototype/api/openapi.yaml), [diagrams/](../../diagrams/) | In progress |
| 5 | Technology selection | 15.10.2026 – 22.10.2026; confirmed 10.12.2026 | Comparison of server platforms, databases, crypto libraries, frontend frameworks and notification services; Java with Spring Boot 4.2 and Maven; Telegram library compatibility check (DIP-12, DIP-13) | [05-technology-comparison.md](../05-technology-comparison.md), [adr/](../adr/) | Done |
| 6 | Implementation | 01.12.2026 – 28.02.2027 | Crypto core and backend skeleton with development stand (done: DIP-29, DIP-36, DIP-37, DIP-40); before the readiness pre-defense: owner sign-in, capsules, trusted persons, invitations and share delivery through the API and the web application (DIP-38, DIP-39, DIP-41, DIP-42, DIP-45, DIP-46, DIP-51); activation engine (DIP-31, DIP-43, by 31.01.2027); Mini App with SecureStorage (DIP-33, DIP-47, by 10.02.2027); end-to-end flow (by 28.02.2027) | [src/](../../src/); intermediate version for the readiness pre-defense; working system | In progress |
| 7 | Testing and evaluation | 02.12.2026 – 28.02.2027 | Monte Carlo model and H1 (DIP-32, DIP-48, DIP-49); device benchmarks (DIP-29, DIP-50; Mini App runs pending); integration and contract tests; E1–E11 and baseline comparison; live Telegram notification tests (DIP-27, by 31.01.2027); security tests and OWASP ZAP (DIP-34, by 15.02.2027); usability test with 8 participants (by 28.02.2027); test cases with expected and actual results | [verification/](../verification/), test case tables, usability report | In progress |
| 8 | Documentation preparation | 20.10.2026 – 31.03.2027 (continuous) | README; deployment guide; API description; external dependencies and licences; known limitations; test materials; user and administrator guides; record of AI tool use; supervisor feedback log; Git tag for each pre-defense and the final release | Product documentation in the repository; tags | Ongoing |
| 9 | Thesis writing | 04.01.2027 – 30.04.2027 | Explanatory note in LaTeX with the approved template (40–50 pages without appendices): introduction and chapter 1 by 31.01; chapter 2 (SRS, architecture, data models, test plan) by 28.02; chapter 3 (implementation) by 31.03; chapter 4 (testing and evaluation) and conclusion by 15.04; abstract in Kazakh, Russian and English, references and appendices by 25.04; corrections and plagiarism check by 30.04 | Explanatory note with appendices | Planned |
| 10 | Final presentation and defence | Approbation: 24.10.2026; readiness: January 2027; final pre-defense and defence: by the academic calendar | Approbation-period pre-defense (done); readiness-assessment pre-defense with a demonstration of the intermediate version; final pre-defense with the working system, test results, complete thesis and presentation; final defence | Presentation, demonstration, final repository tag | Partly done |

The dates of stage 9 and the deadline "before the readiness pre-defense" in stage 6 are proposed by this plan and are to be agreed with the supervisor.

![Gantt chart of the graduation project](week-01-schedule.png)

*Figure 1 – Gantt chart of the graduation project (dashed line: 18.12.2026).*

### 4.1 Key milestones

| Milestone | Date | Required result |
|---|---|---|
| Approbation-period pre-defense | 24.10.2026 (done) | README, proposal and scope, literature review, comparison of systems and technologies, requirements, editable diagrams, prototype, test plan, YouTrack |
| Supervisor demonstration | 24.12.2026 | Working backend and frontend on phones, hashing check, Monte Carlo delay results, Telegram bot and links |
| Readiness-assessment pre-defense | January 2027 | Main system structure, documented FR and NFR, design diagrams, core user scenarios through the API and interface, demonstration of the intermediate version |
| Working system and test results | 28.02.2027 | End-to-end flow, scenario and security tests, baseline comparison, usability test |
| Final pre-defense | By the academic calendar | Implemented requirements, test results, complete thesis, references, appendices and presentation |
| Final defence | By the academic calendar | Defence of the project; final release tag |
