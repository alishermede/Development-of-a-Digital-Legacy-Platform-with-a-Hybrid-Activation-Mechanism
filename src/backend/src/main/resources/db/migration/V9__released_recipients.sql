-- Review of #63: who may open a released capsule, and whether each of them was told (FR-NOT-06).

-- The recipients who had at least k shares of the capsule when it was released: only they see and open it.
create table released_recipient (
    capsule_id   uuid        not null references released_capsule (capsule_id) on delete cascade,
    person_id    uuid        not null references person (id) on delete cascade,
    notified_at  timestamptz,
    primary key (capsule_id, person_id)
);

-- The next attempt to tell recipients whose notice no channel accepted; null before the first one.
alter table released_capsule add column next_notice_at timestamptz;
