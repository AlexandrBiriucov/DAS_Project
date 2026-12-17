package com.faf.jiggly.pocket.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import java.io.IOException;

/**
 * Session-based security for the JSON API.
 * Login itself happens in AuthController (via UserService); this class decides who may call what.
 */
@Configuration
@EnableWebSecurity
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

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   SecurityContextRepository securityContextRepository,
                                                   CsrfTokenRepository csrfTokenRepository) throws Exception {
       
                 http.authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/auth/register", "/auth/login").permitAll()
                        // second login step: not logged in yet, needs the pending-2FA marker from /auth/login
                        .requestMatchers(HttpMethod.POST, "/auth/2fa/verify").permitAll()
                        .requestMatchers(HttpMethod.GET, "/auth/csrf").permitAll()
                        // frontend files: GET only; POST/PUT/DELETE on these paths still need login + CSRF
                        .requestMatchers(HttpMethod.GET, PUBLIC_STATIC_FILES).permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())   // deny by default

                .securityContext(context -> context.securityContextRepository(securityContextRepository))

                // Register and login are CSRF-protected too (prevents login CSRF).
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        // the header carries the raw cookie value, so no XOR masking
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))

                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; frame-ancestors 'none'"))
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
                                writeJsonError(response, HttpStatus.FORBIDDEN, "Forbidden")));

        return http.build();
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
    public CsrfTokenRepository csrfTokenRepository() {
        var repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieCustomizer(cookie -> cookie.sameSite("Strict").path("/"));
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
