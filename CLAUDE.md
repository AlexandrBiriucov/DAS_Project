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
- PostgreSQL 17 (`postgres:17-alpine` in compose), Spring Data JPA / Hibernate, Flyway migrations in `jiggly-pocket/src/main/resources/db/migration` (`V1__init.sql`: `users`, `documents`; `V2__add_totp.sql`: TOTP columns on `users`)
- Docker (`jiggly-pocket/Dockerfile`, `compose.yaml`): services `postgres` and `jiggly-pocket` (app on `http://localhost:8081`); named volumes `postgres-data` and `uploads`
- Tests: JUnit 5 + Testcontainers. All `@SpringBootTest` tests import `TestcontainersConfiguration` (Postgres 17, `@ServiceConnection`), so **Docker Desktop must be running to run the tests**.
- Run tests: `mvn -pl jiggly-pocket -am test` (Windows: `.\mvnw.cmd -pl jiggly-pocket -am test`)
- How to run and test by hand (local `java -jar` + compose Postgres, or full `docker compose up --build`): see `TESTING.md`
- Postman: the collection `postman/Jiggly.postman_collection.json` (variables `base`, `xsrf`, `fileId`, and for the 2FA folder `carolEmail`, `totpCode` (typed by hand from an authenticator app), `totpSecret`, `wrongCount`; a collection script copies the `XSRF-TOKEN` cookie into `{{xsrf}}` after every response, every non-GET request sends `X-XSRF-TOKEN: {{xsrf}}`). When an endpoint is added or changed, add or update its request there too, including a "Demo: ..." request for each security check (expected status in the name, a `pm.test` on the status code). Used for presentations and to feed requests through OWASP ZAP.
- Secrets in `.env` (never committed; template `.env.example`): `JIGGLY_ENCRYPTION_KEY`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`

## Structure (hexagonal / ports and adapters) — keep it this way
`jiggly-pocket/src/main/java/com/faf/jiggly/pocket/`
- `adapter/in/http` — REST controllers (`AuthController`, `FileController`, `TwoFactorController` for `/auth/2fa/*`), `SessionLogin` (the only place that starts a session: full login or pending-2FA marker, both with a new session id and CSRF token), `PendingTwoFactorLogin` (session marker: user id, attempt counter, expiry), `AuthenticatedUser` (session principal; controllers get it via `@AuthenticationPrincipal`), `GlobalExceptionHandler` (all errors → `{"error": "..."}`). HTTP only, no business logic.
- `config` — `SecurityConfig` (filter chain: deny by default, CSRF cookie, headers, 401/403 JSON), `PasswordConfig` (BCrypt), `ClockConfig` (`Clock` bean: the only source of "now" for TOTP)
- `domain/model` — records (`User` incl. `TwoFactor`, `UserId`, `TwoFactor` (encrypted secrets only), `Document`, `DocumentDraft`, `DocumentSummary`)
- `domain/usecase` — logic: `UserService` (BCrypt), `DocumentService`, `FileValidator` (Tika, checks real bytes), `EncryptionService` (AES-256-GCM, random 12-byte IV per file), `TotpService` (RFC 6238: secret, otpauth URL, verify ±1 step in constant time) with the package-private `Base32` codec, `TwoFactorService` (setup/confirm; encrypts secrets with `EncryptionService` before the repository)
- `domain/port` — interfaces the domain depends on (`UserRepository`, `DocumentRepository`, `FileStorage`). The domain knows nothing about JPA or Postgres.
- `adapter/out/persistence` — Postgres implementations of the repository ports:
  - JPA entities `UserJpaEntity`, `DocumentJpaEntity` (implement `Persistable`, so a new row is always an INSERT, never a merge)
  - Spring Data repositories `SpringDataUserRepository`, `SpringDataDocumentRepository` (package-private, used only by the adapters)
  - adapters `UserRepositoryAdapter` (implements `UserRepository`; maps the unique-email violation to "Email already registered" → 409), `DocumentRepositoryAdapter` (implements `DocumentRepository`), `DocumentConverter` (`Optional<String>` description ⇄ nullable column)
- `adapter/out/storage` — only `EncryptedFileStore` (implements `FileStorage`: encrypted files on disk under random UUID names, in `jiggly.storage-dir`)
- There are no in-memory repositories any more. Exactly one bean per port.

Tests (`jiggly-pocket/src/test/java/com/faf/jiggly/pocket/`): `ApiFlowTests` (HTTP end to end), `DatabaseSchemaTests` (Flyway schema and constraints), `adapter/out/persistence/*Tests` (adapters on real Postgres, converter), `domain/usecase/DocumentServiceTests`, `domain/usecase/TotpServiceTests` (RFC 6238 and RFC 4648 vectors, fixed Clock), `TwoFactorApiTests` (2FA endpoints over HTTP; test helper `domain/usecase/TotpTestCodes` plays the authenticator app), shared `TestcontainersConfiguration`.

## Security rules already in place — do not weaken
- Passwords: BCrypt only. Never log passwords, file contents or keys.
- Session regenerated on login (session fixation); cookie HttpOnly + SameSite=Strict.
- Spring Security: only `POST /auth/register`, `POST /auth/login`, `POST /auth/2fa/verify` (needs the pending-2FA marker), `GET /auth/csrf` (and `/error`) are public, plus `GET` on the frontend files (`/`, `/*.html`, `/js/**`, `/css/**`, `/img/**`, `/favicon.ico`, served from `resources/static`); everything else needs login (401 JSON, never a redirect). Frontend files are readable by anyone, so never put secrets or user data in them, and never create `static/auth` or `static/files` (API paths).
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
- 2FA (TOTP, RFC 6238), optional per user; users without 2FA log in exactly as before:
  - Codes: SHA-1, 6 digits, 30-second steps, ±1 step of drift, constant-time comparison, only the time from the `Clock` bean. Input: exactly 6 ASCII digits (`@Pattern [0-9]{6}`), anything else → 400.
  - Secret: 160 bits from `SecureRandom`, stored only encrypted (`EncryptionService`, AES-256-GCM, Base64 in `users.totp_secret` / `totp_pending_secret`); returned once by `setup` (with `Cache-Control: no-store`), never logged, never in an error or any other response.
  - Turning on is two steps (`setup` → pending, `confirm` with a code → on), so a user can't lock themselves out with a typo.
  - Login: password OK + 2FA on → only a "pending 2FA" marker in a new session (`PendingTwoFactorLogin`), security context empty, everything protected stays 401. The code step (`/auth/2fa/verify`) does a full login like a normal one (new session id, new CSRF token). Sessions are only ever started by `SessionLogin`.
  - Brute force: 5 wrong codes per password step, then the marker is removed; the marker expires after 5 minutes. Checked under a per-session lock, so parallel requests can't get more guesses.
  - Replay: each code works once. `totp_last_step` is updated by one atomic parameterized `update ... where totp_last_step is null or totp_last_step < :step` (also for `confirm` and `disable`); confirm never lowers it.
  - `disable` needs the session, CSRF, the password and a new code; one message for a wrong password or code; removes both secrets.
  - Nothing reveals whether a user has 2FA before the password was verified (wrong password → the same 401 for everyone).

## Plan
1. **Cleanup** — DONE
2. **Spring Security** — DONE: session-based auth, CSRF, security headers (CSP, X-Frame-Options, nosniff); global error handler without stack traces; `@Valid` input validation with max lengths
3. **Database** — DONE: Postgres 17 in compose (loopback only, volume, healthcheck), Flyway `V1__init.sql`, JPA adapters for both repository ports (in-memory repos removed), Testcontainers for all Spring tests, uploads in the `uploads` volume owned by `spring`, full `docker compose up --build` on port 8081
4. **Features** — DONE: list my files (`GET /files`), delete file (`DELETE /files/{id}`, row + encrypted file); 4.3 (real content type on download) skipped, see below
5. **Frontend** (built by a teammate): plain HTML/JS in `static/` (login, register, my files), no framework, no build step; the backend already serves the folder (`index.html` is a placeholder); render user data with `textContent`, never `innerHTML`; send CSRF token. The CSP (`default-src 'self'`) blocks inline JavaScript: no `<script>` blocks inside HTML, no `onclick=` attributes, no inline styles — all JS in separate `.js` files using `addEventListener`, all CSS in `.css` files. Do not loosen the CSP (no `'unsafe-inline'`).
6. **HTTPS**: nginx container with self-signed cert, HTTP→HTTPS redirect, HSTS, cookie `secure: true`, only nginx exposed
7. **Hardening**: login rate limiting, audit log, stricter email validation (see Known limitations), README
- **2FA** — DONE (branch `feature/2fa`): optional TOTP two-factor authentication, see "Phase 2FA" below. The frontend (Phase 5) is built in parallel by a teammate against "API contract for the frontend" below; keep it stable.
Later/optional: MinIO storage adapter (implements `FileStorage`), file sharing, change password.

## Phase 4 (features) — DONE
- 4.1 `GET /files` — DONE: the logged-in user's files (owner from the session, never from the request), newest first, as `{id, title, description, createdAt}`; `description` is always present, `null` when empty; never `path` or the owner id (domain record `DocumentSummary` has no such fields). Spring Data derived query `findByUserIdOrderByCreatedAtDescIdDesc`.
- 4.2 `DELETE /files/{id}` — DONE: owner check like download ("not found", "not yours", invalid id → 404 `{"error":"Not found"}`), 204 with no body on success, CSRF required (403 without the header). `DocumentService.deleteDocument` deletes the database row first (committed), then the encrypted file: once the row is gone the file is gone for everyone; a failure afterwards only leaves an unreadable orphan file, never a row pointing to nothing. An already-missing encrypted file still gets its row deleted (logged with the document id only).
- 4.3 real content type on download — SKIPPED: the original file name comes from `Content-Disposition: attachment; filename=...`, so downloads stay `application/octet-stream` (also the safer choice: the browser never renders stored content).
- Postman: "List my files", the delete requests and demos (folder 5 "Alice: delete her file" runs after Bob's attempts, because Postman has one cookie jar).

OWASP ZAP: the Postman collection is sent through ZAP as a proxy (ZAP on port 8090, because the app uses 8080/8081), then an active scan. Findings are in "Threat model notes" below.

## Phase 2FA (two-factor authentication, TOTP) — DONE, branch `feature/2fa`
Optional per user; users who never enable 2FA keep working exactly as before (all pre-2FA tests unchanged). The rules are in "Security rules" above, the endpoints in "API contract for the frontend" below.

Steps:
- 2FA.1 — DONE. Flyway `V2__add_totp.sql` (never edit `V1`): add to `users` nullable `totp_secret` (encrypted, Base64 text), `totp_enabled boolean not null default false`, nullable `totp_pending_secret` (encrypted), nullable `totp_last_step bigint`. Update the user entity, domain model and adapter (existing users: 2FA off). Domain `TotpService`: generate secret (Base32), build the otpauth URL, verify a code (±1 step, constant time, returns the matched step). Unit tests with the RFC 6238 test vectors (SHA-1, 6 digits) and for wrong / expired / drifted codes. No endpoint changes. (Done: columns `varchar(255)`/`boolean`/`bigint`, CHECK constraints `users_totp_enabled_needs_secret` and `users_totp_last_step_not_negative`; domain record `TwoFactor` (Optional encrypted secrets, `off()` for existing users); `TotpService.verify` returns the matched step as `OptionalLong`, accepts only exactly 6 ASCII digits; `UserRepository` has no update method yet, add it in 2FA.2.)
- 2FA.2 — DONE. `setup` and `confirm` endpoints, `twoFactorEnabled` in `/auth/me`. Tests: setup returns a URL with a Base32 secret; confirm with a correct code enables; wrong code → 400; setup when already enabled → 409; the secret in the database is encrypted (not equal to the Base32 value); all endpoints 401 without login and 403 without CSRF. (Done: `UserRepository.findById` + `updateTwoFactor` (changes only the 2FA columns); secrets stored as Base64(IV + AES-GCM ciphertext of the Base32 text); `confirm` stores the matched step in `totp_last_step`; code format via `@Pattern [0-9]{6}` on `CodeRequest` ("Code must be exactly 6 digits" / "Code is required"); nothing pending → 400 `{"error":"No 2FA setup in progress"}`; already on → 409 `{"error":"2FA is already enabled"}`; logs only "2FA setup started/enabled for user <id>". Until 2FA.3 login does not ask for the code yet. Postman requests come in 2FA.5.)
- 2FA.3 — DONE. login with 2FA (`twoFactorRequired`) and `POST /auth/2fa/verify`. Tests: users without 2FA log in exactly as before (all existing tests pass unchanged); with 2FA, after the password step `/auth/me` and `/files` are 401; correct code → logged in, new session id and new CSRF token; wrong code → 401. (Done: `SessionLogin` shared by `/auth/login` and `/auth/2fa/verify`; the password step also gets a new session and CSRF token, and drops any earlier login; verify without marker → 401 `{"error":"Log in first"}`; `TwoFactorService.verifyLogin` stores the matched step but does not refuse old steps yet; the marker's attempt counter and expiry are stored but not enforced yet (2FA.4).)
- 2FA.4 — DONE. hardening: 5-attempt limit, 5-minute expiry, replay protection (same code twice → 401), `disable` endpoint. Tests for each. (Done: attempts and expiry checked under a per-session lock (`WebUtils.getSessionMutex`), so parallel guesses in one session still count; the 5th wrong code removes the marker, then every try gives 401 `{"error":"Log in first"}` (same message for missing, expired, used up); replay protection by one atomic parameterized JPQL `update ... where totp_last_step is null or totp_last_step < :step` (`UserRepository.acceptTimeStepIfNewer`), also for the confirm code and for disable; confirm never lowers the stored step. `disable` checks password (`UserService.passwordMatches`) and code before changing anything, a code is spent only if the password was right, one message `{"error":"Invalid password or code"}` (401); 2FA off → 409 `{"error":"2FA is not enabled"}`; disable removes both secrets, keeps `totp_last_step`. Tests move time with a `@Primary` movable `Clock` in `TwoFactorApiTests`.)
- 2FA.5 — DONE. Postman (folder "2FA": setup, confirm, login with code, verify, disable, plus "Demo: ..." requests for wrong code, replayed code and too many attempts; the code is typed by hand from an authenticator app, use a `{{totpCode}}` variable), `TESTING.md` (how to set up an authenticator app and test 2FA by hand), this file (move the 2FA rules into "Security rules", mark the phase done), and a section for the frontend teammate with the API contract above. Then the user scans the new endpoints with OWASP ZAP. (Done: Postman folder "6. 2FA (Carol)", 28 requests, own demo user Carol (`{{carolEmail}}`) so folders 1–5 stay code-free, collection variables `carolEmail`, `totpCode`, `totpSecret`, `wrongCount`; run by hand, every `{{totpCode}}` request says "BEFORE SENDING"; ends with 2FA off so it can run again. TESTING.md: "2FA: the authenticator app" guide (typed key or a QR code made locally with Python `qrcode`, never an online QR site) and the folder 6 walkthrough. Next: OWASP ZAP scan of the 2FA endpoints.)
- Optional 2FA.6 — recovery codes (10 one-time codes, shown once, stored as BCrypt hashes), only if the user asks.

## API contract for the frontend
For the frontend teammate (Phase 5). Don't change it without telling the user. All bodies are JSON; every error is `{"error": "..."}` with a fixed message (never a stack trace). The frontend lives in `static/` on the same origin, so cookies are sent automatically.

CSRF (needed for every POST and DELETE, including register and login):
- Call `GET /auth/csrf` once at start (public). It sets the `XSRF-TOKEN` cookie (readable by JS) and returns `{"headerName":"X-XSRF-TOKEN","token":"..."}`.
- Send the cookie's current value in the `X-XSRF-TOKEN` header. Read the cookie again before every request: it changes on login, on the 2FA password step, on verify, and is removed on logout (then call `/auth/csrf` again).
- Missing or wrong token → 403 `{"error":"Forbidden"}`. Not logged in → 401 `{"error":"Not logged in"}` (never a redirect).

Auth:
- `POST /auth/register` `{"email","password"}` → 201 `{"id"}`; 400 (validation: email max 254, password 8–128 characters and at most 72 bytes); 409 `{"error":"Email already registered"}`.
- `POST /auth/login` `{"email","password"}` → 200 `{"id"}` (logged in), or 200 `{"twoFactorRequired":true}` (2FA on: NOT logged in yet, show the code form); 401 `{"error":"Invalid credentials"}`.
- `POST /auth/2fa/verify` `{"code":"123456"}` (after `twoFactorRequired`) → 200 `{"id"}` (logged in); 401 `{"error":"Invalid code"}` (stay on the code form; 5 tries); 401 `{"error":"Log in first"}` (expired after 5 minutes, 5 wrong codes, or no password step: go back to the login form); 400 for anything that isn't 6 digits.
- `GET /auth/me` → 200 `{"id","twoFactorEnabled"}`; 401 when not logged in.
- `POST /auth/logout` → 204.

2FA settings (logged in):
- `POST /auth/2fa/setup` (no body) → 200 `{"otpauthUrl","secret"}`. Show the `otpauthUrl` as a QR code drawn in the browser with a library served from `static/` (never an online QR service; the CSP blocks other origins anyway) and the `secret` as text for typing. Don't store the secret anywhere. 409 `{"error":"2FA is already enabled"}`.
- `POST /auth/2fa/confirm` `{"code"}` → 204 (2FA on); 400 `{"error":"Invalid code"}`, 400 `{"error":"No 2FA setup in progress"}`, 400 for a malformed code.
- `POST /auth/2fa/disable` `{"password","code"}` → 204 (2FA off); 401 `{"error":"Invalid password or code"}`; 409 `{"error":"2FA is not enabled"}`.
- A code works only once: after confirm or a login, the next action needs the app's next code.

Files (logged in):
- `GET /files` → 200 `[{"id","title","description","createdAt"}]`, newest first; `description` may be `null`.
- `POST /files/upload` multipart: `file` (required), `description` (optional, max 500) → 201 `{"id"}`; 400 (empty, bad name, broken multipart), 413 (too large), 415 (type not allowed or extension doesn't match the content).
- `GET /files/{id}` → 200 bytes as `application/octet-stream` attachment (file name in `Content-Disposition`); 404 `{"error":"Not found"}` (also for other users' files).
- `DELETE /files/{id}` → 204; 404 `{"error":"Not found"}`.

Rendering rule: every value from the API (file names, descriptions, emails, error messages) goes into the page with `textContent`, never `innerHTML` (no stored XSS).

## Known limitations (for the threat model)
- The app connects as the database owner (`POSTGRES_USER`). A separate low-privilege runtime role (only SELECT/INSERT/UPDATE/DELETE on the two tables) would be extra hardening.
- The database volume is not encrypted: user emails, BCrypt hashes and file metadata (names, descriptions) are readable by anyone with access to the Docker host. File contents are safe (AES-256-GCM, key not in the database).
- The app port 8081 is published on all network interfaces, over plain HTTP, until Phase 6 (nginx + HTTPS, only nginx exposed).
- Sessions are kept in memory: after an app restart everyone has to log in again.
- The email check is loose: the standard `@Email` accepts odd values, e.g. `bob@test.com'`, `bob@test.com0w45pz4p`, `zj{@3079*7459}zj` (registered by the ZAP active scan). Harmless today (parameterized queries store them as plain data, JSON responses, the frontend must use `textContent`), but to do in Phase 7: a stricter rule (e.g. a `@Pattern` allowlist for the local part and a real domain with a dot and a letters-only TLD), with tests for these ZAP values; existing odd accounts stay in the database and can still log in.
- 2FA attempt limit is per password step: someone who knows the password can log in again for 5 new guesses (about 15 in a million per round, 3 codes are valid at a time). Login rate limiting (Phase 7) closes this; until then a stolen password is still needed for every round.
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
