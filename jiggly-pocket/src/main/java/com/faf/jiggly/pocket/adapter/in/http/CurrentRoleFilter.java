package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Gives a logged-in user the role that is in the database right now, on every request.
 *
 * <p>The session only says who the user is; it holds no rights ({@link SessionLogin}). So a changed role takes
 * effect at once, also in sessions that are already open, and if this filter ever doesn't run, the user has
 * no role at all instead of an old one.
 *
 * <p>A locked or deleted account is thrown out here: its session is ended and the request counts as not logged in (401).
 * Ended, not only refused, so that an old session doesn't come back to life when the account is unlocked.
 *
 * <p>A login also ends after a fixed time ({@code maxAge}), no matter how active it is: a stolen session can't be kept
 * alive forever. The limit without activity is a setting of the session itself (application.yaml).
 *
 * <p>Not a Spring bean on purpose: Spring Boot would also register it outside the security chain.
 * SecurityConfig puts it right before the access rules are checked.
 */
public class CurrentRoleFilter extends OncePerRequestFilter {

    /** Authority of a session with 2FA. Needed for /admin, optional everywhere else. */
    public static final String TWO_FACTOR = "TWO_FACTOR";

    /** Request attribute: what the user has to do to get {@link #TWO_FACTOR}. A fixed text for the 403 answer. */
    public static final String MISSING_TWO_FACTOR = "jiggly.missingTwoFactor";

    private final UserService userService;
    private final RequestMatcher publicFiles;
    private final Clock clock;
    private final Duration maxAge;

    /** @param publicFiles pages, scripts and styles: open to everyone, so no database query for them */
    public CurrentRoleFilter(UserService userService, RequestMatcher publicFiles, Clock clock, Duration maxAge) {
        this.userService = userService;
        this.publicFiles = publicFiles;
        this.clock = clock;
        this.maxAge = maxAge;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return publicFiles.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var session = SecurityContextHolder.getContext().getAuthentication();
        if (session != null && session.getPrincipal() instanceof AuthenticatedUser principal) {
            // a new context for this request only; it is not written back to the session
            var context = SecurityContextHolder.createEmptyContext();
            currentUser(principal, request).ifPresentOrElse(
                    user -> context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                            authoritiesOf(user, request))),
                    () -> endSession(request));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }

    /** Empty if this session must not go on: the login is too old, or the account is locked or deleted. */
    private Optional<User> currentUser(AuthenticatedUser principal, HttpServletRequest request) {
        if (isTooOld(request)) {
            return Optional.empty();
        }
        return userService.findById(principal.userId()).filter(user -> !user.locked());
    }

    /** Every login starts a new session (SessionLogin), so the session is exactly as old as the login. */
    private boolean isTooOld(HttpServletRequest request) {
        var httpSession = request.getSession(false);
        return httpSession == null
                || !clock.instant().isBefore(Instant.ofEpochMilli(httpSession.getCreationTime()).plus(maxAge));
    }

    /**
     * The role, plus {@link #TWO_FACTOR} if 2FA is on AND a code was entered in this session. The second part matters:
     * someone with a stolen password may have logged in before the admin turned 2FA on, and must not profit from it.
     */
    private static List<GrantedAuthority> authoritiesOf(User user, HttpServletRequest request) {
        var role = "ROLE_" + user.role().name();
        if (!user.twoFactor().enabled()) {
            request.setAttribute(MISSING_TWO_FACTOR, "Turn on two-factor authentication first");
            return AuthorityUtils.createAuthorityList(role);
        }
        if (!SessionLogin.twoFactorPassed(request)) {
            request.setAttribute(MISSING_TWO_FACTOR, "Log in again with your two-factor code");
            return AuthorityUtils.createAuthorityList(role);
        }
        return AuthorityUtils.createAuthorityList(role, TWO_FACTOR);
    }

    private static void endSession(HttpServletRequest request) {
        var httpSession = request.getSession(false);
        if (httpSession != null) {
            try {
                httpSession.invalidate();
            } catch (IllegalStateException e) {
                // a parallel request of the same session was faster: it is ended already
            }
        }
    }
}
