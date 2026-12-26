-- V3: roles and account lock (Phase Roles).
-- Never edit V1 or V2 (already applied everywhere): new columns come in a new migration.
-- Existing users become normal users and are not locked: nobody gets admin rights by accident.

alter table users
    add column role   varchar(20) not null default 'USER',
    add column locked boolean     not null default false;      -- true: an admin locked the account

-- Safety net behind the Java checks: no other role can ever be stored.
alter table users
    add constraint users_role_known check (role in ('USER', 'ADMIN'));
