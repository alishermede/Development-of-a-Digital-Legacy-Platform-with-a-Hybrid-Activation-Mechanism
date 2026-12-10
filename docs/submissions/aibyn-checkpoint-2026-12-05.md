# Aibyn: first-result checkpoint, 5 December 2026

Updated 2 December 2026. Responsible: Aibyn Samat; reviewer: Alisher Medebaev. This checkpoint records initial implementation and research results. Later experiments remain scheduled separately.

| Task | Delivered for review | Remaining work |
|---|---|---|
| DIP-32: simulation and proposed H1 | Full 1 <= k <= n <= 5 sweep; default 30-day reference and weekly sensitivity; correlated compromise; paired statistics and waiting-only control | Supervisor approval of H1; review scenario transfer from literature; backend evidence |
| DIP-27: notification reliability | Protocol and offline analyser for transport confirmations, latency and cost | Consenting recipients, test bot/SMS gateway; actual delivery and restart tests |
| DIP-33: Mini App | Separate entry point; harmless SecureStorage diagnostic on supported Android/iOS clients | Server validation, actual device tests and key lifecycle integration |
| DIP-26: legal/expert work | Legal analysis and interview materials | Actual notary/lawyer interview and review of deployment decisions |
| DIP-22 / M15: usability | Usability plan for eight participants | Recruitment, consent, real sessions and SUS report |

M10 in section 9 is the 10 MB encryption/sharing benchmark; it is not the usability metric. The project milestone also named M10 in section 10 is a separate namespace. No expert interviews, device passes or participant scores are claimed here.

## Evidence

Simulation methods and results: docs/verification/dip32/. Proposed H1 and source interpretation: sources-and-h1.md in that directory. Notification protocol: docs/verification/dip27/protocol.md. Mini App/device plan: docs/verification/dip33/mini-app.md.

Model outputs are synthetic conditional episodes, not measured user behaviour, cryptographic security evidence or annual false-release probabilities. Failures of the proposed 10% non-receipt bound are retained. Live notification, mobile performance and end-to-end implementation remain unverified.

## Next steps

Approve the H1 protocol with the supervisor; review model assumptions; collect phone and laptop benchmarks from the DIP-29 implementation; execute the notification pilot; integrate authenticated Mini App flows; conduct expert and usability sessions. Two Android devices are available for scheduling; a third phone, including an iPhone for M11, still needs to be arranged.

## Review links

Frontend/Mini App: PR #34. DIP-32: PR #35. Notification measurement toolkit: PR #36. The combined PR #31 is superseded without merging. YouTrack implementation tasks DIP-28 to DIP-34 are registered; prepared artefacts do not close live/device test obligations.
