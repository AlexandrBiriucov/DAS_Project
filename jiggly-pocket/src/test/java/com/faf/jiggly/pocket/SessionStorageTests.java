package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.serializer.support.SerializingConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** S.1b: sessions are stored in Postgres. They survive a restart, and access to the table is not enough to misuse them. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=" + SessionStorageTests.KEY,
                "jiggly.storage-dir=target/test-uploads"
        })
@Import(TestcontainersConfiguration.class)
class SessionStorageTests {

    static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String PASSWORD = "supersecret123";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PostgreSQLContainer postgres;

    /** A logged-in browser and the id of its user. */
    private record Login(String userId, String email, CookieManager cookies, HttpClient client) {
        String sessionCookie() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("JSESSIONID"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
        }
    }

    private HttpResponse<String> post(CookieManager cookies, HttpClient client, String path, String json) throws Exception {
        client.send(HttpRequest.newBuilder(uri(port, "/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
        var token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        return client.send(HttpRequest.newBuilder(uri(port, path)).header("X-XSRF-TOKEN", token)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Login logIn() throws Exception {
        var cookies = new CookieManager();
        var client = HttpClient.newBuilder().cookieHandler(cookies).build();
        var email = "user-" + UUID.randomUUID() + "@test.com";
        var json = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
        assertThat(post(cookies, client, "/auth/register", json).statusCode()).isEqualTo(201);
        assertThat(post(cookies, client, "/auth/login", json).statusCode()).isEqualTo(200);
        return new Login(jdbc.queryForObject("select id from users where email = ?", UUID.class, email).toString(),
                email, cookies, client);
    }

    private static URI uri(int port, String path) {
        return URI.create("http://localhost:" + port + path);
    }

    /** GET /auth/me with exactly this session cookie. */
    private static HttpResponse<String> me(int port, String sessionCookie) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(uri(port, "/auth/me")).header("Cookie", "JSESSIONID=" + sessionCookie)
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private String storedId(Login login) {
        return jdbc.queryForObject("select session_id from spring_session where principal_name = ?", String.class, login.userId());
    }

    private void replaceStoredLogin(Login login, byte[] bytes) {
        assertThat(jdbc.update("update spring_session_attributes set attribute_bytes = ? "
                + "where attribute_name = 'SPRING_SECURITY_CONTEXT' and session_primary_id = "
                + "(select primary_id from spring_session where principal_name = ?)", bytes, login.userId())).isEqualTo(1);
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void loginSurvivesARestartOfTheApp() throws Exception {
        var login = logIn();

        // a second, freshly started app with the same database and key: exactly what a restart is
        try (var restarted = new SpringApplicationBuilder(JigglyPocketApplication.class).run(
                "--server.port=0", "--jiggly.encryption-key=" + KEY, "--jiggly.storage-dir=target/test-uploads",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword())) {
            int newPort = Integer.parseInt(restarted.getEnvironment().getProperty("local.server.port"));

            var response = me(newPort, login.sessionCookie());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains(login.email());
        }
    }

    @Test
    void theIdFromTheDatabaseIsNotEnoughToTakeOverASession() throws Exception {
        var login = logIn();
        var cookie = login.sessionCookie();
        assertThat(me(port, cookie).statusCode()).isEqualTo(200);
        var id = storedId(login);
        var signature = new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8).substring(id.length() + 1);

        assertThat(cookie).isNotEqualTo(id).isNotEqualTo(base64(id));
        for (var forged : List.of(id, base64(id), base64(id + "."), base64(id + ".AAAA"),
                base64(id + "." + "A".repeat(signature.length())),
                base64(storedId(logIn()) + "." + signature))) {   // another user's id with my own signature
            assertThat(me(port, forged).statusCode()).as(forged).isEqualTo(401);
        }
    }

    @Test
    void logoutDeletesTheStoredSession() throws Exception {
        var login = logIn();
        var cookie = login.sessionCookie();

        assertThat(post(login.cookies(), login.client(), "/auth/logout", "").statusCode()).isEqualTo(204);

        assertThat(jdbc.queryForObject("select count(*) from spring_session where principal_name = ?", Integer.class,
                login.userId())).isZero();
        assertThat(me(port, cookie).statusCode()).isEqualTo(401);
    }

    // ---------- time limits (S.2) ----------

    /** Makes a stored session older instead of waiting: {@code column} is moved into the past. */
    private void moveBack(Login login, String column, Duration age) {
        assertThat(jdbc.update("update spring_session set " + column + " = ? where principal_name = ?",   // fixed column names below
                Instant.now().minus(age).toEpochMilli(), login.userId())).isEqualTo(1);
    }

    @Test
    void loginEndsAfterThirtyMinutesWithoutActivity() throws Exception {
        var login = logIn();
        moveBack(login, "last_access_time", Duration.ofMinutes(29));
        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(200);   // and this request counts as activity

        assertThat(jdbc.queryForObject("select last_access_time from spring_session where principal_name = ?", Long.class,
                login.userId())).isGreaterThan(Instant.now().minusSeconds(60).toEpochMilli());

        moveBack(login, "last_access_time", Duration.ofMinutes(30).plusSeconds(1));
        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(401);
    }

    @Test
    void loginEndsAfterTwelveHoursEvenIfItIsUsedAllTheTime() throws Exception {
        var login = logIn();
        moveBack(login, "creation_time", Duration.ofHours(12).minusMinutes(1));
        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(200);

        moveBack(login, "creation_time", Duration.ofHours(12));   // last access was just now
        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(401);

        assertThat(jdbc.queryForObject("select count(*) from spring_session where principal_name = ?", Integer.class,
                login.userId())).isZero();   // ended, not only refused
    }

    @Test
    void unreadableSessionDataMeansLogInAgainNotAnError() throws Exception {
        var login = logIn();

        replaceStoredLogin(login, new byte[] {1, 2, 3});

        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(401);
    }

    /** Stands for an attack class: deserializing it would run its code. */
    static class Attack implements Serializable {
        static boolean codeWasRun;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            in.defaultReadObject();
            codeWasRun = true;
        }
    }

    @Test
    void foreignClassesInTheTableAreNeverRun() throws Exception {
        var login = logIn();
        replaceStoredLogin(login, new SerializingConverter().convert(new Attack()));

        assertThat(me(port, login.sessionCookie()).statusCode()).isEqualTo(401);
        assertThat(Attack.codeWasRun).isFalse();
    }
}
