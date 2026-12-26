package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.usecase.LoginThrottle;
import com.faf.jiggly.pocket.domain.usecase.PendingLoginService;
import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 2FA endpoints. setup, confirm and disable need a logged-in session (SecurityConfig: deny by default); verify is public
 * but needs the pending marker from the password step. All are POST, so all need a CSRF token.
 * The user always comes from the session, never from the request body.
 */
@RestController
@RequestMapping("/auth/2fa")
public class TwoFactorController {

    private static final Logger LOG = LoggerFactory.getLogger(TwoFactorController.class);

    private final TwoFactorService twoFactorService;
    private final UserService userService;
    private final LoginThrottle loginThrottle;
    private final PendingLoginService pendingLoginService;
    private final SessionLogin sessionLogin;
    private final UserSessions userSessions;
    private final AuditTrail auditTrail;

    public TwoFactorController(TwoFactorService twoFactorService, UserService userService,
                               LoginThrottle loginThrottle, PendingLoginService pendingLoginService, SessionLogin sessionLogin,
                               UserSessions userSessions, AuditTrail auditTrail) {
        this.twoFactorService = twoFactorService;
        this.userService = userService;
        this.loginThrottle = loginThrottle;
        this.pendingLoginService = pendingLoginService;
        this.sessionLogin = sessionLogin;
        this.userSessions = userSessions;
        this.auditTrail = auditTrail;
    }

    public record DisableRequest(
            @NotBlank(message = "Password is required")
            @Size(max = 128, message = "Password must be at most 128 characters")
            String password,

            @NotNull(message = "Code is required")
            @Pattern(regexp = "[0-9]{6}", message = "Code must be exactly 6 digits")
            String code) {}

    /** Exactly 6 ASCII digits; anything else (letters, spaces, NUL, other digits) is a 400 before any check. */
    public record CodeRequest(
            @NotNull(message = "Code is required")
            @Pattern(regexp = "[0-9]{6}", message = "Code must be exactly 6 digits")
            String code) {}

    /**
     * Second step of a 2FA login. Public (the user is not logged in yet) but needs the pending login that
     * POST /auth/login started in this session after a correct password, and a CSRF token.
     * Correct code: full login exactly like a normal one (new session id, new CSRF token) and 200 {"id": ...}.
     * Account locked in the meantime: 403. Wrong code: 401, still not logged in. No pending login (password step skipped): 401.
     */
    @PostMapping("/verify")
    public ResponseEntity<Map<String, String>> verify(@Valid @RequestBody CodeRequest request,
                                                      HttpServletRequest httpRequest,
                                                      HttpServletResponse httpResponse) {
        var pendingId = sessionLogin.pendingTwoFactor(httpRequest);
        var user = pendingId.flatMap(pendingLoginService::find);   // missing, expired or used up -> empty
        if (user.isEmpty()) {
            return logInFirst();
        }
        var id = pendingId.get();
        var userId = user.get().asString();
        if (userService.isLocked(user.get())) {   // locked after the password step
            pendingLoginService.finish(id);
            LOG.info("2FA login refused: user {} is locked", userId);
            auditTrail.add(AuditEventType.LOGIN_REFUSED_LOCKED, user.get(), httpRequest);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", AuthController.ACCOUNT_LOCKED));
        }
        if (!pendingLoginService.useAttempt(id)) {   // count first, then check: no extra guesses for parallel requests
            return logInFirst();
        }
        // over all rounds: starting again with the password gives no new guesses
        var wait = loginThrottle.tryCode(user.get(), httpRequest.getRemoteAddr());
        if (wait.isPresent()) {
            return AuthController.tooManyAttempts(wait.get());
        }
        if (!twoFactorService.verifyLogin(user.get(), request.code())) {
            auditTrail.add(AuditEventType.LOGIN_CODE_FAILED, user.get(), httpRequest);
            if (pendingLoginService.find(id).isEmpty()) {
                LOG.warn("2FA login: too many wrong codes for user {}, pending login discarded", userId);
            }
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid code"));
        }
        loginThrottle.codeWasCorrect(user.get(), httpRequest.getRemoteAddr());
        if (!pendingLoginService.finish(id)) {   // a parallel request has already used this pending login
            return logInFirst();
        }
        sessionLogin.logIn(userId, httpRequest, httpResponse);   // the pending session is thrown away
        sessionLogin.markTwoFactorPassed(httpRequest);
        auditTrail.add(AuditEventType.LOGIN, user.get(), httpRequest);
        return ResponseEntity.ok(Map.of("id", userId));
    }

    /** No valid pending login (never logged in, expired after 5 minutes, or 5 wrong codes): start again. */
    private static ResponseEntity<Map<String, String>> logInFirst() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Log in first"));
    }

    /**
     * Turns 2FA off and ends all other logins of this user: 204. Needs the session, CSRF, the password and a current (not yet used) code.
     * Wrong password or code: 401 {"error":"Invalid password or code"}. 2FA not on: 409.
     */
    @PostMapping("/disable")
    public ResponseEntity<?> disable(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody DisableRequest request,
                                        HttpServletRequest httpRequest) {
        // the same counters as at the login; a wrong code counts too, the answer doesn't say which one was wrong
        var email = userService.emailOf(user.userId());
        var ip = httpRequest.getRemoteAddr();
        var wait = loginThrottle.tryAttempt(email, ip).or(() -> loginThrottle.tryCode(user.userId(), ip));
        if (wait.isPresent()) {
            return AuthController.tooManyAttempts(wait.get());
        }
        try {
            twoFactorService.disable(user.userId(), request.password(), request.code());
        } catch (TwoFactorService.WrongPasswordOrCodeException e) {
            auditTrail.add(AuditEventType.TWO_FACTOR_DISABLE_FAILED, user.userId(), httpRequest);
            throw e;   // the answer comes from GlobalExceptionHandler
        }
        loginThrottle.passwordWasCorrect(email, ip);
        loginThrottle.codeWasCorrect(user.userId(), ip);
        userSessions.endOthers(user.userId(), httpRequest);
        auditTrail.add(AuditEventType.TWO_FACTOR_DISABLED, user.userId(), httpRequest);
        return ResponseEntity.noContent().build();
    }

    /** 200 {"otpauthUrl": "...", "secret": "..."}: the only response that ever contains the secret. */
    @PostMapping("/setup")
    public Map<String, String> setup(@AuthenticationPrincipal AuthenticatedUser user) {
        var setup = twoFactorService.setup(user.userId());
        return Map.of("otpauthUrl", setup.otpauthUrl(), "secret", setup.secret());
    }

    /** 204: 2FA is on, all other logins of this user are ended. Wrong code or nothing pending: 400 (GlobalExceptionHandler). */
    @PostMapping("/confirm")
    public ResponseEntity<Void> confirm(@AuthenticationPrincipal AuthenticatedUser user,
                                        @Valid @RequestBody CodeRequest request,
                                        HttpServletRequest httpRequest) {
        twoFactorService.confirm(user.userId(), request.code());
        sessionLogin.markTwoFactorPassed(httpRequest);
        // somebody with only the password may be logged in already: they must not stay in
        userSessions.endOthers(user.userId(), httpRequest);
        auditTrail.add(AuditEventType.TWO_FACTOR_ENABLED, user.userId(), httpRequest);
        return ResponseEntity.noContent().build();
    }
}
