package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.domain.usecase.EncryptionService;
import com.faf.jiggly.pocket.domain.usecase.TotpTestCodes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2FA.2: POST /auth/2fa/setup, POST /auth/2fa/confirm and "twoFactorEnabled" in GET /auth/me, over real HTTP.
 * The test plays the authenticator app with {@link TotpTestCodes}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",   // test key only
                "jiggly.storage-dir=target/test-uploads",
                "server.servlet.session.cookie.secure=false",
        })
@Import(TestcontainersConfiguration.class)
class TwoFactorApiTests {

    private static final String PASSWORD = "supersecret123";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EncryptionService encryptionService;

    // ---------- setup ----------

    @Test
    void setupReturnsOtpauthUrlWithBase32Secret() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);

        var response = post(client, "/auth/2fa/setup", "");

        assertThat(response.statusCode()).isEqualTo(200);
        var body = json(response);
        var secret = body.get("secret").asString();
        assertThat(secret).matches("[A-Z2-7]{32}");   // 160 bits in Base32
        assertThat(body.get("otpauthUrl").asString()).isEqualTo(
                "otpauth://totp/Jiggly:" + URLEncoder.encode(email, StandardCharsets.UTF_8) + "?secret=" + secret
                        + "&issuer=Jiggly&algorithm=SHA1&digits=6&period=30");
        assertThat(fieldNames(body)).containsExactlyInAnyOrder("otpauthUrl", "secret");
        // the secret must not stay in a browser or proxy cache
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        // setup alone does not turn 2FA on
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isFalse();
    }

    @Test
    void secretIsStoredEncryptedNotAsTheBase32Value() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = setupSecret(client);

        var pending = jdbc.queryForObject("select totp_pending_secret from users where email = ?", String.class, email);

        assertThat(pending).isNotNull().isNotEqualTo(secret).doesNotContain(secret);
        var encrypted = Base64.getDecoder().decode(pending);
        assertThat(encrypted).hasSize(12 + 32 + 16);   // IV + ciphertext of 32 characters + GCM tag
        assertThat(new String(encryptionService.decrypt(encrypted), StandardCharsets.US_ASCII)).isEqualTo(secret);

        assertThat(post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret))).statusCode()).isEqualTo(204);

        var active = jdbc.queryForObject("select totp_secret from users where email = ?", String.class, email);
        assertThat(active).isNotEqualTo(secret).doesNotContain(secret);
        assertThat(new String(encryptionService.decrypt(Base64.getDecoder().decode(active)), StandardCharsets.US_ASCII))
                .isEqualTo(secret);
    }

    @Test
    void setupAgainReplacesThePendingSecret() throws Exception {
        var client = loggedInClient(uniqueEmail());
        var first = setupSecret(client);
        var second = setupSecret(client);

        assertThat(second).isNotEqualTo(first);
        // the code from the first (old) QR code no longer works, the new one does
        var oldCode = TotpTestCodes.currentCode(first);
        if (!oldCode.equals(TotpTestCodes.currentCode(second))) {
            assertThat(post(client, "/auth/2fa/confirm", codeJson(oldCode)).statusCode()).isEqualTo(400);
        }
        assertThat(post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(second))).statusCode()).isEqualTo(204);
    }

    @Test
    void setupWhenAlreadyEnabledGives409AndKeepsTheSecret() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        enable2fa(client);
        var stored = jdbc.queryForObject("select totp_secret from users where email = ?", String.class, email);

        var response = post(client, "/auth/2fa/setup", "");

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(body(response)).isEqualTo("{\"error\":\"2FA is already enabled\"}");
        assertThat(jdbc.queryForObject("select totp_secret from users where email = ?", String.class, email))
                .isEqualTo(stored);
    }

    // ---------- confirm ----------

    @Test
    void confirmWithCorrectCodeEnables2fa() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = setupSecret(client);

        var response = post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret)));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        var me = json(get(client, "/auth/me"));
        assertThat(me.get("twoFactorEnabled").asBoolean()).isTrue();
        assertThat(body(get(client, "/auth/me"))).doesNotContain(secret);   // the secret is never sent again
        var row = jdbc.queryForMap(
                "select totp_enabled, totp_secret, totp_pending_secret, totp_last_step from users where email = ?", email);
        assertThat(row.get("totp_enabled")).isEqualTo(true);
        assertThat(row.get("totp_secret")).isNotNull();
        assertThat(row.get("totp_pending_secret")).isNull();
        assertThat(row.get("totp_last_step")).isNotNull();   // stored for replay protection (2FA.4)
    }

    @Test
    void confirmWithWrongCodeGives400AndStaysOff() throws Exception {
        var client = loggedInClient(uniqueEmail());
        var secret = setupSecret(client);

        var response = post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.wrongCode(secret)));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(body(response)).isEqualTo("{\"error\":\"Invalid code\"}");
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isFalse();
        // still pending: the right code works afterwards
        assertThat(post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret))).statusCode()).isEqualTo(204);
    }

    @Test
    void confirmWithoutSetupGives400() throws Exception {
        var client = loggedInClient(uniqueEmail());

        var response = post(client, "/auth/2fa/confirm", codeJson("123456"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(body(response)).isEqualTo("{\"error\":\"No 2FA setup in progress\"}");
    }

    @Test
    void malformedCodesGive400BeforeAnyCheck() throws Exception {
        var client = loggedInClient(uniqueEmail());
        setupSecret(client);

        for (var code : List.of("12345", "1234567", "12345a", " 123456", "", "\\u0000123456", "\\n12345", "１２３４５６")) {
            var response = post(client, "/auth/2fa/confirm", "{\"code\":\"" + code + "\"}");
            assertThat(response.statusCode()).as("code " + code).isEqualTo(400);
            assertThat(body(response)).isEqualTo("{\"error\":\"Code must be exactly 6 digits\"}");
        }
        var missing = post(client, "/auth/2fa/confirm", "{}");
        assertThat(missing.statusCode()).isEqualTo(400);
        assertThat(body(missing)).isEqualTo("{\"error\":\"Code is required\"}");
        var number = post(client, "/auth/2fa/confirm", "{\"code\":123456}");   // a JSON number, not a string
        assertThat(number.statusCode()).isEqualTo(400);
    }

    // ---------- /auth/me ----------

    @Test
    void meShowsTwoFactorDisabledForNewUser() throws Exception {
        var client = loggedInClient(uniqueEmail());

        var me = json(get(client, "/auth/me"));

        assertThat(fieldNames(me)).containsExactlyInAnyOrder("id", "twoFactorEnabled");
        assertThat(me.get("twoFactorEnabled").isBoolean()).isTrue();
        assertThat(me.get("twoFactorEnabled").asBoolean()).isFalse();
    }

    // ---------- login and CSRF ----------

    @Test
    void endpointsNeedLogin() throws Exception {
        var anonymous = newClient();   // has a CSRF token, but no login

        for (var path : List.of("/auth/2fa/setup", "/auth/2fa/confirm")) {
            var response = post(anonymous, path, codeJson("123456"));
            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertThat(body(response)).isEqualTo("{\"error\":\"Not logged in\"}");
        }
    }

    @Test
    void endpointsNeedCsrfToken() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);

        for (var path : List.of("/auth/2fa/setup", "/auth/2fa/confirm")) {
            var response = postWithoutCsrf(client, path, codeJson("123456"));
            assertThat(response.statusCode()).as(path).isEqualTo(403);
        }
        // nothing happened: no pending secret was created
        assertThat(jdbc.queryForObject("select totp_pending_secret from users where email = ?", String.class, email)).isNull();
    }

    // ---------- helpers ----------

    private String setupSecret(HttpClient client) throws Exception {
        var response = post(client, "/auth/2fa/setup", "");
        assertThat(response.statusCode()).isEqualTo(200);
        return json(response).get("secret").asString();
    }

    private void enable2fa(HttpClient client) throws Exception {
        var secret = setupSecret(client);
        assertThat(post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret))).statusCode()).isEqualTo(204);
    }

    private static String codeJson(String code) {
        return "{\"code\":\"" + code + "\"}";
    }

    private HttpClient newClient() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private HttpClient loggedInClient(String email) throws Exception {
        var client = newClient();
        var credentials = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
        assertThat(post(client, "/auth/register", credentials).statusCode()).isEqualTo(201);
        assertThat(post(client, "/auth/login", credentials).statusCode()).isEqualTo(200);
        return client;
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@test.com";
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private String csrfToken(HttpClient client) throws Exception {
        var token = xsrfCookie(client);
        if (token == null) {
            get(client, "/auth/csrf");
            token = xsrfCookie(client);
        }
        assertThat(token).isNotNull();
        return token;
    }

    private static String xsrfCookie(HttpClient client) {
        var cookies = (CookieManager) client.cookieHandler().orElseThrow();
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN") && !c.getValue().isEmpty())
                .map(HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    private HttpResponse<byte[]> post(HttpClient client, String path, String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", csrfToken(client))
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> postWithoutCsrf(HttpClient client, String path, String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path))).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String body(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static JsonNode json(HttpResponse<byte[]> response) {
        assertThat(response.statusCode()).as(body(response)).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> fieldNames(JsonNode node) {
        return List.copyOf(node.propertyNames());
    }
}
