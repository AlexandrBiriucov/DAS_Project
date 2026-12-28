package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.adapter.in.http.AdminController;
import com.faf.jiggly.pocket.adapter.in.http.AuthenticatedUser;
import com.faf.jiggly.pocket.adapter.in.http.FileController;
import com.faf.jiggly.pocket.adapter.in.http.FolderController;
import com.faf.jiggly.pocket.domain.model.AuditEventType;
import com.faf.jiggly.pocket.domain.usecase.AdminService;
import com.faf.jiggly.pocket.domain.usecase.TotpTestCodes;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** R.3: who may do what, over real HTTP. The admin is created from the configuration, like on a real server. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads",
                "server.servlet.session.cookie.secure=false",
                "jiggly.admin.email=admin@jiggly.local",
                "jiggly.admin.password=test-only-admin-password"
        })
@Import(TestcontainersConfiguration.class)
class RoleAccessTests {

    private static final String PASSWORD = "supersecret123";
    private static final String FORBIDDEN = "{\"error\":\"Forbidden\"}";
    private static final String TURN_ON_2FA = "{\"error\":\"Turn on two-factor authentication first\"}";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FileController fileController;

    @Autowired
    private FolderController folderController;

    @Autowired
    private AdminController adminController;

    @Autowired
    private AdminService adminService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    /** One browser: its own cookies. */
    private class Browser {
        final CookieManager cookies = new CookieManager();
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        /** Sends the current CSRF token with every request, so a 403 never comes from a missing token. */
        HttpResponse<String> send(String method, String path, String contentType, String body) throws Exception {
            if (csrf() == null) {
                client.send(HttpRequest.newBuilder(uri("/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
            }
            var request = HttpRequest.newBuilder(uri(path)).header("X-XSRF-TOKEN", csrf()).method(method,
                    body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (contentType != null) {
                request.header("Content-Type", contentType);
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> send(String method, String path) throws Exception {
            return send(method, path, null, null);
        }

        HttpResponse<String> json(String path, String email, String password) throws Exception {
            return send("POST", path, "application/json",
                    "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
        }

        HttpResponse<String> code(String path, String code) throws Exception {
            return send("POST", path, "application/json", "{\"code\":\"" + code + "\"}");
        }

        HttpResponse<String> upload(String content) throws Exception {
            return send("POST", "/files/upload", "multipart/form-data; boundary=b", "--b\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"note.txt\"\r\n\r\n" + content + "\r\n--b--\r\n");
        }

        private String csrf() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(c -> c.getName().equals("XSRF-TOKEN") && !c.getValue().isEmpty())
                    .map(HttpCookie::getValue).findFirst().orElse(null);
        }

        private URI uri(String path) {
            return URI.create("http://localhost:" + port + path);
        }
    }

    /** Logged in as admin with 2FA, freshly set up each time (so no test has to wait for the next code). */
    private Browser admin() throws Exception {
        var browser = adminWithout2fa();
        turnOn2fa(browser);
        return browser;
    }

    /** Returns the secret, i.e. what the authenticator app holds. */
    private String turnOn2fa(Browser browser) throws Exception {
        var secret = JSON.readTree(browser.send("POST", "/auth/2fa/setup").body()).get("secret").asString();
        assertThat(browser.code("/auth/2fa/confirm", TotpTestCodes.currentCode(secret)).statusCode()).isEqualTo(204);
        return secret;
    }

    private Browser adminWithout2fa() throws Exception {
        jdbc.update("update users set totp_enabled = false, totp_secret = null, totp_pending_secret = null, "
                + "totp_last_step = null where email = 'admin@jiggly.local'");
        var browser = new Browser();
        assertThat(browser.json("/auth/login", "admin@jiggly.local", "test-only-admin-password").statusCode()).isEqualTo(200);
        return browser;
    }

    private Browser user(String email) throws Exception {
        var browser = new Browser();
        assertThat(browser.json("/auth/register", email, PASSWORD).statusCode()).isEqualTo(201);
        assertThat(browser.json("/auth/login", email, PASSWORD).statusCode()).isEqualTo(200);
        return browser;
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@test.com";
    }

    private static String idIn(HttpResponse<String> response) {
        return response.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminCanNotUseAnyFileEndpoint() throws Exception {
        var alice = user(uniqueEmail());
        var fileId = idIn(alice.upload("private"));
        var admin = admin();

        for (var response : List.of(
                admin.send("GET", "/files"),
                admin.upload("from the admin"),
                admin.send("GET", "/files/" + fileId),
                admin.send("PUT", "/files/" + fileId + "/favourite", "application/json", "{\"favourite\":true}"),
                admin.send("PUT", "/files/" + fileId + "/name", "application/json", "{\"name\":\"x\"}"),
                admin.send("PUT", "/files/" + fileId + "/folder", "application/json", "{\"folderId\":\"" + UUID.randomUUID() + "\"}"),
                admin.send("DELETE", "/files/" + fileId + "/folder"),
                admin.send("DELETE", "/files/" + fileId),
                admin.send("GET", "/folders"),
                admin.send("POST", "/folders", "application/json", "{\"name\":\"x\"}"),
                admin.send("PUT", "/folders/" + UUID.randomUUID() + "/name", "application/json", "{\"name\":\"x\"}"),
                admin.send("PUT", "/folders/" + UUID.randomUUID() + "/favourite", "application/json", "{\"favourite\":true}"),
                admin.send("DELETE", "/folders/" + UUID.randomUUID()))) {
            assertThat(response.statusCode()).as(response.request().method() + " " + response.uri().getPath()).isEqualTo(403);
            assertThat(response.body()).isEqualTo(FORBIDDEN);
        }

        // nothing happened to the user's file
        assertThat(alice.send("GET", "/files/" + fileId).body()).isEqualTo("private");
    }

    @Test
    void adminAreaIsOnlyForAdmins() throws Exception {
        for (var path : List.of("/admin", "/admin/users", "/admin/any/thing")) {
            assertThat(new Browser().send("GET", path).statusCode()).as("not logged in: " + path).isEqualTo(401);
            var asUser = user(uniqueEmail()).send("GET", path);
            assertThat(asUser.statusCode()).as("user: " + path).isEqualTo(403);
            assertThat(asUser.body()).isEqualTo(FORBIDDEN);
        }
        assertThat(user(uniqueEmail()).send("POST", "/admin/users").statusCode()).isEqualTo(403);
        assertThat(admin().send("GET", "/admin/any/thing").statusCode()).isEqualTo(404);   // allowed in, nothing there
    }

    @Test
    void bothRolesManageTheirOwnAccount() throws Exception {
        assertThat(user(uniqueEmail()).send("GET", "/auth/me").body()).contains("\"role\":\"USER\"");

        var admin = adminWithout2fa();
        assertThat(admin.send("GET", "/auth/me").body()).contains("\"role\":\"ADMIN\"");
        assertThat(admin.send("POST", "/auth/2fa/setup").statusCode()).isEqualTo(200);
        assertThat(admin.send("POST", "/auth/logout").statusCode()).isEqualTo(204);
        assertThat(admin.send("GET", "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void aChangedRoleTakesEffectAtOnceInAnOpenSession() throws Exception {
        var email = uniqueEmail();
        var browser = user(email);
        assertThat(browser.send("GET", "/files").statusCode()).isEqualTo(200);

        jdbc.update("update users set role = 'ADMIN' where email = ?", email);
        assertThat(browser.send("GET", "/files").statusCode()).isEqualTo(403);
        assertThat(browser.send("GET", "/admin/any/thing").body()).isEqualTo(TURN_ON_2FA);   // an admin now, but no 2FA

        jdbc.update("update users set role = 'USER' where email = ?", email);
        assertThat(browser.send("GET", "/files").statusCode()).isEqualTo(200);
        assertThat(browser.send("GET", "/admin/any/thing").statusCode()).isEqualTo(403);
    }

    @Test
    void sessionOfADeletedAccountIsWorthless() throws Exception {
        var email = uniqueEmail();
        var browser = user(email);

        jdbc.update("delete from users where email = ?", email);

        assertThat(browser.send("GET", "/files").statusCode()).isEqualTo(401);
        assertThat(browser.send("GET", "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void theControllerRefusesAdminsEvenWithoutTheUrlRules() {
        // calls the controller directly, past SecurityConfig: only @PreAuthorize is left
        var principal = new AuthenticatedUser(UUID.randomUUID().toString());

        for (var authorities : List.of(AuthorityUtils.createAuthorityList("ROLE_ADMIN"), AuthorityUtils.NO_AUTHORITIES)) {
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
            assertThatThrownBy(() -> fileController.download(principal, UUID.randomUUID().toString(), null))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> folderController.list(principal)).isInstanceOf(AccessDeniedException.class);
        }
    }

    // ---------- GET /admin/stats (R.4a) ----------

    @Test
    void statsCountUsersLocksTwoFactorAndFiles() throws Exception {
        // other tests use the same database, so only the difference is checked
        var before = adminService.stats();

        var alice = uniqueEmail();
        var bob = uniqueEmail();
        var carol = uniqueEmail();
        var aliceBrowser = user(alice);
        user(bob);
        user(carol);
        for (int i = 1; i <= 4; i++) {
            assertThat(aliceBrowser.upload("file " + i).statusCode()).isEqualTo(201);
        }
        jdbc.update("update users set locked = true where email in (?, ?)", alice, bob);
        jdbc.update("update users set totp_enabled = true, totp_secret = 'x' where email = ?", carol);

        // four different numbers on purpose: swapped values in Stats would be noticed
        var after = adminService.stats();
        assertThat(after.users() - before.users()).as("users").isEqualTo(3);
        assertThat(after.locked() - before.locked()).as("locked").isEqualTo(2);
        assertThat(after.withTwoFactor() - before.withTwoFactor()).as("withTwoFactor").isEqualTo(1);
        assertThat(after.files() - before.files()).as("files").isEqualTo(4);
    }

    @Test
    void statsAreOnlyForAdminsAndHoldOnlyNumbers() throws Exception {
        assertThat(new Browser().send("GET", "/admin/stats").statusCode()).isEqualTo(401);

        var asUser = user(uniqueEmail()).send("GET", "/admin/stats");
        assertThat(asUser.statusCode()).isEqualTo(403);
        assertThat(asUser.body()).isEqualTo(FORBIDDEN);

        var asAdmin = admin().send("GET", "/admin/stats");
        assertThat(asAdmin.statusCode()).isEqualTo(200);
        // exactly these five names, each with a number: nothing else can slip in unnoticed
        assertThat(asAdmin.body().replaceAll("[{}]", "").split(",")).hasSize(5)
                .allMatch(field -> field.matches("\"(users|locked|withTwoFactor|files|failedLogins)\":\\d+"))
                .doesNotHaveDuplicates();
    }

    @Test
    void statsRefuseUsersEvenWithoutTheUrlRules() {
        // calls the controller directly, past SecurityConfig: only @PreAuthorize is left
        var principal = new AuthenticatedUser(UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList("ROLE_USER")));

        assertThatThrownBy(() -> adminController.stats()).isInstanceOf(AccessDeniedException.class);
    }

    // ---------- GET /admin/users (R.4a) ----------

    @Test
    void userListIsOnlyForAdmins() throws Exception {
        assertThat(new Browser().send("GET", "/admin/users").statusCode()).isEqualTo(401);
        var asUser = user(uniqueEmail()).send("GET", "/admin/users");
        assertThat(asUser.statusCode()).isEqualTo(403);
        assertThat(asUser.body()).isEqualTo(FORBIDDEN);

        // past SecurityConfig: only @PreAuthorize is left
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(UUID.randomUUID().toString()), null, AuthorityUtils.createAuthorityList("ROLE_USER")));
        assertThatThrownBy(() -> adminController.users("", 0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void userListShowsOnlyHarmlessFields() throws Exception {
        var email = "000-" + uniqueEmail();   // sorted first, so it is on page 0
        user(email);
        jdbc.update("update users set locked = true, totp_enabled = true, totp_secret = 'the-secret' where email = ?", email);
        var hash = jdbc.queryForObject("select password_hash from users where email = ?", String.class, email);

        var response = admin().send("GET", "/admin/users");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).doesNotContain(hash, "the-secret");
        var row = JSON.readTree(response.body()).get("users").valueStream()
                .filter(user -> user.get("email").asString().equals(email)).findFirst().orElseThrow();
        assertThat(row.propertyNames()).containsExactlyInAnyOrder(
                "id", "email", "role", "locked", "twoFactorEnabled", "createdAt", "fileCount");
        assertThat(row.get("role").asString()).isEqualTo("USER");
        assertThat(row.get("locked").asBoolean()).isTrue();
        assertThat(row.get("twoFactorEnabled").asBoolean()).isTrue();
    }

    @Test
    void userListCountsEachUsersOwnFiles() throws Exception {
        var alice = "001-a-" + uniqueEmail();   // sorted first, so all three are on page 0
        var bob = "001-b-" + uniqueEmail();
        var carol = "001-c-" + uniqueEmail();
        var aliceBrowser = user(alice);
        var bobBrowser = user(bob);
        user(carol);
        for (int i = 0; i < 3; i++) {
            assertThat(aliceBrowser.upload("secret plans").statusCode()).isEqualTo(201);
        }
        assertThat(bobBrowser.upload("one file").statusCode()).isEqualTo(201);

        var body = admin().send("GET", "/admin/users").body();

        var counts = new HashMap<String, Integer>();
        JSON.readTree(body).get("users").forEach(user -> counts.put(user.get("email").asString(), user.get("fileCount").asInt()));
        assertThat(counts).containsEntry(alice, 3).containsEntry(bob, 1).containsEntry(carol, 0);
        assertThat(body).doesNotContain("note.txt");   // how many, never which
    }

    @Test
    void userListNeedsThreeQueriesNotOnePerUser() {
        for (int i = 0; i < 21; i++) {
            jdbc.update("insert into users (id, email, password_hash) values (?, ?, 'x')", UUID.randomUUID(), uniqueEmail());
        }
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            assertThat(adminService.users("", 0).users()).hasSize(20);
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);   // the page, the total, the file counts
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void pagesShowEveryAccountExactlyOnce() throws Exception {
        for (int i = 0; i < 21; i++) {   // more than one page of 20
            jdbc.update("insert into users (id, email, password_hash) values (?, ?, 'x')", UUID.randomUUID(), uniqueEmail());
        }
        var admin = admin();
        var first = JSON.readTree(admin.send("GET", "/admin/users").body());
        assertThat(first.get("users").size()).isEqualTo(20);

        var emails = new ArrayList<String>();
        for (int page = 0; page < first.get("totalPages").asInt(); page++) {
            JSON.readTree(admin.send("GET", "/admin/users?page=" + page).body()).get("users")
                    .forEach(user -> emails.add(user.get("email").asString()));
        }
        assertThat(emails).hasSize(first.get("totalUsers").asInt()).doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(jdbc.queryForList("select email from users", String.class));
    }

    @Test
    void badPageIsAClientErrorAndTheSizeCanNotBeChosen() throws Exception {
        var admin = admin();

        var negative = admin.send("GET", "/admin/users?page=-1");
        assertThat(negative.statusCode()).isEqualTo(400);
        assertThat(negative.body()).isEqualTo("{\"error\":\"Page must not be negative\"}");
        for (var page : List.of("abc", "1.5", "99999999999")) {
            var response = admin.send("GET", "/admin/users?page=" + page);
            assertThat(response.statusCode()).as(page).isEqualTo(400);
            assertThat(response.body()).as(page).isEqualTo("{\"error\":\"Bad request\"}");
        }

        var tooLarge = admin.send("GET", "/admin/users?page=" + Integer.MAX_VALUE);   // used to be a 500
        assertThat(tooLarge.statusCode()).isEqualTo(400);
        assertThat(tooLarge.body()).isEqualTo("{\"error\":\"Page is too large\"}");

        var farAway = admin.send("GET", "/admin/users?page=1000000");
        assertThat(farAway.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(farAway.body()).get("users").size()).isZero();

        for (int i = 0; i < 21; i++) {
            jdbc.update("insert into users (id, email, password_hash) values (?, ?, 'x')", UUID.randomUUID(), uniqueEmail());
        }
        var tooMuch = admin.send("GET", "/admin/users?size=1000");
        assertThat(JSON.readTree(tooMuch.body()).get("users").size()).isEqualTo(20);   // "size" is ignored
    }

    // ---------- GET /admin/users?search= (R.4a) ----------

    private void insertUser(String email) {
        jdbc.update("insert into users (id, email, password_hash) values (?, ?, 'x')", UUID.randomUUID(), email);
    }

    /** The emails found, through HTTP with the text URL-encoded. */
    private List<String> search(String text) throws Exception {
        var response = admin().send("GET", "/admin/users?search=" + URLEncoder.encode(text, StandardCharsets.UTF_8));
        assertThat(response.statusCode()).as(text).isEqualTo(200);
        return JSON.readTree(response.body()).get("users").valueStream().map(user -> user.get("email").asString()).toList();
    }

    @Test
    void searchFindsAPartOfTheEmail() throws Exception {
        var mark = UUID.randomUUID().toString();   // only in these two emails
        insertUser("ali-" + mark + "@test.com");
        insertUser("bob-" + mark + "@test.com");

        assertThat(search(mark)).containsExactly("ali-" + mark + "@test.com", "bob-" + mark + "@test.com");
        assertThat(search("ali-" + mark)).containsExactly("ali-" + mark + "@test.com");
        assertThat(search("  ALI-" + mark.toUpperCase() + " ")).containsExactly("ali-" + mark + "@test.com");
        assertThat(search(UUID.randomUUID().toString())).isEmpty();
    }

    @Test
    void emptySearchMeansAllAccounts() throws Exception {
        var all = jdbc.queryForObject("select count(*) from users", Integer.class);
        for (var query : List.of("", "?search=", "?search=%20%20")) {
            var body = JSON.readTree(admin().send("GET", "/admin/users" + query).body());
            assertThat(body.get("totalUsers").asInt()).as(query).isEqualTo(all);
        }
    }

    @Test
    void searchTextIsNeverSqlOrAWildcard() throws Exception {
        var mark = UUID.randomUUID().toString();
        insertUser("a_b-" + mark + "@test.com");
        insertUser("a%b-" + mark + "@test.com");
        insertUser("axb-" + mark + "@test.com");

        // as wildcards, both would find all three
        assertThat(search("a_b-" + mark)).containsExactly("a_b-" + mark + "@test.com");
        assertThat(search("a%b-" + mark)).containsExactly("a%b-" + mark + "@test.com");
        for (var attack : List.of("' or 1=1 --", "'; drop table users; --", "\\' or ''='")) {
            assertThat(search(attack)).as(attack).isEmpty();
        }
    }

    @Test
    void searchHasItsOwnPages() throws Exception {
        var mark = UUID.randomUUID().toString();
        for (int i = 10; i < 31; i++) {   // 21 matches
            insertUser(i + "-" + mark + "@test.com");
        }

        var second = JSON.readTree(admin().send("GET", "/admin/users?page=1&search=" + mark).body());

        assertThat(second.get("totalUsers").asInt()).isEqualTo(21);
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        assertThat(second.get("users").size()).isEqualTo(1);
        assertThat(second.get("users").get(0).get("email").asString()).isEqualTo("30-" + mark + "@test.com");
    }

    @Test
    void faultySearchIsAClientError() throws Exception {
        var admin = admin();
        assertThat(admin.send("GET", "/admin/users?search=" + "a".repeat(254)).statusCode()).isEqualTo(200);

        var tooLong = admin.send("GET", "/admin/users?search=" + "a".repeat(255));
        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(tooLong.body()).isEqualTo("{\"error\":\"Search text is too long\"}");
        for (var control : List.of("%00", "a%0Ab", "%7F")) {
            assertThat(admin.send("GET", "/admin/users?search=" + control).statusCode()).as(control).isEqualTo(400);
        }
    }

    // ---------- POST /admin/users/{id}/lock and /unlock (R.4b) ----------

    private boolean isLocked(String email) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select locked from users where email = ?", Boolean.class, email));
    }

    private String idOf(String email) {
        return jdbc.queryForObject("select id from users where email = ?", UUID.class, email).toString();
    }

    @Test
    void adminLocksAndUnlocksExactlyOneUser() throws Exception {
        var alice = uniqueEmail();
        var bob = uniqueEmail();
        insertUser(alice);
        insertUser(bob);
        var admin = admin();

        for (int i = 0; i < 2; i++) {   // the second time changes nothing and is not an error
            var response = admin.send("POST", "/admin/users/" + idOf(alice) + "/lock");
            assertThat(response.statusCode()).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(isLocked(alice)).isTrue();
        }
        assertThat(isLocked(bob)).isFalse();

        assertThat(admin.send("POST", "/admin/users/" + idOf(alice) + "/unlock").statusCode()).isEqualTo(204);
        assertThat(isLocked(alice)).isFalse();

        // the audit log says which admin did it
        assertThat(jdbc.queryForList("select type || ' ' || actor_id from audit_events where user_id = ?::uuid order by id",
                String.class, idOf(alice))).containsExactly(
                "ACCOUNT_LOCKED " + idOf("admin@jiggly.local"), "ACCOUNT_LOCKED " + idOf("admin@jiggly.local"),
                "ACCOUNT_UNLOCKED " + idOf("admin@jiggly.local"));
    }

    @Test
    void adminAccountsCanNotBeLockedNotEvenTheOwn() throws Exception {
        var other = uniqueEmail();
        insertUser(other);
        jdbc.update("update users set role = 'ADMIN' where email = ?", other);
        var admin = admin();

        for (var email : List.of("admin@jiggly.local", other)) {
            for (var action : List.of("lock", "unlock")) {
                var response = admin.send("POST", "/admin/users/" + idOf(email) + "/" + action);
                assertThat(response.statusCode()).isEqualTo(409);
                assertThat(response.body()).isEqualTo("{\"error\":\"Admin accounts can't be locked or unlocked\"}");
            }
            assertThat(isLocked(email)).isFalse();
        }
    }

    @Test
    void lockingAnUnknownAccountIsNotFound() throws Exception {
        var admin = admin();
        for (var id : List.of(UUID.randomUUID().toString(), "abc", "%27%20or%201=1")) {
            var response = admin.send("POST", "/admin/users/" + id + "/lock");
            assertThat(response.statusCode()).as(id).isEqualTo(404);
            assertThat(response.body()).as(id).isEqualTo("{\"error\":\"Not found\"}");
        }
    }

    @Test
    void onlyAnAdminWithACsrfTokenCanLock() throws Exception {
        var victim = uniqueEmail();
        insertUser(victim);
        var path = "/admin/users/" + idOf(victim) + "/lock";

        assertThat(new Browser().send("POST", path).statusCode()).isEqualTo(401);
        var asUser = user(uniqueEmail()).send("POST", path);
        assertThat(asUser.statusCode()).isEqualTo(403);
        assertThat(asUser.body()).isEqualTo(FORBIDDEN);

        // another website could make the admin's browser send this, but without the token
        var admin = admin();
        var withoutToken = admin.client.send(HttpRequest.newBuilder(admin.uri(path))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(withoutToken.statusCode()).isEqualTo(403);
        assertThat(admin.send("GET", path).statusCode()).isEqualTo(405);   // a link can't lock anyone

        // past SecurityConfig: only @PreAuthorize is left
        var principal = new AuthenticatedUser(UUID.randomUUID().toString());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, AuthorityUtils.createAuthorityList("ROLE_USER")));
        assertThatThrownBy(() -> adminController.lock(principal, idOf(victim), null)).isInstanceOf(AccessDeniedException.class);

        assertThat(isLocked(victim)).isFalse();
    }

    // ---------- GET /admin/events and failed logins in the statistics (L.5) ----------

    private void insertEvent(String type, String email, String marker, Instant when) {
        jdbc.update("insert into audit_events (type, user_id, browser, system, created_at) "
                        + "values (?, (select id from users where email = ?), ?, 'Windows', ?)",
                type, email, marker, Timestamp.from(when));
    }

    private JsonNode events(Browser browser, int page) throws Exception {
        var response = browser.send("GET", "/admin/events?page=" + page);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    @Test
    void securityEventsAreOnlyForAdminsWith2fa() throws Exception {
        assertThat(new Browser().send("GET", "/admin/events").statusCode()).isEqualTo(401);
        var asUser = user(uniqueEmail()).send("GET", "/admin/events");
        assertThat(asUser.statusCode()).isEqualTo(403);
        assertThat(asUser.body()).isEqualTo(FORBIDDEN);
        assertThat(adminWithout2fa().send("GET", "/admin/events").body()).isEqualTo(TURN_ON_2FA);

        // past SecurityConfig: only @PreAuthorize is left
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(UUID.randomUUID().toString()), null, AuthorityUtils.createAuthorityList("ROLE_USER")));
        assertThatThrownBy(() -> adminController.events(null, 0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminSeesAttacksAndAdminActionsButNotTheDailyLife() throws Exception {
        var admin = admin();
        jdbc.update("delete from audit_events");
        var alice = uniqueEmail();
        var browser = user(alice);                                                          // REGISTERED, LOGIN: private
        assertThat(new Browser().json("/auth/login", alice, "wrong-password").statusCode()).isEqualTo(401);
        var typed = "typo-" + uniqueEmail();
        assertThat(new Browser().json("/auth/login", typed, "wrong-password").statusCode()).isEqualTo(401);
        assertThat(browser.send("POST", "/auth/logout").statusCode()).isEqualTo(204);        // private
        assertThat(admin.send("POST", "/admin/users/" + idOf(alice) + "/lock").statusCode()).isEqualTo(204);

        var response = admin.send("GET", "/admin/events");

        var page = JSON.readTree(response.body());
        assertThat(page.propertyNames()).containsExactlyInAnyOrder("events", "page", "total", "totalPages");
        assertThat(page.get("total").asInt()).isEqualTo(3);
        var events = page.get("events");
        assertThat(events.valueStream().map(e -> e.get("type").asString()))
                .containsExactly("ACCOUNT_LOCKED", "LOGIN_FAILED", "LOGIN_FAILED");
        assertThat(events.get(0).propertyNames()).containsExactlyInAnyOrder(
                "type", "userId", "email", "browser", "system", "doneBy", "createdAt");
        assertThat(events.get(0).get("email").asString()).isEqualTo(alice);
        assertThat(events.get(0).get("doneBy").asString()).isEqualTo("admin@jiggly.local");
        // an unknown email: the event is there, but what was typed (maybe a password in the wrong field) is not
        assertThat(events.get(1).get("email").isNull()).isTrue();
        assertThat(events.get(1).get("userId").isNull()).isTrue();
        assertThat(response.body()).doesNotContain(typed);
        assertThat(events.get(2).get("userId").asString()).isEqualTo(idOf(alice));
        assertThat(events.get(2).get("doneBy").isNull()).isTrue();
    }

    @Test
    void everyTypeIsEitherPrivateOrShownToAdmins() throws Exception {
        var admin = admin();
        jdbc.update("delete from audit_events");
        for (var type : AuditEventType.values()) {
            insertEvent(type.name(), null, "test", Instant.now());
        }

        // written out on purpose: a new type doesn't become visible for admins by accident
        assertThat(events(admin, 0).get("events").valueStream().map(e -> e.get("type").asString())).containsExactlyInAnyOrder(
                "LOGIN_FAILED", "LOGIN_CODE_FAILED", "LOGIN_REFUSED_LOCKED", "PASSWORD_CHANGE_FAILED",
                "TWO_FACTOR_DISABLE_FAILED", "ACCOUNT_LOCKED", "ACCOUNT_UNLOCKED");

        // the two tabs; no way to ask for anything else
        var adminActions = JSON.readTree(admin.send("GET", "/admin/events?kind=ADMIN").body());
        assertThat(adminActions.get("events").valueStream().map(e -> e.get("type").asString()))
                .containsExactlyInAnyOrder("ACCOUNT_LOCKED", "ACCOUNT_UNLOCKED");
        assertThat(adminActions.get("total").asInt()).isEqualTo(2);
        assertThat(JSON.readTree(admin.send("GET", "/admin/events?kind=FAILED").body()).get("total").asInt()).isEqualTo(5);
        for (var bad : List.of("LOGIN", "FILES", "FILE_UPLOADED")) {
            assertThat(admin.send("GET", "/admin/events?kind=" + bad).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void securityEventsHavePages() throws Exception {
        var admin = admin();
        jdbc.update("delete from audit_events");
        for (int i = 1; i <= 21; i++) {
            insertEvent("LOGIN_FAILED", null, "n" + i, Instant.now());
            insertEvent("LOGIN", null, "private", Instant.now());   // must not take places on the pages
        }

        var first = events(admin, 0);
        assertThat(first.get("events").size()).isEqualTo(20);
        assertThat(first.get("events").get(0).get("browser").asString()).isEqualTo("n21");
        assertThat(first.get("total").asInt()).isEqualTo(21);
        assertThat(first.get("totalPages").asInt()).isEqualTo(2);
        var second = events(admin, 1).get("events");
        assertThat(second.size()).isEqualTo(1);
        assertThat(second.get(0).get("browser").asString()).isEqualTo("n1");
        assertThat(events(admin, 2).get("events").size()).isZero();
        for (var bad : List.of("-1", "abc", "1000001", "2147483647")) {
            assertThat(admin.send("GET", "/admin/events?page=" + bad).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void statsCountTheFailedLoginsOfTheLastDay() {
        jdbc.update("delete from audit_events");
        insertEvent("LOGIN_FAILED", null, "test", Instant.now().minusSeconds(23 * 3600));
        insertEvent("LOGIN_CODE_FAILED", null, "test", Instant.now());
        insertEvent("LOGIN_FAILED", null, "test", Instant.now().minusSeconds(25 * 3600));   // too old
        insertEvent("LOGIN", null, "test", Instant.now());                                  // not failed
        insertEvent("PASSWORD_CHANGE_FAILED", null, "test", Instant.now());                 // not a login

        assertThat(adminService.stats().failedLogins()).isEqualTo(2);
    }

    // ---------- what a lock does (R.4b part 2) ----------

    private static final String LOCKED = "{\"error\":\"Account locked\"}";

    @Test
    void lockedUserIsThrownOutAtOnceAndComesBackOnlyWithANewLogin() throws Exception {
        var alice = uniqueEmail();
        var laptop = user(alice);
        var phone = new Browser();
        assertThat(phone.json("/auth/login", alice, PASSWORD).statusCode()).isEqualTo(200);
        var bob = user(uniqueEmail());
        var fileId = idIn(laptop.upload("still here"));
        var admin = admin();

        assertThat(admin.send("POST", "/admin/users/" + idOf(alice) + "/lock").statusCode()).isEqualTo(204);

        // every open session, every kind of request
        for (var response : List.of(laptop.send("GET", "/files"), laptop.send("GET", "/files/" + fileId),
                laptop.upload("new"), laptop.send("DELETE", "/files/" + fileId), laptop.send("POST", "/auth/2fa/setup"),
                phone.send("GET", "/auth/me"))) {
            assertThat(response.statusCode()).as(response.uri().getPath()).isEqualTo(401);
            assertThat(response.body()).isEqualTo("{\"error\":\"Not logged in\"}");
        }
        assertThat(bob.send("GET", "/files").statusCode()).isEqualTo(200);   // nobody else

        assertThat(admin.send("POST", "/admin/users/" + idOf(alice) + "/unlock").statusCode()).isEqualTo(204);
        assertThat(laptop.send("GET", "/files").statusCode()).isEqualTo(401);   // the old session stays dead
        assertThat(laptop.json("/auth/login", alice, PASSWORD).statusCode()).isEqualTo(200);
        assertThat(laptop.send("GET", "/files/" + fileId).body()).isEqualTo("still here");
    }

    @Test
    void loginThatWasNotUsedDuringTheLockIsEndedToo() throws Exception {
        var alice = uniqueEmail();
        var forgotten = user(alice);
        var admin = admin();
        var path = "/admin/users/" + idOf(alice);

        assertThat(admin.send("POST", path + "/lock").statusCode()).isEqualTo(204);
        assertThat(jdbc.queryForObject("select count(*) from spring_session where principal_name = ?", Integer.class,
                idOf(alice))).isZero();
        assertThat(admin.send("POST", path + "/unlock").statusCode()).isEqualTo(204);

        assertThat(forgotten.send("GET", "/files").statusCode()).isEqualTo(401);   // its first request since the lock
    }

    @Test
    void lockedIsShownOnlyAfterTheCorrectPassword() throws Exception {
        var alice = uniqueEmail();
        user(alice);
        jdbc.update("update users set locked = true where email = ?", alice);
        var browser = new Browser();

        var correct = browser.json("/auth/login", alice, PASSWORD);
        assertThat(correct.statusCode()).isEqualTo(403);
        assertThat(correct.body()).isEqualTo(LOCKED);
        assertThat(browser.send("GET", "/auth/me").statusCode()).isEqualTo(401);

        // a stranger can't tell a locked account from one that doesn't exist
        var wrong = browser.json("/auth/login", alice, "wrong-password");
        var unknown = browser.json("/auth/login", uniqueEmail(), "wrong-password");
        assertThat(wrong.statusCode()).isEqualTo(401).isEqualTo(unknown.statusCode());
        assertThat(wrong.body()).isEqualTo("{\"error\":\"Invalid credentials\"}").isEqualTo(unknown.body());
    }

    // ---------- 2FA is required for admins (R.5) ----------

    @Test
    void adminWithout2faCanOnlyManageTheOwnAccount() throws Exception {
        var victim = uniqueEmail();
        insertUser(victim);
        var admin = adminWithout2fa();

        for (var response : List.of(admin.send("GET", "/admin/stats"), admin.send("GET", "/admin/users"),
                admin.send("POST", "/admin/users/" + idOf(victim) + "/lock"))) {
            assertThat(response.statusCode()).as(response.uri().getPath()).isEqualTo(403);
            assertThat(response.body()).isEqualTo(TURN_ON_2FA);
        }
        assertThat(isLocked(victim)).isFalse();
        assertThat(admin.send("GET", "/auth/me").statusCode()).isEqualTo(200);
        assertThat(admin.send("GET", "/files").body()).isEqualTo(FORBIDDEN);   // 2FA would not help here

        turnOn2fa(admin);   // possible, so nobody is locked out of the admin area forever
        assertThat(admin.send("GET", "/admin/stats").statusCode()).isEqualTo(200);
    }

    @Test
    void turning2faOffClosesTheAdminAreaAtOnce() throws Exception {
        var admin = adminWithout2fa();
        var secret = turnOn2fa(admin);
        assertThat(admin.send("GET", "/admin/stats").statusCode()).isEqualTo(200);

        var nextCode = TotpTestCodes.codeAt(secret, Instant.now().plusSeconds(30));
        assertThat(admin.send("POST", "/auth/2fa/disable", "application/json",
                "{\"password\":\"test-only-admin-password\",\"code\":\"" + nextCode + "\"}").statusCode()).isEqualTo(204);

        assertThat(admin.send("GET", "/admin/stats").body()).isEqualTo(TURN_ON_2FA);
    }

    @Test
    void sessionFromBefore2faWasTurnedOnGetsNoAdminRights() throws Exception {
        var thief = adminWithout2fa();   // knows the password, logged in before the admin turned 2FA on
        var admin = new Browser();
        admin.json("/auth/login", "admin@jiggly.local", "test-only-admin-password");
        var secret = turnOn2fa(admin);

        assertThat(admin.send("GET", "/admin/stats").statusCode()).isEqualTo(200);
        assertThat(thief.send("GET", "/admin/stats").statusCode()).isEqualTo(401);   // thrown out by turning 2FA on

        // second layer: even if such a session were still open, it would have no admin rights without a code
        var stillOpen = adminWithout2fa();
        jdbc.update("update users set totp_enabled = true, totp_secret = 'x' where email = 'admin@jiggly.local'");
        var refused = stillOpen.send("GET", "/admin/stats");
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).isEqualTo("{\"error\":\"Log in again with your two-factor code\"}");

        // the normal way: password, then code
        secret = turnOn2fa(adminWithout2fa());
        var phone = new Browser();
        assertThat(phone.json("/auth/login", "admin@jiggly.local", "test-only-admin-password").body()).contains("twoFactorRequired");
        assertThat(phone.send("GET", "/admin/stats").statusCode()).isEqualTo(401);
        assertThat(phone.code("/auth/2fa/verify", TotpTestCodes.codeAt(secret, Instant.now().plusSeconds(30))).statusCode()).isEqualTo(200);
        assertThat(phone.send("GET", "/admin/stats").statusCode()).isEqualTo(200);
    }

    @Test
    void userWith2faIsStillNoAdmin() throws Exception {
        var user = user(uniqueEmail());
        turnOn2fa(user);

        assertThat(user.send("GET", "/admin/stats").body()).isEqualTo(FORBIDDEN);
        assertThat(user.send("GET", "/files").statusCode()).isEqualTo(200);
    }

    @Test
    void theControllerNeeds2faEvenWithoutTheUrlRules() {
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(UUID.randomUUID().toString()), null, AuthorityUtils.createAuthorityList("ROLE_ADMIN")));

        assertThatThrownBy(() -> adminController.stats()).isInstanceOf(AccessDeniedException.class);
    }
}
