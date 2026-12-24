package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.ActivityPage;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.SecurityEventPage;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The diary of security-relevant actions. Events are kept for 90 days. */
@Service
public class AuditLog {

    private static final Logger LOG = LoggerFactory.getLogger(AuditLog.class);

    static final Duration KEPT_FOR = Duration.ofDays(90);

    private static final int PAGE_SIZE = 20;

    private static final Set<AuditEventType> FAILED_LOGINS =
            Set.of(AuditEventType.LOGIN_FAILED, AuditEventType.LOGIN_CODE_FAILED);

    /**
     * What an admin sees of other people: only failed or refused attempts and what admins did. When somebody normally
     * logs in or out is their own business. A new type stays hidden until it is added here.
     */
    static final Set<AuditEventType> SHOWN_TO_ADMINS = Set.of(
            AuditEventType.LOGIN_FAILED,
            AuditEventType.LOGIN_CODE_FAILED,
            AuditEventType.LOGIN_REFUSED_LOCKED,
            AuditEventType.PASSWORD_CHANGE_FAILED,
            AuditEventType.TWO_FACTOR_DISABLE_FAILED,
            AuditEventType.ACCOUNT_LOCKED,
            AuditEventType.ACCOUNT_UNLOCKED);

    private final AuditEventRepository repository;
    private final Clock clock;

    public AuditLog(AuditEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Called after the action has happened. If writing fails, the action still counts: it can't be undone, and an
     * error page for a changed password would only confuse. The gap is visible as an ERROR in the server log.
     */
    public void add(AuditEventType type, Optional<UserId> user, Optional<UserId> actor, String browser, String system) {
        var now = clock.instant();
        try {
            repository.add(new AuditEvent(type, user, actor, browser, system, now));
            repository.deleteOlderThan(now.minus(KEPT_FOR));
        } catch (RuntimeException e) {
            LOG.error("Audit event {} was not stored", type, e);
        }
    }

    /** One page of the user's own events, newest first. Page 0 is the first one. */
    public ActivityPage activityOf(UserId user, int page) {
        List<Activity> events = repository.findByUser(user, PAGE_SIZE, offsetOf(page));
        int total = repository.countByUser(user);
        return new ActivityPage(events, page, total, pagesFor(total));
    }

    /** One page of the security events of all accounts, for admins only. */
    public SecurityEventPage securityEvents(int page) {
        var events = repository.findByTypes(SHOWN_TO_ADMINS, PAGE_SIZE, offsetOf(page));
        int total = repository.countByTypes(SHOWN_TO_ADMINS, Instant.EPOCH);   // since 1970: all of them
        return new SecurityEventPage(events, page, total, pagesFor(total));
    }

    /** Wrong passwords and wrong 2FA codes of the last 24 hours, all accounts together. */
    public int failedLoginsLastDay() {
        return repository.countByTypes(FAILED_LOGINS, clock.instant().minus(Duration.ofDays(1)));
    }

    /** How many events to skip. Calculated as long: as int, a huge page number would overflow and become negative. */
    private static long offsetOf(int page) {
        return (long) page * PAGE_SIZE;
    }

    /** Rounded up: 20 events are 1 page, 21 are 2. */
    private static int pagesFor(int total) {
        return (total + PAGE_SIZE - 1) / PAGE_SIZE;
    }
}
