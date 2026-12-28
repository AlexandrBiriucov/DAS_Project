package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Folder;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.FolderRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** The user's folders. The caller always passes the logged-in user, never an id from the request. */
@Service
public class FolderService {

    /** Nobody needs more, and nobody can fill the database with folders. */
    static final int MAX_FOLDERS = 100;

    private static final String NAME_TAKEN = "You already have a folder with this name";

    private final FolderRepository folderRepository;

    public FolderService(FolderRepository folderRepository) {
        this.folderRepository = folderRepository;
    }

    public List<Folder> listFolders(UserId owner) {
        return folderRepository.findByOwner(owner);
    }

    /**
     * @return the id of the new folder
     * @throws RefusedException the name is taken, or there are too many folders
     */
    public UUID createFolder(UserId owner, String wantedName) {
        // Requests at the same moment could get a few more than the limit. That does no harm, it only stops a flood.
        if (folderRepository.countByOwner(owner) >= MAX_FOLDERS) {
            throw new RefusedException("You can have at most " + MAX_FOLDERS + " folders");
        }
        var id = UUID.randomUUID();
        // no "does the name exist?" before: only the database can decide that safely for requests at the same moment
        if (!folderRepository.create(owner, id, wantedName.strip())) {
            throw new RefusedException(NAME_TAKEN);
        }
        return id;
    }

    /**
     * Gives one of the owner's folders a new name. False: no such folder, or somebody else's.
     *
     * @throws RefusedException another folder of the owner has this name
     */
    public boolean renameFolder(UserId owner, UUID id, String wantedName) {
        return switch (folderRepository.rename(owner, id, wantedName.strip())) {
            case DONE -> true;
            case NOT_FOUND -> false;
            case NAME_TAKEN -> throw new RefusedException(NAME_TAKEN);
        };
    }

    /** Sets or removes the star of one of the owner's folders. False: no such folder, or somebody else's. */
    public boolean setFavourite(UserId owner, UUID id, boolean favourite) {
        return folderRepository.setFavourite(owner, id, favourite);
    }

    /** Deletes one of the owner's folders, never the files in it. False: no such folder, or somebody else's. */
    public boolean deleteFolder(UserId owner, UUID id) {
        return folderRepository.delete(owner, id);
    }

    /** Doesn't fit to the folders the user has. Fixed messages only, never the name. */
    public static class RefusedException extends RuntimeException {
        public RefusedException(String message) {
            super(message);
        }
    }
}
