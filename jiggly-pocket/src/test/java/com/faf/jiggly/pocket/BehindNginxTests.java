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

/**
 * H.3: with the setting from compose.yaml the login limits count the visitor's address, which nginx sends in X-Real-IP.
 * Here the test plays nginx. That the header is ignored without this setting: LoginProtectionTests.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads",
                "JIGGLY_CLIENT_ADDRESS_HEADER=X-Real-IP"
        })
@Import(TestcontainersConfiguration.class)
class BehindNginxTests {

    private static final String PASSWORD = "supersecret123";

    @Value("${local.server.port}")
    private int port;

    private HttpResponse<String> post(String path, String email, String password, String visitor, String faked) throws Exception {
        var cookies = new CookieManager();
        try (var client = HttpClient.newBuilder().cookieHandler(cookies).build()) {
            client.send(HttpRequest.newBuilder(uri("/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
            var token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
            return client.send(HttpRequest.newBuilder(uri(path)).header("X-XSRF-TOKEN", token)
                    .header("Content-Type", "application/json").header("X-Real-IP", visitor)
                    .header("X-Forwarded-For", faked)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    @Test
    void theAttackerIsSlowedDownButNotTheOwner() throws Exception {
        var email = "user-" + UUID.randomUUID() + "@test.com";
        assertThat(post("/auth/register", email, PASSWORD, "203.0.113.7", "198.51.100.1").statusCode()).isEqualTo(201);

        for (int i = 1; i <= 5; i++) {
            assertThat(post("/auth/login", email, "wrong-password", "203.0.113.66", "198.51.100." + i).statusCode()).isEqualTo(401);
        }

        // the attacker waits, with every faked X-Forwarded-For; the owner at another address logs in normally
        assertThat(post("/auth/login", email, PASSWORD, "203.0.113.66", "198.51.100.99").statusCode()).isEqualTo(429);
        assertThat(post("/auth/login", email, PASSWORD, "203.0.113.7", "198.51.100.1").statusCode()).isEqualTo(200);
    }
}
