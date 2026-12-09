# Jiggly (DAS course project)

Security-focused team project for the DAS course. An encrypted personal file vault:
users register, log in, upload files, and download only their own files.
Security is the point of the project: every feature must be built securely, and every
change should keep (or add) the tests that prove it.

## How to work
- Work in small numbered steps (e.g. 4.1, 4.2). Do only the step that was asked for.
- After each step:
  1. Explain in simple words what changed and why — the user must present it, so explain the concepts too, not only the code.
  2. List the changed, new and deleted files.
  3. Give exact commands (Windows PowerShell, run from `C:\DAS_Project` unless noted) so the user can check it by hand.
  4. Run all tests and report the result (count, failures). If Docker isn't reachable, say so clearly; never skip or fake tests.
  5. Stop and wait for "next step". Don't start the next step on your own.
- Never commit. The user reviews and commits.
- Keep `TESTING.md` up to date in the same step whenever endpoints, configuration, the auth flow or how to run things change.

## Stack
- Java 25, Spring Boot 4.1.1, Maven multi-module (parent `pom.xml`, module `jiggly-pocket`); versions come from Spring Boot's BOM
- PostgreSQL 17 (`postgres:17-alpine` in compose), Spring Data JPA / Hibernate, Flyway migrations in `jiggly-pocket/src/main/resources/db/migration` (`V1__init.sql`: `users`, `documents`)
- Docker (`jiggly-pocket/Dockerfile`, `compose.yaml`): services `postgres` and `jiggly-pocket` (app on `http://localhost:8081`); named volumes `postgres-data` and `uploads`
- Tests: JUnit 5 + Testcontainers. All `@SpringBootTest` tests import `TestcontainersConfiguration` (Postgres 17, `@ServiceConnection`), so **Docker Desktop must be running to run the tests**.
- Run tests: `mvn -pl jiggly-pocket -am test` (Windows: `.\mvnw.cmd -pl jiggly-pocket -am test`)
- How to run and test by hand (local `java -jar` + compose Postgres, or full `docker compose up --build`): see `TESTING.md`
- Postman: the collection `postman/Jiggly.postman_collection.json` (variables `base`, `xsrf`, `fileId`; a collection script copies the `XSRF-TOKEN` cookie into `{{xsrf}}` after every response, every non-GET request sends `X-XSRF-TOKEN: {{xsrf}}`). When an endpoint is added or changed, add or update its request there too, including a "Demo: ..." request for each security check (expected status in the name, a `pm.test` on the status code). Used for presentations and to feed requests through OWASP ZAP.
- Secrets in `.env` (never committed; template `.env.example`): `JIGGLY_ENCRYPTION_KEY`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`

## Structure (hexagonal / ports and adapters) — keep it this way
`jiggly-pocket/src/main/java/com/faf/jiggly/pocket/`
- `adapter/in/http` — REST controllers (`AuthController`, `FileController`), `AuthenticatedUser` (session principal; controllers get it via `@AuthenticationPrincipal`), `GlobalExceptionHandler` (all errors → `{"error": "..."}`). HTTP only, no business logic.
- `config` — `SecurityConfig` (filter chain: deny by default, CSRF cookie, headers, 401/403 JSON), `PasswordConfig` (BCrypt)
- `domain/model` — records (`User`, `UserId`, `Document`, `DocumentDraft`)
- `domain/usecase` — logic: `UserService` (BCrypt), `DocumentService`, `FileValidator` (Tika, checks real bytes), `EncryptionService` (AES-256-GCM, random 12-byte IV per file)
- `domain/port` — interfaces the domain depends on (`UserRepository`, `DocumentRepository`, `FileStorage`). The domain knows nothing about JPA or Postgres.
- `adapter/out/persistence` — Postgres implementations of the repository ports:
  - JPA entities `UserJpaEntity`, `DocumentJpaEntity` (implement `Persistable`, so a new row is always an INSERT, never a merge)
  - Spring Data repositories `SpringDataUserRepository`, `SpringDataDocumentRepository` (package-private, used only by the adapters)
  - adapters `UserRepositoryAdapter` (implements `UserRepository`; maps the unique-email violation to "Email already registered" → 409), `DocumentRepositoryAdapter` (implements `DocumentRepository`), `DocumentConverter` (`Optional<String>` description ⇄ nullable column)
- `adapter/out/storage` — only `EncryptedFileStore` (implements `FileStorage`: encrypted files on disk under random UUID names, in `jiggly.storage-dir`)
- There are no in-memory repositories any more. Exactly one bean per port.

Tests (`jiggly-pocket/src/test/java/com/faf/jiggly/pocket/`): `ApiFlowTests` (HTTP end to end), `DatabaseSchemaTests` (Flyway schema and constraints), `adapter/out/persistence/*Tests` (adapters on real Postgres, converter), `domain/usecase/DocumentServiceTests`, shared `TestcontainersConfiguration`.

## Security rules already in place — do not weaken
- Passwords: BCrypt only. Never log passwords, file contents or keys.
- Session regenerated on login (session fixation); cookie HttpOnly + SameSite=Strict.
- Spring Security: only `POST /auth/register`, `POST /auth/login`, `GET /auth/csrf` (and `/error`) are public; everything else needs login (401 JSON, never a redirect).
- CSRF on every state-changing request (POST, DELETE, PUT, PATCH) incl. register/login: `XSRF-TOKEN` cookie (readable by JS) → `X-XSRF-TOKEN` header; token rotated on login and cleared on logout (clients call `GET /auth/csrf` again after logout). GET requests never change data.
- Headers: CSP `default-src 'self'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, nosniff, `Referrer-Policy: no-referrer`.
- Errors never expose stack traces or exception details (`GlobalExceptionHandler` + `server.error.include-*: never`). Bad client input is always 4xx, never 500: broken or missing multipart (`MultipartException`, missing part, not multipart) → 400 `{"error":"Bad request"}`, too large → 413, wrong type → 415. Client errors are logged as one WARN line (status, method, path, exception type) with no stack trace and never the rejected input; full stack traces only for real 500s. Validation errors are deterministic: with several errors the response names the first in a fixed order (field: email, password, description, then others by name; constraint: NotNull, NotBlank, Size, Pattern, Email), so the same input always gives the same response.
- Input validation: email max 254, password 8–128 chars and ≤ 72 bytes (BCrypt limit, enforced in `UserService`), description max 500, file name (title) max 255. Database column limits match these. No control characters (U+0000–U+001F, U+007F, incl. the NUL byte) in email, description or file name, and no `"` in the file name (`InputRules`) → 400 before anything reaches the database.
- Download: owner check; "not found", "not yours" and "record exists but encrypted file missing" all return 404 `{"error":"Not found"}` (no IDOR probing, never a 500).
- Uploads: type detected from bytes, allowlist, extension must match, size limit.
- Files encrypted before touching disk; stored names are UUIDs (no path traversal).
- Downloads served as `application/octet-stream` attachment (no stored XSS).
- Secrets come from environment / `.env` (never committed). Never hardcode keys.
- Database access: only Spring Data derived queries or parameterized JPQL/SQL — never SQL built by string concatenation.
- Schema: Flyway owns it (`ddl-auto: validate`, Hibernate never changes tables). Never edit a migration that has been applied; add `V2__...`, `V3__...` instead. Constraints (unique email, FK `documents.user_id → users.id` on delete cascade) are the safety net behind the Java checks.
- No personal data in logs: SQL logging off (`org.hibernate.SQL`, bound parameters), Postgres error details off (`logServerErrorDetail: false`), log ids only.
- Postgres published only on loopback (`127.0.0.1:5432`): local `java -jar` can connect, other machines can't. The app container reaches it by service name `postgres`.
- Containers get only the variables they need, listed one by one in `compose.yaml` (no `env_file`): the app gets `JIGGLY_ENCRYPTION_KEY`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `JIGGLY_DB_URL`, `JIGGLY_STORAGE_DIR`; Postgres never gets the encryption key.
- The app container runs as the non-root user `spring`; the uploads volume (`/data/uploads`) is owned by `spring` with mode 700.

## Plan
1. **Cleanup** — DONE
2. **Spring Security** — DONE: session-based auth, CSRF, security headers (CSP, X-Frame-Options, nosniff); global error handler without stack traces; `@Valid` input validation with max lengths
3. **Database** — DONE: Postgres 17 in compose (loopback only, volume, healthcheck), Flyway `V1__init.sql`, JPA adapters for both repository ports (in-memory repos removed), Testcontainers for all Spring tests, uploads in the `uploads` volume owned by `spring`, full `docker compose up --build` on port 8081
4. **Features** — DONE: list my files (`GET /files`), delete file (`DELETE /files/{id}`, row + encrypted file); 4.3 (real content type on download) skipped, see below
5. **Frontend**: plain HTML/JS in `static/` (login, register, my files); render user data with `textContent`, never `innerHTML`; send CSRF token. The CSP (`default-src 'self'`) blocks inline JavaScript: no `<script>` blocks inside HTML, no `onclick=` attributes, no inline styles — all JS in separate `.js` files using `addEventListener`, all CSS in `.css` files. Do not loosen the CSP (no `'unsafe-inline'`).
6. **HTTPS**: nginx container with self-signed cert, HTTP→HTTPS redirect, HSTS, cookie `secure: true`, only nginx exposed
7. **Hardening**: login rate limiting, audit log, README
Later/optional: MinIO storage adapter (implements `FileStorage`), file sharing, change password.

## Phase 4 (features) — DONE
- 4.1 `GET /files` — DONE: the logged-in user's files (owner from the session, never from the request), newest first, as `{id, title, description, createdAt}`; `description` is always present, `null` when empty; never `path` or the owner id (domain record `DocumentSummary` has no such fields). Spring Data derived query `findByUserIdOrderByCreatedAtDescIdDesc`.
- 4.2 `DELETE /files/{id}` — DONE: owner check like download ("not found", "not yours", invalid id → 404 `{"error":"Not found"}`), 204 with no body on success, CSRF required (403 without the header). `DocumentService.deleteDocument` deletes the database row first (committed), then the encrypted file: once the row is gone the file is gone for everyone; a failure afterwards only leaves an unreadable orphan file, never a row pointing to nothing. An already-missing encrypted file still gets its row deleted (logged with the document id only).
- 4.3 real content type on download — SKIPPED: the original file name comes from `Content-Disposition: attachment; filename=...`, so downloads stay `application/octet-stream` (also the safer choice: the browser never renders stored content).
- Postman: "List my files", the delete requests and demos (folder 5 "Alice: delete her file" runs after Bob's attempts, because Postman has one cookie jar).

OWASP ZAP: the Postman collection is sent through ZAP as a proxy (ZAP on port 8090, because the app uses 8080/8081), then an active scan. Findings are in "Threat model notes" below.

## Known limitations (for the threat model)
- The app connects as the database owner (`POSTGRES_USER`). A separate low-privilege runtime role (only SELECT/INSERT/UPDATE/DELETE on the two tables) would be extra hardening.
- The database volume is not encrypted: user emails, BCrypt hashes and file metadata (names, descriptions) are readable by anyone with access to the Docker host. File contents are safe (AES-256-GCM, key not in the database).
- The app port 8081 is published on all network interfaces, over plain HTTP, until Phase 6 (nginx + HTTPS, only nginx exposed).
- Sessions are kept in memory: after an app restart everyone has to log in again.
- Local `java -jar` runs and Docker runs share the database but not the upload folder (`uploads\` vs the `uploads` volume); a file uploaded in one mode gives 404 in the other.

## Threat model notes (findings and fixes)
- T14 — malformed input caused HTTP 500 instead of 400 — FOUND by the OWASP ZAP active scan, FIXED.
  - Found: a NUL byte (`\u0000`) in the email on login/register reached Postgres (`invalid byte sequence for encoding "UTF8": 0x00` → 500); broken multipart uploads (bad `Content-Disposition`, file name with `\0`, body cut off, not multipart at all) threw `MultipartException` → 500. Risk: 500s with stack traces in the log hide real errors, make log flooding easy, and tell an attacker which input reaches the database unchecked.
  - Fixed: `InputRules` rejects control characters in email (`@Pattern` on both request records), description (`@Pattern`) and file name (plus `"`), 400 before the database; `GlobalExceptionHandler` maps multipart errors to 400 `{"error":"Bad request"}` (413/415 kept); client errors logged as one WARN line without stack trace or input.
  - Proof: `ApiFlowTests` (NUL in email on login/register, control characters, NUL/quote in file name, control characters in description, malformed and truncated multipart, not multipart, missing file part; normal upload tests still pass); Postman "Demo: null byte in email -> 400", "Demo: broken upload -> 400".

- ZAP false positive — "SQL injection" on `POST /auth/register` — CAUSE FIXED.
  - Cause: with several validation errors, `GlobalExceptionHandler` returned the first one, but Bean Validation reports violations in no fixed order (a HashSet). The identical request `{"email":"short@test.com AND 1=2 --","password":"1234567"}` returned sometimes "Invalid email", sometimes the password message; ZAP saw the response change with its SQL payload and reported injection. There is no SQL injection: Spring Data queries are parameterized and the request never reaches the database.
  - Fixed: errors are sorted in a fixed order before the first is picked (see the error rule above).
  - Proof: `ApiFlowTests.sameInvalidRequestAlwaysGivesSameResponse` (the ZAP request 20 times → always `{"error":"Invalid email"}`), `uploadWithSeveralDescriptionErrorsAlwaysGivesSameResponse`.
