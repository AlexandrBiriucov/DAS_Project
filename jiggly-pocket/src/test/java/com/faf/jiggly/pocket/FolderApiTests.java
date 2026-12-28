package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Folders over HTTP (Phase Folders). Admins: RoleAccessTests. The rules of the database: FolderSchemaTests. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "jiggly.storage-dir=target/test-uploads"
        })
@Import(TestcontainersConfiguration.class)
class FolderApiTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NAME_TAKEN = "{\"error\":\"You already have a folder with this name\"}";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    /** One browser with its own cookies. */
    private class Browser {
        final String email = "user-" + UUID.randomUUID() + "@test.com";
        final CookieManager cookies = new CookieManager();
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> send(String method, String path, String json, boolean withToken) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).method(method,
                    json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            if (json != null) {
                request.header("Content-Type", "application/json");
            }
            if (withToken) {
                request.header("X-XSRF-TOKEN", token());
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        /** {@code json}: the value of "name" exactly as it's sent, e.g. {@code "\"Photos\""} or {@code null}. */
        HttpResponse<String> createRaw(String json) throws Exception {
            return send("POST", "/folders", "{\"name\":" + json + "}", true);
        }

        HttpResponse<String> create(String name) throws Exception {
            return createRaw(JSON.writeValueAsString(name));
        }

        /** Creates it and returns its id. */
        String newFolder(String name) throws Exception {
            var response = create(name);
            assertThat(response.statusCode()).isEqualTo(201);
            return JSON.readTree(response.body()).get("id").asString();
        }

        HttpResponse<String> rename(String id, String name) throws Exception {
            return send("PUT", "/folders/" + id + "/name", JSON.writeValueAsString(Map.of("name", name)), true);
        }

        HttpResponse<String> star(String id, boolean favourite) throws Exception {
            return send("PUT", "/folders/" + id + "/favourite", "{\"favourite\":" + favourite + "}", true);
        }

        HttpResponse<String> delete(String id) throws Exception {
            return send("DELETE", "/folders/" + id, null, true);
        }

        /** Uploads a small text file and returns its id. */
        String upload(String fileName, String content) throws Exception {
            var body = "--XX\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                    + "\"\r\nContent-Type: text/plain\r\n\r\n" + content + "\r\n--XX--\r\n";
            var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/files/upload"))
                    .header("Content-Type", "multipart/form-data; boundary=XX").header("X-XSRF-TOKEN", token())
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(201);
            return JSON.readTree(response.body()).get("id").asString();
        }

        List<JsonNode> folders() throws Exception {
            var response = send("GET", "/folders", null, false);
            assertThat(response.statusCode()).isEqualTo(200);
            return JSON.readTree(response.body()).valueStream().toList();
        }

        List<String> names() throws Exception {
            return folders().stream().map(folder -> folder.get("name").asString()).toList();
        }

        private String token() throws Exception {
            for (int i = 0; i < 2; i++) {
                var cookie = cookies.getCookieStore().getCookies().stream()
                        .filter(c -> c.getName().equals("XSRF-TOKEN") && !c.getValue().isEmpty()).map(HttpCookie::getValue).findFirst();
                if (cookie.isPresent()) {
                    return cookie.get();
                }
                send("GET", "/auth/csrf", null, false);
            }
            throw new IllegalStateException("no CSRF cookie");
        }
    }

    private Browser user() throws Exception {
        var browser = new Browser();
        var login = JSON.writeValueAsString(Map.of("email", browser.email, "password", "correct-horse-1"));
        assertThat(browser.send("POST", "/auth/register", login, true).statusCode()).isEqualTo(201);
        assertThat(browser.send("POST", "/auth/login", login, true).statusCode()).isEqualTo(200);
        return browser;
    }

    @Test
    void aNewFolderIsInTheListSortedByName() throws Exception {
        var alice = user();
        assertThat(alice.folders()).isEmpty();

        var created = alice.create("University");
        assertThat(created.statusCode()).isEqualTo(201);
        alice.create("  photos  ");   // spaces around it are removed
        alice.create("Documents");

        assertThat(alice.names()).containsExactly("Documents", "photos", "University");   // capital letters don't matter
        var folder = alice.folders().getLast();
        assertThat(folder.propertyNames()).containsExactlyInAnyOrder("id", "name", "favourite", "createdAt");   // no owner
        assertThat(folder.get("id")).isEqualTo(JSON.readTree(created.body()).get("id"));
        assertThat(folder.get("favourite").asBoolean()).isFalse();
    }

    @Test
    void nobodySeesTheFoldersOfOthers() throws Exception {
        var alice = user();
        var bob = user();
        alice.create("Private");

        assertThat(bob.folders()).isEmpty();
        assertThat(bob.create("Private").statusCode()).isEqualTo(201);   // and doesn't notice that Alice has this name
        assertThat(alice.folders()).hasSize(1);
    }

    /** Whatever else is in the request, the owner is always the logged-in user. */
    @Test
    void theOwnerCannotBeChosen() throws Exception {
        var alice = user();
        var bob = user();
        var bobsId = JSON.readTree(bob.send("GET", "/auth/me", null, false).body()).get("id").asString();

        alice.send("POST", "/folders?userId=" + bobsId,
                "{\"name\":\"Trick\",\"userId\":\"" + bobsId + "\",\"user_id\":\"" + bobsId + "\"}", true);

        assertThat(bob.folders()).isEmpty();
    }

    @Test
    void withoutLoginOrTokenNothingHappens() throws Exception {
        var nobody = new Browser();
        assertThat(nobody.send("GET", "/folders", null, false).statusCode()).isEqualTo(401);
        assertThat(nobody.create("x").statusCode()).isEqualTo(401);

        var alice = user();
        assertThat(alice.send("POST", "/folders", "{\"name\":\"x\"}", false).statusCode()).isEqualTo(403);
        assertThat(alice.folders()).isEmpty();
    }

    @Test
    void theSameNameTwiceIsRefused() throws Exception {
        var alice = user();
        alice.create("Photos");
        alice.create("Фото");

        for (var name : List.of("Photos", "pHOTOS", " Photos ", "фото")) {
            var response = alice.create(name);
            assertThat(response.statusCode()).as(name).isEqualTo(409);
            assertThat(response.body()).isEqualTo(NAME_TAKEN);
        }
        assertThat(alice.folders()).hasSize(2);
    }

    @Test
    void theSameNameManyTimesAtOnceGivesOneFolder() throws Exception {
        var alice = user();
        alice.token();
        try (var threads = Executors.newFixedThreadPool(10)) {
            var tasks = IntStream.range(0, 20).<Callable<Integer>>mapToObj(i -> () -> alice.create("Photos").statusCode()).toList();
            var codes = threads.invokeAll(tasks).stream().map(future -> future.resultNow()).toList();
            assertThat(codes).containsOnly(201, 409).containsOnlyOnce(201);   // never a 500
        }
        assertThat(alice.folders()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \"", "\"\\u2003\"", "\"\\u00a0\"", "\"a/b\"", "\"a\\\\b\"", "\"a\\\"b\"", "\"..\"",
            "\"a\\u0000b\"", "\"a\\nb\"", "\"a\\ud83d\"", "[]", "{}"})
    void badNamesAreRefused(String json) throws Exception {
        var alice = user();
        var response = alice.createRaw(json);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).startsWith("{\"error\":\"");
        assertThat(alice.folders()).isEmpty();
    }

    @Test
    void theNameHasAtMost100Characters() throws Exception {
        var alice = user();
        assertThat(alice.create("x".repeat(100)).statusCode()).isEqualTo(201);

        var response = alice.create("y".repeat(101));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).isEqualTo("{\"error\":\"Folder name must be at most 100 characters\"}");
    }

    @Test
    void specialCharactersStayPlainData() throws Exception {
        var alice = user();
        var names = List.of("'); drop table folders; --", "<img src=x onerror=alert(1)>", "party \ud83c\udf89");
        for (var name : names) {
            assertThat(alice.create(name).statusCode()).as(name).isEqualTo(201);
        }
        assertThat(alice.names()).containsExactlyInAnyOrderElementsOf(names);
    }

    @Test
    void thereIsALimitPerUser() throws Exception {
        var alice = user();
        jdbc.update("insert into folders (id, user_id, name) select gen_random_uuid(), u.id, 'folder ' || n "
                + "from users u, generate_series(1, 99) n where u.email = ?", alice.email);

        assertThat(alice.create("number 100").statusCode()).isEqualTo(201);
        var tooMany = alice.create("number 101");
        assertThat(tooMany.statusCode()).isEqualTo(409);
        assertThat(tooMany.body()).isEqualTo("{\"error\":\"You can have at most 100 folders\"}");
        assertThat(user().create("first").statusCode()).isEqualTo(201);   // counts only for Alice
    }

    // ---------- rename, star, delete (FO.4) ----------

    private static void assertNotFound(HttpResponse<String> response, String what) {
        assertThat(response.statusCode()).as(what).isEqualTo(404);
        assertThat(response.body()).as(what).isEqualTo("{\"error\":\"Not found\"}");
    }

    @Test
    void ownerRenamesAFolder() throws Exception {
        var alice = user();
        var id = alice.newFolder("Photos");
        alice.newFolder("Work");

        for (var name : List.of("Holidays", "HOLIDAYS", "HOLIDAYS")) {   // its own name is not "taken"
            var response = alice.rename(id, " " + name + " ");
            assertThat(response.statusCode()).as(name).isEqualTo(204);
            assertThat(response.body()).isEmpty();
            assertThat(alice.names()).containsExactly(name, "Work");     // only this one
        }
        assertThat(alice.create("Photos").statusCode()).isEqualTo(201);  // the old name is free again
    }

    @Test
    void aFolderCannotGetTheNameOfAnotherOne() throws Exception {
        var alice = user();
        var id = alice.newFolder("Photos");
        alice.newFolder("Work");

        var response = alice.rename(id, "wORK");
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).isEqualTo(NAME_TAKEN);
        assertThat(alice.names()).containsExactly("Photos", "Work");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"   \"", "\"a/b\"", "\"a\\\"b\"", "\"..\"", "\"a\\u0000b\"", "\"a\\ud83d\""})
    void badNewNamesAreRefused(String json) throws Exception {
        var alice = user();
        var id = alice.newFolder("Photos");

        assertThat(alice.send("PUT", "/folders/" + id + "/name", "{\"name\":" + json + "}", true).statusCode()).isEqualTo(400);
        assertThat(alice.rename(id, "x".repeat(101)).statusCode()).isEqualTo(400);
        assertThat(alice.names()).containsExactly("Photos");
    }

    /** Each rename waits for the name the other one gives up; Postgres stops one of them. That must not be a 500. */
    @Test
    void swappingTwoNamesAtTheSameMomentIsRefused() throws Exception {
        var alice = user();
        var a = alice.newFolder("a");
        var b = alice.newFolder("b");
        alice.token();

        try (var threads = Executors.newSingleThreadExecutor(); var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var other = connection.createStatement()) {
                other.execute("set local deadlock_timeout = '30s'");   // so it's the request that is stopped
                other.execute("update folders set name = 'c' where id = '" + b + "'");
                var request = threads.submit(() -> alice.rename(a, "b"));
                var end = Instant.now().plusSeconds(10);
                while (jdbc.queryForObject("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                        + "and query like 'update folders%'", Integer.class) == 0) {
                    assertThat(Instant.now()).as("the rename never waited").isBefore(end);
                    Thread.sleep(20);
                }
                // Waits for the request, which waits for us. Once that is stopped, "a" keeps its name, so this is refused too.
                assertThatThrownBy(() -> other.execute("update folders set name = 'a' where id = '" + b + "'"))
                        .hasMessageContaining("folders_owner_name_unique");
                assertThat(request.get().statusCode()).isEqualTo(409);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
        assertThat(alice.names()).containsExactly("a", "b");
    }

    @Test
    void ownerSetsAndRemovesTheStarOfAFolder() throws Exception {
        var alice = user();
        var id = alice.newFolder("Photos");
        alice.newFolder("Work");

        for (var favourite : List.of(true, true, false)) {   // the second time changes nothing and is not an error
            assertThat(alice.star(id, favourite).statusCode()).isEqualTo(204);
            assertThat(alice.folders().getFirst().get("favourite").asBoolean()).isEqualTo(favourite);
            assertThat(alice.folders().getLast().get("favourite").asBoolean()).isFalse();
        }
        for (var json : List.of("{}", "{\"favourite\":null}", "{\"favourite\":\"maybe\"}")) {
            assertThat(alice.send("PUT", "/folders/" + id + "/favourite", json, true).statusCode()).as(json).isEqualTo(400);
        }
    }

    @Test
    void deletingAFolderKeepsItsFiles() throws Exception {
        var alice = user();
        var photos = alice.newFolder("Photos");
        var work = alice.newFolder("Work");
        var inside = alice.upload("inside.txt", "still here");
        var elsewhere = alice.upload("elsewhere.txt", "other");
        alice.send("PUT", "/files/" + inside + "/folder", "{\"folderId\":\"" + photos + "\"}", true);
        alice.send("PUT", "/files/" + inside + "/favourite", "{\"favourite\":true}", true);
        alice.send("PUT", "/files/" + elsewhere + "/folder", "{\"folderId\":\"" + work + "\"}", true);

        assertThat(alice.delete(photos).statusCode()).isEqualTo(204);

        assertThat(alice.names()).containsExactly("Work");
        var files = JSON.readTree(alice.send("GET", "/files", null, false).body());   // newest first
        assertThat(files.get(0).get("folderId").asString()).isEqualTo(work);
        assertThat(files.get(1).get("folderId").isNull()).isTrue();
        assertThat(files.get(1).get("favourite").asBoolean()).isTrue();
        assertThat(alice.send("GET", "/files/" + inside, null, false).body()).isEqualTo("still here");
        assertNotFound(alice.delete(photos), "already deleted");
    }

    /** The same answer for all of them, so Bob can't find out which folders exist. */
    @Test
    void nobodyCanChangeTheFoldersOfOthers() throws Exception {
        var alice = user();
        var bob = user();
        var alicesFolder = alice.newFolder("Private");
        bob.newFolder("Work");
        var before = alice.folders();

        for (var id : List.of(alicesFolder, UUID.randomUUID().toString(), "abc", "%27%20or%201=1")) {
            assertNotFound(bob.rename(id, "Stolen"), id);
            assertNotFound(bob.rename(id, "Work"), id);
            assertNotFound(bob.star(id, true), id);
            assertNotFound(bob.delete(id), id);
        }
        assertThat(alice.folders()).isEqualTo(before);
        assertThat(bob.names()).containsExactly("Work");
    }

    @Test
    void changingAFolderNeedsLoginAndToken() throws Exception {
        var alice = user();
        var id = alice.newFolder("Photos");
        var nobody = new Browser();

        for (var request : List.of(List.of("PUT", "/name", "{\"name\":\"x\"}"), List.of("PUT", "/favourite", "{\"favourite\":true}"),
                List.of("DELETE", "", "{}"))) {
            var path = "/folders/" + id + request.get(1);
            assertThat(nobody.send(request.get(0), path, request.get(2), true).statusCode()).as(path).isEqualTo(401);
            assertThat(alice.send(request.get(0), path, request.get(2), false).statusCode()).as(path).isEqualTo(403);
        }
        assertThat(alice.names()).containsExactly("Photos");
        assertThat(alice.folders().getFirst().get("favourite").asBoolean()).isFalse();
    }
}
