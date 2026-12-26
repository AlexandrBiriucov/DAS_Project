package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** H.2: with the setting from compose.yaml, no cookie may ever travel over plain http. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads",
                "JIGGLY_SECURE_COOKIES=true"
        })
@Import(TestcontainersConfiguration.class)
class SecureCookieTests {

    @Value("${local.server.port}")
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();
    private final Map<String, String> cookies = new HashMap<>();   // by hand: a real client wouldn't send them over http

    /** Sends the request, remembers the new cookies and returns the raw Set-Cookie lines. */
    private List<String> send(String method, String path, String json, int expectedStatus) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json));
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue())
                    .collect(Collectors.joining("; ")));
            request.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
        }
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        var lines = response.headers().allValues("Set-Cookie");
        lines.stream().flatMap(line -> HttpCookie.parse(line).stream()).forEach(c -> cookies.put(c.getName(), c.getValue()));
        return lines;
    }

    @Test
    void everyCookieIsSecure() throws Exception {
        var user = "{\"email\":\"user-" + UUID.randomUUID() + "@test.com\",\"password\":\"supersecret123\"}";

        var csrf = send("GET", "/auth/csrf", "", 200);
        send("POST", "/auth/register", user, 201);
        var login = send("POST", "/auth/login", user, 200);
        send("GET", "/auth/me", "", 200);
        var logout = send("POST", "/auth/logout", "", 204);

        assertThat(csrf).singleElement().asString().startsWith("XSRF-TOKEN=");
        assertThat(login).anyMatch(line -> line.startsWith("JSESSIONID=")).anyMatch(line -> line.startsWith("XSRF-TOKEN="));
        for (var lines : List.of(csrf, login, logout)) {
            assertThat(lines).isNotEmpty().allMatch(line -> line.contains("; Secure") && line.contains("SameSite=Strict"));
        }
        assertThat(login).filteredOn(line -> line.startsWith("JSESSIONID=")).allMatch(line -> line.contains("; HttpOnly"));
    }
}
