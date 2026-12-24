package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.usecase.PendingLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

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

    /** Session attribute: the id of the pending login. Everything else about it is in the database. */
    private static final String PENDING_LOGIN = "jiggly.pendingLogin";

    private static final String TWO_FACTOR_PASSED = "jiggly.twoFactorPassed";

    /** Session attributes: names from {@link Device}. */
    static final String BROWSER = "jiggly.browser";
    static final String SYSTEM = "jiggly.system";

    private final SecurityContextRepository securityContextRepository;
    private final CsrfTokenRepository csrfTokenRepository;
    private final PendingLoginService pendingLoginService;

    public SessionLogin(SecurityContextRepository securityContextRepository,
                        CsrfTokenRepository csrfTokenRepository,
                        PendingLoginService pendingLoginService) {
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.pendingLoginService = pendingLoginService;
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

        var device = Device.from(request.getHeader("User-Agent"));   // for the user's list of logins (UserSessions)
        var session = request.getSession();
        session.setAttribute(BROWSER, device.browser());
        session.setAttribute(SYSTEM, device.system());

        rotateCsrfToken(request, response);
    }

    /** Password OK, 2FA on: new session that holds only the id of the pending login. The security context stays empty. */
    public void startPendingTwoFactor(String userId, HttpServletRequest request, HttpServletResponse response) {
        startNewSession(request);
        SecurityContextHolder.clearContext();
        request.getSession(true).setAttribute(PENDING_LOGIN, pendingLoginService.start(UserId.fromString(userId)));
        rotateCsrfToken(request, response);
    }

    /**
     * The id of this session's pending 2FA login, if the password step happened here. Whether it is still valid
     * (5 minutes, 5 attempts) is known only by PendingLoginService.
     */
    public Optional<UUID> pendingTwoFactor(HttpServletRequest request) {
        var session = request.getSession(false);
        return session == null ? Optional.empty() : Optional.ofNullable((UUID) session.getAttribute(PENDING_LOGIN));
    }

    /** The user entered a correct 2FA code in this session (at login, or when turning 2FA on). */
    public void markTwoFactorPassed(HttpServletRequest request) {
        request.getSession(true).setAttribute(TWO_FACTOR_PASSED, true);
    }

    static boolean twoFactorPassed(HttpServletRequest request) {
        var session = request.getSession(false);
        return session != null && Boolean.TRUE.equals(session.getAttribute(TWO_FACTOR_PASSED));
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
