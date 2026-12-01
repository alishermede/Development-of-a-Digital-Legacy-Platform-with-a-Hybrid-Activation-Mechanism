# Phone benchmark procedure (DIP-29, M10/M11)

2 December 2026. The implementation in branch DIP-29-crypto-core contains `src/crypto-core/bench/`. Its results are not yet measured on the required phones. Do not use synthetic or desktop timing as a phone result.

## Available runner

From the repository checkout of DIP-29-crypto-core, with Node.js 22+:

```sh
cd src/crypto-core
npm ci
npm test
npm run typecheck
npm run build:bench
```

The static benchmark build can be served on an approved HTTPS staging host. The dev command `npm run bench` binds loopback only; a phone cannot reach a computer's 127.0.0.1. Plain LAN HTTP is also unsuitable for WebCrypto, which needs a secure context. Do not promise that a LAN IP alone solves this. Keep staging isolated from real accounts; the runner uses synthetic data. No staging host was published by preparing this protocol.

## Collection

At least three physical phones including an iPhone for M11, plus the laptop required by M10. Two Androids are presently available; record exact models when supplied. On each device record model, OS, browser/Telegram version, runner commit, thermal/power conditions and whether foreground execution remained uninterrupted. Close unrelated apps and allow cooldown. Do not compare throttled and fresh runs silently.

The existing runner performs a warm-up then ten timed runs, retaining all values and median. M11 compares Argon2id candidate parameter sets against 2 seconds; M10 measures encryption of 10 MiB plus 2-of-3 split/sealing against 3 seconds on the target laptop. Clarify MB versus MiB in the final performance specification and report actual bytes (10,485,760 in this runner). Retain parameters, library versions and scope; do not describe independent setup outside the timed region as included.

Copy reviewed result JSON to a local evidence folder. The current runner's `telegram` report includes the WebApp object rather than only the advertised platform/version; sanitize this field to platform/version only before sharing, and never export launch data or user identity. Do not assume clipboard copying succeeds; verify the saved output. Screenshots support the raw numbers; they do not replace them.

## Status

Android A: NOT RUN. Android B: NOT RUN. Third phone/iPhone: NOT ARRANGED. Laptop: NOT RUN in this round. Default Argon2 parameters must not be claimed calibrated until these results are reviewed. Ask Alisher to confirm the runner commit and staging URL before the phone sessions.

## Workstation smoke check, 2 December

The existing runner was exercised in Windows/Chrome on commit 780f9c9. Raw values: workstation-smoke.json. Displayed median: default Argon2id 64 MiB/3 iterations 445 ms; encryption/split/sealing 29 ms. Physical computer model, thermal conditions and foreground/background activity were not controlled, so these are functional smoke measurements, not target-laptop or phone qualification and not evidence that the three-phone requirement is met.
