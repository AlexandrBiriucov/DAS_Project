package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Turning 2FA on. Both endpoints need a logged-in session (SecurityConfig: deny by default) and a CSRF token
 * (POST). The user always comes from the session, never from the request body.
 */
@RestController
@RequestMapping("/auth/2fa")
public class TwoFactorController {

    private final TwoFactorService twoFactorService;

    public TwoFactorController(TwoFactorService twoFactorService) {
        this.twoFactorService = twoFactorService;
    }

    /** Exactly 6 ASCII digits; anything else (letters, spaces, NUL, other digits) is a 400 before any check. */
    public record CodeRequest(
            @NotNull(message = "Code is required")
            @Pattern(regexp = "[0-9]{6}", message = "Code must be exactly 6 digits")
            String code) {}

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
