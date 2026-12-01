# DIP-32: distribution and correlation stress experiment

Model 0.3.0; 5 seeds x 2000 worlds = 10000 distinct synthetic worlds, shared across 6 assumption sets and policies. 14400000 paired evaluations.

## Reference: n=3, k=2, interval=30, waiting=7 days

| Assumptions | Method | False release, pooled | False rate across seeds | Non-receipt by 90d | Pooled delivery p95 | Coalition: simulated / exact |
|---|---|---|---|---|---|---|
| errors-lognormal | baseline | 34.43% | 33.40% - 35.65% | 0.00% | 31.51 days | n/a |
| errors-lognormal | hybrid | 0.14% | 0.05% - 0.25% | 2.90% | 39.67 days | 0.00% / 0.00% |
| errors-exponential | baseline | 34.52% | 33.35% - 36.05% | 0.00% | 31.51 days | n/a |
| errors-exponential | hybrid | 0.15% | 0.10% - 0.25% | 2.90% | 39.67 days | 0.00% / 0.00% |
| independent-lognormal | baseline | 34.43% | 33.40% - 35.65% | 0.00% | 31.51 days | n/a |
| independent-lognormal | hybrid | 1.10% | 1.00% - 1.20% | 9.82% | 39.72 days | 3.02% / 2.80% |
| independent-exponential | baseline | 34.52% | 33.35% - 36.05% | 0.00% | 31.51 days | n/a |
| independent-exponential | hybrid | 1.32% | 0.95% - 1.55% | 9.82% | 39.72 days | 3.02% / 2.80% |
| correlated-lognormal | baseline | 34.43% | 33.40% - 35.65% | 0.00% | 31.51 days | n/a |
| correlated-lognormal | hybrid | 1.57% | 1.15% - 1.85% | 11.59% | 39.68 days | 6.87% / 6.40% |
| correlated-exponential | baseline | 34.52% | 33.35% - 36.05% | 0.00% | 31.51 days | n/a |
| correlated-exponential | hybrid | 1.78% | 1.50% - 2.20% | 11.59% | 39.68 days | 6.87% / 6.40% |

## Frontier stability

| Assumptions | Pooled hybrid frontier | Hybrid on frontier in every seed | Hybrid on frontier in at least one seed |
|---|---|---|---|
| errors-lognormal | 49 | 14 | 50 |
| errors-exponential | 51 | 10 | 51 |
| independent-lognormal | 79 | 51 | 91 |
| independent-exponential | 77 | 53 | 94 |
| correlated-lognormal | 97 | 57 | 125 |
| correlated-exponential | 104 | 66 | 129 |

## Interpretation and limits

- Positive dependence can change quorum risk even when every trustee retains the same marginal compromise probability q=0.1. With n=3,k=2 the independent coalition probability is 2.8%; the rho=0.5 mixture gives 6.4%. Neither is an observed real-world rate.
- Both absence distributions have median 10 days before capping at 180 days, but different tails. Comparing paired distributions shows dependence on an assumed absence model; this is not calibration to actual owners.
- No claim of a uniquely optimal configuration: pooled Pareto membership and frequency across five seeds are descriptive. Sparse zero events and conditional p95 can change dominance. All objectives and counts are retained in raw results.
- Pooled Wilson intervals in JSON quantify Monte Carlo error at a fixed policy/scenario. Rows share worlds; they are not independent experiments. Seed min/max ranges are not 95% intervals. No H1 p-value or confirmed H1 is reported.
- The baseline/hybrid subset relation is still built into timing/gates. This study does not validate the backend, cryptography, delivery, annual hazards or authentication.

See ../replication-method.md for the common-mode mixture and remaining work.
