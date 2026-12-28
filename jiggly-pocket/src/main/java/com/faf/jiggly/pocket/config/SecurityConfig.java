package com.faf.jiggly.pocket.config;

import com.faf.jiggly.pocket.adapter.in.http.CurrentRoleFilter;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;

/**
 * Session-based security for the JSON API.
 * Login itself happens in AuthController (via UserService); this class decides who may call what.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity   // second layer: @PreAuthorize on the controllers
public class SecurityConfig {

    /**
     * The frontend files anyone may GET without login (served from src/main/resources/static).
     * An explicit list, never "/**": a new page or asset folder must be added here on purpose.
     * The pages hold no user data; they get it from the API, which still requires login.
     */
    static final String[] PUBLIC_STATIC_FILES = {
            "/", "/index.html", "/register.html", "/files.html", "/settings.html",
            "/css/*.css",
            "/js/*.js", "/js/pages/*.js", "/js/components/*.js", "/js/lib/*.js",
            "/img/*.svg",
    };

    private static final RequestMatcher ADMIN_AREA = PathPatternRequestMatcher.withDefaults().matcher("/admin/**");

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   SecurityContextRepository securityContextRepository,
                                                   CsrfTokenRepository csrfTokenRepository,
                                                   UserService userService,
                                                   Clock clock,
                                                   @Value("${jiggly.session-max-age}") Duration sessionMaxAge) throws Exception {
       
                 http.authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/auth/register", "/auth/login").permitAll()
                        // second login step: not logged in yet, needs the pending-2FA marker from /auth/login
                        .requestMatchers(HttpMethod.POST, "/auth/2fa/verify").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/csrf").permitAll()
                        // frontend files: GET only; POST/PUT/DELETE on these paths still need login + CSRF
                        .requestMatchers(HttpMethod.GET, PUBLIC_STATIC_FILES).permitAll()
                        .requestMatchers("/error").permitAll()
                        // separation of duties: files are for normal users only, an admin has none
                        .requestMatchers("/files", "/files/**", "/folders", "/folders/**").hasRole("USER")
                        // an admin can lock everyone out, so a password alone is not enough: 2FA is required
                        .requestMatchers("/admin", "/admin/**").access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasRole("ADMIN"),
                                AuthorityAuthorizationManager.hasAuthority(CurrentRoleFilter.TWO_FACTOR)))
                        .anyRequest().authenticated())   // deny by default

                // the role comes from the database on every request, right before the rules above are checked
                .addFilterBefore(new CurrentRoleFilter(userService, publicStaticFiles(), clock, sessionMaxAge), AuthorizationFilter.class)

                .securityContext(context -> context.securityContextRepository(securityContextRepository))

                // Register and login are CSRF-protected too (prevents login CSRF).
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        // the header carries the raw cookie value, so no XOR masking
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))

                .headers(headers -> headers
                        // default-src doesn't cover the last three: who may frame our pages, where forms may be sent
                        // (never to another site), and <base>, which could redirect all our relative links
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'"))
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(nosniff -> {})
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER)))

                // JSON API: no login page, no basic-auth popup, no redirects
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)   // /auth/logout is handled in AuthController
                .requestCache(AbstractHttpConfigurer::disable)

                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, e) ->
                                writeJsonError(response, HttpStatus.UNAUTHORIZED, "Not logged in"))
                        // also used when the CSRF token is missing or wrong
                        .accessDeniedHandler((request, response, e) ->
                                writeJsonError(response, HttpStatus.FORBIDDEN, forbiddenMessage(request))));

        return http.build();
    }

    /** "Forbidden", except for an admin who only lacks 2FA: they are told what to do. */
    private static String forbiddenMessage(HttpServletRequest request) {
        var user = SecurityContextHolder.getContext().getAuthentication();
        var missing = request.getAttribute(CurrentRoleFilter.MISSING_TWO_FACTOR);
        var isAdmin = user != null && AuthorityUtils.authorityListToSet(user.getAuthorities()).contains("ROLE_ADMIN");
        return missing != null && isAdmin && ADMIN_AREA.matches(request) ? missing.toString() : "Forbidden";
    }

    private static RequestMatcher publicStaticFiles() {
        return new OrRequestMatcher(Arrays.stream(PUBLIC_STATIC_FILES)
                .<RequestMatcher>map(path -> PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path))
                .toList());
    }

    /** Where the logged-in user is kept between requests: the HTTP session. */
    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /**
     * CSRF token in the XSRF-TOKEN cookie. Not HttpOnly on purpose: the frontend JS reads it and
     * sends it back in the X-XSRF-TOKEN header. Other sites cannot read it (same-origin policy).
     */
    @Bean
    public CsrfTokenRepository csrfTokenRepository(@Value("${server.servlet.session.cookie.secure}") boolean secure) {
        var repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        // "secure" must be set here: the app itself only sees plain http from nginx and would leave it out
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Strict").path("/").secure(secure));
        return repository;
    }

    private static void writeJsonError(HttpServletResponse response, HttpStatus status, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        // fixed messages only, nothing taken from the request
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
