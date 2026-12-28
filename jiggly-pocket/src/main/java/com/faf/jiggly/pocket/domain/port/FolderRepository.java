package com.faf.jiggly.pocket.domain.port;

import com.faf.jiggly.pocket.domain.model.Folder;
import com.faf.jiggly.pocket.domain.model.UserId;

import java.util.List;
import java.util.UUID;

public interface FolderRepository {

    /** All folders of this owner, sorted by name. Empty list if they have none. */
    List<Folder> findByOwner(UserId owner);

    long countByOwner(UserId owner);

    /** Stores a new folder without a star. False if this owner already has one with this name ("Photos" = "photos"). */
    boolean create(UserId owner, UUID id, String name);

    enum RenameResult { DONE, NOT_FOUND, NAME_TAKEN }

    /** Changes only the name. NOT_FOUND: no such folder, or it belongs to somebody else. */
    RenameResult rename(UserId owner, UUID id, String name);

    /** Sets or removes the star. False if there is no such folder or it belongs to somebody else. */
    boolean setFavourite(UserId owner, UUID id, boolean favourite);

    /** Deletes the folder; its files stay and are in no folder afterwards. False like above. */
    boolean delete(UserId owner, UUID id);
}
