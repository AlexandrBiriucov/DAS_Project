package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * The Postgres implementation of the domain port {@link UserRepository}.
 * Converts between the domain {@link User} and the JPA {@link UserJpaEntity}, so the domain
 * never sees JPA. This is the only {@code UserRepository} bean.
 */
@Component
public class UserRepositoryAdapter implements UserRepository {

    /** Name Postgres gave the {@code email ... unique} constraint from V1__init.sql. */
    static final String UNIQUE_EMAIL_CONSTRAINT = "users_email_key";

    private final SpringDataUserRepository jpa;

    public UserRepositoryAdapter(SpringDataUserRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public User save(User user) {
        try {
            // flush now, so a constraint violation is raised here and not later at some commit
            return toDomain(jpa.saveAndFlush(toEntity(user)));
        } catch (DataIntegrityViolationException e) {
            if (isUniqueEmailViolation(e)) {
                // Two registrations raced past UserService's "email exists?" check: the database
                // constraint caught the second one. Same exception (and so same 409) as the check.
                throw new IllegalStateException("Email already registered");
            }
            throw e;
        }
    }

    /** The email is already normalized (trimmed, lowercase) by UserService. */
    @Override
    public Optional<User> findByEmail(String email) {
        return jpa.findByEmail(email).map(UserRepositoryAdapter::toDomain);
    }

    private static UserJpaEntity toEntity(User user) {
        return UserJpaEntity.newUser(user.id().id(), user.email(), user.passwordHash());
    }

    private static User toDomain(UserJpaEntity entity) {
        return new User(UserId.of(entity.getId()), entity.getEmail(), entity.getPasswordHash());
    }

    private static boolean isUniqueEmailViolation(DataIntegrityViolationException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return UNIQUE_EMAIL_CONSTRAINT.equalsIgnoreCase(violation.getConstraintName());
            }
        }
        return false;
    }
}
