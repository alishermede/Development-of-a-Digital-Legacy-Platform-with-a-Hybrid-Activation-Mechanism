# Conclusion

The aim of the project was a platform that hands over digital data only after a confirmed event, without trust in the provider and with protection against false activation. The platform exists as a working system on a development stand, and its main path has been checked by automated tests and on phones. The aim is reached for the mechanism and the confidentiality of the data in tests. It is not reached yet for the usability with real participants and for operation with real users.

**Results by objectives:**

1. *Analysis.* Eight systems, 20 basic sources and the law of Kazakhstan were studied. None of the systems combines a regular check of the owner, a confirmation by *k* persons that they can start themselves, and a waiting period with a veto.
2. *Requirements.* The specification traces every requirement to its source and acceptance criterion. It relies on three interviews; an expert interview is still missing.
3. *Design.* The cryptographic protocol, the threat model with 33 threats, the architecture and the data model are described and connected with the code.
4. *Cryptographic core.* Encryption, key derivation, division of keys, signatures and safety codes are implemented with reviewed libraries and pass all tests, including the reconstruction for every pair of *k* and *n*.
5. *Activation mechanism.* The state machine with two ways to start is implemented. Its rules hold in the formal model, also when the server stops at any moment.
6. *Interfaces.* The web application and the Mini App cover the main path in Russian and Kazakh. The Kazakh texts have to be checked by a native speaker.
7. *Evaluation.* The confirmation by several persons removes most false releases of a timer in the simulation. The report of a trusted person reduces the median time to the release from 40 to 10 days under the stated assumptions, at the price of a small number of additional false releases. The usability test has not been carried out.

**Contribution of the authors.** Alisher Medebayev designed and implemented the cryptographic core, the backend with the activation engine, the contract of the API, the stand, the formal model and the threat model. Aibyn Samat conducted the interviews, prepared the literature review and the comparison of systems, designed the prototype, implemented the web application and the Mini App, specified the notifications and developed the simulation study. Each author reviewed the work of the other. The history of the commits and pull requests in the repository shows the contribution of each in detail.

**Practical value.** The platform can serve families and small businesses in which one person holds all the access. The model of the activation, the scenarios and the simulations can be used for other systems that have to act once after a long time of silence.

**Limitations.** The results come from tests, a small formal model, synthetic owners and four devices. *k* colluding persons remain outside the cryptographic protection. The server is trusted for time. The participation of relatives depends on Telegram, and the legal status of online accounts in Kazakhstan is not settled.

**Prospects.** The next steps are the usability test with eight participants, the security scan, a real SMS provider and hosting in Kazakhstan with switched-on backups. Further research can study a cryptographic enforcement of the waiting period with time-lock encryption or several independent servers, a channel for relatives without Telegram, and the behaviour of real people who receive a request for confirmation.
