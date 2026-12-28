# DIP-32: proposed H1 and parameter provenance

2 December 2026. Status: proposed by the team on 2 December and approved by the supervisor (recorded 28 December 2026), after the exploratory results. The generated `h1-summary.md` keeps the wording of its run. No confirmatory hypothesis acceptance is reported.

## Proposed protocol

At the default interval of 30 days, n=3, k=2 and waiting=7 days, the hybrid has fewer living-owner false releases than a timer-only control using the same delivered-check schedule. Additionally, the upper endpoint of the two-sided 95% Wilson interval for deceased-owner non-receipt within the observation horizon must be <=10%. Use paired absolute risk reduction (baseline minus hybrid) with a 95% interval as the main false-release endpoint, requiring a lower bound >0. Because the model enforces the subset relation, the paired discordance is Bernoulli and its Wilson interval describes this reduction. Retain the paired risk ratio and exact two-sided McNemar as supplementary outputs only, not an H1 acceptance rule. Both endpoints are necessary. Proposed primary: absence median=10 days, q=0, rho=0, availability=.9, mistake probability=.04, responseModel=tail5, n=3/k=2/interval=30/waiting=7/horizon=180. This choice is being recorded after exploratory results, not retrospectively presented as pre-registered. Approval and effect-size thresholds for any later confirmatory run must precede that run. All other cells are sensitivity analyses. The current grid is exploratory and not pre-registered.

`h1.cjs` uses 100,000 paired worlds, assumed absence medians 5/10/20 days, q=0/.04/.45, rho=0/.5, availability=.9, p=.04 and an assumed response shape with 88% of draws in 0-2 days and the remaining draws in 2-5 days. This shape is a sensitivity approximation, not a fitted distribution. A second control adds the same seven-day wait without a trustee gate. It separates delay from quorum effects. The report includes a separate paired absolute reduction and 95% Wilson interval against this waiting-only control for every sensitivity cell, in addition to the timer-only comparison. Neither control represents a commercial product.

The 180-day horizon is a modelling approximation. Kazakhstan's Civil Code specifies six calendar months for acceptance of inheritance in Article 1072-2, not Article 1072 alone. Calendar months must not be equated to a fixed 180 days in a legal workflow. Digital access is also not legal acceptance of property. Official text: https://law.gov.kz/api/documents/31400/rus/download/pdf (Article 1072-2). No legal compliance is established by this horizon.

## CHI 2009 interpretation

Primary source: Schechter, Egelman, Reeder, *It's Not What You Know, But Who You Know*, https://robreeder.com/pubs/whoYouKnow_CHI09.pdf, sections Experiment 1 and Experiments 2/3 (pp. 5, 7, 9 of PDF).

The reported 17/19 recovery outcome is account-level and conditional on attempting contact. It is not a per-trustee availability estimate. Email-code disclosure was 4/89; phone attacks obtained usable material in 19/42 calls. These are attack-specific results, not spontaneous event-confirmation mistakes or persistent trustee compromise rates. Recovery completion times are also account-level. The paper warns that responses sharing an account are dependent. Consequently .9 availability, .04 innocent error, .04/.45 persistent compromise and individual response times are explicit transferred assumptions, not measured platform parameters. The study's recovery percentages cannot validate the platform's 10% non-receipt target.

## Kazakhstan hospital-duration search

Checked the official BNS healthcare page and its dynamic tables on 2 December 2026:
https://stat.gov.kz/ru/industries/social-statistics/stat-medicine/
https://stat.gov.kz/ru/industries/social-statistics/stat-medicine/dynamic-tables/

No national hospital-stay mean or median was verified in the inspected tables. The Ministry of Health catalogue is https://www.gov.kz/org/dsm/activities/44493?lang=ru; the linked 2025 collection did not yield an accessible document during this check. We therefore retain 10 days as an assumption and show 5/20-day sensitivity, not a fabricated statistic. A hospital-stay arithmetic mean would not directly calibrate a lognormal median, and hospitalisation does not imply inability to answer a check-in. Any later proxy requires year, population, mean/median definition and the transformation assumption.

## Reproduce and limitations

Run `node --test tests/simulation/dip32/model.test.cjs tests/simulation/dip32/h1.test.cjs`, then `node tests/simulation/dip32/h1.cjs`. Source hashes are embedded. The reported risk ratio is hybrid/baseline with a paired asymptotic log interval; zero cells give null rather than an invented finite interval. The absolute-reduction interval is the primary summary; McNemar log-p is retained to distinguish numeric underflow from a literally zero probability. Wilson intervals quantify simulation sampling only. Model gates enforce the subset relation; tests do not prove backend/crypto safety. All adverse cells remain in the report.
