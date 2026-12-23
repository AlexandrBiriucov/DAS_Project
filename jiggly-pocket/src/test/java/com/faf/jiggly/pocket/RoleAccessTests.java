package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.adapter.in.http.AdminController;
import com.faf.jiggly.pocket.adapter.in.http.AuthenticatedUser;
import com.faf.jiggly.pocket.adapter.in.http.FileController;
import com.faf.jiggly.pocket.domain.usecase.AdminService;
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

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private FileController fileController;

    @Autowired
    private AdminController adminController;

    @Autowired
    private AdminService adminService;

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

    private Browser admin() throws Exception {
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
                admin.send("DELETE", "/files/" + fileId))) {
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

        var admin = admin();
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
        assertThat(browser.send("GET", "/admin/any/thing").statusCode()).isEqualTo(404);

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
            assertThatThrownBy(() -> fileController.download(principal, UUID.randomUUID().toString()))
                    .isInstanceOf(AccessDeniedException.class);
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
        // exactly these four names, each with a number: nothing else can slip in unnoticed
        assertThat(asAdmin.body().replaceAll("[{}]", "").split(",")).hasSize(4)
                .allMatch(field -> field.matches("\"(users|locked|withTwoFactor|files)\":\\d+"))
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
}
