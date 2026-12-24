package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.usecase.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** What the controllers use to write into the {@link AuditLog}: adds browser and system of the request. */
@Component
public class AuditTrail {

    private final AuditLog auditLog;

    public AuditTrail(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    /** Something the user did themself (or somebody pretending to be them). */
    void add(AuditEventType type, UserId user, HttpServletRequest request) {
        add(type, Optional.of(user), Optional.empty(), request);
    }

    /** {@code user} is empty for an unknown email. The email itself is never stored. */
    void addFailedLogin(Optional<UserId> user, HttpServletRequest request) {
        add(AuditEventType.LOGIN_FAILED, user, Optional.empty(), request);
    }

    void addByAdmin(AuditEventType type, UserId user, UserId admin, HttpServletRequest request) {
        add(type, Optional.of(user), Optional.of(admin), request);
    }

    private void add(AuditEventType type, Optional<UserId> user, Optional<UserId> actor, HttpServletRequest request) {
        var device = Device.from(request.getHeader("User-Agent"));
        auditLog.add(type, user, actor, device.browser(), device.system());
    }
}
