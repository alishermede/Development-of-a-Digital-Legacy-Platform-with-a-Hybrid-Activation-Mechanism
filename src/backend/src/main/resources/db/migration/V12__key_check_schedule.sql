-- DIP-42: the key check every 180 days (FR-CRY-10, FR-TRU-07). Real clock; one row per Telegram user, because one key
-- serves every owner.
alter table contact add column key_registered_at timestamptz;
-- The bot asked for a check, reminded the person once 7 days later, and told the owners 7 days after that. Each
-- belongs to the current period only while it is not older than key_check_asked_at.
alter table contact add column key_check_asked_at timestamptz;
alter table contact add column key_check_reminded_at timestamptz;
alter table contact add column key_check_missed_at timestamptz;
-- The last failed check, always written. key_check_notified_at is only the last one the owners were told of.
alter table contact add column key_check_failed_at timestamptz;
-- An owner is told about a missed check only if the person had accepted them before it was asked for. Null for a
-- person who accepted before this migration: then created_at counts.
alter table person add column accepted_at timestamptz;
