package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private final UserService userService;
    private final TwoFactorService twoFactorService;
    private final SecurityContextRepository securityContextRepository;
    private final CsrfTokenRepository csrfTokenRepository;

    public AuthController(UserService userService,
                          TwoFactorService twoFactorService,
                          SecurityContextRepository securityContextRepository,
                          CsrfTokenRepository csrfTokenRepository) {
        this.userService = userService;
        this.twoFactorService = twoFactorService;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    public record RegisterRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Invalid email")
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
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        try {
            var user = userService.register(request.email(), request.password());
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
        var user = userService.authenticate(request.email(), request.password());
        if (user.isEmpty()) {
            // same answer for unknown email and wrong password
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid credentials"));
        }

        // session fixation: throw away any session from before the login, start a fresh one
        var oldSession = httpRequest.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }


        
        var principal = new AuthenticatedUser(user.get().id().asString());

        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList("ROLE_USER"));
        var context = SecurityContextHolder.createEmptyContext();
        
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);   // stored in the new session

        // new CSRF token after login, so a token known before login is useless afterwards
        csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(httpRequest), httpRequest, httpResponse);

        return ResponseEntity.ok(Map.of("id", principal.id()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest,
                                       HttpServletResponse httpResponse,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        // invalidates the session and clears the security context
        new SecurityContextLogoutHandler().logout(httpRequest, httpResponse,
                SecurityContextHolder.getContext().getAuthentication());
        csrfTokenRepository.saveToken(null, httpRequest, httpResponse);   // drop the CSRF token too
        return ResponseEntity.noContent().build();
    }

    /** {"id": ..., "twoFactorEnabled": true|false}. Never the secret. */
    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal AuthenticatedUser user) {
        return Map.of("id", user.id(), "twoFactorEnabled", twoFactorService.isEnabled(user.userId()));
    }
}
