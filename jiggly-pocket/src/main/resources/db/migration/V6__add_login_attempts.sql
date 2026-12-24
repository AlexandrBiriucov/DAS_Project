-- V6: counts login attempts to slow down password guessing (Phase Login protection, L.1).
-- The key is a keyed hash (HMAC) of the email and/or the sender's IP address: without the app's key nobody can read
-- from this table who tried to log in from where. Rows are deleted a day after the last attempt.

create table login_attempts (
    key           char(64)    primary key,          -- hex
    attempts      integer     not null,             -- since the last correct password
    blocked_until timestamptz,
    last_attempt  timestamptz not null
);

create index idx_login_attempts_last_attempt on login_attempts (last_attempt);
