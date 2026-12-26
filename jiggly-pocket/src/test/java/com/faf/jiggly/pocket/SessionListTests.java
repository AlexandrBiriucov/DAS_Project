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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** S.3: the list of logins (/auth/sessions). S.6: POST /auth/password, which ends the other logins too. L.3, L.4: audit log, recent activity. */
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
    private static final String PASSWORD = "supersecret123";
    private static final String NEW_PASSWORD = "a-much-better-password";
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
        return json(email, PASSWORD);
    }

    private static String json(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private static String change(String currentPassword, String newPassword) {
        return "{\"currentPassword\":\"" + currentPassword + "\",\"newPassword\":\"" + newPassword + "\"}";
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

    @Test
    void aCopiedCookieIsWorthlessAfterEndingOthers() throws Exception {
        var laptop = logIn(newUser(), FIREFOX);
        var copied = laptop.cookie("JSESSIONID");   // stolen: the thief is on the same session, not on another one

        assertThat(laptop.status("DELETE", "/auth/sessions/others")).isEqualTo(204);

        assertThat(laptop.cookie("JSESSIONID")).isNotEqualTo(copied);
        assertThat(laptop.status("GET", "/auth/me")).isEqualTo(200);
        try (var thief = HttpClient.newHttpClient()) {
            assertThat(thief.send(HttpRequest.newBuilder(laptop.uri("/auth/me")).header("Cookie", "JSESSIONID=" + copied).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        }
    }

    // ---------- change password (S.6) ----------

    @Test
    void changedPasswordWorksAtOnceAndOtherDevicesAreLoggedOut() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        var bob = logIn(newUser(), PHONE);

        var response = laptop.send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(laptop.status("GET", "/auth/me")).isEqualTo(200);
        assertThat(phone.status("GET", "/auth/me")).isEqualTo(401);
        assertThat(bob.status("GET", "/auth/me")).isEqualTo(200);
        assertThat(new Browser(PHONE).send("POST", "/auth/login", json(alice, PASSWORD)).statusCode()).isEqualTo(401);
        assertThat(new Browser(PHONE).send("POST", "/auth/login", json(alice, NEW_PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Test
    void refusedPasswordChangeChangesNothing() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var phone = logIn(alice, PHONE);
        record Case(String json, int status, String error) {}

        for (var c : List.of(
                new Case(change("wrong-password", NEW_PASSWORD), 401, "Current password is wrong"),
                new Case(change("wrong-password", "wrong-password"), 400, "The new password must be different"),   // says nothing about the real one
                new Case(change(PASSWORD, PASSWORD), 400, "The new password must be different"),
                new Case(change(PASSWORD, "short"), 400, "New password must be 8 to 128 characters"),
                new Case(change(PASSWORD, "x".repeat(129)), 400, "New password must be 8 to 128 characters"),
                new Case(change(PASSWORD, "\u00fc".repeat(40)), 400, "Password must be at most 72 bytes"),
                new Case("{\"newPassword\":\"" + NEW_PASSWORD + "\"}", 400, "Current password is required"),
                new Case("{\"currentPassword\":\"" + PASSWORD + "\"}", 400, "New password is required"))) {
            var response = laptop.send("POST", "/auth/password", c.json());
            assertThat(response.statusCode()).as(c.error()).isEqualTo(c.status());
            assertThat(response.body()).isEqualTo("{\"error\":\"" + c.error() + "\"}");
        }

        assertThat(phone.status("GET", "/auth/me")).isEqualTo(200);   // nobody was logged out
        assertThat(new Browser(PHONE).send("POST", "/auth/login", json(alice, PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Test
    void passwordChangeNeedsLoginAndCsrfToken() throws Exception {
        assertThat(new Browser(FIREFOX).send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD)).statusCode()).isEqualTo(401);

        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        var withoutToken = laptop.client.send(HttpRequest.newBuilder(laptop.uri("/auth/password"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(change(PASSWORD, NEW_PASSWORD))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(withoutToken.statusCode()).isEqualTo(403);
        assertThat(new Browser(PHONE).send("POST", "/auth/login", json(alice, PASSWORD)).statusCode()).isEqualTo(200);
    }

    @Test
    void adminPasswordMustStayLong() throws Exception {
        var admin = newUser();
        jdbc.update("update users set role = 'ADMIN' where email = ?", admin);
        var browser = logIn(admin, FIREFOX);

        var tooShort = browser.send("POST", "/auth/password", change(PASSWORD, "fifteen-chars-x"));
        assertThat(tooShort.statusCode()).isEqualTo(400);
        assertThat(tooShort.body()).isEqualTo("{\"error\":\"An admin password must have at least 16 characters\"}");
        assertThat(browser.send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD)).statusCode()).isEqualTo(204);
    }

    @Test
    void anOpenSessionIsNoWayAroundTheGuessingLimit() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);

        for (int i = 1; i <= 5; i++) {
            assertThat(laptop.send("POST", "/auth/password", change("wrong-" + i, NEW_PASSWORD)).statusCode()).isEqualTo(401);
        }

        var blocked = laptop.send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD));   // even the right one
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(blocked.body()).isEqualTo("{\"error\":\"Too many attempts. Try again in 1 minute\"}");
        assertThat(laptop.status("GET", "/auth/me")).isEqualTo(200);   // still logged in, nothing changed
        assertThat(new Browser(PHONE).send("POST", "/auth/login", json(alice)).statusCode()).isEqualTo(429);   // one common limit
    }

    @Test
    void aBadNewPasswordIsNotAWrongGuess() throws Exception {
        var laptop = logIn(newUser(), FIREFOX);

        for (int i = 0; i < 8; i++) {
            assertThat(laptop.send("POST", "/auth/password", change(PASSWORD, PASSWORD)).statusCode()).isEqualTo(400);
        }
        assertThat(laptop.send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD)).statusCode()).isEqualTo(204);
    }

    // ---------- audit log (L.3) ----------

    @Test
    void auditLogTellsTheWholeStoryWithoutPersonalData() throws Exception {
        var alice = newUser();
        new Browser(PHONE).send("POST", "/auth/login", json(alice, "wrong-password"));
        var laptop = logIn(alice, FIREFOX);
        laptop.send("DELETE", "/auth/sessions/" + logIn(alice, PHONE).ownId(), "");
        laptop.send("DELETE", "/auth/sessions/0000", "");   // didn't end anything: no event
        laptop.send("DELETE", "/auth/sessions/others", "");
        laptop.send("POST", "/auth/password", change("wrong-password", NEW_PASSWORD));
        laptop.send("POST", "/auth/password", change(PASSWORD, NEW_PASSWORD));
        laptop.send("POST", "/auth/logout", "");
        jdbc.update("update users set locked = true where email = ?", alice);
        new Browser(PHONE).send("POST", "/auth/login", json(alice, NEW_PASSWORD));

        assertThat(jdbc.queryForList("select type || ' ' || browser from audit_events where user_id = "
                + "(select id from users where email = ?) order by id", String.class, alice)).containsExactly(
                "REGISTERED Firefox", "LOGIN_FAILED Chrome", "LOGIN Firefox", "LOGIN Chrome", "OTHER_LOGIN_ENDED Firefox",
                "ALL_OTHER_LOGINS_ENDED Firefox", "PASSWORD_CHANGE_FAILED Firefox", "PASSWORD_CHANGED Firefox",
                "LOGOUT Firefox", "LOGIN_REFUSED_LOCKED Chrome");
        assertThat(jdbc.queryForList("select * from audit_events").toString())
                .doesNotContain("@test.com", "127.0.0.1", PASSWORD, NEW_PASSWORD, "wrong-password", "Mozilla");
    }

    @Test
    void failedLoginWithAnUnknownEmailIsRecordedWithoutTheEmail() throws Exception {
        var before = jdbc.queryForObject("select count(*) from audit_events where user_id is null", Integer.class);

        new Browser(PHONE).send("POST", "/auth/login", json("nobody-" + UUID.randomUUID() + "@test.com"));

        assertThat(jdbc.queryForObject("select count(*) from audit_events where user_id is null and type = 'LOGIN_FAILED'",
                Integer.class)).isEqualTo(before + 1);
    }

    // ---------- recent activity (L.4) ----------

    private JsonNode activity(Browser browser, String query) throws Exception {
        var response = browser.send("GET", "/auth/activity" + query, "");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** Adds events numbered from..to (in the column "browser"), so that a test can see which ones come back. */
    private void addEvents(String email, int from, int to) {
        for (int i = from; i <= to; i++) {
            jdbc.update("insert into audit_events (type, user_id, browser, system, created_at) "
                    + "select 'LOGOUT', id, ?, 'Windows', now() from users where email = ?", "n" + i, email);
        }
    }

    private static List<String> browsers(JsonNode page) {
        return page.get("events").valueStream().map(event -> event.get("browser").asString()).toList();
    }

    @Test
    void activityShowsOnlyMyOwnEventsNewestFirst() throws Exception {
        var alice = newUser();
        new Browser(PHONE).send("POST", "/auth/login", json(alice, "wrong-password"));
        var laptop = logIn(alice, FIREFOX);
        var bobsEmail = newUser();
        var bob = logIn(bobsEmail, PHONE);
        var bobsId = jdbc.queryForObject("select id::text from users where email = ?", String.class, bobsEmail);

        var page = activity(laptop, "?userId=" + bobsId + "&user=" + bobsId);   // asking for Bob changes nothing

        assertThat(page.propertyNames()).containsExactlyInAnyOrder("events", "page", "total", "totalPages");
        assertThat(page.get("events").valueStream().map(e -> e.get("type").asString() + " " + e.get("browser").asString()
                + " " + e.get("system").asString())).containsExactly(
                "LOGIN Firefox Windows", "LOGIN_FAILED Chrome Android", "REGISTERED Firefox Windows");
        var newest = page.get("events").get(0);
        assertThat(newest.propertyNames()).containsExactlyInAnyOrder("type", "browser", "system", "byAdmin", "createdAt");
        assertThat(Instant.parse(newest.get("createdAt").asString())).isBetween(Instant.now().minusSeconds(60), Instant.now());
        assertThat(activity(bob, "").get("total").asInt()).isEqualTo(2);
    }

    @Test
    void activityPagesNeitherSkipNorRepeatAnEvent() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        jdbc.update("delete from audit_events where user_id = (select id from users where email = ?)", alice);

        var empty = activity(laptop, "");
        assertThat(empty.get("events").size() + empty.get("total").asInt() + empty.get("totalPages").asInt()).isZero();

        addEvents(alice, 1, 20);   // exactly one full page
        assertThat(activity(laptop, "").get("totalPages").asInt()).isEqualTo(1);
        assertThat(browsers(activity(laptop, "?page=1"))).isEmpty();

        addEvents(alice, 21, 45);
        var all = new ArrayList<String>();
        for (int i = 0; i < 3; i++) {
            var page = activity(laptop, "?page=" + i);
            assertThat(page.get("page").asInt()).isEqualTo(i);
            assertThat(page.get("total").asInt()).isEqualTo(45);
            assertThat(page.get("totalPages").asInt()).isEqualTo(3);
            assertThat(browsers(page)).hasSize(i < 2 ? 20 : 5);
            all.addAll(browsers(page));
        }
        assertThat(all).isEqualTo(IntStream.iterate(45, i -> i >= 1, i -> i - 1).mapToObj(i -> "n" + i).toList());
        assertThat(browsers(activity(laptop, "?page=1000000"))).isEmpty();
    }

    @Test
    void activitySaysThatAnAdminDidItButNotWhich() throws Exception {
        var alice = newUser();
        var adminsEmail = newUser();
        var adminsId = jdbc.queryForObject("select id::text from users where email = ?", String.class, adminsEmail);
        var laptop = logIn(alice, FIREFOX);
        jdbc.update("insert into audit_events (type, user_id, actor_id, browser, system, created_at) "
                + "select 'ACCOUNT_UNLOCKED', id, ?::uuid, 'Chrome', 'Linux', now() from users where email = ?", adminsId, alice);

        var response = laptop.send("GET", "/auth/activity", "");

        var events = JSON.readTree(response.body()).get("events");
        assertThat(events.get(0).get("type").asString()).isEqualTo("ACCOUNT_UNLOCKED");
        assertThat(events.get(0).get("byAdmin").asBoolean()).isTrue();
        assertThat(events.get(1).get("byAdmin").asBoolean()).isFalse();
        assertThat(response.body()).doesNotContain(adminsId, adminsEmail);
    }

    @Test
    void activityNeedsLoginAndAValidPage() throws Exception {
        var anonymous = new Browser(FIREFOX).send("GET", "/auth/activity", "");
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(anonymous.body()).isEqualTo("{\"error\":\"Not logged in\"}");

        var laptop = logIn(newUser(), FIREFOX);
        record Case(String page, String error) {}
        for (var c : List.of(new Case("-1", "Page must not be negative"), new Case("1000001", "Page is too large"),
                new Case("abc", "Bad request"), new Case("99999999999", "Bad request"))) {
            var response = laptop.send("GET", "/auth/activity?page=" + c.page(), "");
            assertThat(response.statusCode()).as(c.page()).isEqualTo(400);   // never a 500
            assertThat(response.body()).isEqualTo("{\"error\":\"" + c.error() + "\"}");
        }
    }

    // ---------- file actions in the activity (F.3) ----------

    private HttpResponse<String> upload(Browser browser, String fileName, String content) throws Exception {
        return browser.client.send(HttpRequest.newBuilder(browser.uri("/files/upload")).header("User-Agent", browser.userAgent)
                .header("X-XSRF-TOKEN", browser.cookie("XSRF-TOKEN")).header("Content-Type", "multipart/form-data; boundary=b")
                .POST(HttpRequest.BodyPublishers.ofString("--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        + fileName + "\"\r\n\r\n" + content + "\r\n--b--\r\n")).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> types(JsonNode page) {
        return page.get("events").valueStream().map(event -> event.get("type").asString()).toList();
    }

    @Test
    void fileActionsAreRecordedWithoutSayingWhichFile() throws Exception {
        var alice = logIn(newUser(), FIREFOX);
        var bob = logIn(newUser(), PHONE);

        var id = JSON.readTree(upload(alice, "medical-results.txt", "private").body()).get("id").asString();
        assertThat(upload(alice, "fake.png", "not a picture").statusCode()).isEqualTo(415);        // refused: no event
        assertThat(bob.status("GET", "/files/" + id)).isEqualTo(404);                              // not Bob's: no event for anybody
        assertThat(bob.status("DELETE", "/files/" + id)).isEqualTo(404);
        assertThat(alice.status("GET", "/files/" + id)).isEqualTo(200);
        assertThat(alice.send("PUT", "/files/" + id + "/name", "{\"name\":\"new-private-name\"}").statusCode()).isEqualTo(204);
        assertThat(alice.send("PUT", "/files/" + id + "/name", "{\"name\":\"\"}").statusCode()).isEqualTo(400);   // refused: no event
        assertThat(alice.status("DELETE", "/files/" + id)).isEqualTo(204);
        assertThat(alice.status("DELETE", "/files/" + id)).isEqualTo(404);                         // already gone

        assertThat(types(activity(alice, "?kind=FILES"))).containsExactly("FILE_DELETED", "FILE_RENAMED", "FILE_DOWNLOADED", "FILE_UPLOADED");
        assertThat(types(activity(bob, "?kind=FILES"))).isEmpty();
        assertThat(jdbc.queryForList("select * from audit_events").toString()).doesNotContain("medical-results", "new-private-name", id);
    }

    @Test
    void activityTabsFilterBeforeThePagesAreMade() throws Exception {
        var alice = newUser();
        var laptop = logIn(alice, FIREFOX);
        upload(laptop, "a.txt", "text");
        addEvents(alice, 1, 25);   // newer than the upload, so on the first page of "all" it isn't visible

        assertThat(types(activity(laptop, ""))).hasSize(20).doesNotContain("FILE_UPLOADED");
        var files = activity(laptop, "?kind=FILES");
        assertThat(types(files)).containsExactly("FILE_UPLOADED");
        assertThat(files.get("total").asInt()).isEqualTo(1);
        assertThat(files.get("totalPages").asInt()).isEqualTo(1);
        var account = activity(laptop, "?kind=ACCOUNT&page=1");
        assertThat(types(account)).hasSize(7).doesNotContain("FILE_UPLOADED").endsWith("LOGIN", "REGISTERED");
        assertThat(account.get("total").asInt()).isEqualTo(27);

        for (var bad : List.of("SHARING", "files", "%27%20or%201=1")) {
            assertThat(laptop.status("GET", "/auth/activity?kind=" + bad)).as(bad).isEqualTo(400);
        }
    }
}
