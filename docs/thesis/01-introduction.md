# Introduction

People keep more and more important information in digital form: passwords, documents, photographs, instructions, access to a small business. Much of it exists only in the memory or on the phone of one person. If this person dies or becomes incapacitated, the family often cannot reach the information, and nobody may even know that it exists. A 2024 survey of 14,631 members of the consumer organisation Which? found that 76% of them had made no plan for their digital assets [@which]. In Kazakhstan 19.7 million people, 93.4% of the population, used the internet at the end of 2026 [@datareportal].

**Applied problem.** A digital legacy has to be handed over at the right moment and to the right people. Existing tools decide about this moment by a single signal: a timer, one contact or a decision of the provider. A timer cannot distinguish a death from a long trip, a single contact can abuse the access, and a provider has to be trusted with the content. The problem is therefore how to transfer digital data only after the event is really confirmed, without trusting the provider or any single person.

**Target users.** The product has three groups of users:

- *owners*, adults with many online accounts and owners of small businesses, who want to leave data to specific people and keep it private while they are alive;
- *trusted persons*, relatives or close friends chosen by the owner, who confirm the event and have no technical background;
- *recipients*, who receive the data meant for them.

**Product.** The result of the project is a platform with a web application for the owner and a Telegram bot with a Mini App for trusted persons and recipients. The data is encrypted on the owner's device, and the key is divided between the trusted persons with Shamir's Secret Sharing. The release is controlled by a *hybrid activation mechanism*. The trusted persons are asked when the owner does not answer the regular check-ins, or at once when one of them reports the event. When *k* of *n* trusted persons have confirmed it, a waiting period starts, in which the owner is notified and can cancel. Only its end releases the data.

**Aim.** To develop a digital legacy platform that transfers the owner's encrypted data to chosen recipients only after a confirmed event, without trust in the provider and with protection against false activation.

**Objectives:**

1. analyse the existing solutions, the literature and the legal conditions in Kazakhstan;
2. collect and trace the requirements, using interviews with potential users;
3. design the cryptographic protocol, the threat model and the architecture;
4. implement the client-side cryptographic core;
5. implement the hybrid activation mechanism as a state machine that survives restarts and failures of message channels;
6. develop the web application of the owner and the Telegram interface in Russian and Kazakh;
7. evaluate false activation, confidentiality, performance and usability, and compare the mechanism with a simple timer.

**Scope.** The platform transfers account credentials, text instructions, files, photographs, personal messages and business access. It does not cover banking access and cryptocurrency wallets, does not transfer property and does not replace a notarial will. Native mobile applications, other messengers and new cryptographic algorithms are outside the project.

**Success criteria.** The criteria were fixed before the evaluation (Table @tbl:criteria). Chapter 4 reports the result for each of them, including those that are not reached yet.

Table: Success criteria of the project {#tbl:criteria}

| Criterion | Target | Metric |
|---|---|---|
| False activation while the trusted persons are honest | 0 releases in all scenarios | M1 |
| Reading the data with fewer than *k* shares or with a copy of the database | 0 successful attempts | M2, M5 |
| Lost or repeated timers after a restart | 0; delay at most 1 hour | M6 |
| Release caused by a failure of the message channels | 0 | M12 |
| Encryption and key splitting of a 10 MB capsule | median at most 3 s | M10 |
| Key derivation on a phone | median at most 2 s | M11 |
| Usability of the interface | SUS of at least 70 | M15 |

**Team.** The project is developed by two students. Alisher Medebayev is responsible for the backend, the cryptographic core, the activation mechanism, the threat model and the architecture. Aibyn Samat is responsible for the web application, the Telegram Mini App, the user research, the literature review, the notification specification and the simulation study. Every change is reviewed by the other member. The contribution of each is described in the conclusion.

**Structure of the work.** Chapter 1 compares existing systems, literature and technologies and derives the requirements. Chapter 2 presents the methodology, the requirements specification, the architecture with its diagrams, the data model, the threat model and the test plan. Chapter 3 describes the implementation, the integration of the parts and the infrastructure. Chapter 4 reports the tests and measurements, then discusses them together with their limits. The conclusion relates the results to the objectives. The appendices contain the complete specifications and protocols on which the chapters rely.
