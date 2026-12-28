# Figure data and provenance

`provenance.json` pins the repository evidence to a full commit and maps mathematical notation to implementation files. The revision of 28 December 2026 cites further project records (tests, formal model, simulation, load runs) at a second commit, `revision_2026_12_28` in the same file; it adds no new runs of its own.

- `device-measurements-2026-12-09.json`: original normalized browser timing exports from the repository, copied without modification.
- `benchmark-medians.csv`: reported medians used for the three timing charts. Each timing cell is a median of ten iterations in one browser session.
- `model-false-release.csv`: the historical model's 30/60-day cells at p=0, .05 and .20. Counts are divided by 1,000 and expressed in percent; the baseline was 100% in these cells. Full model source record is linked in the manifest.
- `plot_results.py`: deterministic vector-chart generation using Python and reportlab. Run `python evidence/plot_results.py` from the LaTeX project directory. No data downloads or experiment execution are required.

The four UI PNGs in `figures/` are copied unchanged. The owner dashboard is an earlier disconnected demo with no recorded build ID. The other three images come from the repository's manual device-session evidence, which already omitted private content. Captions distinguish visual evidence from participant-reported actions.

Standard encryption/decryption equations describe established library operations. Timing results do not measure cryptographic attack resistance. The historical model does not estimate population failure rates.
