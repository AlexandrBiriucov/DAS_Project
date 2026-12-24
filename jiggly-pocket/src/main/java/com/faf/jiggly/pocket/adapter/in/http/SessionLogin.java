package com.faf.jiggly.pocket.adapter.in.http;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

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

    /** How long a pending 2FA login is valid. */
    static final Duration PENDING_LIFETIME = Duration.ofMinutes(5);

    private static final String TWO_FACTOR_PASSED = "jiggly.twoFactorPassed";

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
                principal, null, AuthorityUtils.NO_AUTHORITIES);   // rights are added per request: CurrentRoleFilter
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

    /**
     * The still-valid pending marker of this session. An expired marker is removed and treated as missing.
     * Callers that also change the marker must hold {@link #lock} for the whole check-and-update.
     */
    public Optional<PendingTwoFactorLogin> pendingTwoFactor(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) {
            return Optional.empty();
        }
        var pending = (PendingTwoFactorLogin) session.getAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE);
        if (pending != null && !clock.instant().isBefore(pending.expiresAt())) {
            session.removeAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE);   // expired: log in again
            return Optional.empty();
        }
        return Optional.ofNullable(pending);
    }

    /** The user entered a correct 2FA code in this session (at login, or when turning 2FA on). */
    public void markTwoFactorPassed(HttpServletRequest request) {
        request.getSession(true).setAttribute(TWO_FACTOR_PASSED, true);
    }

    static boolean twoFactorPassed(HttpServletRequest request) {
        var session = request.getSession(false);
        return session != null && Boolean.TRUE.equals(session.getAttribute(TWO_FACTOR_PASSED));
    }

    /** Ends the code step: the next try needs the password again. */
    public void cancelPendingTwoFactor(HttpServletRequest request) {
        request.getSession(false).removeAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE);
    }

    /**
     * Counts a wrong code. At the limit the marker is removed, so the next try needs the password again.
     * Returns true if the marker was removed.
     */
    public boolean recordFailedAttempt(HttpServletRequest request, PendingTwoFactorLogin pending) {
        var session = request.getSession(false);
        var updated = pending.withFailedAttempt();
        if (updated.noAttemptsLeft()) {
            session.removeAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE);
            return true;
        }
        session.setAttribute(PendingTwoFactorLogin.SESSION_ATTRIBUTE, updated);
        return false;
    }

    /**
     * One lock per session for "read marker, check code, update marker". Without it, 100 parallel requests in
     * one session would all read "0 wrong attempts" and get 100 guesses instead of 5.
     * Null when there is no session (nothing to protect).
     */
    public Object lock(HttpServletRequest request) {
        var session = request.getSession(false);
        return session == null ? null : WebUtils.getSessionMutex(session);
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
