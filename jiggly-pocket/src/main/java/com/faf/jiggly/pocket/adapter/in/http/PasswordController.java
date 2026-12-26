package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.usecase.LoginThrottle;
import com.faf.jiggly.pocket.domain.usecase.PendingLoginService;
import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Changing the own password, for users and admins. */
@RestController
public class PasswordController {

    private final UserService userService;
    private final TwoFactorService twoFactorService;
    private final LoginThrottle loginThrottle;
    private final PendingLoginService pendingLoginService;
    private final UserSessions userSessions;
    private final AuditTrail auditTrail;

    public PasswordController(UserService userService, TwoFactorService twoFactorService, LoginThrottle loginThrottle,
                              PendingLoginService pendingLoginService, UserSessions userSessions,
                              AuditTrail auditTrail) {
        this.userService = userService;
        this.twoFactorService = twoFactorService;
        this.loginThrottle = loginThrottle;
        this.pendingLoginService = pendingLoginService;
        this.userSessions = userSessions;
        this.auditTrail = auditTrail;
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "Current password is required")
            @Size(max = 128, message = "Password must be at most 128 characters")
            String currentPassword,

            @NotNull(message = "New password is required")
            @Size(min = 8, max = 128, message = "New password must be 8 to 128 characters")
            String newPassword,

            // only needed (and only looked at) if the user has 2FA on
            @Pattern(regexp = "[0-9]{6}", message = "Code must be exactly 6 digits")
            String code) {}

    /**
     * 204: changed, every other login of this user is ended. The current password is needed although the user is
     * logged in: an open laptop must not be enough to take over the account. With 2FA on, a code is needed too: the
     * password alone must never be enough for an important change. Wrong one: 401, nothing changes.
     */
    @PostMapping("/auth/password")
    public ResponseEntity<Map<String, String>> change(@AuthenticationPrincipal AuthenticatedUser user,
                                                      @Valid @RequestBody ChangePasswordRequest request,
                                                      HttpServletRequest httpRequest) {
        var id = user.userId();
        var withCode = twoFactorService.isEnabled(id);
        // first everything that needs no secret: such a mistake is no guess, uses up no code and resets no counter
        try {
            userService.checkNewPassword(id, request.currentPassword(), request.newPassword());
        } catch (UserService.InvalidPasswordException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());   // our own fixed messages
        }
        if (withCode && request.code() == null) {
            return error(HttpStatus.BAD_REQUEST, "Code is required");
        }

        // the same counters as at the login: an open session is no way around the limit
        var email = userService.emailOf(id);
        var ip = httpRequest.getRemoteAddr();
        var wait = loginThrottle.tryAttempt(email, ip);
        if (wait.isEmpty() && withCode) {
            wait = loginThrottle.tryCode(id, ip);
        }
        if (wait.isPresent()) {
            return AuthController.tooManyAttempts(wait.get());
        }
        if (withCode && !twoFactorService.passwordAndCodeMatch(id, request.currentPassword(), request.code())) {
            auditTrail.add(AuditEventType.PASSWORD_CHANGE_FAILED, id, httpRequest);
            return error(HttpStatus.UNAUTHORIZED, "Current password or code is wrong");   // doesn't say which
        }
        if (!userService.changePassword(id, request.currentPassword(), request.newPassword())) {
            auditTrail.add(AuditEventType.PASSWORD_CHANGE_FAILED, id, httpRequest);
            return error(HttpStatus.UNAUTHORIZED, "Current password is wrong");
        }
        loginThrottle.passwordWasCorrect(email, ip);
        if (withCode) {
            loginThrottle.codeWasCorrect(id, ip);
        }
        pendingLoginService.cancelAll(id);   // somebody who typed the old password and is at the code step
        userSessions.endOthers(id, httpRequest);
        auditTrail.add(AuditEventType.PASSWORD_CHANGED, id, httpRequest);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
