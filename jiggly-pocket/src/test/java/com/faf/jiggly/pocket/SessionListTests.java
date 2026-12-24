package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** S.3: GET /auth/sessions, DELETE /auth/sessions/{id}, DELETE /auth/sessions/others. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads"
        })
@Import(TestcontainersConfiguration.class)
class SessionListTests {

    private static final String FIREFOX = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:146.0) Gecko/20100101 Firefox/146.0";
    private static final String PHONE = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        final String userAgent;

        Browser(String userAgent) {
            this.userAgent = userAgent;
        }

        HttpResponse<String> send(String method, String path, String json) throws Exception {
            if (cookie("XSRF-TOKEN") == null) {
                client.send(HttpRequest.newBuilder(uri("/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
            }
            return client.send(HttpRequest.newBuilder(uri(path)).header("User-Agent", userAgent)
                    .header("X-XSRF-TOKEN", cookie("XSRF-TOKEN")).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        }

        int status(String method, String path) throws Exception {
            return send(method, path, "").statusCode();
        }

        JsonNode logins() throws Exception {
            var response = send("GET", "/auth/sessions", "");
            assertThat(response.statusCode()).isEqualTo(200);
            return JSON.readTree(response.body());
        }

        /** The id of this browser's own login. */
        String ownId() throws Exception {
            return logins().valueStream().filter(login -> login.get("current").asBoolean()).findFirst().orElseThrow()
                    .get("id").asString();
        }

        String cookie(String name) {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name) && !c.getValue().isEmpty())
                    .map(HttpCookie::getValue).findFirst().orElse(null);
        }

        private URI uri(String path) {
            return URI.create("http://localhost:" + port + path);
        }
    }

    private static String json(String email) {
        return "{\"email\":\"" + email + "\",\"password\":\"supersecret123\"}";
    }

    private String newUser() throws Exception {
        var email = "user-" + UUID.randomUUID() + "@test.com";
        assertThat(new Browser(FIREFOX).send("POST", "/auth/register", json(email)).statusCode()).isEqualTo(201);
        return email;
    }

    private Browser logIn(String email, String userAgent) throws Exception {
        var browser = new Browser(userAgent);
        assertThat(browser.send("POST", "/auth/login", json(email)).statusCode()).isEqualTo(200);
        return browser;
    }

    @Test
    void listShowsOnlyMyLoginsAndNothingSecret() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        logIn(newUser(), PHONE);   // somebody else

        var response = laptop.send("GET", "/auth/sessions", "");
        var logins = JSON.readTree(response.body());

        assertThat(logins.size()).isEqualTo(2);
        assertThat(logins.get(0).propertyNames()).containsExactlyInAnyOrder(
                "id", "browser", "system", "loggedInAt", "lastActiveAt", "current");
        assertThat(logins.get(0).get("current").asBoolean()).isTrue();   // this one first
        assertThat(logins.get(0).get("browser").asString() + " " + logins.get(0).get("system").asString()).isEqualTo("Firefox Windows");
        assertThat(logins.get(1).get("current").asBoolean()).isFalse();
        assertThat(logins.get(1).get("browser").asString() + " " + logins.get(1).get("system").asString()).isEqualTo("Chrome Android");
        assertThat(Instant.parse(logins.get(1).get("loggedInAt").asString())).isBetween(Instant.now().minusSeconds(60), Instant.now());

        // never a real session id: with it (and the key) a cookie could be built
        var sessionIds = jdbc.queryForList("select session_id from spring_session", String.class);
        assertThat(sessionIds).isNotEmpty().noneMatch(id -> response.body().contains(id));
        assertThat(phone.logins().size()).isEqualTo(2);
    }

    @Test
    void endingOneLoginThrowsOnlyThatDeviceOut() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        var tablet = logIn(alice, PHONE);

        assertThat(laptop.status("DELETE", "/auth/sessions/" + phone.ownId())).isEqualTo(204);

        assertThat(phone.status("GET", "/auth/me")).isEqualTo(401);
        assertThat(tablet.status("GET", "/auth/me")).isEqualTo(200);
        assertThat(laptop.logins().size()).isEqualTo(2);
    }

    @Test
    void endingAllOthersKeepsOnlyThisLogin() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        var tablet = logIn(alice, PHONE);
        var bob = logIn(newUser(), FIREFOX);

        assertThat(laptop.status("DELETE", "/auth/sessions/others")).isEqualTo(204);

        assertThat(phone.status("GET", "/auth/me")).isEqualTo(401);
        assertThat(tablet.status("GET", "/auth/me")).isEqualTo(401);
        assertThat(laptop.logins().size()).isEqualTo(1);
        assertThat(bob.status("GET", "/auth/me")).isEqualTo(200);
        assertThat(laptop.status("DELETE", "/auth/sessions/others")).isEqualTo(204);   // nothing left to end: fine
    }

    @Test
    void nobodyCanEndSomebodyElsesLogin() throws Exception {
        var alice = logIn(newUser(), FIREFOX);
        var bob = logIn(newUser(), PHONE);

        for (var id : List.of(alice.ownId(), "abc", UUID.randomUUID().toString())) {
            var response = bob.send("DELETE", "/auth/sessions/" + id, "");
            assertThat(response.statusCode()).as(id).isEqualTo(404);   // the same answer as for an id that doesn't exist
            assertThat(response.body()).isEqualTo("{\"error\":\"Not found\"}");
        }
        assertThat(alice.status("GET", "/auth/me")).isEqualTo(200);
    }

    @Test
    void theCurrentLoginIsEndedWithLogout() throws Exception {
        var laptop = logIn(newUser(), FIREFOX);

        assertThat(laptop.status("DELETE", "/auth/sessions/" + laptop.ownId())).isEqualTo(409);

        assertThat(laptop.status("GET", "/auth/me")).isEqualTo(200);
    }

    @Test
    void needsLoginAndCsrfToken() throws Exception {
        assertThat(new Browser(FIREFOX).status("GET", "/auth/sessions")).isEqualTo(401);
        assertThat(new Browser(FIREFOX).status("DELETE", "/auth/sessions/others")).isEqualTo(401);

        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        for (var path : List.of("/auth/sessions/others", "/auth/sessions/" + phone.ownId())) {
            var withoutToken = laptop.client.send(HttpRequest.newBuilder(laptop.uri(path)).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(withoutToken.statusCode()).as(path).isEqualTo(403);
        }
        assertThat(phone.status("GET", "/auth/me")).isEqualTo(200);
    }

    @Test
    void loginsThatAreOverAreNotShown() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        for (var column : List.of("last_access_time", "creation_time")) {
            logIn(alice, PHONE);
            var age = column.equals("creation_time") ? Duration.ofHours(12) : Duration.ofMinutes(31);
            // the newest session of this user is the one just created
            assertThat(jdbc.update("update spring_session set " + column + " = ? where primary_id = (select primary_id "
                            + "from spring_session where principal_name = (select id::text from users where email = ?) "
                            + "order by creation_time desc limit 1)",
                    Instant.now().minus(age).toEpochMilli(), alice)).isEqualTo(1);
            assertThat(laptop.logins().size()).as(column).isEqualTo(1);
        }
    }
}
