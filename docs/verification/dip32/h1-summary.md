# Proposed H1: exploratory results

H1 is awaiting approval. These are synthetic exploratory checks, not confirmation of a pre-registered hypothesis or evidence of backend security. 100,000 worlds, default n=3/k=2/interval=30/waiting=7; horizon 180 days. Primary scenario proposed after inspection of exploratory results: absence median 10 days, q=0, rho=0, availability=.9, mistake probability=.04, response model=tail5. Supervisor approval remains pending.

| Absence median (assumed days) | q (assumed) | rho | Timer false | Timer + wait false | Hybrid false | Reduction vs timer [95% CI], pp | Non-receipt [Wilson 95%] | Primary |
|---|---|---|---|---|---|---|---|---|
| 5 | 0 | 0 | 15.02% | 5.77% | 0.02% | 15.00 [14.78, 15.22] | 2.87% [2.77%, 2.97%] | sensitivity |
| 5 | 0.04 | 0 | 15.02% | 5.77% | 0.08% | 14.94 [14.72, 15.16] | 5.07% [4.93%, 5.20%] | sensitivity |
| 5 | 0.04 | 0.5 | 15.02% | 5.77% | 0.18% | 14.84 [14.62, 15.06] | 6.00% [5.85%, 6.15%] | sensitivity |
| 5 | 0.45 | 0 | 15.02% | 5.77% | 2.57% | 12.45 [12.25, 12.66] | 50.90% [50.59%, 51.20%] | sensitivity |
| 5 | 0.45 | 0.5 | 15.02% | 5.77% | 2.64% | 12.38 [12.18, 12.59] | 48.98% [48.67%, 49.29%] | sensitivity |
| 10 | 0 | 0 | 33.71% | 19.23% | 0.07% | 33.64 [33.35, 33.94] | 2.87% [2.77%, 2.97%] | proposed primary |
| 10 | 0.04 | 0 | 33.71% | 19.23% | 0.29% | 33.42 [33.13, 33.72] | 5.07% [4.93%, 5.20%] | sensitivity |
| 10 | 0.04 | 0.5 | 33.71% | 19.23% | 0.59% | 33.12 [32.83, 33.42] | 6.00% [5.85%, 6.15%] | sensitivity |
| 10 | 0.45 | 0 | 33.71% | 19.23% | 8.78% | 24.93 [24.66, 25.20] | 50.90% [50.59%, 51.20%] | sensitivity |
| 10 | 0.45 | 0.5 | 33.71% | 19.23% | 8.80% | 24.91 [24.64, 25.18] | 48.98% [48.67%, 49.29%] | sensitivity |
| 20 | 0 | 0 | 58.45% | 43.53% | 0.16% | 58.29 [57.99, 58.60] | 2.87% [2.77%, 2.97%] | sensitivity |
| 20 | 0.04 | 0 | 58.45% | 43.53% | 0.66% | 57.79 [57.49, 58.10] | 5.07% [4.93%, 5.20%] | sensitivity |
| 20 | 0.04 | 0.5 | 58.45% | 43.53% | 1.35% | 57.10 [56.79, 57.40] | 6.00% [5.85%, 6.15%] | sensitivity |
| 20 | 0.45 | 0 | 58.45% | 43.53% | 19.82% | 38.63 [38.33, 38.93] | 50.90% [50.59%, 51.20%] | sensitivity |
| 20 | 0.45 | 0.5 | 58.45% | 43.53% | 19.88% | 38.57 [38.27, 38.87] | 48.98% [48.67%, 49.29%] | sensitivity |

## Added value beyond the waiting period

Paired absolute reduction compares the hybrid against a timer with the SAME seven-day waiting period. The timer-only effect includes the benefit of waiting; this control isolates the additional trustee gate under the model assumptions.

| Absence median | q | rho | Timer + wait false | Hybrid false | Reduction vs timer + wait [95% CI], pp |
|---|---|---|---|---|---|
| 5 | 0 | 0 | 5.77% | 0.02% | 5.75 [5.60, 5.89] |
| 5 | 0.04 | 0 | 5.77% | 0.08% | 5.68 [5.54, 5.83] |
| 5 | 0.04 | 0.5 | 5.77% | 0.18% | 5.58 [5.44, 5.73] |
| 5 | 0.45 | 0 | 5.77% | 2.57% | 3.19 [3.09, 3.31] |
| 5 | 0.45 | 0.5 | 5.77% | 2.64% | 3.13 [3.02, 3.24] |
| 10 | 0 | 0 | 19.23% | 0.07% | 19.16 [18.92, 19.41] |
| 10 | 0.04 | 0 | 19.23% | 0.29% | 18.95 [18.71, 19.19] |
| 10 | 0.04 | 0.5 | 19.23% | 0.59% | 18.65 [18.41, 18.89] |
| 10 | 0.45 | 0 | 19.23% | 8.78% | 10.45 [10.26, 10.64] |
| 10 | 0.45 | 0.5 | 19.23% | 8.80% | 10.43 [10.24, 10.62] |
| 20 | 0 | 0 | 43.53% | 0.16% | 43.37 [43.06, 43.67] |
| 20 | 0.04 | 0 | 43.53% | 0.66% | 42.87 [42.56, 43.18] |
| 20 | 0.04 | 0.5 | 43.53% | 1.35% | 42.17 [41.87, 42.48] |
| 20 | 0.45 | 0 | 43.53% | 19.82% | 23.71 [23.44, 23.97] |
| 20 | 0.45 | 0.5 | 43.53% | 19.88% | 23.64 [23.38, 23.91] |

The main false-release endpoint is the paired absolute reduction with its 95% interval. Under the structural subset relation, baseline-only discordance is Bernoulli, so a Wilson interval is used for its probability. Paired risk ratios and McNemar are supplementary in JSON; McNemar is not an acceptance criterion. A p-value displayed numerically as 0 denotes floating-point underflow: logP is retained. Risk ratios and paired asymptotic intervals are in JSON; null means a zero event count prevents this approximation. The two-sided test is exploratory across sensitivity cells; no multiplicity-adjusted claim is made.

The hybrid subset relationship follows from its extra gates. A small p-value therefore does not establish real security. The waiting-only control isolates some benefit due to delay. Neither control estimates Google or other commercial services. The non-receipt endpoint can fail the 10% criterion in adverse scenarios; no universal H1 acceptance is claimed. See sources-and-h1.md.
