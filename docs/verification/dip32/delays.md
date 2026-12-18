# DIP-48: release delays under explicit assumptions

Collected computational results: seed 20261211, 5000 shared worlds per configuration, 432 configurations. No physical death, notification or backend experiment is represented.

## Method

Time begins at the assumed death event. Next delivered check-in is uniform over the selected interval. Escalation takes 3 days, followed by the final 1-hour response window. Available honest trustees confirm with the configured response distribution; compromised trustees withhold. After the kth confirmation come the waiting period and per-capsule delay. All channels are assumed delivered: provider outages are not simulated in this experiment.

`T = next check + 3 days + 1 hour + kth response + waiting + capsule delay`.

The per-capsule delay begins at the end of the waiting period in this proposed model; confirm this anchor with the backend before using the fixtures as acceptance tests. The existing model supplies the quorum timing; this extension adds capsule delay without changing old false-release or H1 results.

Report quantiles and maximum ONLY among deliveries within the 180-day horizon. A missing quorum is not assigned a finite delay and is not silently dropped from the non-receipt denominator. Finite deliveries after the horizon are counted separately. Maximum is a sample maximum, not a worst-case guarantee. Wilson intervals describe Monte Carlo sampling under assumptions only.

## Reference policy: n=3, k=2, interval=30 days, waiting=7 days

| Assumption set | Capsule delay, days | Median | p90 | p95 | Sample max | No receipt by 180d | No quorum | Finite beyond horizon |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| perfect | 0 | 25.99 | 37.95 | 39.48 | 41.90 | 0.00% | 0 | 0 |
| perfect | 30 | 55.99 | 67.95 | 69.48 | 71.90 | 0.00% | 0 | 0 |
| perfect | 180 | not observed | not observed | not observed | not observed | 100.00% | 0 | 5000 |
| available-uniform | 0 | 26.06 | 38.01 | 39.56 | 41.96 | 2.74% | 137 | 0 |
| available-uniform | 30 | 56.06 | 68.01 | 69.56 | 71.96 | 2.74% | 137 | 0 |
| available-uniform | 180 | not observed | not observed | not observed | not observed | 100.00% | 137 | 4863 |
| available-tail | 0 | 26.29 | 38.21 | 39.78 | 44.67 | 2.74% | 137 | 0 |
| available-tail | 30 | 56.29 | 68.21 | 69.78 | 74.67 | 2.74% | 137 | 0 |
| available-tail | 180 | not observed | not observed | not observed | not observed | 100.00% | 137 | 4863 |
| withholding-tail | 0 | 26.32 | 38.26 | 39.88 | 44.67 | 9.64% | 482 | 0 |
| withholding-tail | 30 | 56.32 | 68.26 | 69.88 | 74.67 | 9.64% | 482 | 0 |
| withholding-tail | 180 | not observed | not observed | not observed | not observed | 100.00% | 482 | 4518 |

## Full sensitivity grid

[CSV](delays-results.csv) and [JSON](delays-results.json) include all interval, threshold, waiting, capsule-delay and response-distribution combinations. The phase and trustee draws are shared across policies; repeated rows are not independent participants.

Scenarios are hypothetical: perfect availability, availability=.9 with uniform 0-2 day responses, availability=.9 with an assumed 88% 0-2 day / 12% 2-5 day tail, and availability=.9 with 10% independent compromise/withholding. None is a measured human-response distribution.

## Interpretation

A longer interval adds uncertainty before the next check. Waiting and capsule delay add deterministic latency; the quorum adds delay and may prevent delivery when too few honest trustees remain. Increasing a delay can reduce observed conditional quantiles by censoring slow deliveries: always compare non-receipt alongside the conditional percentiles. A 180-day capsule delay alone leaves no delivery inside a 180-day horizon once detection and waiting are added.

This analysis measures delay/availability, not a proof of confidentiality or false-activation resistance. Formal S1-S4 definitions belong to DIP-30. Backend equality, real provider timings, Telegram/SecureStorage and cross-device end-to-end results remain pending.

## Reproduce

```sh
node --test tests/simulation/dip32/delays.test.cjs
node tests/simulation/dip32/delays.cjs
```

Node.js 22+. No packages or network are needed. Source hashes accompany results. Existing scripts and their outputs are unchanged.
