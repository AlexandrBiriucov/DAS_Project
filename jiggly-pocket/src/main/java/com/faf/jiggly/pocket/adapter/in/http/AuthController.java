package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.usecase.EmailRule;
import com.faf.jiggly.pocket.domain.usecase.LoginThrottle;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private static final Logger LOG = LoggerFactory.getLogger(AuthController.class);

    /** Shown only after the correct password, here and at the 2FA step. */
    static final String ACCOUNT_LOCKED = "Account locked";

    private final UserService userService;
    private final LoginThrottle loginThrottle;
    private final AuditTrail auditTrail;
    private final SessionLogin sessionLogin;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(UserService userService,
                          LoginThrottle loginThrottle,
                          AuditTrail auditTrail,
                          SessionLogin sessionLogin,
                          CsrfTokenRepository csrfTokenRepository) {
        this.userService = userService;
        this.loginThrottle = loginThrottle;
        this.auditTrail = auditTrail;
        this.sessionLogin = sessionLogin;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    public record RegisterRequest(
            @NotBlank(message = "Email is required")
            @Email(regexp = EmailRule.PATTERN, message = "Invalid email")
            @Size(max = 254, message = "Email must be at most 254 characters")
            @Pattern(regexp = InputRules.NO_CONTROL_CHARS, message = "Email must not contain control characters")
            String email,

            @NotNull(message = "Password is required")
            @Size(min = 8, max = 128, message = "Password must be 8 to 128 characters")
            String password) {}

    public record LoginRequest(
            @NotBlank(message = "Email and password required")
            @Size(max = 254, message = "Email must be at most 254 characters")
            @Pattern(regexp = InputRules.NO_CONTROL_CHARS, message = "Email must not contain control characters")
            String email,

            @NotBlank(message = "Email and password required")
            @Size(max = 128, message = "Password must be at most 128 characters")
            String password) {}





    /** Public. Gives the client a CSRF token (also set as the XSRF-TOKEN cookie) before its first POST. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }





    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        try {
            var user = userService.register(request.email(), request.password());
            auditTrail.add(AuditEventType.REGISTERED, user.id(), httpRequest);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", user.id().asString()));
        } catch (UserService.InvalidPasswordException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request,
                                   HttpServletRequest httpRequest,
                                   HttpServletResponse httpResponse) {
        // the address of the connection (behind nginx: the one nginx saw, see application.yaml); never read a header
        // like X-Forwarded-For here: anybody can write anything into that
        var ip = httpRequest.getRemoteAddr();
        var wait = loginThrottle.tryAttempt(request.email(), ip);
        if (wait.isPresent()) {
            return tooManyAttempts(wait.get());
        }

        var user = userService.authenticate(request.email(), request.password());
        if (user.isEmpty()) {
            auditTrail.addFailedLogin(userService.idOf(request.email()), httpRequest);
            // same answer for unknown email and wrong password
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid credentials"));
        }

        loginThrottle.passwordWasCorrect(request.email(), ip);

        var userId = user.get().id().asString();
        if (user.get().locked()) {
            // only reached with the correct password: a stranger learns nothing about the account
            LOG.info("Login refused: user {} is locked", userId);
            auditTrail.add(AuditEventType.LOGIN_REFUSED_LOCKED, user.get().id(), httpRequest);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", ACCOUNT_LOCKED));
        }
        if (user.get().twoFactor().enabled()) {
            // Password OK, but a code is still needed: NOT logged in yet. Only reached after the password
            // check, so a wrong password gives the same 401 for users with and without 2FA.
            sessionLogin.startPendingTwoFactor(userId, httpRequest, httpResponse);
            return ResponseEntity.ok(Map.of("twoFactorRequired", true));
        }

        // new session (session fixation), user in the security context, new CSRF token
        sessionLogin.logIn(userId, httpRequest, httpResponse);
        auditTrail.add(AuditEventType.LOGIN, user.get().id(), httpRequest);
        return ResponseEntity.ok(Map.of("id", userId));
    }

    /** 429, also used by the other places that check a password or code. The same for unknown emails; nothing was checked. */
    static ResponseEntity<Map<String, String>> tooManyAttempts(Duration wait) {
        LOG.warn("Refused: too many attempts");   // never the email or the IP address
        var minutes = Math.max(1, (wait.toSeconds() + 59) / 60);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, wait.toSeconds())))
                .body(Map.of("error", "Too many attempts. Try again in " + minutes + (minutes == 1 ? " minute" : " minutes")));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest,
                                       HttpServletResponse httpResponse,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        // invalidates the session and clears the security context
        new SecurityContextLogoutHandler().logout(httpRequest, httpResponse,
                SecurityContextHolder.getContext().getAuthentication());
        auditTrail.add(AuditEventType.LOGOUT, user.userId(), httpRequest);
        csrfTokenRepository.saveToken(null, httpRequest, httpResponse);   // drop the CSRF token too
        return ResponseEntity.noContent().build();
    }

    /**
     * The logged-in user's own {"id", "email", "role", "twoFactorEnabled"}, so the frontend can show "Logged in as ...".
     * Read from the database by the session's user id. Never the password hash or the 2FA secret.
     * The role is only for showing the right page; the server checks it on every request itself.
     */
    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal AuthenticatedUser principal) {
        var user = userService.findById(principal.userId())
                .orElseThrow(() -> new IllegalStateException("User not found"));
        return Map.of("id", user.id().asString(), "email", user.email(),
                "role", user.role().name(), "twoFactorEnabled", user.twoFactor().enabled());
    }
}
