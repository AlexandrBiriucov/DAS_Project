package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.domain.usecase.EncryptionService;
import com.faf.jiggly.pocket.domain.usecase.TotpTestCodes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2FA over real HTTP. 2FA.2: POST /auth/2fa/setup, POST /auth/2fa/confirm, "twoFactorEnabled" in GET /auth/me.
 * 2FA.3: login with 2FA ({"twoFactorRequired": true}) and POST /auth/2fa/verify.
 * 2FA.4: 5-attempt limit, 5-minute expiry (movable test Clock), replay protection, POST /auth/2fa/disable.
 * The test plays the authenticator app with {@link TotpTestCodes}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",   // test key only
                "jiggly.storage-dir=target/test-uploads",
                "server.servlet.session.cookie.secure=false",
        })
@Import({TestcontainersConfiguration.class, TwoFactorApiTests.TestClock.class})
class TwoFactorApiTests {

    /** The app's Clock, but movable: real time plus an offset, so a test can jump 5 minutes ahead. */
    static class MovableClock extends Clock {
        private volatile Duration offset = Duration.ZERO;

        void advance(Duration duration) {
            offset = offset.plus(duration);
        }

        void reset() {
            offset = Duration.ZERO;
        }

        @Override
        public Instant instant() {
            return Instant.now().plus(offset);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }

    @TestConfiguration
    static class TestClock {
        @Bean
        @Primary
        MovableClock movableClock() {
            return new MovableClock();
        }
    }

    @Autowired
    private MovableClock clock;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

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

        assertThat(fieldNames(me)).containsExactlyInAnyOrder("id", "email", "role", "twoFactorEnabled");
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

    // ---------- login with 2FA (2FA.3) ----------

    @Test
    void loginWithout2faIsUnchanged() throws Exception {
        var email = uniqueEmail();
        var client = newClient();
        var credentials = credentials(email);
        var id = json(post(client, "/auth/register", credentials), 201).get("id").asString();

        var response = post(client, "/auth/login", credentials);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).isEqualTo("{\"id\":\"" + id + "\"}");   // exactly as before 2FA
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(200);
    }

    @Test
    void passwordStepWith2faDoesNotLogIn() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        enable2fa(client);

        // the same client logs in again: its old (logged-in) session must not survive the password step
        var response = post(client, "/auth/login", credentials(email));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).isEqualTo("{\"twoFactorRequired\":true}");   // no id: not logged in
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);
        assertThat(get(client, "/files").statusCode()).isEqualTo(401);
        assertThat(post(client, "/auth/2fa/setup", "").statusCode()).isEqualTo(401);
    }

    @Test
    void correctCodeLogsInWithNewSessionAndNewCsrfToken() throws Exception {
        var email = uniqueEmail();
        var setupClient = loggedInClient(email);
        var secret = enable2fa(setupClient);
        var id = json(get(setupClient, "/auth/me")).get("id").asString();

        var client = newClient();
        assertThat(body(post(client, "/auth/login", credentials(email)))).contains("twoFactorRequired");
        var pendingSession = cookie(client, "JSESSIONID");
        var pendingCsrf = cookie(client, "XSRF-TOKEN");

        var response = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).isEqualTo("{\"id\":\"" + id + "\"}");   // same answer as a normal login
        var me = json(get(client, "/auth/me"));
        assertThat(me.get("id").asString()).isEqualTo(id);
        assertThat(me.get("twoFactorEnabled").asBoolean()).isTrue();
        assertThat(json(get(client, "/files")).isArray()).isTrue();
        // session fixation: a new session id after the code step, the pending one is dead
        assertThat(cookie(client, "JSESSIONID")).isNotNull().isNotEqualTo(pendingSession);
        assertThat(get(withCookies(pendingSession, null), "/auth/me").statusCode()).isEqualTo(401);
        // new CSRF token after the code step: the old one no longer works
        assertThat(cookie(client, "XSRF-TOKEN")).isNotNull().isNotEqualTo(pendingCsrf);
        var withOldToken = postWithToken(client, "/auth/logout", "", pendingCsrf);
        assertThat(withOldToken.statusCode()).isEqualTo(403);
    }

    @Test
    void wrongCodeGives401AndStaysLoggedOut() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        var response = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.wrongCode(secret)));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Invalid code\"}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);
        // the pending login is still there (1 of 5 attempts used): the right code works afterwards
        assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(200);
    }

    @Test
    void verifyWithoutPasswordStepGives401() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var attacker = newClient();   // knows a valid code (e.g. shoulder surfing), but not the password

        var response = post(attacker, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Log in first\"}");
        assertThat(get(attacker, "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void verifyNeedsCsrfToken() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        var response = postWithoutCsrf(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void malformedCodeAtVerifyGives400() throws Exception {
        var email = uniqueEmail();
        enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        var response = post(client, "/auth/2fa/verify", codeJson("12ab56"));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(body(response)).isEqualTo("{\"error\":\"Code must be exactly 6 digits\"}");
    }

    @Test
    void wrongPasswordLooksTheSameWithAndWithout2fa() throws Exception {
        var with2fa = uniqueEmail();
        enable2fa(loggedInClient(with2fa));
        var without2fa = uniqueEmail();
        loggedInClient(without2fa);

        var a = post(newClient(), "/auth/login", "{\"email\":\"" + with2fa + "\",\"password\":\"wrong-password\"}");
        var b = post(newClient(), "/auth/login", "{\"email\":\"" + without2fa + "\",\"password\":\"wrong-password\"}");

        // nothing reveals that the first account has 2FA before the password is right
        assertThat(a.statusCode()).isEqualTo(401);
        assertThat(b.statusCode()).isEqualTo(401);
        assertThat(body(a)).isEqualTo(body(b)).isEqualTo("{\"error\":\"Invalid credentials\"}");
    }

    // ---------- hardening (2FA.4): attempt limit, expiry, replay ----------

    @Test
    void fiveWrongCodesDiscardThePendingLogin() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        for (int i = 1; i <= 5; i++) {
            var response = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.wrongCode(secret)));
            assertThat(response.statusCode()).as("wrong code " + i).isEqualTo(401);
            assertThat(body(response)).isEqualTo("{\"error\":\"Invalid code\"}");
        }

        // even the right code doesn't help now: the pending login is gone
        var afterLimit = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));
        assertThat(afterLimit.statusCode()).isEqualTo(401);
        assertThat(body(afterLimit)).isEqualTo("{\"error\":\"Log in first\"}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);

        // with the password again, there are 5 new attempts
        assertThat(body(post(client, "/auth/login", credentials(email)))).contains("twoFactorRequired");
        assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(200);
    }

    @Test
    void fourWrongCodesThenTheRightOneStillWorks() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        for (int i = 0; i < 4; i++) {
            assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.wrongCode(secret))).statusCode()).isEqualTo(401);
        }

        assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(200);
    }

    @Test
    void parallelWrongCodesStillCountAsFiveAttempts() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));
        var wrong = codeJson(TotpTestCodes.wrongCode(secret));
        var token = csrfToken(client);

        // 20 guesses at the same moment in the same session: without the atomic count in the database all 20 would be checked
        var futures = new ArrayList<CompletableFuture<HttpResponse<byte[]>>>();
        for (int i = 0; i < 20; i++) {
            futures.add(client.sendAsync(postRequest("/auth/2fa/verify", wrong, token), HttpResponse.BodyHandlers.ofByteArray()));
        }
        var bodies = new ArrayList<String>();
        for (var future : futures) {
            var response = future.get();
            assertThat(response.statusCode()).isEqualTo(401);
            bodies.add(body(response));
        }

        assertThat(bodies).filteredOn(b -> b.contains("Invalid code")).hasSize(5);   // only 5 codes were checked
        assertThat(bodies).filteredOn(b -> b.contains("Log in first")).hasSize(15);
        assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(401);
    }

    @Test
    void pendingLoginExpiresAfterFiveMinutes() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        var response = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.codeAt(secret, clock.instant())));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Log in first\"}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void pendingLoginStillWorksJustBeforeFiveMinutes() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        post(client, "/auth/login", credentials(email));

        clock.advance(Duration.ofMinutes(4).plusSeconds(59));
        var response = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.codeAt(secret, clock.instant())));

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void sameCodeCannotBeUsedTwice() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var code = TotpTestCodes.nextCode(secret);

        var first = newClient();
        post(first, "/auth/login", credentials(email));
        assertThat(post(first, "/auth/2fa/verify", codeJson(code)).statusCode()).isEqualTo(200);

        // someone who saw the code (shoulder surfing, phishing proxy) and knows the password tries it again
        var second = newClient();
        post(second, "/auth/login", credentials(email));
        var replay = post(second, "/auth/2fa/verify", codeJson(code));

        assertThat(replay.statusCode()).isEqualTo(401);
        assertThat(body(replay)).isEqualTo("{\"error\":\"Invalid code\"}");
        assertThat(get(second, "/auth/me").statusCode()).isEqualTo(401);
    }

    @Test
    void codeUsedForConfirmCannotBeUsedToLogIn() throws Exception {
        var email = uniqueEmail();
        var setupClient = loggedInClient(email);
        var secret = setupSecret(setupClient);
        var code = TotpTestCodes.currentCode(secret);
        assertThat(post(setupClient, "/auth/2fa/confirm", codeJson(code)).statusCode()).isEqualTo(204);

        var client = newClient();
        post(client, "/auth/login", credentials(email));

        assertThat(post(client, "/auth/2fa/verify", codeJson(code)).statusCode()).isEqualTo(401);
    }

    @Test
    void sameCodeInTwoParallelLoginsWorksOnlyOnce() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var a = newClient();
        var b = newClient();
        post(a, "/auth/login", credentials(email));
        post(b, "/auth/login", credentials(email));
        var code = codeJson(TotpTestCodes.nextCode(secret));

        var fa = a.sendAsync(postRequest("/auth/2fa/verify", code, csrfToken(a)), HttpResponse.BodyHandlers.ofByteArray());
        var fb = b.sendAsync(postRequest("/auth/2fa/verify", code, csrfToken(b)), HttpResponse.BodyHandlers.ofByteArray());

        // the atomic "update ... where totp_last_step < step" lets exactly one of them through
        assertThat(List.of(fa.get().statusCode(), fb.get().statusCode())).containsExactlyInAnyOrder(200, 401);
    }

    // ---------- disable (2FA.4) ----------

    @Test
    void disableWithPasswordAndCodeTurns2faOff() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = enable2fa(client);

        var response = post(client, "/auth/2fa/disable", disableJson(PASSWORD, TotpTestCodes.nextCode(secret)));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isFalse();
        var row = jdbc.queryForMap("select totp_enabled, totp_secret, totp_pending_secret from users where email = ?", email);
        assertThat(row.get("totp_enabled")).isEqualTo(false);
        assertThat(row.get("totp_secret")).isNull();          // the secret is removed, not just switched off
        assertThat(row.get("totp_pending_secret")).isNull();
        // login is a normal one-step login again
        var login = post(newClient(), "/auth/login", credentials(email));
        assertThat(body(login)).startsWith("{\"id\":");
        // and 2FA can be set up again
        assertThat(post(client, "/auth/2fa/setup", "").statusCode()).isEqualTo(200);
    }

    @Test
    void disableWithWrongPasswordOrCodeGives401AndKeeps2fa() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = enable2fa(client);

        var wrongPassword = post(client, "/auth/2fa/disable", disableJson("wrong-password", TotpTestCodes.nextCode(secret)));
        var wrongCode = post(client, "/auth/2fa/disable", disableJson(PASSWORD, TotpTestCodes.wrongCode(secret)));

        for (var response : List.of(wrongPassword, wrongCode)) {
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(body(response)).isEqualTo("{\"error\":\"Invalid password or code\"}");   // doesn't say which
        }
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
        // the wrong-password try did not "spend" the code: it still works with the right password
        assertThat(post(client, "/auth/2fa/disable", disableJson(PASSWORD, TotpTestCodes.nextCode(secret))).statusCode())
                .isEqualTo(204);
    }

    @Test
    void disableWithAnAlreadyUsedCodeGives401() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = setupSecret(client);
        var code = TotpTestCodes.currentCode(secret);
        assertThat(post(client, "/auth/2fa/confirm", codeJson(code)).statusCode()).isEqualTo(204);

        var response = post(client, "/auth/2fa/disable", disableJson(PASSWORD, code));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
    }

    @Test
    void disableWhen2faIsOffGives409() throws Exception {
        var client = loggedInClient(uniqueEmail());

        var response = post(client, "/auth/2fa/disable", disableJson(PASSWORD, "123456"));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(body(response)).isEqualTo("{\"error\":\"2FA is not enabled\"}");
    }

    @Test
    void disableNeedsLoginCsrfAndValidInput() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        enable2fa(client);
        var body = disableJson(PASSWORD, "123456");

        assertThat(post(newClient(), "/auth/2fa/disable", body).statusCode()).isEqualTo(401);
        assertThat(postWithoutCsrf(client, "/auth/2fa/disable", body).statusCode()).isEqualTo(403);
        var badCode = post(client, "/auth/2fa/disable", disableJson(PASSWORD, "12ab56"));
        assertThat(badCode.statusCode()).isEqualTo(400);
        assertThat(body(badCode)).isEqualTo("{\"error\":\"Code must be exactly 6 digits\"}");
        var noPassword = post(client, "/auth/2fa/disable", "{\"code\":\"123456\"}");
        assertThat(noPassword.statusCode()).isEqualTo(400);
        assertThat(body(noPassword)).isEqualTo("{\"error\":\"Password is required\"}");
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
    }

    // ---------- locked account (R.4b) ----------

    @Test
    void lockedUserGetsNoCodeStep() throws Exception {
        var email = uniqueEmail();
        enable2fa(loggedInClient(email));
        jdbc.update("update users set locked = true where email = ?", email);

        var response = post(newClient(), "/auth/login", credentials(email));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(body(response)).isEqualTo("{\"error\":\"Account locked\"}");   // not twoFactorRequired
    }

    @Test
    void accountLockedBetweenPasswordAndCodeCanNotFinishTheLogin() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        var client = newClient();
        assertThat(json(post(client, "/auth/login", credentials(email))).get("twoFactorRequired").asBoolean()).isTrue();
        var correctCode = codeJson(TotpTestCodes.codeAt(secret, clock.instant().plusSeconds(30)));

        jdbc.update("update users set locked = true where email = ?", email);
        var refused = post(client, "/auth/2fa/verify", correctCode);
        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(body(refused)).isEqualTo("{\"error\":\"Account locked\"}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);

        // unlocked again: the interrupted login is gone, the password is needed once more
        jdbc.update("update users set locked = false where email = ?", email);
        var tooLate = post(client, "/auth/2fa/verify", correctCode);
        assertThat(tooLate.statusCode()).isEqualTo(401);
        assertThat(body(tooLate)).isEqualTo("{\"error\":\"Log in first\"}");
        post(client, "/auth/login", credentials(email));
        assertThat(post(client, "/auth/2fa/verify", correctCode).statusCode()).isEqualTo(200);   // the code wasn't used up
    }

    // ---------- other logins (S.4) ----------

    @Test
    void turning2faOnLogsOutAllOtherDevices() throws Exception {
        var email = uniqueEmail();
        var laptop = loggedInClient(email);
        var intruder = newClient();
        assertThat(post(intruder, "/auth/login", credentials(email)).statusCode()).isEqualTo(200);
        var bob = loggedInClient(uniqueEmail());
        var secret = setupSecret(laptop);

        // a wrong code changes nothing, so it must not log anyone out either
        assertThat(post(laptop, "/auth/2fa/confirm", codeJson(TotpTestCodes.wrongCode(secret))).statusCode()).isEqualTo(400);
        assertThat(get(intruder, "/auth/me").statusCode()).isEqualTo(200);

        assertThat(post(laptop, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret))).statusCode()).isEqualTo(204);

        assertThat(get(intruder, "/auth/me").statusCode()).isEqualTo(401);
        assertThat(body(post(intruder, "/auth/login", credentials(email)))).contains("twoFactorRequired");   // now a code is needed
        assertThat(get(laptop, "/auth/me").statusCode()).isEqualTo(200);
        assertThat(get(bob, "/auth/me").statusCode()).isEqualTo(200);
    }

    @Test
    void turning2faOffLogsOutAllOtherDevices() throws Exception {
        var email = uniqueEmail();
        var laptop = loggedInClient(email);
        var secret = enable2fa(laptop);
        var phone = newClient();
        post(phone, "/auth/login", credentials(email));
        assertThat(post(phone, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(200);
        clock.advance(Duration.ofMinutes(1));
        var code = TotpTestCodes.codeAt(secret, clock.instant());

        assertThat(post(laptop, "/auth/2fa/disable", disableJson("wrong-password", code)).statusCode()).isEqualTo(401);
        assertThat(get(phone, "/auth/me").statusCode()).isEqualTo(200);

        assertThat(post(laptop, "/auth/2fa/disable", disableJson(PASSWORD, code)).statusCode()).isEqualTo(204);

        assertThat(get(phone, "/auth/me").statusCode()).isEqualTo(401);
        assertThat(get(laptop, "/auth/me").statusCode()).isEqualTo(200);
    }

    @Test
    void passwordChangeCancelsALoginThatWaitsForTheCode() throws Exception {
        var email = uniqueEmail();
        var laptop = loggedInClient(email);
        var secret = enable2fa(laptop);
        var intruder = newClient();   // knows the old password
        assertThat(body(post(intruder, "/auth/login", credentials(email)))).contains("twoFactorRequired");

        assertThat(post(laptop, "/auth/password", passwordJson(PASSWORD, "a-new-password", TotpTestCodes.nextCode(secret)))
                .statusCode()).isEqualTo(204);

        clock.advance(Duration.ofMinutes(1));   // the next code, the one above is used up
        var response = post(intruder, "/auth/2fa/verify", codeJson(TotpTestCodes.codeAt(secret, clock.instant())));
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Log in first\"}");
    }

    // ---------- change password with 2FA on (F.2b) ----------

    private static String passwordJson(String current, String next, String code) {
        return "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\""
                + (code == null ? "" : ",\"code\":\"" + code + "\"") + "}";
    }

    @Test
    void with2faThePasswordAloneCanNotChangeThePassword() throws Exception {
        var email = uniqueEmail();
        var client = loggedInClient(email);
        var secret = enable2fa(client);
        var goodCode = TotpTestCodes.nextCode(secret);
        record Case(String json, int status, String error) {}

        for (var c : List.of(
                new Case(passwordJson(PASSWORD, "a-new-password", null), 400, "Code is required"),
                new Case(passwordJson(PASSWORD, "a-new-password", "12ab56"), 400, "Code must be exactly 6 digits"),
                new Case(passwordJson(PASSWORD, PASSWORD, goodCode), 400, "The new password must be different"),
                new Case(passwordJson(PASSWORD, "a-new-password", TotpTestCodes.wrongCode(secret)), 401, "Current password or code is wrong"),
                new Case(passwordJson(PASSWORD, "a-new-password", TotpTestCodes.currentCode(secret)), 401, "Current password or code is wrong"),   // used at confirm
                new Case(passwordJson("wrong-password", "a-new-password", goodCode), 401, "Current password or code is wrong"))) {
            var response = post(client, "/auth/password", c.json());
            assertThat(response.statusCode()).as(c.json()).isEqualTo(c.status());
            assertThat(body(response)).isEqualTo("{\"error\":\"" + c.error() + "\"}");
        }
        assertThat(body(post(newClient(), "/auth/login", credentials(email)))).contains("twoFactorRequired");   // still the old one

        // none of the refused tries has used up the good code
        assertThat(post(client, "/auth/password", passwordJson(PASSWORD, "a-new-password", goodCode)).statusCode()).isEqualTo(204);
        assertThat(post(newClient(), "/auth/login", credentials(email)).statusCode()).isEqualTo(401);
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
        assertThat(auditOf(email)).endsWith("PASSWORD_CHANGE_FAILED", "PASSWORD_CHANGE_FAILED", "PASSWORD_CHANGE_FAILED", "PASSWORD_CHANGED", "LOGIN_FAILED");
    }

    @Test
    void without2faACodeIsNotNeededAndNotLookedAt() throws Exception {
        assertThat(post(loggedInClient(uniqueEmail()), "/auth/password", passwordJson(PASSWORD, "a-new-password", null)).statusCode()).isEqualTo(204);
        assertThat(post(loggedInClient(uniqueEmail()), "/auth/password", passwordJson(PASSWORD, "a-new-password", "123456")).statusCode()).isEqualTo(204);
    }

    /** Somebody with an open session who knows the password must not get endless guesses by resetting the counters. */
    @Test
    void loggingInAgainGivesNoNewCodeGuesses() throws Exception {
        for (var path : List.of("/auth/password", "/auth/2fa/disable")) {
            var email = uniqueEmail();
            var client = loggedInClient(email);
            var secret = enable2fa(client);
            java.util.function.Function<String, String> request = code ->
                    path.equals("/auth/password") ? passwordJson(PASSWORD, "a-new-password", code) : disableJson(PASSWORD, code);

            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < 5; i++) {
                    assertThat(post(client, path, request.apply(TotpTestCodes.wrongCode(secret))).statusCode()).as(path).isEqualTo(401);
                }
                // a refused new password resets nothing, a correct login resets the password counters
                assertThat(post(client, "/auth/password", passwordJson(PASSWORD, PASSWORD, "123456")).statusCode()).isEqualTo(400);
                assertThat(post(client, path, request.apply(TotpTestCodes.nextCode(secret))).statusCode()).as(path).isEqualTo(429);
                clock.advance(Duration.ofSeconds(61));
                assertThat(post(newClient(), "/auth/login", credentials(email)).statusCode()).isEqualTo(200);
                clock.reset();
            }

            assertThat(post(client, path, request.apply(TotpTestCodes.nextCode(secret))).statusCode()).as(path).isEqualTo(429);
            assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
        }
    }

    // ---------- guessing over several rounds (L.2) ----------

    @Test
    void newPasswordRoundsGiveNoNewCodeGuesses() throws Exception {
        var email = uniqueEmail();
        var secret = enable2fa(loggedInClient(email));
        for (int round = 0; round < 2; round++) {
            var client = newClient();
            assertThat(body(post(client, "/auth/login", credentials(email)))).contains("twoFactorRequired");
            for (int i = 0; i < 5; i++) {
                assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.wrongCode(secret))).statusCode()).isEqualTo(401);
            }
        }

        var client = newClient();
        post(client, "/auth/login", credentials(email));
        var blocked = post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));   // even the right one
        assertThat(blocked.statusCode()).isEqualTo(429);
        assertThat(body(blocked)).isEqualTo("{\"error\":\"Too many attempts. Try again in 1 minute\"}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);

        clock.advance(Duration.ofSeconds(61));
        assertThat(post(client, "/auth/2fa/verify", codeJson(TotpTestCodes.codeAt(secret, clock.instant()))).statusCode()).isEqualTo(200);
    }

    @Test
    void turning2faOffCanNotBeGuessed() throws Exception {
        var client = loggedInClient(uniqueEmail());
        var secret = enable2fa(client);
        for (int i = 0; i < 5; i++) {
            assertThat(post(client, "/auth/2fa/disable", disableJson("wrong-password", TotpTestCodes.nextCode(secret))).statusCode())
                    .isEqualTo(401);
        }

        assertThat(post(client, "/auth/2fa/disable", disableJson(PASSWORD, TotpTestCodes.nextCode(secret))).statusCode()).isEqualTo(429);
        assertThat(json(get(client, "/auth/me")).get("twoFactorEnabled").asBoolean()).isTrue();
    }

    // ---------- audit log (L.3) ----------

    private List<String> auditOf(String email) {
        return jdbc.queryForList("select type from audit_events where user_id = (select id from users where email = ?) order by id",
                String.class, email);
    }

    @Test
    void auditLogTellsAWrongCodeFromAWrongPassword() throws Exception {
        var email = uniqueEmail();
        var laptop = loggedInClient(email);
        var secret = enable2fa(laptop);
        var phone = newClient();
        post(phone, "/auth/login", credentials(email));   // the password step alone is no login
        post(phone, "/auth/2fa/verify", codeJson(TotpTestCodes.wrongCode(secret)));
        post(phone, "/auth/2fa/verify", codeJson(TotpTestCodes.nextCode(secret)));
        clock.advance(Duration.ofMinutes(1));
        var code = TotpTestCodes.codeAt(secret, clock.instant());
        post(laptop, "/auth/2fa/disable", disableJson("wrong-password", code));
        post(laptop, "/auth/2fa/disable", disableJson(PASSWORD, code));

        assertThat(auditOf(email)).containsExactly("REGISTERED", "LOGIN", "TWO_FACTOR_ENABLED",
                "LOGIN_CODE_FAILED", "LOGIN", "TWO_FACTOR_DISABLE_FAILED", "TWO_FACTOR_DISABLED");
    }

    // ---------- helpers ----------

    private String setupSecret(HttpClient client) throws Exception {
        var response = post(client, "/auth/2fa/setup", "");
        assertThat(response.statusCode()).isEqualTo(200);
        return json(response).get("secret").asString();
    }

    /** Turns 2FA on for the client's user and returns the secret (what the authenticator app holds). */
    private String enable2fa(HttpClient client) throws Exception {
        var secret = setupSecret(client);
        assertThat(post(client, "/auth/2fa/confirm", codeJson(TotpTestCodes.currentCode(secret))).statusCode()).isEqualTo(204);
        return secret;
    }

    private static String credentials(String email) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
    }

    private static String cookie(HttpClient client, String name) {
        var cookies = (CookieManager) client.cookieHandler().orElseThrow();
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals(name) && !c.getValue().isEmpty())
                .map(HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    /** A new client that only has the given cookies (e.g. a stolen old session id). */
    private HttpClient withCookies(String sessionId, String xsrf) {
        var manager = new CookieManager();
        var uri = URI.create(url("/"));
        if (sessionId != null) {
            var session = new HttpCookie("JSESSIONID", sessionId);
            session.setPath("/");
            manager.getCookieStore().add(uri, session);
        }
        if (xsrf != null) {
            var token = new HttpCookie("XSRF-TOKEN", xsrf);
            token.setPath("/");
            manager.getCookieStore().add(uri, token);
        }
        return HttpClient.newBuilder().cookieHandler(manager).build();
    }

    /** POST with an explicitly chosen X-XSRF-TOKEN header (e.g. an outdated token). */
    private HttpResponse<byte[]> postWithToken(HttpClient client, String path, String json, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String disableJson(String password, String code) {
        return "{\"password\":\"" + password + "\",\"code\":\"" + code + "\"}";
    }

    private HttpRequest postRequest(String path, String json, String token) {
        return HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .header("X-XSRF-TOKEN", token)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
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
        return json(response, 200);
    }

    private static JsonNode json(HttpResponse<byte[]> response, int status) {
        assertThat(response.statusCode()).as(body(response)).isEqualTo(status);
        return JSON.readTree(response.body());
    }

    private static List<String> fieldNames(JsonNode node) {
        return List.copyOf(node.propertyNames());
    }
}
