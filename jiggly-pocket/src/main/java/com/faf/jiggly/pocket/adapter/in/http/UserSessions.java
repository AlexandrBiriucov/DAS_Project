package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.model.UserId;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * The open logins of one user. Every method starts from the sessions of that user only, so nobody can reach a session
 * of somebody else, whatever id they send.
 */
@Component
public class UserSessions {

    private final FindByIndexNameSessionRepository<? extends Session> repository;
    private final Clock clock;
    private final Duration maxAge;

    public UserSessions(FindByIndexNameSessionRepository<? extends Session> repository, Clock clock,
                        @Value("${jiggly.session-max-age}") Duration maxAge) {
        this.repository = repository;
        this.clock = clock;
        this.maxAge = maxAge;
    }

    /** One line of the list. {@code id} is not the session id, see {@link #publicId}. */
    public record Login(String id, String browser, String system, Instant loggedInAt, Instant lastActiveAt, boolean current) {
    }

    /** The current login first, then the most recently used ones. */
    public List<Login> list(UserId user, String currentSessionId) {
        return open(user).entrySet().stream()
                .map(entry -> toLogin(entry.getValue(), entry.getKey().equals(currentSessionId)))
                .sorted(Comparator.comparing(Login::current).thenComparing(Login::lastActiveAt).reversed())
                .toList();
    }

    /** Ends one login of this user. False if they have no such login. */
    public boolean end(UserId user, String publicId) {
        var sessionId = open(user).keySet().stream().filter(id -> publicId(id).equals(publicId)).findFirst();
        sessionId.ifPresent(repository::deleteById);
        return sessionId.isPresent();
    }

    /**
     * Ends all logins of this user except the current one. The current one gets a new session id: if somebody copied
     * this cookie, they are on the same session, and only a new id throws them out.
     */
    public void endOthers(UserId user, HttpServletRequest request) {
        var currentSessionId = request.getSession(false).getId();
        repository.findByPrincipalName(user.asString()).keySet().stream()
                .filter(id -> !id.equals(currentSessionId))
                .forEach(repository::deleteById);
        request.changeSessionId();
    }

    /** Ends every login of this user. */
    public void endAll(UserId user) {
        repository.findByPrincipalName(user.asString()).keySet().forEach(repository::deleteById);
    }

    /**
     * What the user (and their browser) sees instead of the session id: its SHA-256. The session id is random, so it
     * can't be calculated back.
     */
    static String publicId(String sessionId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sessionId.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // every Java has SHA-256
        }
    }

    /** Without the ones that are over but not deleted yet. */
    private Map<String, ? extends Session> open(UserId user) {
        var sessions = repository.findByPrincipalName(user.asString());
        sessions.values().removeIf(session -> session.isExpired()
                || !clock.instant().isBefore(session.getCreationTime().plus(maxAge)));
        return sessions;
    }

    private static Login toLogin(Session session, boolean current) {
        return new Login(publicId(session.getId()),
                session.getAttributeOrDefault(SessionLogin.BROWSER, Device.UNKNOWN),
                session.getAttributeOrDefault(SessionLogin.SYSTEM, Device.UNKNOWN),
                session.getCreationTime(), session.getLastAccessedTime(), current);
    }
}
