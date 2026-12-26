package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.model.SecurityEventPage;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.model.UserPage;
import com.faf.jiggly.pocket.domain.model.UserSummary;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;


@Service
public class AdminService {

    private static final Logger LOG = LoggerFactory.getLogger(AdminService.class);

    /** Fixed on the server: a client can never ask for the whole table at once. */
    private static final int PAGE_SIZE = 20;

    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;
    private final AuditLog auditLog;

    public AdminService(UserRepository userRepository, DocumentRepository documentRepository, AuditLog auditLog) {
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.auditLog = auditLog;
    }

    /** {@code failedLogins}: wrong passwords and 2FA codes in the last 24 hours. */
    public record Stats(long users, long locked, long withTwoFactor, long files, long failedLogins) {
    }

    public Stats stats() {
        return new Stats(userRepository.countUsers(), userRepository.countLocked(), userRepository.countTwoFactor(),
                documentRepository.numberOfFiles(), auditLog.failedLoginsLastDay());
    }

    public SecurityEventPage securityEvents(Optional<AuditLog.AdminView> view, int page) {
        return auditLog.securityEvents(view, page);
    }

    /** Emails are stored in lower case (UserService), so the search text must be too. */
    private static String normalize(String search) {
        return search.trim().toLowerCase(Locale.ROOT);
    }

    public UserPage users(String search, int page) {
        var found = userRepository.findPage(normalize(search), page, PAGE_SIZE);
        // one query for the files of all users on this page, not one per user
        var fileCounts = documentRepository.countByOwners(found.users().stream().map(UserSummary::id).toList());
        var users = found.users().stream()
                .map(user -> user.withFileCount(fileCounts.getOrDefault(user.id(), 0L)))
                .toList();
        return new UserPage(users, found.page(), found.totalPages(), found.totalUsers());
    }

    public enum LockResult { DONE, NOT_FOUND, IS_ADMIN }

    /**
     * Locks or unlocks an account. Admin accounts are refused (also the admin's own): otherwise there might be nobody
     * left who can unlock them. Locking a locked account is fine, the result is the same.
     */
    public LockResult setLocked(UserId admin, UserId target, boolean locked) {
        var user = userRepository.findById(target);
        if (user.isEmpty()) {
            return LockResult.NOT_FOUND;
        }
        if (user.get().role() == Role.ADMIN) {
            return LockResult.IS_ADMIN;
        }
        if (!userRepository.setLocked(target, locked)) {
            return LockResult.NOT_FOUND;   // deleted since the check above
        }
        LOG.info("User {} {} by admin {}", target.asString(), locked ? "locked" : "unlocked", admin.asString());
        return LockResult.DONE;
    }
}
