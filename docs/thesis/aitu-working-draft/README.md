# AITU diploma working draft

## English review edition

[Read the illustrated PDF](MURA_Review.pdf) or [download its complete Overleaf source](MURA_Review_Overleaf.zip). This edition uses one English abstract, six new demo screens and a shorter main text. The 111 pages include 54 pages from introduction through conclusion, five pages of references and 46 pages of appendices. The scenarios distinguish the earlier scheduled policy from the later trusted-person report. The screenshots show the design branch at 4650207. Test results come from the recorded project runs.

The original multilingual edition and its editable tree follow below.

**Development of a digital legacy platform with a hybrid activation mechanism**

Aibyn Samat (SE-2415) and Alisher Medebaev (SE-2414). Programme: 6B06102, Software Engineering. Supervisor: Shyryn Tutkyshbayeva, PhD, Assistant Professor. Final defence year: 2027.

## Open the document

- [Full diploma PDF](MURA_Thesis_Working_Draft.pdf)
- [Complete LaTeX project for Overleaf (ZIP)](MURA_LaTeX_Source.zip)
- [Editable LaTeX entry point](latex/memoirthesis.tex)
- [Figure data and generation instructions](latex/evidence/README.md)
- [Evidence versions and implementation mapping](latex/evidence/provenance.json)
- [Reference verification record](Reference_Verification.csv)

The ZIP can be imported as an Overleaf project. Set `memoirthesis.tex` as the main file and select XeLaTeX. With Tectonic installed, build from `latex/` using `tectonic memoirthesis.tex` or `./build.ps1` on Windows. Regenerate charts with Python and reportlab using `python evidence/plot_results.py`.

## Revision for supervisor review

The document keeps one title page. It opens with abstracts in Kazakh, Russian and English; the Kazakh text is still to be checked by a native speaker. It adds nine numbered equations describing password derivation, separated keys, AES-GCM encryption/decryption, ciphertext layout, threshold sharing and release eligibility. Four vector charts plot recorded browser measurements and historical simulation results. Four product screenshots distinguish the disconnected owner demo from manual device-session evidence. Technical architecture diagrams retain their monochrome style.

New results are cited to exact repository evidence at commit `2152a3815c046d0584d2c6d588dc879dbfa767d5`. The later manual trial records one threshold-one release and a separate cancellation path; it does not establish integrated threshold-above-one acceptance. SMS used an emulator. The historical browser and model results were not rerun for this revision. These limitations are stated in the PDF.

## Revision of 28 December 2026

The text follows the project documents and the code at commit `afdc26ca83763b861ab854bf083bb14568252f5e`. Changes:

- the report of a trusted person (FR-ACT-17) in the requirements, use cases, state machine, notifications, threat model (T-12, T-33, RR-8) and scenarios (E4, E5, E12);
- new requirements NFR-SEC-11 to NFR-SEC-13, the rules for events processed late (NR-09) and the implemented state of the notification design;
- results of the TLA+ model (S1 to S5), the model of the report, the backend tests, and the load, crash and restore runs; completion table, English abstract and conclusion updated; Kazakh and Russian abstracts added;
- H1 is approved by the supervisor (after the exploratory results, so it is not pre-registration), and Section 7.5.2 states that real SMS were not measured, because no paid provider was connected;
- a new state diagram and Appendix C with the deployment, sequence, database and domain diagrams from `diagrams/export/`.

The browser benchmarks, the October model and the device trial are unchanged and were not rerun. Results that are still under review in other pull requests are not included.

## Reading guide

Page numbers below refer to PDF viewer pages, including front matter.

- Mathematical operations: PDF page 43.
- UI evidence: PDF page 68.
- Formal activation properties: PDF page 99.
- Model of the report and backend checks: PDF pages 102 to 104.
- SMS delivery was not measured: PDF page 79.
- Measured charts: PDF page 106.
- Historical model chart: PDF page 109.
- Manual device outcomes: PDF page 110.
- Design diagrams: from PDF page 154.

This is a cumulative working diploma, intended for supervisor review and later revision. Historical acceptance tables retain their original evidence boundaries. Broader device coverage, threshold and key-renewal trials on phones, participant usability and deployment review remain further work.
