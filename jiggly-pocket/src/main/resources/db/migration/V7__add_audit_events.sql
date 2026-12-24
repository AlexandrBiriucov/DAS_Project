-- V7: the audit log (Phase Login protection, L.3): who did what and when, for security-relevant actions.
-- Only ids and fixed names: no email, no IP address, no file name. The app only adds rows and deletes those older than
-- 90 days, it never changes one.

create table audit_events (
    id         bigint      generated always as identity primary key,
    type       varchar(40) not null,                                     -- name of the enum AuditEventType
    user_id    uuid        references users (id) on delete set null,     -- the account it is about; null: unknown email
    actor_id   uuid        references users (id) on delete set null,     -- only if somebody else did it (an admin)
    browser    varchar(20) not null,                                     -- see Device: fixed names, only a guess
    system     varchar(20) not null,
    created_at timestamptz not null
);

create index idx_audit_events_user on audit_events (user_id, id desc);
create index idx_audit_events_created_at on audit_events (created_at);
