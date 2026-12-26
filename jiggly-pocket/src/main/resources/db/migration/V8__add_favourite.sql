-- V8: favourites (Phase Rename + favourites): files the owner has marked with a star.
-- A file has exactly one owner, so one column is enough. Existing files start without a star.

alter table documents
    add column favourite boolean not null default false;
