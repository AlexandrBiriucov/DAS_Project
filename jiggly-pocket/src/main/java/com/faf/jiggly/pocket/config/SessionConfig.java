package com.faf.jiggly.pocket.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.support.GenericConversionService;
import org.springframework.core.serializer.support.SerializingConverter;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.util.Base64;

/**
 * Sessions are stored in Postgres by Spring Session (tables: V5__add_sessions.sql). The rest of the app still works
 * with the normal HttpSession and doesn't notice.
 */
@Configuration
public class SessionConfig {

    private static final Logger LOG = LoggerFactory.getLogger(SessionConfig.class);

    /**
     * The only classes that may be read back from a stored session: what SessionLogin puts there (the user's id inside
     * a SecurityContext, a UUID, a Boolean). Java deserialization can run code of any class it meets, so without this
     * list, write access to the table could become control over the app.
     */
    private static final ObjectInputFilter ALLOWED_CLASSES = ObjectInputFilter.Config.createFilter(
            "maxdepth=10;maxbytes=10000;"
                    + "com.faf.jiggly.pocket.adapter.in.http.AuthenticatedUser;"
                    + "org.springframework.security.core.context.SecurityContextImpl;"
                    + "org.springframework.security.authentication.UsernamePasswordAuthenticationToken;"
                    + "org.springframework.security.authentication.AbstractAuthenticationToken;"
                    + "java.util.UUID;java.util.ArrayList;java.util.Collections$*;"
                    + "java.lang.Object;java.lang.String;java.lang.Boolean;java.lang.Number;java.lang.Long;"
                    + "!*");

    /** Same cookie settings as before (server.servlet.session.cookie in application.yaml), plus the signature. */
    @Bean
    CookieSerializer sessionCookie(@Value("${jiggly.encryption-key}") String base64Key,
                                   @Value("${server.servlet.session.cookie.http-only}") boolean httpOnly,
                                   @Value("${server.servlet.session.cookie.same-site}") String sameSite,
                                   @Value("${server.servlet.session.cookie.secure}") boolean secure) {
        var cookie = new DefaultCookieSerializer();
        cookie.setCookieName("JSESSIONID");
        cookie.setCookiePath("/");
        cookie.setUseHttpOnlyCookie(httpOnly);
        cookie.setSameSite("strict".equalsIgnoreCase(sameSite) ? "Strict" : sameSite);
        cookie.setUseSecureCookie(secure);
        return new SignedSessionCookie(cookie, Base64.getDecoder().decode(base64Key));
    }

    /** Used by Spring Session (found by this bean name) to write and read the session attributes. */
    @Bean
    GenericConversionService springSessionConversionService() {
        var service = new GenericConversionService();
        service.addConverter(Object.class, byte[].class, new SerializingConverter());
        service.addConverter(byte[].class, Object.class, SessionConfig::read);
        return service;
    }

    /**
     * An unreadable or forbidden value counts as "not there": the user has to log in again. That is also what happens
     * after an update that changes one of the stored classes, instead of a 500 on every request.
     */
    private static Object read(byte[] bytes) {
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            in.setObjectInputFilter(ALLOWED_CLASSES);
            return in.readObject();
        } catch (IOException | ClassNotFoundException | RuntimeException e) {
            LOG.warn("Unreadable session data ignored ({})", e.getClass().getSimpleName());
            return null;
        }
    }
}
