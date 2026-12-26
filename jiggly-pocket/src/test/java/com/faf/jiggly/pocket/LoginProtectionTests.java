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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** L.1 over real HTTP. The rules themselves: LoginThrottleTests. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads"
        })
@Import(TestcontainersConfiguration.class)
class LoginProtectionTests {

    private static final String PASSWORD = "supersecret123";

    @Value("${local.server.port}")
    private int port;

    /** A new browser for every request: an attacker doesn't keep cookies either. */
    private HttpResponse<String> post(String path, String email, String password, String forwardedFor) throws Exception {
        var cookies = new CookieManager();
        try (var client = HttpClient.newBuilder().cookieHandler(cookies).build()) {
            client.send(HttpRequest.newBuilder(uri("/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
            var token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
            return client.send(HttpRequest.newBuilder(uri(path)).header("X-XSRF-TOKEN", token)
                    .header("Content-Type", "application/json").header("X-Forwarded-For", forwardedFor)
                    .header("X-Real-IP", forwardedFor).header("Forwarded", "for=" + forwardedFor)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@test.com";
    }

    @Test
    void afterFiveWrongPasswordsEvenTheRightOneHasToWait() throws Exception {
        var known = uniqueEmail();
        assertThat(post("/auth/register", known, PASSWORD, "10.0.0.1").statusCode()).isEqualTo(201);

        for (var email : new String[] {known, uniqueEmail()}) {   // the same answers for an account that doesn't exist
            for (int i = 1; i <= 5; i++) {
                var wrong = post("/auth/login", email, "wrong-password", "10.0.0." + i);
                assertThat(wrong.statusCode()).as("attempt " + i).isEqualTo(401);
                assertThat(wrong.body()).isEqualTo("{\"error\":\"Invalid credentials\"}");
            }

            // a faked address in a header doesn't make anybody a new sender
            var blocked = post("/auth/login", email, PASSWORD, "10.0.0.99");
            assertThat(blocked.statusCode()).isEqualTo(429);
            assertThat(blocked.body()).isEqualTo("{\"error\":\"Too many attempts. Try again in 1 minute\"}");
            assertThat(Integer.parseInt(blocked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1, 60);
        }
    }

    @Test
    void fewTyposDoNotMatter() throws Exception {
        var email = uniqueEmail();
        post("/auth/register", email, PASSWORD, "10.0.0.1");
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                assertThat(post("/auth/login", email, "wrong-password", "10.0.0.1").statusCode()).isEqualTo(401);
            }
            assertThat(post("/auth/login", email, PASSWORD, "10.0.0.1").statusCode()).isEqualTo(200);
        }
    }
}
