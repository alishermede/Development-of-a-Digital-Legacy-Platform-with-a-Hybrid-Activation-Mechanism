-- The last moment at which the activation job was seen running (section 13.4). One row. The real time shows whether the
-- server was down; the business time shows by how much the open windows are extended.
create table job_heartbeat (
    id           boolean     primary key default true check (id),
    real_at      timestamptz not null,
    business_at  timestamptz not null
);
