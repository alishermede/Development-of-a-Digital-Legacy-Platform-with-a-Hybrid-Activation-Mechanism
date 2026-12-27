-- Runs at the end of every restore, in the transaction of the restored rows (restore.sh).
-- Answers and cancellations made after the backup are lost, so no old deadline may act on its own:
--  * every waiting period is paused and its notice is due at once. The first notice that a channel takes starts the
--    full waiting period again, and until then nothing is released (FR-NOT-14);
--  * an unanswered final check-in is sent again at the owner's next check-in time, before any trusted person is asked.
-- The fixed old time counts as late for every clock (LateEvents). Tests: ConfirmationReleaseTests, "afterARestore...".
update activation_process
   set waiting_paused = true, due_event = 'WAITING_NOTICE', due_at = timestamptz '2000-01-01 00:00:00Z'
 where state = 'WAITING_PERIOD';
update activation_process
   set due_at = timestamptz '2000-01-01 00:00:00Z'
 where due_event = 'FINAL_EXPIRED';
