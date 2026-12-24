package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Parameterized JPQL only. Package-private: only {@link PendingLoginRepositoryAdapter} uses it. */
interface SpringDataPendingLoginRepository extends JpaRepository<PendingLoginJpaEntity, UUID> {

    @Query("select p.userId from PendingLoginJpaEntity p "
            + "where p.id = :id and p.attempts < :max and p.expiresAt > :now")
    Optional<UUID> findUsableUserId(@Param("id") UUID id, @Param("max") int max, @Param("now") Instant now);

    /**
     * Check and count in one statement. Postgres locks the row for the UPDATE and checks the condition again when a
     * waiting request gets its turn, so parallel requests can't all see the same old number.
     */
    @Modifying
    @Transactional
    @Query("update PendingLoginJpaEntity p set p.attempts = p.attempts + 1 "
            + "where p.id = :id and p.attempts < :max and p.expiresAt > :now")
    int countAttempt(@Param("id") UUID id, @Param("max") int max, @Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("delete from PendingLoginJpaEntity p where p.id = :id")
    int deleteRow(@Param("id") UUID id);

    @Modifying
    @Transactional
    @Query("delete from PendingLoginJpaEntity p where p.expiresAt <= :now")
    void deleteExpired(@Param("now") Instant now);

    @Modifying
    @Transactional
    @Query("delete from PendingLoginJpaEntity p where p.userId = :userId")
    void deleteAllOf(@Param("userId") UUID userId);
}
