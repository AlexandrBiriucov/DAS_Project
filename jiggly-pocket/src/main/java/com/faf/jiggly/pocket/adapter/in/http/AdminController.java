
package com.faf.jiggly.pocket.adapter.in.http; // Your web adapter package

import com.faf.jiggly.pocket.domain.usecase.AdminService;
import com.faf.jiggly.pocket.domain.usecase.AuditLog;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.model.SecurityEventPage;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.model.UserPage;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;



@RestController
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN') and hasAuthority('" + CurrentRoleFilter.TWO_FACTOR + "')")
public class AdminController {

    private final AdminService adminService;
    private final UserSessions userSessions;
    private final AuditTrail auditTrail;

    public AdminController(AdminService adminService, UserSessions userSessions, AuditTrail auditTrail) {
        this.adminService = adminService;
        this.userSessions = userSessions;
        this.auditTrail = auditTrail;
    }
    

    @GetMapping("/stats")
    public AdminService.Stats stats(){
        return adminService.stats();
    }


    /**
     * One page of the accounts whose email contains {@code search} (empty: all accounts), sorted by email.
     * The page size is fixed in AdminService. The upper limit is there because page * size must fit into an int,
     * otherwise the query fails with a 500.
     */
    @GetMapping("/users")
    public UserPage users(@RequestParam(defaultValue = "")
                          @Size(max = 254, message = "Search text is too long")
                          @Pattern(regexp = InputRules.NO_CONTROL_CHARS, message = "Search text must not contain control characters")
                          String search,

                          @RequestParam(defaultValue = "0")
                          @Min(value = 0, message = "Page must not be negative")
                          @Max(value = 1_000_000, message = "Page is too large")
                          int page) {
        return adminService.users(search, page);
    }

    /** Failed attempts and admin actions of all accounts, newest first. {@code kind}: FAILED or ADMIN, without it both. */
    @GetMapping("/events")
    public SecurityEventPage events(@RequestParam(required = false) AuditLog.AdminView kind,
                                    @RequestParam(defaultValue = "0")
                                    @Min(value = 0, message = "Page must not be negative")
                                    @Max(value = 1_000_000, message = "Page is too large")
                                    int page) {
        return adminService.securityEvents(Optional.ofNullable(kind), page);
    }

    @PostMapping("/users/{id}/lock")
    public ResponseEntity<?> lock(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable String id,
                                  HttpServletRequest request) {
        return setLocked(admin, id, true, request);
    }

    @PostMapping("/users/{id}/unlock")
    public ResponseEntity<?> unlock(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable String id,
                                    HttpServletRequest request) {
        return setLocked(admin, id, false, request);
    }

    /** 204 when done, 404 for an unknown or invalid id, 409 for an admin account. */
    private ResponseEntity<?> setLocked(AuthenticatedUser admin, String id, boolean locked, HttpServletRequest request) {
        UserId target;
        try {
            target = UserId.fromString(id);
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.NOT_FOUND, "Not found");
        }
        return switch (adminService.setLocked(admin.userId(), target, locked)) {
            case DONE -> {
                if (locked) {
                    // CurrentRoleFilter would refuse them anyway; deleted now, so that a login nobody used
                    // during the lock doesn't come back to life after unlocking
                    userSessions.endAll(target);
                }
                auditTrail.addByAdmin(locked ? AuditEventType.ACCOUNT_LOCKED : AuditEventType.ACCOUNT_UNLOCKED,
                        target, admin.userId(), request);
                yield ResponseEntity.noContent().build();
            }
            case NOT_FOUND -> error(HttpStatus.NOT_FOUND, "Not found");
            case IS_ADMIN -> error(HttpStatus.CONFLICT, "Admin accounts can't be locked or unlocked");
        };
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
