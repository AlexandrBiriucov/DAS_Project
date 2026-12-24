-- V4: logins between the password step and the 2FA code step (Phase Sessions, S.1a).
-- The wrong codes are counted here and not in the HTTP session: one atomic UPDATE counts correctly even when many
-- requests arrive at once, no matter where the sessions are stored.
-- Rows live for 5 minutes at most; expired ones are deleted when somebody starts a new 2FA login.

create table pending_logins (
    id         uuid        primary key,                                     -- random; the session holds only this id
    user_id    uuid        not null references users (id) on delete cascade,
    attempts   integer     not null default 0,                              -- codes tried so far
    expires_at timestamptz not null,
    constraint pending_logins_attempts_limit check (attempts between 0 and 5)
);

create index idx_pending_logins_expires_at on pending_logins (expires_at);
