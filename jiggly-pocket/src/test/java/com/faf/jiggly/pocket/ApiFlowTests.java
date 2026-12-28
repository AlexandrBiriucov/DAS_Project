package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.domain.model.Role;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import com.faf.jiggly.pocket.domain.usecase.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // 32 zero bytes, base64. Test key only, never use it for real data.
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads",
                // tests use plain http, and a Secure cookie would not be sent over http
                "server.servlet.session.cookie.secure=false",
                "spring.servlet.multipart.max-file-size=1MB",
                "spring.servlet.multipart.max-request-size=1MB",
                "server.tomcat.basedir=target/test-tomcat",   // so a test can look into Tomcat's temporary files
        })
@Import(TestcontainersConfiguration.class)
class ApiFlowTests {

    private static final String PASSWORD = "supersecret123";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserService userService;

    /** One "user" = one HTTP client with its own cookie jar. */
    @Autowired
    private JdbcTemplate jdbc;

    private HttpClient newClient() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@test.com";
    }

    /** The client's current CSRF token: read from its XSRF-TOKEN cookie, fetched from /auth/csrf first if missing. */
    private String csrfToken(HttpClient client) throws Exception {
        var existing = xsrfCookie(client);
        if (existing != null) {
            return existing;
        }
        assertThat(get(client, "/auth/csrf").statusCode()).isEqualTo(200);
        var token = xsrfCookie(client);
        assertThat(token).as("XSRF-TOKEN cookie after GET /auth/csrf").isNotNull();
        return token;
    }

    private static String xsrfCookie(HttpClient client) {
        var cookies = (CookieManager) client.cookieHandler().orElseThrow();
        return cookies.getCookieStore().getCookies().stream()
                .filter(c -> c.getName().equals("XSRF-TOKEN") && !c.getValue().isEmpty())
                .map(HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    private HttpResponse<byte[]> postJson(HttpClient client, String path, String json) throws Exception {
        return postJson(client, path, json, csrfToken(client));
    }

    /** csrfToken == null sends no X-XSRF-TOKEN header at all. */
    private HttpResponse<byte[]> postJson(HttpClient client, String path, String json, String csrfToken) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (csrfToken != null) {
            builder.header("X-XSRF-TOKEN", csrfToken);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> register(HttpClient client, String email, String password) throws Exception {
        return postJson(client, "/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private HttpResponse<byte[]> login(HttpClient client, String email, String password) throws Exception {
        return postJson(client, "/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private HttpResponse<byte[]> get(HttpClient client, String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(path))).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> upload(HttpClient client, String filename, byte[] content) throws Exception {
        return upload(client, filename, content, null, csrfToken(client));
    }

    /** description == null sends no description part; csrfToken == null sends no X-XSRF-TOKEN header. */
    private HttpResponse<byte[]> upload(HttpClient client, String filename, byte[] content,
                                        String description, String csrfToken) throws Exception {
        var boundary = "----test" + UUID.randomUUID();
        var out = new ByteArrayOutputStream();
        if (description != null) {
            out.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"description\"\r\n\r\n"
                    + description + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        out.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        var builder = HttpRequest.newBuilder(URI.create(url("/files/upload")))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
        if (csrfToken != null) {
            builder.header("X-XSRF-TOKEN", csrfToken);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String body(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private static String extractId(HttpResponse<byte[]> response) {
        var matcher = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(body(response));
        assertThat(matcher.find()).as("response has an id: " + body(response)).isTrue();
        return matcher.group(1);
    }

    // ---------- registration ----------

    @Test
    void registerCreatesUser() throws Exception {
        var response = register(newClient(), uniqueEmail(), PASSWORD);
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(extractId(response)).isNotBlank();
    }

    @Test
    void registerSameEmailTwiceGivesConflict() throws Exception {
        var email = uniqueEmail();
        assertThat(register(newClient(), email, PASSWORD).statusCode()).isEqualTo(201);
        assertThat(register(newClient(), email, PASSWORD).statusCode()).isEqualTo(409);
    }

    @Test
    void nobodyCanChooseARoleWhenRegistering() throws Exception {
        var email = uniqueEmail();
        var response = postJson(newClient(), "/auth/register", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"role\":\"ADMIN\",\"locked\":true}");

        // the extra fields are ignored: the request record has only email and password
        assertThat(response.statusCode()).isEqualTo(201);
        var user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.role()).isEqualTo(Role.USER);
        assertThat(user.locked()).isFalse();
    }

    @Test
    void registerRejectsShortPassword() throws Exception {
        assertThat(register(newClient(), uniqueEmail(), "123").statusCode()).isEqualTo(400);
    }

    @Test
    void registerRejectsInvalidEmail() throws Exception {
        assertThat(register(newClient(), "not-an-email", PASSWORD).statusCode()).isEqualTo(400);
    }

    // ---------- login and session ----------

    @Test
    void loginWithCorrectPasswordWorks() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);

        assertThat(login(client, email, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void loginWithWrongPasswordOrUnknownEmailIsRejected() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);

        var wrongPassword = login(client, email, "wrongpassword");
        var unknownEmail = login(client, uniqueEmail(), PASSWORD);

        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(unknownEmail.statusCode()).isEqualTo(401);
        // same message in both cases, so nobody can find out which emails exist
        assertThat(body(wrongPassword)).isEqualTo(body(unknownEmail));
    }

    @Test
    void sessionCookieHasSecurityFlags() throws Exception {
         var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);

        var response = login(client, email, PASSWORD);
        var cookie = response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("JSESSIONID"))
                .findFirst().orElseThrow();

        assertThat(cookie).containsIgnoringCase("HttpOnly");
        assertThat(cookie).containsIgnoringCase("SameSite=Strict");
        // Secure is switched off in this test because it uses plain http
    }

    @Test
    void meRequiresLoginAndLogoutEndsTheSession() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);

        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);   // not logged in yet

        login(client, email, PASSWORD);
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(200);   // logged in

        postJson(client, "/auth/logout", "{}");
        assertThat(get(client, "/auth/me").statusCode()).isEqualTo(401);   // session destroyed
    }

    @Test
    void meReturnsOnlyMyOwnIdAndEmail() throws Exception {
        var alice = newClient();
        var aliceEmail = uniqueEmail();
        var aliceId = extractId(register(alice, aliceEmail, PASSWORD));
        login(alice, aliceEmail.toUpperCase(), PASSWORD);   // email is case-insensitive

        var bob = newClient();
        var bobEmail = uniqueEmail();
        register(bob, bobEmail, PASSWORD);
        login(bob, bobEmail, PASSWORD);

        var me = json(get(alice, "/auth/me"));
        assertThat(me.get("id").asString()).isEqualTo(aliceId);
        assertThat(me.get("email").asString()).isEqualTo(aliceEmail);   // the stored (lower-case) email
        assertThat(fieldNames(me)).containsExactlyInAnyOrder("id", "email", "role", "twoFactorEnabled");   // never the hash

        assertThat(json(get(bob, "/auth/me")).get("email").asString()).isEqualTo(bobEmail);
    }

    private static List<String> fieldNames(JsonNode node) {
        var names = new ArrayList<String>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    // ---------- upload and download ----------

    @Test
    void uploadAndDownloadRequireLogin() throws Exception {
        var anonymous = newClient();

        assertThat(upload(anonymous, "a.txt", "data".getBytes()).statusCode()).isEqualTo(401);
        assertThat(get(anonymous, "/files/" + UUID.randomUUID()).statusCode()).isEqualTo(401);
    }

    @Test
    void ownerCanUploadAndDownloadTheSameContent() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);

        var original = ("round trip " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8);

        var uploaded = upload(client, "hello.txt", original);
        assertThat(uploaded.statusCode()).isEqualTo(201);

        var downloaded = get(client, "/files/" + extractId(uploaded));
        assertThat(downloaded.statusCode()).isEqualTo(200);
        assertThat(downloaded.body()).isEqualTo(original);
    }

    // ---------- list my files (GET /files) ----------

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode json(HttpResponse<byte[]> response) {
        return JSON.readTree(body(response));
    }

    private static List<String> titles(JsonNode list) {
        var titles = new ArrayList<String>();
        list.forEach(entry -> titles.add(entry.get("title").asString()));
        return titles;
    }

    @Test
    void listRequiresLogin() throws Exception {
        var response = get(newClient(), "/files");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Not logged in\"}");
    }

    @Test
    void newUserGetsAnEmptyList() throws Exception {
        var response = get(loggedInClient(), "/files");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).isEqualTo("[]");
    }

    @Test
    void listShowsOnlyMyOwnFilesNewestFirst() throws Exception {
        var alice = loggedInClient();
        var bob = loggedInClient();
        var first = extractId(upload(alice, "first.txt", "1".getBytes()));
        var bobsFile = extractId(upload(bob, "bobs.txt", "b".getBytes()));
        var second = extractId(upload(alice, "second.txt", "2".getBytes()));
        var third = extractId(upload(alice, "third.txt", "3".getBytes()));

        var aliceList = json(get(alice, "/files"));
        var bobList = json(get(bob, "/files"));

        assertThat(titles(aliceList)).containsExactly("third.txt", "second.txt", "first.txt");
        assertThat(aliceList.get(0).get("id").asString()).isEqualTo(third);
        assertThat(aliceList.get(2).get("id").asString()).isEqualTo(first);
        assertThat(body(get(alice, "/files"))).doesNotContain(bobsFile).doesNotContain("bobs.txt");

        assertThat(titles(bobList)).containsExactly("bobs.txt");
        assertThat(body(get(bob, "/files"))).doesNotContain(first).doesNotContain(second).doesNotContain(third);
    }

    @Test
    void listContainsOnlyHarmlessFields() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        var userId = extractId(register(client, email, PASSWORD));
        login(client, email, PASSWORD);
        var withDescription = extractId(upload(client, "a.txt", "data".getBytes(), "my notes", csrfToken(client)));
        var withoutDescription = extractId(upload(client, "b.txt", "data".getBytes()));
        var storedName = documentRepository.findById(UUID.fromString(withDescription)).orElseThrow().path();

        var response = get(client, "/files");
        var list = json(response);

        assertThat(response.statusCode()).isEqualTo(200);
        for (var entry : list) {
            var fields = new ArrayList<String>();
            entry.propertyNames().forEach(fields::add);
            assertThat(fields).containsExactlyInAnyOrder("id", "title", "description", "createdAt", "favourite", "folderId");
            assertThat(entry.get("favourite").asBoolean()).isFalse();   // a new file has no star
            assertThat(entry.get("folderId").isNull()).isTrue();         // and is in no folder
            assertThat(Instant.parse(entry.get("createdAt").asString())).isBefore(Instant.now().plusSeconds(1));
        }
        // newest first: b.txt (no description) then a.txt; empty description is sent as null
        assertThat(list.get(0).get("id").asString()).isEqualTo(withoutDescription);
        assertThat(list.get(0).get("description").isNull()).isTrue();
        assertThat(list.get(1).get("description").asString()).isEqualTo("my notes");
        // the stored file name and the owner id never leave the server
        assertThat(body(response)).doesNotContain(storedName).doesNotContain(userId).doesNotContain("path");
    }

    // ---------- delete my file (DELETE /files/{id}) ----------

    /** csrfToken == null sends no X-XSRF-TOKEN header at all. */
    // ---------- stored XSS (step 5.8): HTML in user data is only ever data ----------
    // The server stores and returns such values unchanged, as JSON (never as an HTML page); the frontend
    // puts them in with textContent, and the CSP blocks inline code as a second layer. Downloads are
    // always attachments, so a stored file is never opened as a page.

    private static final String XSS_NAME = "<img src=x onerror=alert(1)>.txt";
    private static final String XSS_DESCRIPTION = "<script>alert(1)</script><b>bold</b><a href=javascript:alert(1)>x</a>";

    @Test
    void htmlInFileNameAndDescriptionIsReturnedAsPlainJsonData() throws Exception {
        var client = loggedInClient();
        var content = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        var uploaded = upload(client, XSS_NAME, content, XSS_DESCRIPTION, csrfToken(client));
        assertThat(uploaded.statusCode()).isEqualTo(201);
        var id = extractId(uploaded);

        var list = get(client, "/files");
        assertThat(list.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(list.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        var entry = json(list).get(0);
        assertThat(entry.get("title").asString()).isEqualTo(XSS_NAME);
        assertThat(entry.get("description").asString()).isEqualTo(XSS_DESCRIPTION);

        var download = get(client, "/files/" + id);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.headers().firstValue("Content-Type")).hasValue("application/octet-stream");
        assertThat(download.headers().firstValue("Content-Disposition")).hasValueSatisfying(
                disposition -> assertThat(disposition).startsWith("attachment;"));
        assertThat(download.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(download.body()).isEqualTo(content);
    }

    @Test
    void htmlInEmailIsReturnedAsPlainJsonData() throws Exception {
        // such an address can't be registered any more (EmailRule), but an old account may still have one
        var email = "\"<img src=x onerror=alert(1)>" + UUID.randomUUID().toString().substring(0, 8) + "\"@test.com";
        var credentials = JSON.writeValueAsString(java.util.Map.of("email", email, "password", PASSWORD));
        var client = newClient();
        assertThat(postJson(client, "/auth/register", credentials).statusCode()).isEqualTo(400);
        userService.register(email, PASSWORD);   // past the check, like an account from before
        assertThat(postJson(client, "/auth/login", credentials).statusCode()).isEqualTo(200);

        var me = get(client, "/auth/me");
        assertThat(me.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(json(me).get("email").asString()).isEqualTo(email);
    }

    private HttpResponse<byte[]> delete(HttpClient client, String path, String csrfToken) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url(path))).DELETE();
        if (csrfToken != null) {
            builder.header("X-XSRF-TOKEN", csrfToken);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private Path storedFile(String documentId) {
        var storedName = documentRepository.findById(UUID.fromString(documentId)).orElseThrow().path();
        return Path.of("target/test-uploads", storedName);
    }

    @Test
    void ownerDeletesFileRowAndEncryptedFileAreGone() throws Exception {
        var client = loggedInClient();
        var id = extractId(upload(client, "bye.txt", "data".getBytes()));
        var file = storedFile(id);
        assertThat(file).exists();

        var response = delete(client, "/files/" + id, csrfToken(client));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(get(client, "/files/" + id).statusCode()).isEqualTo(404);
        assertThat(body(get(client, "/files"))).isEqualTo("[]");
        assertThat(documentRepository.findById(UUID.fromString(id))).isEmpty();   // row gone
        assertThat(file).doesNotExist();                                           // encrypted file gone
    }

    @Test
    void otherUserCannotDeleteMyFile() throws Exception {
        var alice = loggedInClient();
        var bob = loggedInClient();
        var original = "alice's data".getBytes(StandardCharsets.UTF_8);
        var id = extractId(upload(alice, "private.txt", original));

        var response = delete(bob, "/files/" + id, csrfToken(bob));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(body(response)).isEqualTo("{\"error\":\"Not found\"}");   // same as a file that doesn't exist
        assertThat(storedFile(id)).exists();
        var download = get(alice, "/files/" + id);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(original);
    }

    @Test
    void deletingUnknownOrInvalidIdGives404() throws Exception {
        var client = loggedInClient();

        var unknown = delete(client, "/files/" + UUID.randomUUID(), csrfToken(client));
        var invalid = delete(client, "/files/not-a-uuid", csrfToken(client));

        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(body(unknown)).isEqualTo("{\"error\":\"Not found\"}");
        assertThat(invalid.statusCode()).isEqualTo(404);
        assertThat(body(invalid)).isEqualTo("{\"error\":\"Not found\"}");
    }

    @Test
    void deleteWithoutCsrfTokenIsRejected() throws Exception {
        var client = loggedInClient();
        var id = extractId(upload(client, "keep.txt", "data".getBytes()));

        var response = delete(client, "/files/" + id, null);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(body(response)).isEqualTo("{\"error\":\"Forbidden\"}");
        assertThat(storedFile(id)).exists();
        assertThat(get(client, "/files/" + id).statusCode()).isEqualTo(200);
    }

    @Test
    void deleteRequiresLogin() throws Exception {
        var anonymous = newClient();   // has a CSRF token, but no session

        var response = delete(anonymous, "/files/" + UUID.randomUUID(), csrfToken(anonymous));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response)).isEqualTo("{\"error\":\"Not logged in\"}");
    }

    @Test
    void deleteStillRemovesTheRowWhenTheEncryptedFileIsAlreadyMissing() throws Exception {
        var client = loggedInClient();
        var id = extractId(upload(client, "half-gone.txt", "data".getBytes()));
        Files.delete(storedFile(id));

        var response = delete(client, "/files/" + id, csrfToken(client));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(documentRepository.findById(UUID.fromString(id))).isEmpty();
    }

    // ---------- malformed input found by the OWASP ZAP active scan: 400, never 500 ----------

    private static final String NUL = String.valueOf((char) 0);

    /** POST with the client's CSRF token; contentType == null sends no Content-Type header. */
    private HttpResponse<byte[]> postRaw(HttpClient client, String path, String contentType, byte[] body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url(path)))
                .header("X-XSRF-TOKEN", csrfToken(client))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static void assertShortJsonError(HttpResponse<byte[]> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(body(response)).startsWith("{\"error\":\"").doesNotContain("Exception").doesNotContain("at com.");
    }

    /** The client says which format it wants ("Accept"). An error is short JSON anyway, never a 500 or an HTML page. */
    @Test
    void errorsAreJsonWhateverFormatTheClientAsksFor() throws Exception {
        var user = loggedInClient();
        for (var accept : List.of("image/png", "text/html", "application/xml", "WEB-INF/web.xml", "*/*")) {
            // our own exception: this one was the 500
            var ownError = postAccepting(user, accept, "/auth/2fa/confirm", "{\"code\":\"000000\"}");
            assertThat(ownError.statusCode()).as(accept).isEqualTo(400);
            assertThat(body(ownError)).as(accept).isEqualTo("{\"error\":\"No 2FA setup in progress\"}");

            // Spring's exception, without a login: this one was an empty answer or an HTML page
            var springError = postAccepting(newClient(), accept, "/auth/login", "{");
            assertThat(springError.statusCode()).as(accept).isEqualTo(400);
            assertThat(body(springError)).as(accept).isEqualTo("{\"error\":\"Malformed request body\"}");
        }
    }

    /** "?=" is a value without a name: Tomcat refuses to read such parameters. The client's mistake, so no 500. */
    @Test
    void brokenUrlParametersAreAClientError() throws Exception {
        var user = loggedInClient();
        for (var query : List.of("?=", "?&=", "?page=0&=x")) {
            var response = get(user, "/auth/activity" + query);
            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(body(response)).as(query).isEqualTo("{\"error\":\"Bad request\"}");
        }
    }

    private HttpResponse<byte[]> postAccepting(HttpClient client, String accept, String path, String json) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .header("X-XSRF-TOKEN", csrfToken(client))
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void registerWithNulByteInEmailGives400() throws Exception {
        // JSON "\u0000" is the NUL byte; Postgres refuses it in text columns, so it must never get that far
        var response = postJson(newClient(), "/auth/register",
                "{\"email\":\"a\\u0000b@test.com\",\"password\":\"" + PASSWORD + "\"}");

        assertShortJsonError(response, 400);
    }

    @Test
    void loginWithNulByteInEmailGives400() throws Exception {
        var response = postJson(newClient(), "/auth/login",
                "{\"email\":\"a\\u0000b@test.com\",\"password\":\"" + PASSWORD + "\"}");

        assertShortJsonError(response, 400);
    }

    @Test
    void otherControlCharactersInEmailGive400() throws Exception {
        for (var control : List.of("\\u0001", "\\u001f", "\\u007f", "\\n", "\\t")) {
            var response = postJson(newClient(), "/auth/register",
                    "{\"email\":\"a" + control + "b@test.com\",\"password\":\"" + PASSWORD + "\"}");
            assertThat(response.statusCode()).as("email with " + control).isEqualTo(400);
        }
    }

    @Test
    void uploadWithNulByteInFileNameGives400() throws Exception {
        var response = upload(loggedInClient(), "evil" + NUL + ".txt", "data".getBytes());

        assertShortJsonError(response, 400);
    }

    @Test
    void uploadWithOtherControlCharacterInFileNameGives400() throws Exception {
        var response = upload(loggedInClient(), "evil" + (char) 1 + ".txt", "data".getBytes());

        assertShortJsonError(response, 400);
    }

    @Test
    void uploadWithQuoteInFileNameGives400() throws Exception {
        // filename="a"b.txt" : the quote ends the header value early, so the part header is malformed
        var response = upload(loggedInClient(), "a\"b.txt", "data".getBytes());

        assertShortJsonError(response, 400);
    }

    @Test
    void uploadWithControlCharacterInDescriptionGives400() throws Exception {
        var client = loggedInClient();

        var nul = upload(client, "a.txt", "data".getBytes(), "note" + NUL, csrfToken(client));
        var other = upload(client, "a.txt", "data".getBytes(), "note" + (char) 27, csrfToken(client));

        assertShortJsonError(nul, 400);
        assertShortJsonError(other, 400);
        assertThat(body(get(client, "/files"))).isEqualTo("[]");   // nothing was stored
    }

    @Test
    void malformedMultipartBodyGives400() throws Exception {
        var client = loggedInClient();

        var garbage = postRaw(client, "/files/upload", "multipart/form-data; boundary=xyz",
                "this is not multipart at all".getBytes(StandardCharsets.UTF_8));
        var truncated = postRaw(client, "/files/upload", "multipart/form-data; boundary=xyz",
                ("--xyz\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.txt\"\r\n\r\nda")
                        .getBytes(StandardCharsets.UTF_8));   // the closing boundary never comes

        assertShortJsonError(garbage, 400);
        assertShortJsonError(truncated, 400);
    }

    @Test
    void uploadThatIsNotMultipartGives400() throws Exception {
        var client = loggedInClient();

        var json = postRaw(client, "/files/upload", "application/json", "{\"file\":\"x\"}".getBytes());
        var noContentType = postRaw(client, "/files/upload", null, new byte[0]);

        assertShortJsonError(json, 400);
        assertShortJsonError(noContentType, 400);
    }

    @Test
    void uploadWithoutFilePartGives400() throws Exception {
        var client = loggedInClient();
        var body = "--xyz\r\nContent-Disposition: form-data; name=\"description\"\r\n\r\nno file\r\n--xyz--\r\n";

        var response = postRaw(client, "/files/upload", "multipart/form-data; boundary=xyz",
                body.getBytes(StandardCharsets.UTF_8));

        assertShortJsonError(response, 400);
    }

    // ---------- deterministic validation errors (ZAP SQL injection false positive) ----------

    @Test
    void sameInvalidRequestAlwaysGivesSameResponse() throws Exception {
        // the exact request ZAP sent: two errors at once (bad email AND too-short password)
        var json = "{\"email\":\"short@test.com AND 1=2 --\",\"password\":\"1234567\"}";
        var bodies = new java.util.HashSet<String>();

        for (int i = 0; i < 20; i++) {
            var response = postJson(newClient(), "/auth/register", json);
            assertThat(response.statusCode()).isEqualTo(400);
            bodies.add(body(response));
        }

        // fixed order: email is checked before password
        assertThat(bodies).containsExactly("{\"error\":\"Invalid email\"}");
    }

    @Test
    void uploadWithSeveralDescriptionErrorsAlwaysGivesSameResponse() throws Exception {
        var client = loggedInClient();
        var description = "x".repeat(501) + (char) 1;   // too long AND a control character
        var bodies = new java.util.HashSet<String>();

        for (int i = 0; i < 10; i++) {
            var response = upload(client, "a.txt", "data".getBytes(), description, csrfToken(client));
            assertThat(response.statusCode()).isEqualTo(400);
            bodies.add(body(response));
        }

        // fixed order: length (Size) before format (Pattern)
        assertThat(bodies).containsExactly("{\"error\":\"Description must be at most 500 characters\"}");
    }

    @Test
    void recordWithoutEncryptedFileGives404NotA500() throws Exception {
        // e.g. a record created by a local run, whose file is in the local uploads folder, not in the Docker volume
        var client = loggedInClient();
        var id = extractId(upload(client, "gone.txt", "data".getBytes()));
        var storedName = documentRepository.findById(UUID.fromString(id)).orElseThrow().path();
        Files.delete(Path.of("target/test-uploads", storedName));

        var response = get(client, "/files/" + id);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(body(response)).isEqualTo("{\"error\":\"Not found\"}");   // same answer as an unknown id, no details
    }

    @Test
    void fileOnDiskIsEncrypted() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);

        var secret = "TOP-SECRET-" + UUID.randomUUID();
        assertThat(upload(client, "secret.txt", secret.getBytes(StandardCharsets.UTF_8)).statusCode())
                .isEqualTo(201);

        try (var files = Files.list(Path.of("target/test-uploads"))) {
            var stored = files.toList();
            assertThat(stored).isNotEmpty();
            for (var file : stored) {
                var content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertThat(content).doesNotContain(secret);   // no readable text on disk
            }
        }
    }

    @Test
    void anotherUserCannotDownloadMyFile() throws Exception {
        var ana = newClient();
        var anaEmail = uniqueEmail();
        register(ana, anaEmail, PASSWORD);
        login(ana, anaEmail, PASSWORD);
        var fileId = extractId(upload(ana, "private.txt", "ana's data".getBytes()));

        var bob = newClient();
        var bobEmail = uniqueEmail();
        register(bob, bobEmail, PASSWORD);
        login(bob, bobEmail, PASSWORD);

        assertThat(get(bob, "/files/" + fileId).statusCode()).isEqualTo(404);
        assertThat(get(ana, "/files/" + fileId).statusCode()).isEqualTo(200);   // the owner still can
    }

    @Test
    void unknownOrInvalidFileIdGivesNotFound() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);

        assertThat(get(client, "/files/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        assertThat(get(client, "/files/not-a-uuid").statusCode()).isEqualTo(404);
    }

    //  validation

    private HttpClient loggedInClient() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);
        return client;
    }

    @Test
    void textDisguisedAsImageIsRejected() throws Exception {
        var response = upload(loggedInClient(), "evil.png", "just text, not a png".getBytes());
        assertThat(response.statusCode()).isEqualTo(415);
    }

    @Test
        void executableDisguisedAsTextFileIsRejected() throws Exception {
        var fakeExe = new byte[512];
        fakeExe[0] = 'M';
        fakeExe[1] = 'Z';
        var response = upload(loggedInClient(), "notes.txt", fakeExe);
        assertThat(response.statusCode()).isEqualTo(415);
        }

    @Test
        void realPngIsAccepted() throws Exception {
        var png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A,
                0, 0, 0, 0x0D, 'I', 'H', 'D', 'R', 0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0};
        var response = upload(loggedInClient(), "pixel.png", png);
        assertThat(response.statusCode()).isEqualTo(201);
        }

    @Test
        void tooLargeFileIsRejected() throws Exception {
            var response = upload(loggedInClient(), "big.txt", new byte[2 * 1024 * 1024]);
            assertThat(response.statusCode()).isEqualTo(413);
        }

    // ---------- CSRF ----------

    @Test
    void postWithoutCsrfTokenIsRejected() throws Exception {
        var json = "{\"email\":\"" + uniqueEmail() + "\",\"password\":\"" + PASSWORD + "\"}";
        var noToken = postJson(newClient(), "/auth/register", json, null);
        assertThat(noToken.statusCode()).isEqualTo(403);
        assertThat(body(noToken)).isEqualTo("{\"error\":\"Forbidden\"}");

        // a logged-in user is not enough either: the upload still needs the token
        var client = loggedInClient();
        assertThat(upload(client, "a.txt", "data".getBytes(), null, null).statusCode()).isEqualTo(403);
    }

    @Test
    void wrongCsrfTokenIsRejected() throws Exception {
        var client = newClient();
        csrfToken(client);   // the client has a real cookie, but sends something else in the header
        var json = "{\"email\":\"" + uniqueEmail() + "\",\"password\":\"" + PASSWORD + "\"}";
        assertThat(postJson(client, "/auth/register", json, "not-the-token").statusCode()).isEqualTo(403);
    }

    @Test
    void csrfEndpointGivesTokenInBodyAndCookie() throws Exception {
        var client = newClient();
        var response = get(client, "/auth/csrf");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(body(response)).contains("X-XSRF-TOKEN").contains(xsrfCookie(client));

        var cookie = response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("XSRF-TOKEN="))
                .findFirst().orElseThrow();
        assertThat(cookie).doesNotContainIgnoringCase("HttpOnly");   // the frontend JS must be able to read it
        assertThat(cookie).containsIgnoringCase("SameSite=Strict");
    }

    @Test
    void loginGivesNewSessionAndNewCsrfToken() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);

        var tokenBefore = csrfToken(client);
        var first = login(client, email, PASSWORD);
        var tokenAfter = xsrfCookie(client);
        assertThat(tokenAfter).isNotNull().isNotEqualTo(tokenBefore);

        // logging in again (while already having a session) must not keep the old session id
        var second = login(client, email, PASSWORD);
        assertThat(sessionId(second)).isNotEqualTo(sessionId(first));
    }

    private static String sessionId(HttpResponse<byte[]> response) {
        return response.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("JSESSIONID="))
                .map(c -> c.substring("JSESSIONID=".length(), c.indexOf(';')))
                .findFirst().orElseThrow();
    }

    // ---------- headers and errors ----------

    @Test
    void securityHeadersArePresent() throws Exception {
        for (var response : new HttpResponse[]{get(newClient(), "/auth/csrf"), get(newClient(), "/auth/me")}) {
            var headers = response.headers();
            assertThat(headers.firstValue("Content-Security-Policy")).hasValueSatisfying(csp ->
                    assertThat(csp).contains("default-src 'self'").contains("frame-ancestors 'none'"));
            assertThat(headers.firstValue("X-Frame-Options")).hasValue("DENY");
            assertThat(headers.firstValue("X-Content-Type-Options")).hasValue("nosniff");
            assertThat(headers.firstValue("Referrer-Policy")).hasValue("no-referrer");
        }
    }

    @Test
    void protectedEndpointWithoutLoginGives401Json() throws Exception {
        var anonymous = newClient();
        for (var path : new String[]{"/auth/me", "/files/" + UUID.randomUUID(), "/some/unknown/path"}) {
            var response = get(anonymous, path);
            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertThat(response.headers().firstValue("Location")).as("no redirect to a login page").isEmpty();
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(type ->
                    assertThat(type).startsWith("application/json"));
            assertThat(body(response)).isEqualTo("{\"error\":\"Not logged in\"}");
        }
    }

    @Test
    void errorResponsesContainNoStackTrace() throws Exception {
        var client = loggedInClient();
        var responses = new HttpResponse[]{
                postJson(newClient(), "/auth/register", "{ this is not json"),            // 400
                postJson(newClient(), "/auth/login", "[1, 2, 3]"),                        // 400
                get(client, "/no/such/endpoint"),                                          // 404
                postJson(client, "/auth/me", "{}"),                                        // 405
        };
        var expected = new int[]{400, 400, 404, 405};

        for (int i = 0; i < responses.length; i++) {
            @SuppressWarnings("unchecked")
            HttpResponse<byte[]> response = responses[i];
            var text = body(response);
            assertThat(response.statusCode()).as(text).isEqualTo(expected[i]);
            assertThat(text).startsWith("{\"error\":");
            assertThat(text).doesNotContain("Exception", "trace", "at com.", "at org.", "jackson", "springframework");
        }
    }

    // ---------- frontend files (resources/static) ----------

    @Test
    void pathTraversalOutOfTheStaticFolderIsBlocked() throws Exception {
        for (var path : new String[]{"/js/../../application.yaml", "/js/%2e%2e/%2e%2e/application.yaml",
                "/js/..%2f..%2fapplication.yaml", "/js/..%5c..%5capplication.yaml"}) {
            var response = get(newClient(), path);
            assertThat(response.statusCode()).as(path).isBetween(400, 499);
            assertThat(body(response)).as(path).doesNotContain("encryption-key");
        }
    }

    // ---------- input validation limits ----------

    @Test
    void emailLongerThan254IsRejected() throws Exception {
        // otherwise valid addresses (local part <= 64, labels <= 63), so only the length decides
        var unique = UUID.randomUUID().toString().substring(0, 8);
        var max = unique + "a".repeat(56) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(57) + ".com";
        var tooLong = unique + "a".repeat(56) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(58) + ".com";
        assertThat(max).hasSize(254);
        assertThat(tooLong).hasSize(255);

        assertThat(register(newClient(), max, PASSWORD).statusCode()).isEqualTo(201);
        assertThat(register(newClient(), tooLong, PASSWORD).statusCode()).isEqualTo(400);
    }

    @Test
    void passwordLengthLimits() throws Exception {
        assertThat(register(newClient(), uniqueEmail(), "1234567").statusCode()).isEqualTo(400);           // 7
        assertThat(register(newClient(), uniqueEmail(), "12345678").statusCode()).isEqualTo(201);          // 8
        assertThat(register(newClient(), uniqueEmail(), "x".repeat(72)).statusCode()).isEqualTo(201);      // BCrypt max
        assertThat(register(newClient(), uniqueEmail(), "x".repeat(73)).statusCode()).isEqualTo(400);      // > 72 bytes
        assertThat(register(newClient(), uniqueEmail(), "x".repeat(129)).statusCode()).isEqualTo(400);     // > 128
        // a too-long password at login is just a failed login, never a server error
        assertThat(login(newClient(), uniqueEmail(), "x".repeat(100)).statusCode()).isEqualTo(401);
    }

    @Test
    void missingFieldsAreRejected() throws Exception {
        assertThat(postJson(newClient(), "/auth/register", "{}").statusCode()).isEqualTo(400);
        assertThat(postJson(newClient(), "/auth/login", "{}").statusCode()).isEqualTo(400);
    }

    @Test
    void descriptionLongerThan500IsRejected() throws Exception {
        var client = loggedInClient();
        var ok = upload(client, "a.txt", "data".getBytes(), "d".repeat(500), csrfToken(client));
        assertThat(ok.statusCode()).isEqualTo(201);

        var tooLong = upload(client, "a.txt", "data".getBytes(), "d".repeat(501), csrfToken(client));
        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(body(tooLong)).isEqualTo("{\"error\":\"Description must be at most 500 characters\"}");
    }

    @Test
    void fileNameLongerThan255IsRejected() throws Exception {
        var client = loggedInClient();
        var ok = upload(client, "n".repeat(251) + ".txt", "data".getBytes());   // exactly 255
        assertThat(ok.statusCode()).isEqualTo(201);

        var tooLong = upload(client, "n".repeat(252) + ".txt", "data".getBytes());   // 256
        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(body(tooLong)).isEqualTo("{\"error\":\"File name must be at most 255 characters\"}");
    }

    // ---------- files never touch the disk unencrypted ----------

    /** Tomcat's temporary files for uploads, e.g. .../work/Tomcat/localhost/ROOT/upload_..._00000001.tmp */
    private static List<Path> temporaryUploads() {
        try (var files = Files.walk(Path.of("target/test-tomcat"))) {
            return files.filter(file -> file.getFileName().toString().startsWith("upload_")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void uploadIsNeverWrittenToATemporaryFile() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);
        var content = "private text ".repeat(50_000);   // 650 KB, the limit in these tests is 1 MB
        var body = ("--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"private.txt\"\r\n\r\n"
                + content + "\r\n--b--\r\n").getBytes(StandardCharsets.UTF_8);
        var seen = new ArrayList<Path>();
        var checked = new boolean[1];

        // a temporary file exists only while the upload runs, so the upload pauses near its end to look for one
        var pausingBody = new ByteArrayInputStream(body) {
            @Override
            public synchronized int read(byte[] target, int offset, int length) {
                if (!checked[0] && available() < 50_000) {
                    checked[0] = true;
                    for (int i = 0; i < 20 && seen.isEmpty(); i++) {
                        seen.addAll(temporaryUploads());
                        pause();
                    }
                }
                return super.read(target, offset, length);
            }

            private void pause() {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        var response = client.send(HttpRequest.newBuilder(URI.create(url("/files/upload")))
                .header("Content-Type", "multipart/form-data; boundary=b")
                .header("X-XSRF-TOKEN", csrfToken(client))
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> pausingBody)).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(checked[0]).isTrue();
        assertThat(seen).isEmpty();
    }

    // ---------- folders (FO.3) ----------

    /** Without a folder the field is there and null (never a 500), with one it's the folder's id. */
    @Test
    void listTellsTheFolderOfEachFile() throws Exception {
        var alice = loggedIn();
        var inside = extractId(upload(alice, "inside.txt", "data".getBytes()));
        upload(alice, "outside.txt", "data".getBytes());
        var folder = extractId(postJson(alice, "/folders", "{\"name\":\"Photos\"}"));
        jdbc.update("update documents set folder_id = ? where id = ?", UUID.fromString(folder), UUID.fromString(inside));

        var list = json(get(alice, "/files"));
        assertThat(titles(list)).containsExactly("outside.txt", "inside.txt");
        assertThat(list.get(0).get("folderId").isNull()).isTrue();
        assertThat(list.get(1).get("folderId").asString()).isEqualTo(folder);

        jdbc.update("delete from folders where id = ?", UUID.fromString(folder));
        list = json(get(alice, "/files"));
        assertThat(titles(list)).containsExactly("outside.txt", "inside.txt");   // the file outlives its folder
        assertThat(list.get(1).get("folderId").isNull()).isTrue();
    }

    private String newFolder(HttpClient client, String name) throws Exception {
        return extractId(postJson(client, "/folders", "{\"name\":\"" + name + "\"}"));
    }

    private HttpResponse<byte[]> moveTo(HttpClient client, String file, String folder) throws Exception {
        return put(client, "/files/" + file + "/folder", "{\"folderId\":\"" + folder + "\"}", csrfToken(client));
    }

    /** What the database says, whoever asks. Null: in no folder. */
    private String folderOf(String file) {
        var folder = jdbc.queryForObject("select folder_id from documents where id = ?", UUID.class, UUID.fromString(file));
        return folder == null ? null : folder.toString();
    }

    private static void assertNotFound(HttpResponse<byte[]> response, String what) {
        assertThat(response.statusCode()).as(what).isEqualTo(404);
        assertThat(body(response)).as(what).isEqualTo("{\"error\":\"Not found\"}");
    }

    @Test
    void ownerMovesAFileIntoAFolderAndOutAgain() throws Exception {
        var alice = loggedIn();
        var file = extractId(upload(alice, "a.txt", "data".getBytes()));
        var other = extractId(upload(alice, "b.txt", "data".getBytes()));
        var photos = newFolder(alice, "Photos");
        var work = newFolder(alice, "Work");
        moveTo(alice, other, photos);

        for (var folder : List.of(photos, photos, work)) {   // also twice the same, and straight into another one
            var response = moveTo(alice, file, folder);
            assertThat(response.statusCode()).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(json(get(alice, "/files")).get(1).get("folderId").asString()).isEqualTo(folder);
        }

        for (int i = 0; i < 2; i++) {   // the second time it is in no folder, which is not an error
            assertThat(delete(alice, "/files/" + file + "/folder", csrfToken(alice)).statusCode()).isEqualTo(204);
            assertThat(folderOf(file)).isNull();
        }
        assertThat(folderOf(other)).isEqualTo(photos);                        // only this one file was moved
        assertThat(body(get(alice, "/files/" + file))).isEqualTo("data");     // taken out, not deleted
    }

    @Test
    void nobodyCanMoveSomebodyElsesFile() throws Exception {
        var alice = loggedIn();
        var bob = loggedIn();
        var file = extractId(upload(alice, "a.txt", "data".getBytes()));
        var alicesFolder = newFolder(alice, "Photos");
        var bobsFolder = newFolder(bob, "Photos");
        moveTo(alice, file, alicesFolder);

        for (var target : List.of(file, UUID.randomUUID().toString(), "abc", "%27%20or%201=1")) {
            assertNotFound(moveTo(bob, target, bobsFolder), target);
            assertNotFound(delete(bob, "/files/" + target + "/folder", csrfToken(bob)), target);
        }
        assertThat(folderOf(file)).isEqualTo(alicesFolder);
    }

    @Test
    void nobodyCanPutAFileIntoSomebodyElsesFolder() throws Exception {
        var alice = loggedIn();
        var bob = loggedIn();
        var alicesFolder = newFolder(alice, "Photos");
        var bobsFile = extractId(upload(bob, "b.txt", "data".getBytes()));

        // the same answer for all of them, so Bob can't find out which folders exist
        for (var folder : List.of(alicesFolder, UUID.randomUUID().toString(), "abc", "", "' or 1=1")) {
            assertNotFound(moveTo(bob, bobsFile, folder), folder);
        }
        assertThat(folderOf(bobsFile)).isNull();
    }

    @Test
    void movingNeedsLoginTokenAndAFolder() throws Exception {
        var alice = loggedIn();
        var file = extractId(upload(alice, "a.txt", "data".getBytes()));
        var folder = newFolder(alice, "Photos");
        var path = "/files/" + file + "/folder";
        var json = "{\"folderId\":\"" + folder + "\"}";

        var stranger = newClient();
        assertThat(put(stranger, path, json, csrfToken(stranger)).statusCode()).isEqualTo(401);
        assertThat(delete(stranger, path, csrfToken(stranger)).statusCode()).isEqualTo(401);
        assertThat(put(alice, path, json, null).statusCode()).isEqualTo(403);
        for (var bad : List.of("{}", "{\"folderId\":null}", "{\"folderId\":{}}", "")) {
            assertThat(put(alice, path, bad, csrfToken(alice)).statusCode()).as(bad).isEqualTo(400);
        }
        assertThat(body(put(alice, path, "{}", csrfToken(alice)))).isEqualTo("{\"error\":\"folderId is required\"}");
        assertThat(folderOf(file)).isNull();

        moveTo(alice, file, folder);
        assertThat(delete(alice, path, null).statusCode()).isEqualTo(403);
        assertThat(folderOf(file)).isEqualTo(folder);
    }

    /** The query still sees the folder, but it's gone before the file is in it: 404 like any missing folder, no 500. */
    @Test
    void folderDeletedAtTheSameMomentIsNotFound() throws Exception {
        var alice = loggedIn();
        var file = extractId(upload(alice, "a.txt", "data".getBytes()));
        var folder = newFolder(alice, "Photos");
        csrfToken(alice);

        try (var threads = Executors.newSingleThreadExecutor(); var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("delete from folders where id = ?")) {
                statement.setObject(1, UUID.fromString(folder));
                assertThat(statement.executeUpdate()).isEqualTo(1);   // deleted, but not committed yet
            }
            var move = threads.submit(() -> moveTo(alice, file, folder));
            try {
                var end = Instant.now().plusSeconds(10);
                while (jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                        + "and query like 'update documents%'", Integer.class) == 0) {
                    assertThat(Instant.now()).as("the move never waited for the folder").isBefore(end);
                    Thread.sleep(20);
                }
            } finally {
                connection.commit();
                connection.setAutoCommit(true);
            }
            assertNotFound(move.get(), "folder deleted meanwhile");
        }
        assertThat(folderOf(file)).isNull();
    }

    // ---------- favourites (RF.2) ----------

    private HttpResponse<byte[]> put(HttpClient client, String path, String json, String csrfToken) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url(path))).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json));
        if (csrfToken != null) {
            request.header("X-XSRF-TOKEN", csrfToken);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpClient loggedIn() throws Exception {
        var client = newClient();
        var email = uniqueEmail();
        register(client, email, PASSWORD);
        login(client, email, PASSWORD);
        return client;
    }

    /** The titles of the files with a star. */
    private List<String> favourites(HttpClient client) throws Exception {
        return json(get(client, "/files")).valueStream().filter(file -> file.get("favourite").asBoolean())
                .map(file -> file.get("title").asString()).toList();
    }

    @Test
    void ownerSetsAndRemovesAStar() throws Exception {
        var alice = loggedIn();
        var id = extractId(upload(alice, "a.txt", "data".getBytes()));
        upload(alice, "b.txt", "data".getBytes());
        var token = csrfToken(alice);

        for (int i = 0; i < 2; i++) {   // the second time changes nothing and is not an error
            var response = put(alice, "/files/" + id + "/favourite", "{\"favourite\":true}", token);
            assertThat(response.statusCode()).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(favourites(alice)).containsExactly("a.txt");
        }

        assertThat(put(alice, "/files/" + id + "/favourite", "{\"favourite\":false}", token).statusCode()).isEqualTo(204);
        assertThat(favourites(alice)).isEmpty();
        assertThat(body(get(alice, "/files/" + id))).isEqualTo("data");   // the file itself is untouched
    }

    @Test
    void nobodyCanChangeTheStarOfSomebodyElsesFile() throws Exception {
        var alice = loggedIn();
        var bob = loggedIn();
        var id = extractId(upload(alice, "a.txt", "data".getBytes()));
        put(alice, "/files/" + id + "/favourite", "{\"favourite\":true}", csrfToken(alice));

        for (var target : List.of(id, UUID.randomUUID().toString(), "abc", "%27%20or%201=1")) {
            var response = put(bob, "/files/" + target + "/favourite", "{\"favourite\":false}", csrfToken(bob));
            assertThat(response.statusCode()).as(target).isEqualTo(404);   // the same answer for all of them
            assertThat(body(response)).isEqualTo("{\"error\":\"Not found\"}");
        }
        assertThat(favourites(alice)).containsExactly("a.txt");
    }

    @Test
    void starNeedsLoginCsrfTokenAndAValue() throws Exception {
        var alice = loggedIn();
        var path = "/files/" + extractId(upload(alice, "a.txt", "data".getBytes())) + "/favourite";
        var stranger = newClient();

        assertThat(put(stranger, path, "{\"favourite\":true}", csrfToken(stranger)).statusCode()).isEqualTo(401);
        assertThat(put(alice, path, "{\"favourite\":true}", null).statusCode()).isEqualTo(403);
        for (var json : List.of("{}", "{\"favourite\":null}", "{\"favourite\":\"maybe\"}", "")) {
            assertThat(put(alice, path, json, csrfToken(alice)).statusCode()).as(json).isEqualTo(400);
        }
        assertThat(body(put(alice, path, "{}", csrfToken(alice)))).isEqualTo("{\"error\":\"favourite is required\"}");
        assertThat(favourites(alice)).isEmpty();
    }

    // ---------- rename (RF.3) ----------

    private HttpResponse<byte[]> rename(HttpClient client, String id, String jsonName) throws Exception {
        return put(client, "/files/" + id + "/name", "{\"name\":" + jsonName + "}", csrfToken(client));
    }

    @Test
    void ownerRenamesAFileAndTheEndingStays() throws Exception {
        var alice = loggedIn();
        var id = extractId(upload(alice, "scan001.txt", "data".getBytes(), "my notes", csrfToken(alice)));

        var response = rename(alice, id, "\"contract.pdf\"");

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(titles(json(get(alice, "/files")))).containsExactly("contract.pdf.txt");
        assertThat(json(get(alice, "/files")).get(0).get("description").asString()).isEqualTo("my notes");
        var download = get(alice, "/files/" + id);
        assertThat(body(download)).isEqualTo("data");
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).contains("contract.pdf.txt").doesNotContain("scan001");
        assertThat(download.headers().firstValue("Content-Type")).contains("application/octet-stream");
    }

    @Test
    void nobodyCanRenameSomebodyElsesFile() throws Exception {
        var alice = loggedIn();
        var bob = loggedIn();
        var id = extractId(upload(alice, "a.txt", "data".getBytes()));

        for (var target : List.of(id, UUID.randomUUID().toString(), "abc")) {
            var response = rename(bob, target, "\"hacked\"");
            assertThat(response.statusCode()).as(target).isEqualTo(404);
            assertThat(body(response)).isEqualTo("{\"error\":\"Not found\"}");
        }
        assertThat(rename(bob, id, "\"" + "x".repeat(253) + "\"").statusCode()).isEqualTo(404);   // no hint at the ending's length either
        assertThat(titles(json(get(alice, "/files")))).containsExactly("a.txt");
    }

    @Test
    void badNamesAreRefusedAndChangeNothing() throws Exception {
        var alice = loggedIn();
        var id = extractId(upload(alice, "a.txt", "data".getBytes()));

        for (var name : List.of("null", "\"\"", "\"   \"", "\".txt\"", "\"..\"", "\"../../etc/passwd\"", "\"a\\\\b\"", "\"a\\\"b\"",
                "\"a\\u0000b\"", "\"a\\nb\"", "\"a\\ud83d\"", "\"" + "x".repeat(252) + "\"", "\"" + "x".repeat(300) + "\"", "{}", "[]")) {
            var response = rename(alice, id, name);
            assertThat(response.statusCode()).as(name).isEqualTo(400);
            assertThat(body(response)).as(name).startsWith("{\"error\":\"");
        }
        assertThat(put(alice, "/files/" + id + "/name", "{}", csrfToken(alice)).statusCode()).isEqualTo(400);
        assertThat(put(alice, "/files/" + id + "/name", "{\"name\":\"b\"}", null).statusCode()).isEqualTo(403);
        assertThat(titles(json(get(alice, "/files")))).containsExactly("a.txt");
    }

    @Test
    void specialCharactersInANameStayPlainData() throws Exception {
        var alice = loggedIn();
        var id = extractId(upload(alice, "a.txt", "data".getBytes()));

        for (var name : List.of("<img src=x onerror=alert(1)>", "'; drop table documents; --", "\u0414\u043e\u0433\u043e\u0432\u043e\u0440 \u2116 5", "party \ud83c\udf89")) {
            assertThat(rename(alice, id, "\"" + name + "\"").statusCode()).as(name).isEqualTo(204);
            assertThat(titles(json(get(alice, "/files")))).containsExactly(name + ".txt");
            assertThat(get(alice, "/files/" + id).statusCode()).isEqualTo(200);
        }
    }

    /** Half of an emoji is no valid text: it would be stored as "?", so something else than what was sent. */
    @Test
    void brokenCharactersAreAClientErrorEverywhere() throws Exception {
        var client = newClient();
        assertThat(postJson(client, "/auth/register", "{\"email\":\"a\\ud83d@test.com\",\"password\":\"" + PASSWORD + "\"}").statusCode()).isEqualTo(400);
        assertThat(postJson(client, "/auth/login", "{\"email\":\"a\\ud83d@test.com\",\"password\":\"" + PASSWORD + "\"}").statusCode()).isEqualTo(400);
    }
}
