package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.ActivityPage;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.usecase.AuditLog;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/** "Recent activity": the user's own part of the audit log. */
@RestController
public class ActivityController {

    private final AuditLog auditLog;

    public ActivityController(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    /** {@code kind}: ACCOUNT or FILES, without it both. Whose events: always from the session, never from the request, so nobody can ask for somebody else's. */
    @GetMapping("/auth/activity")
    public ActivityPage activity(@AuthenticationPrincipal AuthenticatedUser user,
                                 @RequestParam(required = false) AuditEventType.Kind kind,
                                 @RequestParam(defaultValue = "0")
                                 @Min(value = 0, message = "Page must not be negative")
                                 @Max(value = 1_000_000, message = "Page is too large")
                                 int page) {
        return auditLog.activityOf(user.userId(), Optional.ofNullable(kind), page);
    }
}
