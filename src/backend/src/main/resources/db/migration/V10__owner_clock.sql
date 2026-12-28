-- How far each owner moved their own process with the owner's clock (demo profile only, contract v0.9.0). The move
-- itself shifts the business times of the process back; this row only keeps the total for the tester to see.
create table owner_clock (
    owner_id     uuid   primary key references owner (id) on delete cascade,
    moved_micros bigint not null check (moved_micros >= 0)
);
