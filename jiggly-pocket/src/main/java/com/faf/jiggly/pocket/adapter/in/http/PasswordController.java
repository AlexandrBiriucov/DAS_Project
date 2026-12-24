package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.PendingLoginService;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
    private final PendingLoginService pendingLoginService;
    private final UserSessions userSessions;

    public PasswordController(UserService userService, PendingLoginService pendingLoginService, UserSessions userSessions) {
        this.userService = userService;
        this.pendingLoginService = pendingLoginService;
        this.userSessions = userSessions;
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "Current password is required")
            @Size(max = 128, message = "Password must be at most 128 characters")
            String currentPassword,

            @NotNull(message = "New password is required")
            @Size(min = 8, max = 128, message = "New password must be 8 to 128 characters")
            String newPassword) {}

    /**
     * 204: changed, every other login of this user is ended. The current password is needed although the user is
     * logged in: an open laptop must not be enough to take over the account. Wrong one: 401, nothing changes.
     */
    @PostMapping("/auth/password")
    public ResponseEntity<Map<String, String>> change(@AuthenticationPrincipal AuthenticatedUser user,
                                                      @Valid @RequestBody ChangePasswordRequest request,
                                                      HttpServletRequest httpRequest) {
        try {
            if (!userService.changePassword(user.userId(), request.currentPassword(), request.newPassword())) {
                return error(HttpStatus.UNAUTHORIZED, "Current password is wrong");
            }
        } catch (UserService.InvalidPasswordException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());   // our own fixed messages
        }
        pendingLoginService.cancelAll(user.userId());   // somebody who typed the old password and is at the code step
        userSessions.endOthers(user.userId(), httpRequest);
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
