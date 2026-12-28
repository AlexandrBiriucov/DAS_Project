package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Folder;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.FolderRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** The Postgres implementation of the domain port {@link FolderRepository}, the only bean of this type. */
@Component
public class FolderRepositoryAdapter implements FolderRepository {

    /** Name of the unique index on (user_id, lower(name)) in V9__add_folders.sql. */
    static final String UNIQUE_NAME_INDEX = "folders_owner_name_unique";

    private final SpringDataFolderRepository jpa;

    public FolderRepositoryAdapter(SpringDataFolderRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public List<Folder> findByOwner(UserId owner) {
        return jpa.findByOwner(owner.id()).stream()
                .map(entity -> new Folder(entity.getId(), entity.getName(), entity.isFavourite(), entity.getCreatedAt()))
                .toList();
    }

    @Override
    public long countByOwner(UserId owner) {
        return jpa.countByUserId(owner.id());
    }

    @Override
    public boolean create(UserId owner, UUID id, String name) {
        try {
            jpa.saveAndFlush(FolderJpaEntity.newFolder(id, owner.id(), name));   // flush: a taken name is noticed here
            return true;
        } catch (DataIntegrityViolationException e) {
            if (isNameTaken(e)) {
                return false;
            }
            throw e;   // anything else is a real problem
        }
    }

    @Override
    public RenameResult rename(UserId owner, UUID id, String name) {
        try {
            return jpa.rename(id, owner.id(), name) == 1 ? RenameResult.DONE : RenameResult.NOT_FOUND;
        } catch (DataIntegrityViolationException e) {
            if (isNameTaken(e)) {
                return RenameResult.NAME_TAKEN;
            }
            throw e;   // anything else is a real problem
        } catch (PessimisticLockingFailureException e) {
            // two folders swap their names at the same moment: each waits for the other's name, Postgres stops one
            return RenameResult.NAME_TAKEN;
        }
    }

    @Override
    public boolean setFavourite(UserId owner, UUID id, boolean favourite) {
        return jpa.setFavourite(id, owner.id(), favourite) == 1;
    }

    @Override
    public boolean delete(UserId owner, UUID id) {
        return jpa.delete(id, owner.id()) == 1;
    }

    private static boolean isNameTaken(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException violation
                && UNIQUE_NAME_INDEX.equalsIgnoreCase(violation.getConstraintName());
    }
}
