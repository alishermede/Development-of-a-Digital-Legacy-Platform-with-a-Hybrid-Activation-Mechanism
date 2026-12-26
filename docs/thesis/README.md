# Explanatory note of the diploma project

The note follows the methodological guidelines of the School of Software Engineering (Protocol No. 5 of 10.11.2026), table 2.1 for a diploma *project*. The text exists twice:

- **separate files**, one for each part; these are edited;
- **one document**, [`out/thesis.pdf`](out/thesis.pdf), with the same text in [`out/thesis.docx`](out/thesis.docx) and [`out/thesis.tex`](out/thesis.tex). It is generated, so do not edit it.

```sh
python3 docs/thesis/build.py             # needs pandoc 3, XeLaTeX, python-docx, LibreOffice and poppler
python3 docs/thesis/build.py --no-docx   # only PDF and LaTeX
```

| Part of the note | File | Based on |
|---|---|---|
| Abstract in Kazakh, Russian, English | [`../00-abstract.md`](../00-abstract.md) | – |
| Introduction | [`01-introduction.md`](01-introduction.md) | [01](../01-proposal.md) |
| 1. Analytical review | [`02-analytical-review.md`](02-analytical-review.md) | [02](../02-relevance-evidence/README.md), [03](../03-literature-review.md), [04](../04-existing-systems.md), [05](../05-technology-comparison.md) |
| 2. Methodology and design | [`03-methodology-and-design.md`](03-methodology-and-design.md) | [06](../06-requirements.md), [07](../07-architecture.md), [09](../09-verification-plan.md), [14](../14-threat-model.md) |
| 3. Implementation | [`04-implementation.md`](04-implementation.md) | code, [07](../07-architecture.md), [08](../08-prototype.md), [ADR](../adr/) |
| 4. Evaluation and discussion | [`05-evaluation.md`](05-evaluation.md) | [verification](../verification/), [15](../15-quality-attributes.md) |
| Conclusion | [`06-conclusion.md`](06-conclusion.md) | [10](../10-project-management.md) |
| References (IEEE) | [`references.md`](references.md) | – |
| Appendices A–Q | taken from the documents in `docs/` at every build | the list is in `appendices()` of [`build.py`](build.py) |

In the chapters `[@key]` is a source of `references.md`, `@fig:key` and `@tbl:key` are numbers of figures and tables. The script numbers all of them and warns about a source or a figure that the text does not mention.

## What is still open

- **The statement on the use of AI tools** (section 3.2 of the guidelines). The authors write it into `07-ai-use.md`; the script then places it after the conclusion.
- **The approved LaTeX template and title page** of the School were not available. The formatting follows table 3.1 (Times New Roman 14, single spacing, margins 3 / 1.5 / 2 / 2 cm, indent 1.25 cm); the title page is provisional. Without Times New Roman on the computer the PDF uses Liberation Serif, which has the same metrics.
- **The abstract** describes expected results and is rewritten with the actual ones before the final pre-defense. A native speaker has to check the Kazakh text.
- **The literature search** has no recorded queries of Scopus and Web of Science (section 2.4 of the guidelines). Section 1.1 of the note says so.
