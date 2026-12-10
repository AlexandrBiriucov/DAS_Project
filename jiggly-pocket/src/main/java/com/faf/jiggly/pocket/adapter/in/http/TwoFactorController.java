package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 2FA endpoints. setup and confirm need a logged-in session (SecurityConfig: deny by default); verify is public
 * but needs the pending marker from the password step. All are POST, so all need a CSRF token.
 * The user always comes from the session, never from the request body.
 */
@RestController
@RequestMapping("/auth/2fa")
public class TwoFactorController {

    private final TwoFactorService twoFactorService;
    private final SessionLogin sessionLogin;

    public TwoFactorController(TwoFactorService twoFactorService, SessionLogin sessionLogin) {
        this.twoFactorService = twoFactorService;
        this.sessionLogin = sessionLogin;
    }

    /** Exactly 6 ASCII digits; anything else (letters, spaces, NUL, other digits) is a 400 before any check. */
    public record CodeRequest(
            @NotNull(message = "Code is required")
            @Pattern(regexp = "[0-9]{6}", message = "Code must be exactly 6 digits")
            String code) {}

    /**
     * Second step of a 2FA login. Public (the user is not logged in yet) but needs the pending marker that
     * POST /auth/login put into this session after a correct password, and a CSRF token.
     * Correct code: full login exactly like a normal one (new session id, new CSRF token) and 200 {"id": ...}.
     * Wrong code: 401, still not logged in. No marker (password step skipped): 401.
     */
    @PostMapping("/verify")
    public ResponseEntity<Map<String, String>> verify(@Valid @RequestBody CodeRequest request,
                                                      HttpServletRequest httpRequest,
                                                      HttpServletResponse httpResponse) {
        var pending = sessionLogin.pendingTwoFactor(httpRequest);
        if (pending.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Log in first"));
        }
        var userId = pending.get().userId();
        if (!twoFactorService.verifyLogin(UserId.fromString(userId), request.code())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid code"));
        }
        sessionLogin.logIn(userId, httpRequest, httpResponse);   // the pending session (and marker) is thrown away
        return ResponseEntity.ok(Map.of("id", userId));
    }

    /** 200 {"otpauthUrl": "...", "secret": "..."}: the only response that ever contains the secret. */
    @PostMapping("/setup")
    public Map<String, String> setup(@AuthenticationPrincipal AuthenticatedUser user) {
        var setup = twoFactorService.setup(user.userId());
        return Map.of("otpauthUrl", setup.otpauthUrl(), "secret", setup.secret());
    }

    /** 204: 2FA is on. Wrong code or nothing pending: 400 (GlobalExceptionHandler). */
    @PostMapping("/confirm")
    public ResponseEntity<Void> confirm(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody CodeRequest request) {
        twoFactorService.confirm(user.userId(), request.code());
        return ResponseEntity.noContent().build();
    }
}
