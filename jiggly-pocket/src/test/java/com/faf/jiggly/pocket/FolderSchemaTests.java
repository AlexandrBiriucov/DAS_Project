package com.faf.jiggly.pocket;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** FO.1: the rules for folders that the database enforces itself, whatever the Java code does. */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
class FolderSchemaTests {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID user() {
        var id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash) values (?, ?, ?)", id, id + "@test.com", "hash");
        return id;
    }

    private UUID folder(UUID owner, String name) {
        var id = UUID.randomUUID();
        jdbc.update("insert into folders (id, user_id, name) values (?, ?, ?)", id, owner, name);
        return id;
    }

    private UUID file(UUID owner, UUID folder) {
        var id = UUID.randomUUID();
        jdbc.update("insert into documents (id, user_id, title, path, folder_id) values (?, ?, ?, ?, ?)",
                id, owner, "a.txt", UUID.randomUUID().toString(), folder);
        return id;
    }

    private int count(String table, UUID owner) {
        return jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, owner);
    }

    private UUID folderOf(UUID file) {
        return jdbc.queryForObject("select folder_id from documents where id = ?", UUID.class, file);
    }

    @Test
    void filesFromBeforeV9KeepEverythingAndAreInNoFolder() {
        try {
            migrate("8");
            var owner = UUID.randomUUID();
            var file = UUID.randomUUID();
            jdbc.update("insert into upgrade_v9.users (id, email, password_hash) values (?, ?, ?)", owner, "old@test.com", "hash");
            jdbc.update("insert into upgrade_v9.documents (id, user_id, title, path, favourite) values (?, ?, ?, ?, true)",
                    file, owner, "old.txt", "stored-name");

            migrate("9");

            assertThat(jdbc.queryForMap("select * from upgrade_v9.documents"))
                    .containsEntry("id", file).containsEntry("user_id", owner).containsEntry("title", "old.txt")
                    .containsEntry("path", "stored-name").containsEntry("favourite", true).containsEntry("folder_id", null);
        } finally {
            jdbc.execute("drop schema if exists upgrade_v9 cascade");
        }
    }

    private void migrate(String version) {
        Flyway.configure().dataSource(dataSource).schemas("upgrade_v9").locations("classpath:db/migration")
                .target(version).load().migrate();
    }

    @Test
    void aFileNeverGetsIntoSomebodyElsesFolder() {
        var alice = user();
        var bob = user();
        var bobsFolder = folder(bob, "Private");
        var alicesFile = file(alice, null);

        assertThatThrownBy(() -> jdbc.update("update documents set folder_id = ? where id = ?", bobsFolder, alicesFile))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("documents_folder_of_same_owner");
        assertThatThrownBy(() -> file(alice, bobsFolder)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> file(alice, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(folderOf(alicesFile)).isNull();
    }

    @Test
    void aFolderWithFilesCannotChangeItsOwner() {
        var alice = user();
        var folder = folder(alice, "Mine");
        file(alice, folder);

        assertThatThrownBy(() -> jdbc.update("update folders set user_id = ? where id = ?", user(), folder))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @CsvSource({"Photos,Photos", "Photos,pHOTOS", "Фото,фото"})
    void theSameUserCannotHaveANameTwice(String name, String again) {
        var alice = user();
        folder(alice, name);

        assertThatThrownBy(() -> folder(alice, again))
                .isInstanceOf(DuplicateKeyException.class).hasMessageContaining("folders_owner_name_unique");
        folder(user(), again);   // somebody else can
        assertThat(count("folders", alice)).isEqualTo(1);
    }

    @Test
    void deletingAFolderKeepsItsFiles() {
        var alice = user();
        var folder = folder(alice, "University");
        var other = folder(alice, "Other");
        var inside = file(alice, folder);
        var elsewhere = file(alice, other);
        jdbc.update("update documents set favourite = true where id = ?", inside);

        jdbc.update("delete from folders where id = ?", folder);

        assertThat(folderOf(inside)).isNull();
        assertThat(folderOf(elsewhere)).isEqualTo(other);
        assertThat(jdbc.queryForMap("select user_id, favourite from documents where id = ?", inside))
                .containsEntry("user_id", alice).containsEntry("favourite", true);
    }

    @Test
    void deletingAUserRemovesTheirFoldersAndFilesOnly() {
        var alice = user();
        var bob = user();
        file(alice, folder(alice, "A"));
        file(bob, folder(bob, "B"));

        jdbc.update("delete from users where id = ?", alice);

        assertThat(count("folders", alice) + count("documents", alice)).isZero();
        assertThat(count("folders", bob) + count("documents", bob)).isEqualTo(2);
    }
}
