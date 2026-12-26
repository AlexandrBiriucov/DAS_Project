package com.faf.jiggly.pocket.adapter.out.persistence;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.model.UserPage;
import com.faf.jiggly.pocket.domain.model.UserSummary;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.OptionalLong;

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

    @Override
    public Optional<User> findById(UserId id) {
        return jpa.findById(id.id()).map(UserRepositoryAdapter::toDomain);
    }

    @Override
    public boolean existsByRole(Role role) {
        return jpa.existsByRole(role);
    }

    /** Loads the row, changes the 2FA columns, writes it back (an UPDATE: a loaded entity is never "new"). */
    @Override
    public void updateTwoFactor(UserId id, TwoFactor twoFactor) {
        var entity = jpa.findById(id.id())
                .orElseThrow(() -> new IllegalStateException("User not found"));
        entity.updateTwoFactor(
                twoFactor.encryptedSecret().orElse(null),
                twoFactor.enabled(),
                twoFactor.encryptedPendingSecret().orElse(null),
                lastStepOf(twoFactor));
        jpa.saveAndFlush(entity);
    }

    @Override
    public boolean acceptTimeStepIfNewer(UserId id, long step) {
        return jpa.acceptTimeStepIfNewer(id.id(), step) == 1;
    }

    
    @Override
    public long countUsers(){
        return jpa.count();

    }
    
    @Override
    public long countTwoFactor(){
        return jpa.countByTotpEnabledTrue();
    }
    
    @Override
    public long countLocked(){
        long locked = jpa.countByLockedTrue();
        return locked;
    }

    /** Sorted by email (unique), so no user appears on two pages or on none. */
    @Override
    public UserPage findPage(String search, int page, int size) {
        var pageRequest = PageRequest.of(page, size, Sort.by("email"));
        var result = search.isEmpty()
                ? jpa.findAll(pageRequest)
                : jpa.findByEmailContaining(search, pageRequest);
        var users = result.getContent().stream()
                .map(UserRepositoryAdapter::toSummary)
                .toList();
        return new UserPage(users, page, result.getTotalPages(), result.getTotalElements());
    }

    @Override
    public boolean setLocked(UserId id, boolean locked) {
        return jpa.setLocked(id.id(), Role.USER, locked) == 1;
    }

    @Override
    public boolean changePasswordHash(UserId id, String oldHash, String newHash) {
        return jpa.changePasswordHash(id.id(), oldHash, newHash) == 1;
    }

    private static UserJpaEntity toEntity(User user) {
        var twoFactor = user.twoFactor();
        return UserJpaEntity.newUser(user.id().id(), user.email(), user.passwordHash(),
                twoFactor.encryptedSecret().orElse(null),
                twoFactor.enabled(),
                twoFactor.encryptedPendingSecret().orElse(null),
                lastStepOf(twoFactor),
                user.role(), user.locked());
    }

    private static UserSummary toSummary(UserJpaEntity entity) {
        return new UserSummary(entity.getId(), entity.getEmail(), entity.getRole(),
                entity.isLocked(), entity.isTotpEnabled(), entity.getCreatedAt(),
                0);   // files are in another table: AdminService fills in the number
    }

    private static Long lastStepOf(TwoFactor twoFactor) {
        return twoFactor.lastAcceptedStep().isPresent() ? twoFactor.lastAcceptedStep().getAsLong() : null;
    }

    private static User toDomain(UserJpaEntity entity) {
        return new User(UserId.of(entity.getId()), entity.getEmail(), entity.getPasswordHash(), twoFactorOf(entity),
                entity.getRole(), entity.isLocked());
    }

    /** Nullable columns become Optionals; a user from before V2 (all nulls, enabled false) is TwoFactor.off(). */
    private static TwoFactor twoFactorOf(UserJpaEntity entity) {
        var lastStep = entity.getTotpLastStep();
        return new TwoFactor(
                Optional.ofNullable(entity.getTotpSecret()),
                entity.isTotpEnabled(),
                Optional.ofNullable(entity.getTotpPendingSecret()),
                lastStep == null ? OptionalLong.empty() : OptionalLong.of(lastStep));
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
