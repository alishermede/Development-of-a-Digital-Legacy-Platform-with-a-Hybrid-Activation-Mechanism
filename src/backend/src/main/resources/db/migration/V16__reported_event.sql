-- DIP-54: trusted persons can start the confirmations themselves (FR-ACT-17), without missed check-ins.
-- What asked the trusted persons in the current activation: the owner's silence or the report of one of them.
alter table activation_process add column started_by text check (started_by in ('SILENCE', 'REPORT'));
update activation_process set started_by = 'SILENCE'
 where state in ('AWAITING_CONFIRMATION', 'WAITING_PERIOD', 'RELEASED');

-- REPORT_EXPIRED: a report without any confirmation ends, and the check-ins go on.
alter table activation_process drop constraint activation_process_due_event_check;
alter table activation_process add constraint activation_process_due_event_check
    check (due_event in ('SEND_SCHEDULED', 'SEND_REPEATED', 'SEND_FINAL', 'FINAL_EXPIRED', 'REPORT_EXPIRED',
                         'WAITING_NOTICE', 'WAITING_END'));
