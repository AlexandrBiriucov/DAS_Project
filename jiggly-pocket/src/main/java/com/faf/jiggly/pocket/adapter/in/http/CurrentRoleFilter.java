package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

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
 * <p>Not a Spring bean on purpose: Spring Boot would also register it outside the security chain.
 * SecurityConfig puts it right before the access rules are checked.
 */
public class CurrentRoleFilter extends OncePerRequestFilter {

    private final UserService userService;
    private final RequestMatcher publicFiles;

    /** @param publicFiles pages, scripts and styles: open to everyone, so no database query for them */
    public CurrentRoleFilter(UserService userService, RequestMatcher publicFiles) {
        this.userService = userService;
        this.publicFiles = publicFiles;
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
            userService.findById(principal.userId()).filter(user -> !user.locked()).ifPresentOrElse(
                    user -> context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                            AuthorityUtils.createAuthorityList("ROLE_" + user.role().name()))),
                    () -> endSession(request));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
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
