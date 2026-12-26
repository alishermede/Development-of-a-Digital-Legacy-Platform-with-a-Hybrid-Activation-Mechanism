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
-- Check-ins and waiting notices that were still to be sent are dropped before a worker starts: the owner may have
-- answered or cancelled since, and an old final check-in would open its answer window at once. The process sends new
-- ones at their time. The link of an old check-in still answers, because its token stays. All other messages are kept:
-- each is checked again before it is sent. A backup from before V15 has no such tables.
do $$
begin
  if to_regclass('delivery') is not null then
    update delivery_attempt set status = 'UNKNOWN'
     where status = 'STARTED'
       and delivery_id in (select id from delivery
                            where status = 'PENDING' and kind in ('CHECK_IN', 'WAITING_NOTICE'));
    update delivery set status = 'DROPPED', next_attempt_at = null, sending = false, payload = null
     where status = 'PENDING' and kind in ('CHECK_IN', 'WAITING_NOTICE');
  end if;
end $$;
