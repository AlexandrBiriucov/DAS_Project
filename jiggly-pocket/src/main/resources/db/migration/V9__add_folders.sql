-- V9: folders (Phase Folders). One level only: no folders inside folders. A file is in one folder or in none.
-- Existing files are in no folder. A folder is only a note in the database, the encrypted files on the disk don't move.

create table folders (
    id         uuid         primary key,
    user_id    uuid         not null references users (id) on delete cascade,
    name       varchar(100) not null,
    favourite  boolean      not null default false,
    created_at timestamptz  not null default now(),
    constraint folders_id_owner_unique unique (id, user_id)      -- needed by the foreign key below
);

-- The same user can't have a name twice, "Photos" = "photos". Also the index for "all folders of this user".
create unique index folders_owner_name_unique on folders (user_id, lower(name));

alter table documents
    add column folder_id uuid,
    -- Folder AND owner must match: the database refuses to put a file into somebody else's folder, even if the Java
    -- code forgot to check. Deleting a folder only empties folder_id (not user_id), the files stay.
    add constraint documents_folder_of_same_owner foreign key (folder_id, user_id)
        references folders (id, user_id) on delete set null (folder_id);

create index idx_documents_folder_id on documents (folder_id);
