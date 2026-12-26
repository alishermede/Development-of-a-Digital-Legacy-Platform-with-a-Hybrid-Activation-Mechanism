# AITU diploma working draft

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

The document keeps one title page and one English abstract. It adds nine numbered equations describing password derivation, separated keys, AES-GCM encryption/decryption, ciphertext layout, threshold sharing and release eligibility. Four vector charts plot recorded browser measurements and historical simulation results. Four product screenshots distinguish the disconnected owner demo from manual device-session evidence. Technical architecture diagrams retain their monochrome style.

New results are cited to exact repository evidence at commit `2152a3815c046d0584d2c6d588dc879dbfa767d5`. The later manual trial records one threshold-one release and a separate cancellation path; it does not establish integrated threshold-above-one acceptance. SMS used an emulator. The historical browser and model results were not rerun for this revision. These limitations are stated in the PDF.

## Reading guide

Page numbers below refer to PDF viewer pages, including front matter.

- Mathematical operations: PDF page 41.
- UI evidence: PDF page 64.
- Measured charts: PDF page 98.
- Historical model chart: PDF page 101.
- Manual device outcomes: PDF page 102.

This is a cumulative working diploma, intended for supervisor review and later revision. Historical acceptance tables retain their original evidence boundaries. Broader device coverage, threshold/key-renewal trials, participant usability and deployment review remain further work.
