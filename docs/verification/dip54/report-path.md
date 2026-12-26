# DIP-54: the activation starts from the trusted persons' confirmation

26.12.2026. The rule of the activation changed. Before, the trusted persons were asked only after three unanswered check-ins, so silence, the confirmations and the waiting period all had to happen one after another. Now a trusted person who knows that something happened to the owner reports it at once (FR-ACT-17), and *k* confirmations start the waiting period whether or not a check-in was missed.

## The rule

1. **Two ways to the question.** The trusted persons are asked when the final check-in stays unanswered (`startedBy: SILENCE`) or when one of them reports the event in the Mini App (`startedBy: REPORT`).
2. **One way to the release.** From there nothing differs: *k* counted confirmations start the waiting period, the owner is notified and can cancel, and only its end releases the capsules. Silence alone never releases anything, and neither does a report alone.
3. **The report is not a confirmation.** The person who reported confirms like the others, with a signature and their share sealed to the recipients.
4. **Who can report.** Only an accepted trusted person whose confirmation would count (a VERIFIED key and a current share of every capsule), while the process is ACTIVE or CHECK-IN PENDING, and not between a cancellation and the new capsule keys (FR-CRY-18). At most 5 reports an hour per Telegram user.
5. **The owner is told at once** on every channel, with the way to cancel.
6. **A report that nobody confirms ends after 24 hours**, also when all confirmations were withdrawn. The process returns to ACTIVE and the check-ins go on, so one person cannot hold the process. If the server was down at that moment, the 24 hours start again.

## What was checked

| Check | Where | Result |
|---|---|---|
| Backend: the report without missed check-ins, the *k*-th confirmation, the release, the refusals, the end after 24 hours, the withdrawal, the cancellation | `ConfirmationReleaseTests`, 7 new tests; `ConfirmationTextsTests`, 2 new tests | Passed in CI |
| Mini App: the button, its explanation, the change to the confirmation, the refusal | `mini-pages.test.tsx`, `activation-view.test.ts` | Passed |
| Formal model: S1–S5 with the new actions, three new broken variants | [DIP-30 report](../dip30/tla-activation.md) | All 123 checks give the expected result |
| False releases and time to the release | [`report-path.cjs`](../../../tests/simulation/dip54/report-path.cjs), [results](results.md) | Below |

Not checked: the message texts with a native speaker of Kazakh, the new screen with real users (the usability test of section 9.5 used the earlier prototype), and the button on a physical phone.

## What the model of the rule shows

The model compares three rules on the same 100,000 synthetic owners per row: a timer, the question only after silence (the earlier rule), and the rule with the report. It is a design model: independent persons, invented probabilities, no channels, no backend code. The *false release* cells assume that the owner is unreachable for the whole absence and cancels on the return.

**Gain.** With default settings, if each trusted person learns of the death after a median of 3 days, the data is released after a median of 10 days instead of 40.

**Price.** With a 14-day absence the earlier rule released nothing, because 10 days of silence and 7 days of waiting are longer than 14. Now *k* mistaken persons are enough: 0.16% of the owners with *p* = 0.05 and 2.80% with *p* = 0.2. For absences of 30 and 60 days the two rules give the same share. The timer releases the data of every owner after 10 days of silence. With a 9-day absence the timer releases nothing, while the new rule releases up to 0.59%: so the statement "the platform never does worse than the timer" holds only for the way through silence.

**What limits the price.** *k* different persons must be wrong, the owner is told on every channel, and the whole waiting period must pass without a cancellation. An owner who expects to be unreachable for long should choose a longer waiting period.

## Security

- **T-12 is more likely.** *k* persons who collude no longer need the owner to miss check-ins. The server still hands out sealed shares only in AWAITING CONFIRMATION, but the persons can bring the process there themselves. The owner's notices, the waiting period and the new keys after a cancellation remain (section 14, RR-6).
- **T-33 is new.** One person can make false reports and force the owner to cancel or wait for a day. If nobody ever confirms in time, reports repeated every day also hold up the check-ins; one confirmation in time ends this. The limits are the rules 4 to 6 above; the owner can also remove the person.
