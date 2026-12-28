// Answers to the review and defense questions (Section 4 of the assignment).
// Each answer is a list of blocks: {p: text} paragraph, {b: [items]} bullets, {t: {...}} table.

module.exports = [
  {
    q: "1. What is the fundamental difference between business requirements, user requirements and functional requirements? What is the difference between functional and non-functional requirements?",
    a: [
      { p: "The three levels answer different questions and are written for different readers. **Business requirements** state why the organisation builds the system: the goal or value for the business. **User requirements** state what users need to achieve with the system, in their own language. **Functional requirements** state exactly what the system must do to support those tasks, precisely enough to be implemented and tested. Each lower level should trace to the level above it." },
      { b: [
        "Business: BR-1 “Offer users in Kazakhstan a way to pass on digital data without trusting the provider or a single person”.",
        "User: “As an owner, I want my daughter and my sister to confirm what happened before anyone sees my data”.",
        "Functional: FR-04 “The system shall start the waiting period only after confirmations from k distinct trusted persons”.",
      ] },
      { p: "A **functional** requirement describes a behaviour of the system (an input, a reaction, an output), for example FR-08, cancellation with the master password; it is verified by a functional test that passes or fails. A **non-functional** requirement describes how well the system performs its functions, or a constraint it must respect: performance, security, reliability, usability, compatibility. Example: NFR-01, key derivation in no more than 2 s. Non-functional requirements are verified by measurement, usually apply across many functions and often decide the architecture (see question 7)." },
    ],
  },
  {
    q: "2. Why is “The system must run fast and have an intuitive interface” a poorly written requirement? Rewrite it properly.",
    a: [
      { p: "The statement has five defects. It is **compound**: speed and usability are two requirements in one sentence, so it cannot pass or fail as a whole. It is **vague and subjective**: “fast” and “intuitive” mean different things to different readers. It is **not measurable**, because there is no number, unit or threshold. It gives **no conditions**: which operation, under what load, for which users. As a result it is **not testable**: no tester can decide whether it is met." },
      { p: "Rewritten as two atomic, measurable requirements:" },
      { b: [
        "**NFR-P.** The system shall display the owner dashboard within 2 seconds for 95% of requests with up to 1,000 concurrent users, measured by a load test.",
        "**NFR-U.** At least 80% of first-time owners shall create a capsule with two trusted persons within 15 minutes without help, measured in a moderated usability test with 8 participants.",
      ] },
    ],
  },
  {
    q: "3. Which requirements elicitation techniques, other than interviews, are commonly used in industry, and when is each most effective?",
    a: [
      { t: {
        cols: [2050, 3400, 3576],
        head: ["Technique", "Most effective when", "Example for this project"],
        rows: [
          ["Questionnaires and surveys", "Many users must be reached and preferences need to be counted", "Ask 100 owners which check-in channel they prefer"],
          ["Observation (ethnography)", "Users cannot easily describe what they actually do; tacit knowledge", "Watch a family recover an account after a death"],
          ["Workshops (JAD) and focus groups", "Views conflict and decisions must be agreed by several groups together", "Owners and trusted persons agree on the default waiting period"],
          ["Prototyping", "The interface or the requirements are unclear; users react better to something concrete", "Figma mockups of the owner wizard and the Mini App (used)"],
          ["Document and regulation analysis", "Legal rules, standards or existing documents constrain the system", "Law on Personal Data and the Civil Code on inheritance (used)"],
          ["Analysis of existing systems", "Similar products exist and their strengths and gaps can be compared", "Google Inactive Account Manager, Bitwarden Emergency Access (used)"],
          ["Brainstorming", "Early exploration, when many ideas are needed quickly", "Collect the content types a capsule should hold"],
          ["Scenarios, use cases, user stories", "Interactions and alternate flows must be described step by step", "“The owner is in hospital for 30 days” scenario"],
        ],
      } },
    ],
  },
  {
    q: "4. How should a requirements analyst resolve a conflict when two high-influence stakeholders demand mutually exclusive features?",
    a: [
      { p: "The analyst does not pick a side alone. A workable sequence is:" },
      { b: [
        "Clarify each demand and the interest behind it: why the stakeholder wants it and what problem it solves.",
        "Trace both demands to the business goals and to fixed constraints. A legal or safety constraint ranks above a preference.",
        "Look for an option that serves both interests: making the behaviour configurable, phasing the delivery, or a compromise value. Check the options with data such as a prototype, a simulation or a cost estimate.",
        "If no such option exists, hold a joint prioritisation workshop (MoSCoW, value versus cost and risk).",
        "Escalate to the decision maker (the sponsor or the change control board) with the options and their consequences.",
        "Record the decision, the rationale and the rejected alternative, update the traceability matrix and tell every stakeholder.",
      ] },
      { p: "Example: the product owner wants free hosting, which is usually located abroad, while the regulator requires personal data to be stored in Kazakhstan. The legal constraint wins. The compromise is that the demonstration uses synthetic data on free hosting, and real users are admitted only after hosting in Kazakhstan is in place (risk R-04)." },
    ],
  },
  {
    q: "5. What is requirements traceability, and what value does a Requirements Traceability Matrix (RTM) provide during testing and change management?",
    a: [
      { p: "Requirements traceability is the ability to follow a requirement in both directions: backwards to its source (a stakeholder need or business goal) and forwards to the design, the code and the tests that implement and verify it. An RTM records these links in one table." },
      { p: "**In testing**, the RTM shows coverage: every requirement has at least one test, and every test belongs to a requirement. It also helps select tests and report status for each requirement during acceptance. **In change management**, it supports impact analysis: when a requirement changes, the RTM shows which design elements, code, tests and stakeholders are affected, how much regression testing is needed, and whether a requested feature traces to any approved need at all. An excerpt of the RTM for this project:" },
      { t: {
        cols: [1900, 1350, 2650, 3126],
        head: ["Need (interview)", "Requirement", "Design element", "Verification"],
        rows: [
          ["A6: cancel during the waiting period", "FR-08", "State machine: WAITING PERIOD → CANCELLED → ACTIVE", "Scenario: two trusted persons collude while the owner is alive; the owner cancels and nothing is released"],
          ["B6: undelivered is not missed", "FR-10", "Delivery log with transport confirmation; escalation guard", "Scenario: SMS and Telegram fail for 60 days; no activation starts"],
          ["A8: provider cannot read data", "FR-01, NFR-02", "Encryption in the browser (WebCrypto, AES-256-GCM)", "Canary test: 0 occurrences in the database, logs and traffic"],
          ["A3: one person is not enough", "FR-04, FR-05", "Shamir k-of-n key splitting", "No combination of k − 1 shares rebuilds the key; one false claim does not start the waiting period"],
        ],
      } },
    ],
  },
  {
    q: "6. What is scope creep, and which change-control practices prevent it from derailing a software project?",
    a: [
      { p: "Scope creep is the uncontrolled growth of a project's scope: features are added, often through small informal requests, without adjusting the schedule, budget or resources. Each addition looks cheap, but together they delay the core functionality and raise the risk of failure." },
      { b: [
        "A written scope statement with explicit in-scope and out-of-scope lists.",
        "An approved requirements baseline under version control.",
        "Formal change requests with impact analysis on effort, schedule and risk, based on the RTM.",
        "A change control board that accepts, defers or rejects each request (here: the team together with the supervisor).",
        "MoSCoW prioritisation with an explicit Won't category and a backlog for the next version.",
        "A time-boxed MVP: the core is finished before extensions are started.",
      ] },
      { p: "Example: one owner asked for WhatsApp. The request was analysed, marked Won't for this version (FR-13) with the reason recorded, and kept in the backlog instead of being added quietly." },
    ],
  },
  {
    q: "7. Give a concrete example of how a single non-functional requirement directly shapes the system architecture and the functional requirements.",
    a: [
      { p: "NFR-02 (zero-knowledge: the server never sees plaintext or keys) shaped most of the architecture of this project:" },
      { b: [
        "**Where code runs.** All encryption and key splitting moved to the clients: the owner's browser and the Telegram Mini App. The backend only stores ciphertext and runs the activation state machine, so its language could be chosen for reliable transactions and timers, not for cryptography.",
        "**New functional requirements.** The server cannot reset a forgotten master password, so a recovery key generated in the browser at registration became necessary (FR-CRY-09). Login and encryption use two separate keys derived from the password, so that the login request reveals nothing that could decrypt data (FR-CRY-12).",
        "**Key storage for trusted persons.** Each trusted person needs a private key that the server never sees. This led to the Telegram Mini App with SecureStorage, which in turn produced the compatibility requirement NFR-08, the 180-day key check and re-splitting of the key when trusted persons change.",
        "**Limits on other functions.** Notifications may not contain capsule titles, and the server cannot search or preview content. Because the server could substitute a public key, owners compare safety codes with each trusted person (FR-CRY-11).",
      ] },
    ],
  },
  {
    q: "8. What is a software stakeholder? Give three examples.",
    a: [
      { p: "A software stakeholder is any person, group or organisation that affects the system, is affected by it, or has an interest in its outcome. Stakeholders include not only users but also those who pay for, build, operate, regulate or supply the system." },
      { b: [
        "The owner, who prepares capsules and is the main user.",
        "A trusted person, who confirms the event and holds a key share.",
        "The authorised body for personal data protection in Kazakhstan, which regulates where and how contact data may be stored.",
      ] },
    ],
  },
  {
    q: "9. What is the difference between a primary and a secondary stakeholder? How can a process diagram help stakeholders understand a proposed system? What should a team do when a stakeholder requests a change after requirements have been approved?",
    a: [
      { p: "**Primary stakeholders** use the system directly or are directly affected by its results; their needs define the core requirements. Here they are the owner, the trusted persons and the recipients. **Secondary stakeholders** are affected indirectly or influence the system through constraints, support or services: the regulator, Telegram and the SMS provider, notaries, the support staff." },
      { p: "A **process diagram** gives technical and non-technical stakeholders a shared picture of who does what, in which order and at which decision points. A walkthrough of the diagram quickly reveals missing steps, exceptions and conflicts. Figure 2, for example, makes visible what happens when a check-in is not delivered or when fewer than k trusted persons confirm, two cases that are easy to miss in a list of text requirements." },
      { p: "After requirements are approved, a change request is not implemented directly:" },
      { b: [
        "Record the request and clarify what is needed and why.",
        "Analyse its impact with the RTM: affected requirements, design, tests, schedule, cost and risk.",
        "Let the change control board or the sponsor accept, defer or reject it.",
        "If accepted, update the baseline to a new version together with the RTM, the tests and the plan; if deferred or rejected, put it in the backlog with the reason.",
        "Inform all affected stakeholders about the decision.",
      ] },
      { p: "In this project, the supervisor's comment of October 2026 on notification reliability went exactly this way: it became new requirements on delivery tracking (including FR-10) and a separate task with its own tests." },
    ],
  },
];
