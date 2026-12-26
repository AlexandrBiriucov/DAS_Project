package com.faf.jiggly.pocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Checks that Flyway's migrations (V1 tables, V2 TOTP columns, V3 roles, V4 pending logins, V5 sessions, V6 login attempts, V7 audit log) created the schema from CLAUDE.md on a real Postgres,
 * and that the database itself enforces the constraints (not only the Java code).
 * Each test runs in a transaction that is rolled back, so no rows are left behind.
 */
@SpringBootTest(properties = {
        "jiggly.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jiggly.storage-dir=target/test-uploads"
})
@Import(TestcontainersConfiguration.class)
@Transactional
class DatabaseSchemaTests {

    /** Shape of a BCrypt hash; not a real password. */
    private static final String HASH = "$2a$10$abcdefghijklmnopqrstuvabcdefghijklmnopqrstuvabcdefghi";

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void flywayAppliedAllMigrationsSuccessfully() {
        var applied = jdbc.queryForList(
                "select version || ' ' || success from flyway_schema_history where version is not null order by installed_rank",
                String.class);

        assertThat(applied).containsExactly("1 true", "2 true", "3 true", "4 true", "5 true", "6 true", "7 true", "8 true");
    }

    @Test
    void usersTableHasExpectedColumns() {
        assertThat(columns("users")).containsExactly(
                "id uuid not null",
                "email character varying(254) not null",
                "password_hash character varying(100) not null",
                "created_at timestamp with time zone not null default now()",
                "totp_secret character varying(255) null",
                "totp_enabled boolean not null default false",
                "totp_pending_secret character varying(255) null",
                "totp_last_step bigint null",
                "role character varying(20) not null default 'USER'::character varying",
                "locked boolean not null default false");
    }

    @Test
    void documentsTableHasExpectedColumns() {
        assertThat(columns("documents")).containsExactly(
                "id uuid not null",
                "user_id uuid not null",
                "title character varying(255) not null",
                "path character varying(64) not null",
                "description character varying(500) null",
                "created_at timestamp with time zone not null default now()",
                "favourite boolean not null default false");
    }

    @Test
    void pendingLoginsTableHasExpectedColumnsAndLimits() {
        assertThat(columns("pending_logins")).containsExactly(
                "id uuid not null",
                "user_id uuid not null",
                "attempts integer not null default 0",
                "expires_at timestamp with time zone not null");

        var userId = UUID.randomUUID();
        insertUser(userId, "pending@test.com");
        jdbc.update("insert into pending_logins (id, user_id, expires_at) values (?, ?, now())", UUID.randomUUID(), userId);
        jdbc.update("delete from users where id = ?", userId);   // takes the pending login with it
        assertThat(jdbc.queryForObject("select count(*) from pending_logins where user_id = ?", Integer.class, userId)).isZero();

        insertUser(userId, "pending@test.com");
        assertThatThrownBy(() -> jdbc.update(
                "insert into pending_logins (id, user_id, attempts, expires_at) values (?, ?, 6, now())", UUID.randomUUID(), userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("pending_logins_attempts_limit");
    }

    @Test
    void schemaHasExpectedKeysConstraintsAndIndex() {
        // primary keys and unique constraints, as "table.column TYPE"
        var keys = jdbc.queryForList("""
                select tc.table_name || '.' || kcu.column_name || ' ' || tc.constraint_type
                from information_schema.table_constraints tc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = tc.constraint_name and kcu.table_schema = tc.table_schema
                where tc.table_schema = 'public'
                  and tc.table_name in ('users', 'documents')
                  and tc.constraint_type in ('PRIMARY KEY', 'UNIQUE')
                """, String.class);
        assertThat(keys).containsExactlyInAnyOrder(
                "users.id PRIMARY KEY",
                "users.email UNIQUE",
                "documents.id PRIMARY KEY",
                "documents.path UNIQUE");

        // foreign key documents.user_id -> users.id; deleting a user deletes their documents
        var foreignKeys = jdbc.queryForList("""
                select kcu.column_name || ' -> ' || ccu.table_name || '.' || ccu.column_name
                       || ' on delete ' || rc.delete_rule
                from information_schema.referential_constraints rc
                join information_schema.key_column_usage kcu
                  on kcu.constraint_name = rc.constraint_name and kcu.table_schema = rc.constraint_schema
                join information_schema.constraint_column_usage ccu
                  on ccu.constraint_name = rc.constraint_name and ccu.table_schema = rc.constraint_schema
                where kcu.table_schema = 'public' and kcu.table_name = 'documents'
                """, String.class);
        assertThat(foreignKeys).containsExactly("user_id -> users.id on delete CASCADE");

        // index for looking up a user's documents
        var indexes = jdbc.queryForList(
                "select indexdef from pg_indexes where schemaname = 'public' and indexname = 'idx_documents_user_id'",
                String.class);
        assertThat(indexes).singleElement().asString().contains("(user_id)");
    }

    @Test
    void existingAndNewUsersHave2faOffByDefault() {
        var id = UUID.randomUUID();
        insertUser(id, "no2fa@test.com");   // only the V1 columns, like users from before V2

        assertThat(jdbc.queryForObject("select totp_enabled from users where id = ?", Boolean.class, id)).isFalse();
    }

    @Test
    void databaseRejects2faEnabledWithoutSecret() {
        assertThatThrownBy(() -> jdbc.update(
                "insert into users (id, email, password_hash, totp_enabled) values (?, ?, ?, true)",
                UUID.randomUUID(), "nosecret@test.com", HASH))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("users_totp_enabled_needs_secret");
    }

    @Test
    void databaseRejectsNegativeTimeStep() {
        assertThatThrownBy(() -> jdbc.update(
                "insert into users (id, email, password_hash, totp_last_step) values (?, ?, ?, -1)",
                UUID.randomUUID(), "negative@test.com", HASH))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("users_totp_last_step_not_negative");
    }

    @Test
    void newRowsAreNormalUnlockedUsersByDefault() {
        var id = UUID.randomUUID();
        insertUser(id, "norole@test.com");   // no role given

        assertThat(jdbc.queryForObject("select role || ' ' || locked from users where id = ?", String.class, id))
                .isEqualTo("USER false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPERADMIN", "admin", ""})
    void databaseRejectsUnknownRole(String role) {
        assertThatThrownBy(() -> jdbc.update(
                "insert into users (id, email, password_hash, role) values (?, ?, ?, ?)",
                UUID.randomUUID(), "badrole@test.com", HASH, role))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("users_role_known");
    }

    @Test
    void databaseRejectsDuplicateEmail() {
        insertUser(UUID.randomUUID(), "same@test.com");

        assertThatThrownBy(() -> insertUser(UUID.randomUUID(), "same@test.com"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void databaseRejectsDocumentOfNonExistentUser() {
        assertThatThrownBy(() -> insertDocument(UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingUserDeletesTheirDocuments() {
        var userId = UUID.randomUUID();
        insertUser(userId, "owner@test.com");
        insertDocument(UUID.randomUUID(), userId);

        jdbc.update("delete from users where id = ?", userId);

        assertThat(jdbc.queryForObject("select count(*) from documents where user_id = ?", Integer.class, userId))
                .isZero();
    }

    /** Each column as "name type [not] null [default ...]", in table order. */
    private List<String> columns(String table) {
        return jdbc.queryForList("""
                select column_name || ' '
                       || case when character_maximum_length is not null
                               then data_type || '(' || character_maximum_length || ')'
                               else data_type end
                       || case when is_nullable = 'NO' then ' not null' else ' null' end
                       || coalesce(' default ' || column_default, '')
                from information_schema.columns
                where table_schema = 'public' and table_name = ?
                order by ordinal_position
                """, String.class, table);
    }

    // values always passed as "?" parameters, never concatenated into the SQL (SQL injection)
    private void insertUser(UUID id, String email) {
        jdbc.update("insert into users (id, email, password_hash) values (?, ?, ?)", id, email, HASH);
    }

    private void insertDocument(UUID id, UUID userId) {
        jdbc.update("insert into documents (id, user_id, title, path) values (?, ?, ?, ?)",
                id, userId, "notes.txt", UUID.randomUUID().toString());
    }
}
