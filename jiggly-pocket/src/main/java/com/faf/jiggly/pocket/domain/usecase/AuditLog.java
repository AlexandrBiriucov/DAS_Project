package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.Activity;
import com.faf.jiggly.pocket.domain.model.ActivityPage;
import com.faf.jiggly.pocket.domain.model.AuditEvent;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.AuditEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** The diary of security-relevant actions. Events are kept for 90 days. */
@Service
public class AuditLog {

    private static final Logger LOG = LoggerFactory.getLogger(AuditLog.class);

    static final Duration KEPT_FOR = Duration.ofDays(90);

    private static final int PAGE_SIZE = 20;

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
        int offset = page * PAGE_SIZE;   // how many events to skip
        List<Activity> events = repository.findByUser(user, PAGE_SIZE, offset);
        int total = repository.countByUser(user);
        int totalPages = (total + PAGE_SIZE - 1) / PAGE_SIZE;   // rounded up: 20 events are 1 page, 21 are 2
        return new ActivityPage(events, page, total, totalPages);
    }
}
