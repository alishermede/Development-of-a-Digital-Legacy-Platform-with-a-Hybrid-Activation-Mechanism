# DIP-29: Device performance measurements, 9 December 2026

Responsible for measurement collection: Aibyn Samat. Crypto implementation: Alisher Medebaev.

## Outcome

Browser measurements were collected on three physical phones (including an iPhone) and one laptop. All three phones met the M11 time threshold with the current Argon2id default (64 MiB, 3 iterations). The laptop met the M10 time threshold in Chrome 158 (28 ms), the browser specified in section 9.2; a supplementary Firefox run also measured 28 ms. M10 performance evidence is recorded for this laptop. M11 Mini App measurements remain pending. These exports have `telegram: null`; they do not demonstrate Mini App performance or SecureStorage behavior.

## Method and provenance

The participant ran the published [HTTPS benchmark](https://alishermede.github.io/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/), first Argon2id and then the 10 MB capsule button, and supplied the JSON exports and device-settings screenshots. The benchmark performs one uncounted warm-up per test and ten measured iterations. Timing uses performance.now(); this is a single session per device, not ten independent device trials.

The four Argon2id candidates use 19 MiB/2, 32 MiB/2, 64 MiB/3 and 128 MiB/3 memory/iteration settings. The capsule test encrypts 10,000,000 bytes, splits the capsule key 2-of-3 and seals the shares. Input generation and recipient identity generation occur outside its measured operation; its result is not full file-upload or end-to-end activation latency.

[Normalized measurement data](device-measurements-2026-12-09.json) preserves every supplied rounded timing sample (250 total across five sessions on four devices), reported medians, timestamps and user agents. This is a transcription of participant exports, not a rerun. Reported medians were computed by the runner before integer rounding. Recalculating from rounded samples can differ slightly; reported medians are retained.

The successful [publication workflow 48314465482](https://github.com/alishermede/Development-of-a-Digital-Legacy-Platform-with-a-Hybrid-Activation-Mechanism/actions/runs/48314465482) corresponds to commit `502dfe599222428f2ca6e9c44c85fa6432d52c2e` (merged PR #33), created at 13:38 UTC before these sessions at 15:13-16:00 UTC. This is the associated deployment source from workflow history; exports themselves contain no build ID, so per-client bundle identity was not independently attested.

## Devices

| Device | System from settings | Processor | Physical RAM | Browser from export |
|---|---|---|---|---|
| POCO F6 | Android 16; HyperOS 3.0.303.0 | Snapdragon 8s Gen 3 | 12 GB | Chrome 158 |
| iPhone 15 Pro | iOS 27.2.1, as shown in supplied screenshot | Not recorded | Not recorded | Safari, Version/27.2 |
| Redmi 10C | Android 13; MIUI Global 14.0.9 | Snapdragon 680 | 4 GB | Chrome 156 |
| ASUS Vivobook K6602ZC | Windows 11 IoT Enterprise LTSC 24H2, build 26100.9974 | Intel Core i5-12500H | 16 GB | Firefox 161 and Chrome 158 (separate sessions) |

OS values are transcribed from settings screenshots, not inferred from reduced user agents. The iPhone export says iPhone OS 18_7 while the settings screenshot says 27.2.1; both sources are retained. Safari freezes the OS token starting with iOS 26, as documented in the [Safari 26 release notes](https://developer.apple.com/documentation/safari-release-notes/safari-26-release-notes); the user agent is therefore not an authoritative installed-OS report. The exact installed version here comes from the supplied settings screenshot. POCO reports deviceMemoryGb=8 despite 12 GB installed; browser-reported memory and physical RAM are separate values. Memory expansion is excluded from physical RAM. Screenshots with phone numbers, device IDs, serial numbers or IMEI are not published.

## Results

All values are reported medians in milliseconds; each cell represents ten measured iterations.

| Operation | POCO F6 | iPhone 15 Pro | Redmi 10C | ASUS Firefox | ASUS Chrome |
|---|---:|---:|---:|---:|---:|
| Argon2id 19 MiB / 2 iterations | 33 | 16 | 133 | 97 | 79 |
| Argon2id 32 MiB / 2 iterations | 59 | 28 | 217 | 167 | 139 |
| Argon2id 64 MiB / 3 iterations (current default) | 267 | 92 | 648 | 517 | 438 |
| Argon2id 128 MiB / 3 iterations | 553 | 193 | 1280 | 1068 | 891 |
| 10 MB encryption + split 2-of-3 + seal | 33 | 12 | 62 | 28 | 28 |

| Metric | Observed result | Threshold | Verification status |
|---|---|---|---|
| M11, browser portion, current default | 267 / 92 / 648 ms on three phones | Median <= 2000 ms | Time threshold met on tested browser/device combinations; Mini App portion pending |
| M10, Chrome 158 laptop run | 28 ms | Median <= 3000 ms | Time threshold met in the specified browser on the tested laptop |
| Supplementary Firefox 161 laptop run | 28 ms | Median <= 3000 ms | Additional browser observation |

The slowest measured phone default was 648 ms, below the 2000 ms target. Retain the existing 64 MiB / 3-iteration default for now; these observations do not alone justify increasing it for all users. The 128 MiB candidate also met the median threshold on this sample, but coverage does not establish behavior on all supported low-memory devices.

## Limitations and remaining checks

- No independent recording of thermal state, battery mode, charging state, background load or sustained performance. Instructions asked the participant to keep the page foreground and close other applications.
- No full-browser-version settings screenshots; browser versions come from supplied user agents.
- Three phones and one laptop are a convenience sample, not a representative population. The Redmi's long use is a participant observation, not a controlled aging experiment.
- No Mini App, SecureStorage, server activation, notification delivery, key rotation or attack resistance result follows from these timings.
- Complete Mini App device runs; attach exports and update this table. Implementation of all requirements and security testing remain separate acceptance gates.

Mini App follow-up must use the deployment after PR #38, which adds launch platform/version detection, known-answer self-check and a build commit. Record those exported fields. The historical browser exports are preserved unchanged; their missing build/selfCheck fields are not retroactively fabricated.
