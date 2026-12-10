-- V2: optional TOTP two-factor authentication (Phase 2FA).
-- Never edit V1 (already applied everywhere): new columns come in a new migration.
-- Existing users get totp_enabled = false and nulls everywhere else: 2FA is off for them.

alter table users
    add column totp_secret         varchar(255),                   -- active secret, AES-256-GCM encrypted, Base64; never plain text
    add column totp_enabled        boolean not null default false,
    add column totp_pending_secret varchar(255),                   -- secret from "setup", waiting for "confirm", encrypted, Base64
    add column totp_last_step      bigint;                         -- last accepted 30-second time step (replay protection)

-- Safety net behind the Java checks: 2FA can't be "on" without a secret, and a time step is never negative.
alter table users
    add constraint users_totp_enabled_needs_secret check (not totp_enabled or totp_secret is not null),
    add constraint users_totp_last_step_not_negative check (totp_last_step is null or totp_last_step >= 0);
