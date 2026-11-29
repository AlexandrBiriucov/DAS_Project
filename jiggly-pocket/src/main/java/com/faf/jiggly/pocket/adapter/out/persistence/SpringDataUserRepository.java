package com.faf.jiggly.pocket.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data writes the implementation of this interface at startup.
 * {@code findByEmail} is a derived query: Spring Data turns the method name into
 * {@code select ... from users where email = ?} with the email as a bound parameter (no SQL injection).
 * Package-private: only {@link UserRepositoryAdapter} uses it; the rest of the app goes through the port.
 */
interface SpringDataUserRepository extends JpaRepository<UserJpaEntity, UUID> {

    Optional<UserJpaEntity> findByEmail(String email);
}
