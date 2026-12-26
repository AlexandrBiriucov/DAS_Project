package com.faf.jiggly.pocket;

import com.faf.jiggly.pocket.domain.model.DocumentSummary;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.DocumentRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** RF.1: the column documents.favourite, for files from before V8 and in the list. */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class FavouriteStorageTests {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DocumentRepository documentRepository;

    private void insertUserAndFile(String schema, UUID user, UUID file) {
        jdbc.update("insert into " + schema + ".users (id, email, password_hash) values (?, ?, ?)", user, user + "@test.com", "hash");
        insertFile(schema, user, file);
    }

    private void insertFile(String schema, UUID user, UUID file) {
        jdbc.update("insert into " + schema + ".documents (id, user_id, title, path) values (?, ?, ?, ?)",
                file, user, "old.txt", UUID.randomUUID().toString());
    }

    private static Flyway flyway(DataSource dataSource, String version) {
        return Flyway.configure().dataSource(dataSource).schemas("upgrade_v8").locations("classpath:db/migration")
                .target(version).load();
    }

    @Test
    void filesFromBeforeV8KeepEverythingAndHaveNoStar() {
        try {
            flyway(dataSource, "7").migrate();
            var file = UUID.randomUUID();
            insertUserAndFile("upgrade_v8", UUID.randomUUID(), file);

            flyway(dataSource, "8").migrate();

            assertThat(jdbc.queryForObject("select title || ' ' || favourite from upgrade_v8.documents where id = ?", String.class, file))
                    .isEqualTo("old.txt false");
        } finally {
            jdbc.execute("drop schema if exists upgrade_v8 cascade");
        }
    }

    @Test
    void theListSaysWhichFilesHaveAStar() {
        var user = UUID.randomUUID();
        var starred = UUID.randomUUID();
        var plain = UUID.randomUUID();
        insertUserAndFile("public", user, starred);
        insertFile("public", user, plain);
        jdbc.update("update documents set favourite = true where id = ?", starred);

        assertThat(documentRepository.findByOwner(UserId.of(user))).extracting(DocumentSummary::id, DocumentSummary::favourite)
                .containsExactlyInAnyOrder(tuple(starred, true), tuple(plain, false));
    }
}
