# Proposed H1: exploratory results

H1 is awaiting approval. These are synthetic exploratory checks, not confirmation of a pre-registered hypothesis or evidence of backend security. 100,000 worlds, default n=3/k=2/interval=30/waiting=7; horizon 180 days.

| Absence median (assumed days) | q (assumed) | rho | Timer false | Timer + wait false | Hybrid false | Non-receipt [Wilson 95%] | McNemar log(p), two-sided |
|---|---|---|---|---|---|---|---|
| 5 | 0 | 0 | 15.02% | 5.77% | 0.02% | 2.87% [2.77%, 2.97%] | -10396.5 |
| 5 | 0.04 | 0 | 15.02% | 5.77% | 0.08% | 5.07% [4.93%, 5.20%] | -10351.5 |
| 5 | 0.04 | 0.5 | 15.02% | 5.77% | 0.18% | 6.00% [5.85%, 6.15%] | -10284.2 |
| 5 | 0.45 | 0 | 15.02% | 5.77% | 2.57% | 50.90% [50.59%, 51.20%] | -8628.3 |
| 5 | 0.45 | 0.5 | 15.02% | 5.77% | 2.64% | 48.98% [48.67%, 49.29%] | -8581.2 |
| 10 | 0 | 0 | 33.71% | 19.23% | 0.07% | 2.87% [2.77%, 2.97%] | -23318.2 |
| 10 | 0.04 | 0 | 33.71% | 19.23% | 0.29% | 5.07% [4.93%, 5.20%] | -23167.8 |
| 10 | 0.04 | 0.5 | 33.71% | 19.23% | 0.59% | 6.00% [5.85%, 6.15%] | -22959.1 |
| 10 | 0.45 | 0 | 33.71% | 19.23% | 8.78% | 50.90% [50.59%, 51.20%] | -17278.1 |
| 10 | 0.45 | 0.5 | 33.71% | 19.23% | 8.80% | 48.98% [48.67%, 49.29%] | -17264.9 |
| 20 | 0 | 0 | 58.45% | 43.53% | 0.16% | 2.87% [2.77%, 2.97%] | -40403.5 |
| 20 | 0.04 | 0 | 58.45% | 43.53% | 0.66% | 5.07% [4.93%, 5.20%] | -40058.4 |
| 20 | 0.04 | 0.5 | 58.45% | 43.53% | 1.35% | 6.00% [5.85%, 6.15%] | -39575.2 |
| 20 | 0.45 | 0 | 58.45% | 43.53% | 19.82% | 50.90% [50.59%, 51.20%] | -26776.3 |
| 20 | 0.45 | 0.5 | 58.45% | 43.53% | 19.88% | 48.98% [48.67%, 49.29%] | -26731.9 |

A p-value displayed numerically as 0 in JSON denotes floating-point underflow: logP is retained. Risk ratios and paired asymptotic intervals are in JSON; null means a zero event count prevents this approximation. The two-sided test is exploratory across sensitivity cells; no multiplicity-adjusted claim is made.

The hybrid subset relationship follows from its extra gates. A small p-value therefore does not establish real security. The waiting-only control isolates some benefit due to delay. Neither control estimates Google or other commercial services. The non-receipt endpoint can fail the 10% criterion in adverse scenarios; no universal H1 acceptance is claimed. See sources-and-h1.md.
