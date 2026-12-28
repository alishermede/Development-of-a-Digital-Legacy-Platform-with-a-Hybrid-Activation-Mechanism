# ADR 0006. Due events in the process table, one periodic Quartz job in memory

- Status: Proposed
- Date: 17.12.2026
- Task: DIP-43

## Context

Section 5.4b chose Quartz with the JDBC JobStore in the application's PostgreSQL, so that jobs survive a restart and take part in the transactions of the activation. ADR 0003 then decided that business-time events (check-ins, escalation, waiting period, release) are not Quartz triggers, because Quartz fires by real time and the demo runs business time faster. Instead they are rows with a due time, and one periodic job processes the rows whose time has come.

With that, Quartz stores nothing but one static trigger. Everything that must survive a restart and change in one transaction with the state is in the activation's own table.

## Decision

1. The process of an owner has one timer at a time: `activation_process.due_event` and `due_at` (business time). It changes in the same transaction as the state and the history line.
2. One periodic Quartz job (`DueEventsJob`) runs every `dl.activation.tick` of real time, 1 second by default, so the demo at 1 day = 10 seconds stays on time. `/dev/clock/advance` runs the same processing in the calling thread. Since 29.12.2026 the job also stores the time of its last run and gives the time of an outage back to the open windows (section 13.4).
3. Quartz keeps its job in memory (`spring.quartz.job-store-type: memory`). After a restart the trigger is created again from the configuration; the events are rows and are not lost.
4. Each event is processed in its own transaction that first takes one PostgreSQL advisory lock (`pg_advisory_xact_lock`) and then picks the first due event in the order of the contract: due time, owner ID, event type. The job and `advance` can run at the same time, but only one of them processes an event at any moment, so the order is the same from run to run (ADR 0005, point 5).
5. An event that changed meanwhile (an answer, a cancellation) is skipped: the transaction reads the process again under the owner lock and compares the event and its time.

## Why not the JDBC JobStore

It would add 11 Quartz tables and Quartz's own locking for a trigger that never changes. It would not make the events safer: they already commit together with the state change, and a restart cannot lose or repeat one (the transaction either moved the timer or did not). The decision of section 5.4b keeps its point, one database transaction for a state change and its timer; only the place of the trigger changes.

## Checked

- `ActivationProcessTests.twoProcessorsAtOnceSendEveryCheckInOnce`: two callers process the due events of five owners at the same time; each check-in is sent once and the count of processed events is 5. This is check 3 of ADR 0005.
- `DueEventsJobTests`: with the scheduler on and a tick of 100 ms, the job processes an event whose time has come by itself.
- The other tests switch the scheduler off (`spring.quartz.auto-startup=false`) and process events themselves after moving the clock.

## Consequences

- Since 23.12.2026 a second job of the same kind, `PersonUpkeepJob`, runs every hour (`dl.persons.tick`) on the real clock: it deletes the data of unanswered invitations (FR-INV-08) and asks for the regular key checks (FR-CRY-10). It also keeps nothing in Quartz: what is due is read from the `person` and `contact` rows.
- A third job, `ShareRequestsJob`, runs every minute (`dl.activation.share-requests-tick`) and queues the messages about reported shares that were not sent yet (FR-CRY-15). What is due is read from `share_request`, `share_report` and `share_notice`. It also queues the owner's messages about confirmations that were not sent yet (FR-NOT-05), read from `confirmation` and `confirmation_notice`.
- Three jobs `OutboxJob`, one for each channel, run every 5 seconds (`dl.notifications.tick`) on the real clock and make the attempts of messages that are due (NFR-REL-02). What is due is read from `delivery`.
- Section 5.4b and the summary table 5.5 name Quartz with its job in memory and refer to this record.
- A clustered deployment would need one scheduler at a time; the advisory lock already keeps the processing single, so a second instance only adds idle ticks.
- A failed event is logged by its exception class only (NFR-SEC-07) and tried again at the next tick.
