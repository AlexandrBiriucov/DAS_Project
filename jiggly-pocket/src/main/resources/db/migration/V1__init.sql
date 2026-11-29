-- V1: initial schema. Flyway runs this once and records it in flyway_schema_history.
-- Never edit this file after it has been applied: add V2__..., V3__... instead.
-- Column limits match the input validation (email 254, description 500).

create table users (
    id            uuid         primary key,
    email         varchar(254) not null unique,
    password_hash varchar(100) not null,          -- BCrypt hash (60 chars), never the password
    created_at    timestamptz  not null default now()
);

create table documents (
    id          uuid         primary key,
    user_id     uuid         not null references users (id) on delete cascade,
    title       varchar(255) not null,
    path        varchar(64)  not null unique,     -- random UUID name of the encrypted file on disk
    description varchar(500),
    created_at  timestamptz  not null default now()
);

-- "list my files" and the owner check look documents up by user_id
create index idx_documents_user_id on documents (user_id);
