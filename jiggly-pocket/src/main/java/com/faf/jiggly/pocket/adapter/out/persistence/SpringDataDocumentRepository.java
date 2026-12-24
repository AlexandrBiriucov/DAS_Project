package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Spring Data writes the implementation at startup. {@code findById} and {@code saveAndFlush} come from
 * {@link JpaRepository}; all queries use bound parameters (no SQL is built from strings).
 * Package-private: only {@link DocumentRepositoryAdapter} uses it; the rest of the app goes through the port.
 */
interface SpringDataDocumentRepository extends JpaRepository<DocumentJpaEntity, UUID> {

    /**
     * Derived query: Spring Data reads the method name and runs
     * {@code select ... from documents where user_id = ? order by created_at desc, id desc}
     * with the owner id as a bound parameter. {@code id} only breaks ties between equal timestamps.
     */
    List<DocumentJpaEntity> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId);

    /** One row of {@link #countByUserIds}: a user and their number of files. */
    interface FileCount {
        UUID getUserId();

        long getFiles();
    }

    /** One query for all given users, instead of one per user (N+1). Parameterized JPQL, never concatenated. */
    @Query("select d.userId as userId, count(d) as files from DocumentJpaEntity d "
            + "where d.userId in :userIds group by d.userId")
    List<FileCount> countByUserIds(@Param("userIds") Collection<UUID> userIds);

    // long count();

}
