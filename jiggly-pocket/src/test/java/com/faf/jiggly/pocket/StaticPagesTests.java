package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Step 5.1: the frontend files are public (GET only), carry the security headers,
 * and opening them did not open anything else.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // 32 zero bytes, base64. Test key only, never use it for real data.
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads",
                "server.servlet.session.cookie.secure=false",
        })
@Import(TestcontainersConfiguration.class)
class StaticPagesTests {

    @Value("${local.server.port}")
    private int port;

    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    private HttpResponse<String> send(String method, String path, String csrfToken) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (csrfToken != null) {
            builder.header("X-XSRF-TOKEN", csrfToken);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send("GET", path, null);
    }

    private String csrfToken() throws Exception {
        assertThat(get("/auth/csrf").statusCode()).isEqualTo(200);
        return ((CookieManager) client.cookieHandler().orElseThrow()).getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue)
                .findFirst().orElseThrow();
    }

    private static void assertSecurityHeaders(HttpResponse<String> response) {
        var headers = response.headers();
        assertThat(headers.firstValue("Content-Security-Policy"))
                .hasValue("default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'");
        assertThat(headers.firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(headers.firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(headers.firstValue("Referrer-Policy")).hasValue("no-referrer");
    }

    @Test
    void pagesAndAssetsAreReachableWithoutLoginAndCarrySecurityHeaders() throws Exception {
        for (var path : List.of("/", "/index.html", "/register.html", "/files.html", "/settings.html",
                "/css/base.css", "/css/components.css", "/css/dashboard.css",
                "/js/api.js", "/js/dom.js", "/js/pages/login.js", "/js/pages/register.js", "/js/pages/files.js", "/js/pages/settings.js",
                "/js/theme.js", "/js/file-types.js", "/js/components/sidebar.js", "/js/components/theme-picker.js", "/js/components/feel-settings.js",
                "/js/components/sound-button.js", "/js/prefs.js", "/js/motion.js", "/js/sound.js", "/css/motion.css", "/css/views.css", "/js/router.js", "/js/demo.js", "/js/events.js", "/js/features.js", "/js/pages/views.js", "/js/pages/admin-views.js", "/js/pages/public-views.js",
                "/js/components/ui.js", "/js/components/dialog.js", "/js/components/menu.js", "/js/components/toast.js", "/js/components/preview.js",
                "/js/components/share-dialog.js", "/js/components/upload-queue.js", "/js/components/account-cards.js", "/js/components/sessions-card.js", "/js/components/password-card.js", "/js/components/rename-dialog.js", "/js/components/name-dialog.js", "/js/components/move-dialog.js", "/js/components/folder-actions.js", "/js/components/folder-tiles.js", "/js/folders.js", "/js/pages/favourites.js", "/img/icon-folder.svg", "/img/icon-back.svg", "/js/components/type-tiles.js",
                "/js/components/file-list.js", "/js/components/qr-code.js", "/js/lib/qrcodegen.js", "/img/logo.svg", "/img/icon-files.svg", "/img/icon-settings.svg")) {
            var response = get(path);
            assertThat(response.statusCode()).as("GET " + path).isEqualTo(200);
            assertSecurityHeaders(response);
        }
        assertContentType("/", "text/html");
        assertContentType("/files.html", "text/html");
        assertContentType("/settings.html", "text/html");
        assertContentType("/css/base.css", "text/css");
        // with nosniff the browser runs a module script only if it is served as JavaScript
        assertContentType("/js/api.js", "javascript");
        assertContentType("/js/lib/qrcodegen.js", "javascript");
        assertContentType("/img/logo.svg", "image/svg+xml");
    }

    private void assertContentType(String path, String expected) throws Exception {
        assertThat(get(path).headers().firstValue("Content-Type")).as("Content-Type of " + path)
                .hasValueSatisfying(type -> assertThat(type).contains(expected));
    }

    @Test
    void listedButMissingFileGives404NotLoginError() throws Exception {
        // permitted by the list, but the file does not exist: a plain 404, never a 500
        for (var path : List.of("/js/pages/missing.js", "/js/components/missing.js", "/js/lib/missing.js", "/img/missing.svg")) {
            assertThat(get(path).statusCode()).as("GET " + path).isEqualTo(404);
        }
    }

    @Test
    void apiStillRequiresLogin() throws Exception {
        for (var path : List.of("/files", "/auth/me")) {
            var response = get(path);
            assertThat(response.statusCode()).as("GET " + path).isEqualTo(401);
            assertThat(response.body()).isEqualTo("{\"error\":\"Not logged in\"}");
        }
    }

    @Test
    void pathsOutsideTheListStillRequireLogin() throws Exception {
        // other file types, deeper folders and server files are not opened by the static list
        for (var path : List.of("/css/base.txt", "/js/deep/er/x.js", "/js/lib/deeper/x.js", "/img/logo.png",
                "/application.yaml", "/db/migration/V1__init.sql", "/static/index.html", "/whatever")) {
            assertThat(get(path).statusCode()).as("GET " + path).isEqualTo(401);
        }
    }

    @Test
    void postToAStaticPathIsStillBlocked() throws Exception {
        // without the CSRF header: rejected by CSRF protection
        var noToken = send("POST", "/index.html", null);
        assertThat(noToken.statusCode()).isEqualTo(403);
        assertThat(noToken.body()).isEqualTo("{\"error\":\"Forbidden\"}");

        // with a valid CSRF token but no login: only GET is public, so 401
        var withToken = send("POST", "/index.html", csrfToken());
        assertThat(withToken.statusCode()).isEqualTo(401);
        assertThat(send("DELETE", "/css/base.css", csrfToken()).statusCode()).isEqualTo(401);
    }
}
