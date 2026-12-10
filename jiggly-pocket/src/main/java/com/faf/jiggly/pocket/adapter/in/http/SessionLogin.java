package com.faf.jiggly.pocket.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * The two ways a session can come out of a successful password check:
 * <ul>
 *   <li>{@link #logIn}: fully logged in (users without 2FA, or after a correct 2FA code);</li>
 *   <li>{@link #startPendingTwoFactor}: only a "pending 2FA" marker, NOT logged in.</li>
 * </ul>
 * Both start a brand-new session (session fixation) and a new CSRF token, so nothing from before survives.
 * Shared by AuthController (/auth/login) and TwoFactorController (/auth/2fa/verify), so a 2FA login ends
 * exactly like a normal one.
 */
@Component
public class SessionLogin {

    /** How long a pending 2FA login is valid (enforced from 2FA.4). */
    static final Duration PENDING_LIFETIME = Duration.ofMinutes(5);

    private final SecurityContextRepository securityContextRepository;
    private final CsrfTokenRepository csrfTokenRepository;
    private final Clock clock;

    public SessionLogin(SecurityContextRepository securityContextRepository,
                        CsrfTokenRepository csrfTokenRepository,
                        Clock clock) {
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.clock = clock;
    }

    /** Full login: new session with the user in the security context, new CSRF token. */
    public void logIn(String userId, HttpServletRequest request, HttpServletResponse response) {
        startNewSession(request);

        var principal = new AuthenticatedUser(userId);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList("ROLE_USER"));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);   // stored in the new session

        rotateCsrfToken(request, response);
    }

    /** Password OK, 2FA on: new session that holds only the pending marker. The security context stays empty. */
    public void startPendingTwoFactor(String userId, HttpServletRequest request, HttpServletResponse response) {
        startNewSession(request);
        SecurityContextHolder.clearContext();
        request.getSession(true).setAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE,
                new PendingTwoFactorLogin(userId, 0, clock.instant().plus(PENDING_LIFETIME)));
        rotateCsrfToken(request, response);
    }

    /** The pending marker of this session, if there is one. Never creates a session. */
    public Optional<PendingTwoFactorLogin> pendingTwoFactor(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) {
            return Optional.empty();
        }
        return Optional.ofNullable((PendingTwoFactorLogin) session.getAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE));
    }

    /** Session fixation: throw away any session from before (and everything in it), start a fresh one. */
    private static void startNewSession(HttpServletRequest request) {
        var oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }
        request.getSession(true);
    }

    /** A token known before this step is useless afterwards. */
    private void rotateCsrfToken(HttpServletRequest request, HttpServletResponse response) {
        csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(request), request, response);
    }
}
