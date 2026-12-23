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
- The user often runs the app with `java -jar jiggly-pocket\target\jiggly-pocket-1.0-SNAPSHOT.jar --spring.web.resources.static-locations=file:jiggly-pocket/src/main/resources/static/` (port 8080, pages read live from the source folder, a browser refresh shows changes). While it runs, the jar is locked: `mvnw package`/`clean` in the project breaks that running app. Check `netstat -ano | findstr :8080` first; if it runs, build and run the tests in a copy of the project (pom.xml, mvnw*, .mvn, jiggly-pocket/pom.xml + src in a scratch folder), or ask the user to stop it. Never stop the user's app yourself.
- Docker Desktop is often off: the tests need it (`docker desktop start`, then check `docker info`).

## Stack
- Java 25, Spring Boot 4.1.4, Maven multi-module (parent `pom.xml`, module `jiggly-pocket`); versions come from Spring Boot's BOM
- PostgreSQL 17 (`postgres:17-alpine` in compose), Spring Data JPA / Hibernate, Flyway migrations in `jiggly-pocket/src/main/resources/db/migration` (`V1__init.sql`: `users`, `documents`; `V2__add_totp.sql`: TOTP columns on `users`; `V3__add_roles.sql`: `role`, `locked` on `users`)
- Docker (`jiggly-pocket/Dockerfile`, `compose.yaml`): services `postgres` and `jiggly-pocket` (app on `http://localhost:8081`); named volumes `postgres-data` and `uploads`
- Tests: JUnit 5 + Testcontainers. All `@SpringBootTest` tests import `TestcontainersConfiguration` (Postgres 17, `@ServiceConnection`), so **Docker Desktop must be running to run the tests**.
- Run tests: `mvn -pl jiggly-pocket -am test` (Windows: `.\mvnw.cmd -pl jiggly-pocket -am test`)
- How to run and test by hand (local `java -jar` + compose Postgres, or full `docker compose up --build`): see `TESTING.md`
- Postman: the collection `postman/Jiggly.postman_collection.json` (variables `base`, `xsrf`, `fileId`, and for the 2FA folder `carolEmail`, `totpCode` (typed by hand from an authenticator app), `totpSecret`, `wrongCount`; a collection script copies the `XSRF-TOKEN` cookie into `{{xsrf}}` after every response, every non-GET request sends `X-XSRF-TOKEN: {{xsrf}}`). When an endpoint is added or changed, add or update its request there too, including a "Demo: ..." request for each security check (expected status in the name, a `pm.test` on the status code). Used for presentations and to feed requests through OWASP ZAP.
- Secrets in `.env` (never committed; template `.env.example`): `JIGGLY_ENCRYPTION_KEY`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`; optional `JIGGLY_ADMIN_EMAIL`, `JIGGLY_ADMIN_PASSWORD` (only until the first admin exists)

## Structure (hexagonal / ports and adapters) — keep it this way
`jiggly-pocket/src/main/java/com/faf/jiggly/pocket/`
- `adapter/in/http` — REST controllers (`AuthController`, `FileController`, `TwoFactorController` for `/auth/2fa/*`), `SessionLogin` (the only place that starts a session: full login or pending-2FA marker, both with a new session id and CSRF token), `PendingTwoFactorLogin` (session marker: user id, attempt counter, expiry), `AuthenticatedUser` (session principal; controllers get it via `@AuthenticationPrincipal`), `GlobalExceptionHandler` (all errors → `{"error": "..."}`). HTTP only, no business logic.
- `config` — `SecurityConfig` (filter chain: deny by default, CSRF cookie, headers, 401/403 JSON), `PasswordConfig` (BCrypt), `ClockConfig` (`Clock` bean: the only source of "now" for TOTP), `FirstAdminConfig` (runs `FirstAdminService` at every start)
- `domain/model` — records (`User` incl. `TwoFactor`, `Role` and `locked`, `UserId`, `Role` (USER, ADMIN), `TwoFactor` (encrypted secrets only), `Document`, `DocumentDraft`, `DocumentSummary`)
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
- Spring Security: only `POST /auth/register`, `POST /auth/login`, `POST /auth/2fa/verify` (needs the pending-2FA marker), `GET /auth/csrf` (and `/error`) are public, plus `GET` on the frontend files (explicit list `SecurityConfig.PUBLIC_STATIC_FILES`, never `/**`; served from `resources/static`); everything else needs login (401 JSON, never a redirect). Frontend files are readable by anyone, so never put secrets or user data in them, and never create `static/auth` or `static/files` (API paths).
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
- No personal data in logs: SQL logging off (`org.hibernate.SQL`, bound parameters), Postgres error details off (`logServerErrorDetail: false`), log ids only. Values from the request (method, path) go into the log only through `GlobalExceptionHandler.oneLine` (no line breaks, no log injection).
- Postgres published only on loopback (`127.0.0.1:5432`): local `java -jar` can connect, other machines can't. The app container reaches it by service name `postgres`.
- Containers get only the variables they need, listed one by one in `compose.yaml` (no `env_file`): the app gets `JIGGLY_ENCRYPTION_KEY`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `JIGGLY_DB_URL`, `JIGGLY_STORAGE_DIR`, and optionally `JIGGLY_ADMIN_EMAIL`, `JIGGLY_ADMIN_PASSWORD`; Postgres never gets the encryption key.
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
5. **Frontend** — 5.1–5.11 DONE (5.8: the user's ZAP run through the browser is left), next merge `frontend` into `main` (see Phase 5 below): plain HTML/JS in `static/`, no framework, no build step.
6. **HTTPS**: nginx container with self-signed cert, HTTP→HTTPS redirect, HSTS, cookie `secure: true`, only nginx exposed
7. **Hardening**: login rate limiting, audit log, stricter email validation (see Known limitations), README
- **2FA** — DONE in the API (merged into `main`): optional TOTP two-factor authentication, see "Phase 2FA" below. The web UI doesn't support it yet. The frontend (Phase 5) uses "API contract for the frontend" below; keep it stable.
After Phase 5: see "Roadmap — upcoming features" below (draft, can change).

## Roadmap — upcoming features (DRAFT, will change)
After the last presentation the mentor asked for much more: a complete, "normal" application, more security features (OAuth was named), roles, CI/CD, real session management ("not just a check at login"), more cloud functionality, and deployment. This roadmap turns that into features.

**This plan is not fixed.** Features may be added, dropped, reordered or split as the project goes on (new mentor feedback, time left, what works out). Treat it as a direction, not a contract:
- Before starting a feature, confirm with the user that it's still wanted and in this form. Then write its numbered steps into this file (like Phase 5 and 2FA) and do them one at a time as described in "How to work".
- If you see a better order, a missing piece or a risk, say so and suggest it. Never add, drop or reorder features on your own; the user decides, and then this section is updated.
- Keep the code easy to change: new features add files (new use case, adapter, controller, page, component) instead of rewriting existing ones, and the hexagonal structure stays.

Every feature, when it's done, includes: tests (incl. the security checks), Postman requests + "Demo: ..." requests, the API contract section and `TESTING.md` updated, the frontend page/part in `static/` (same rules as Phase 5), a threat model note (which threats it adds or closes), and a short explanation the user can present. New database columns or tables go in a new Flyway migration (`V3__...`, never edit applied ones). One git branch per feature, from an up-to-date `main` (the user creates it).

Suggested order (each depends on the ones before it):
0. **Finish Phase 5** — merged into `main`; the user's ZAP run (5.8) is still open.
1. **CI (GitHub Actions)** — DONE except the optional CI.5, see "Phase CI" below. On every push and pull request: build + all tests (Testcontainers works on GitHub's Ubuntu runners), dependency vulnerability check (OWASP Dependency-Check or Dependabot), CodeQL, Docker image build + Trivy scan; later a ZAP baseline scan against the app started in the pipeline. Small, and it protects every later feature, so it comes first. No secrets in the workflow file (GitHub Secrets only).
2. **Roles + admin** — IN PROGRESS, see "Phase Roles" below (it replaces this draft where they differ). Roles `USER` and `ADMIN` (column on `users`, default `USER`; the first admin is created from configuration/env, never through the public API). Method security (`@PreAuthorize`), `/admin/**` only for ADMIN. Admin can list users, lock/unlock accounts (a locked user can't log in and loses existing sessions), see storage usage per user. **Admin can never read or download other users' files**: a deliberate design point for the presentation. `/auth/me` returns the role; the admin page shows only for admins (the server still checks everything). Admin actions are logged.
3. **Session management** — sessions stored in Postgres (Spring Session JDBC: survive restarts, removes the "sessions in memory" limitation), idle timeout + absolute timeout, a limit of parallel sessions per user, a "Active sessions" list in Settings (device/browser, IP, last active; never the session id itself), revoke one session, "log out everywhere else", all sessions end on password change, 2FA disable and account lock. Must keep session fixation protection, CSRF rotation and the 2FA pending marker working; tests for each.
4. **OAuth login** — "Sign in with GitHub" (Google optional) with Spring Security `oauth2-client`, next to email/password. Open decisions before starting: how an OAuth account links to an existing email account (only by the provider's *verified* email, or not at all), whether OAuth users can set a password or 2FA, where client id/secret live (`.env`, never committed). Known catch: the session cookie is `SameSite=Strict`, so the browser does not send it when GitHub redirects back to the app, and the usual OAuth login check (state stored in the session) fails; decide before coding (e.g. `Lax` for the session cookie with CSRF still on every state-changing request, or keeping the OAuth state outside the Strict session). Uses the same session handling as step 3 (new session + CSRF token after login).
5. **Sharing** — share a file read-only with another registered user ("Shared with me" page; the owner can revoke), and share links: random unguessable token, expiry date, optional password, optional download limit, revocable. Access rules become owner / viewer / link holder; every check stays on the server with the uniform 404. Tests for every access case (IDOR!).
6. **File management** — rename, folders, search on the server, pagination of `GET /files`, per-user storage quota (upload refused when full; storage bar in the UI), maybe a trash bin (soft delete + restore + cleanup after N days).
7. **HTTPS + deployment + CD** (extends Phase 6) — nginx in front (TLS, HTTP→HTTPS redirect, HSTS, only nginx exposed), cookies `Secure` (consider the `__Host-` prefix), a cloud VM with a domain and Let's Encrypt, deployment with the existing `docker compose`; CD: the CI pipeline builds the image and deploys from `main` after the tests pass. Hosting not decided yet (student credits or a free/cheap option): ask the user. Server secrets only in the server's `.env` / GitHub Secrets.
8. **Hardening** (= Phase 7) — login rate limiting + temporary account lockout (closes the 2FA round limitation in "Known limitations"), audit log (logins, failed logins, shares, deletes, admin actions; a "Recent activity" page for the user and a view for admins), stricter email validation, README.
9. **Extras, only if time is left** — malware scan of uploads (ClamAV container), file versions, MinIO/S3 storage adapter (implements `FileStorage`, one new adapter class), change password, delete account (with all files), data export, 2FA recovery codes (2FA.6), file preview (5.13), public start page (5.12).

Open questions for the user (ask when the related feature starts): deadline and next presentation date; hosting/cloud account for deployment; which OAuth providers; whether the frontend teammate takes back any part.

## Phase CI (GitHub Actions) — CI.1–CI.4 and CI.6 DONE, CI.5 later (optional)
The repo is public, so CodeQL and the Security tab are free. Proposed steps, the user confirms each one:
- CI.1 — DONE: `.github/workflows/ci.yml` (must be in `workflows/`, GitHub ignores it elsewhere): on every push and pull request `./mvnw -B -pl jiggly-pocket -am verify` on `ubuntu-latest` with Temurin 25; test reports uploaded only on failure. First green run 2026-12-22. Not done yet: the demo that a weakened security rule turns CI red (steps in TESTING.md section 2).
- CI.2 — DONE: `.github/dependabot.yml`: Maven, GitHub Actions, Dockerfile; weekly, 7 days cooldown, small Maven updates grouped. Postgres is left out on purpose (a major version needs a volume migration), Java major versions are ignored. GitHub reads it only from `main`; the switches are in the GitHub settings (TESTING.md section 2). Pull requests are never merged automatically. The `maven` build image is ignored too: its tag contains the Java version, and the first run offered Java 27 through it (CI stayed green because it doesn't build the image yet, see CI.4). Tomcat and Jackson versions come from Spring Boot: fix them by updating Spring Boot, not one by one. First result: T16.
- CI.3 — `.github/workflows/codeql.yml` written: Java (compiled, no tests), JavaScript and the workflow files, rule set `security-extended`; on pull requests into `main`, pushes to `main` and Mondays. Only this job gets `security-events: write`. DONE. A green run doesn't mean "no findings": look at Security → Code scanning (only people with write access see it). First findings: T18.
- CI.4 — `.github/workflows/dockerimage-scan.yml` (written by the user): builds the image and scans it with Trivy on pull requests into `main`, `main` and Mondays; red only for HIGH/CRITICAL findings that have a fix. DONE: first run was red (T17), green after the fix.
- CI.5 (later) — ZAP baseline scan against the app started in the pipeline, with a random throwaway key.
- CI.6 — DONE: ruleset "main protect" on GitHub (Settings → Rules, active, no bypass, applies to everyone): changes only through a pull request (0 approvals, a single developer can't approve their own); required checks `build-and-test`, `analyze (java-kotlin)`, `analyze (javascript-typescript)`, `analyze (actions)`, `trivy-scan`; CodeQL blocks new alerts of medium severity or higher; no force push, no deletion. Proof: a direct `git push origin HEAD:main` is rejected (GH013, 2026-12-23). **Renaming a job in a workflow means updating the ruleset too**, otherwise every pull request waits forever for the old name. So every change, also docs, needs a branch and a pull request.

Rules for every workflow: `permissions: contents: read` (more only for the job that needs it), actions pinned to a full commit hash with the version as a comment, `persist-credentials: false` on checkout, a timeout, never a secret in the file.

## Phase Roles (roles + admin) — R.1 and R.2 DONE, next R.3, branch `feature/roles`
Decided with the user (2026-12-23):
- Two roles, one per user: USER (own files) and ADMIN (manages accounts). **Separation of duties: an admin has no files** (all `/files` endpoints refuse admins) and never sees other people's files, not even names or descriptions, only counts. Whoever wants both uses two accounts.
- The first admin comes from the server configuration (`.env`: email + first password), created at startup only if there is no admin yet. Never by registering a certain email: emails are not verified, so an attacker could register it first. If the email already belongs to a normal account: don't promote it, log an error. Admins can't make other admins.
- Admin functions work only while the admin has 2FA on.
- Lock: takes effect at once, also for sessions that are already open (checked on every request). Admin accounts can't be locked, nor the admin's own. "Account locked" is shown only after the correct password.
- Statistics for the admin (no third role): number of users, locked users, users with 2FA, files; per user email, role, locked, 2FA on/off, number of files. Security statistics come with the audit log (Hardening), storage per user with quotas. No deleting of users for now.

Steps:
- R.1 — DONE: `V3__add_roles.sql` (`role varchar(20) not null default 'USER'` + check `users_role_known`, `locked boolean not null default false`), enum `Role`, `User.role`/`User.locked`. Nothing checks them yet: the app behaves as before. `role` and `locked` are `updatable = false` in `UserJpaEntity`: saving an entity writes the whole row, so an old copy (e.g. during a 2FA change) would undo a lock. **Change them only with their own UPDATE statement (R.4)**, never through `save`. Tests: `RolesMigrationTests` (real upgrade V2 → V3 with an existing user), `savingAnOldCopyOfTheUserNeverUndoesALock` (fails without `updatable = false`), `nobodyCanChooseARoleWhenRegistering`, `databaseRejectsUnknownRole`.
- R.2 — DONE: `FirstAdminService` (domain) + `FirstAdminConfig` (runs it at startup, before the port opens). Admin exists → values ignored; nothing set → no admin; only one value, bad email (plain addresses only) or password under 16 characters / over 72 bytes → the app doesn't start; email already registered → never promoted, error in the log. The messages never contain the email or password. Until R.3 the admin is still treated like a normal user. No "change password" exists yet, so the admin keeps the first password (suggested as a feature soon after the roles). Tests: `FirstAdminServiceTests`, `FirstAdminStartupTests`; all cases also tried with the real jar.
- R.3 — access rules: `/files` only for USER, `/admin/**` only for ADMIN, `/auth/me` returns the role.
- R.4 — admin API: list users, statistics, lock/unlock, lock takes effect at once.
- R.5 — 2FA required for admins.
- R.6 — admin page.
- R.7 — Postman demos, `TESTING.md`, API contract, threat model note.

## Phase 4 (features) — DONE
- 4.1 `GET /files` — DONE: the logged-in user's files (owner from the session, never from the request), newest first, as `{id, title, description, createdAt}`; `description` is always present, `null` when empty; never `path` or the owner id (domain record `DocumentSummary` has no such fields). Spring Data derived query `findByUserIdOrderByCreatedAtDescIdDesc`.
- 4.2 `DELETE /files/{id}` — DONE: owner check like download ("not found", "not yours", invalid id → 404 `{"error":"Not found"}`), 204 with no body on success, CSRF required (403 without the header). `DocumentService.deleteDocument` deletes the database row first (committed), then the encrypted file: once the row is gone the file is gone for everyone; a failure afterwards only leaves an unreadable orphan file, never a row pointing to nothing. An already-missing encrypted file still gets its row deleted (logged with the document id only).
- 4.3 real content type on download — SKIPPED: the original file name comes from `Content-Disposition: attachment; filename=...`, so downloads stay `application/octet-stream` (also the safer choice: the browser never renders stored content).
- Postman: "List my files", the delete requests and demos (folder 5 "Alice: delete her file" runs after Bob's attempts, because Postman has one cookie jar).

## Phase 5 (frontend) — 5.1–5.11 DONE, next: the user's ZAP run (5.8), then merge into `main`
Status: working UI: simple login and register (one centered box), dashboard "My files" (menu, search, file type tiles, list, upload, security card), dark and light theme.
`GET /auth/me` returns `{id, email, twoFactorEnabled}`, read from the database by the session's user id (the session itself holds only the id); test `meReturnsOnlyMyOwnIdAndEmail`.
Open problems: none known. Login form: users with a quoted email (e.g. `"a b"@x.com`) can't log in through the web form (the browser's `type=email` field refuses quotes); they exist only because the email rule is loose (Phase 7).
Tests: `StaticPagesTests` (public files, headers, nothing else opened), `NoInlineCodeTests` (scanner guard).
Checked by hand in the browser: XSS file name and HTML description shown as text, no CSP errors, fake .png → 415.

Work only on the git branch `frontend` (check with `git branch --show-current` before each step). Never commit; the user reviews and commits.

Same-origin pages served by Spring Boot from `jiggly-pocket/src/main/resources/static/`. No framework, no build tool, no CDN (the CSP `default-src 'self'` would block it anyway).

Two themes, dark (default) and light, both in `css/base.css` (`:root` and `:root[data-theme="light"]`; a new color needs both values). `js/theme.js` is a normal blocking script in `<head>` of every page (no flash of the wrong theme), the switch is `js/components/theme-switch.js` (on the Settings page; `themeSwitch(className)`). The choice is in the cookie `theme` (not sensitive; `localStorage` stays forbidden).

Look (the user's choice, from the mockup): dark background (near-black / graphite panels), one teal-green accent (`--accent`: active menu entry, primary button, links), white text with grey secondary text, and one color pair per file type (`--type-*`). Page titles and the form boxes use the bold uppercase head font; everything else in the dashboard uses the normal body font. Outlined icons: SVG files in `img/`, used as a CSS mask (`<span class="icon icon--trash">`), so they take the surrounding text color; never icon fonts from a CDN. All colors, fonts and spacing are CSS custom properties in `css/base.css`; components never hardcode colors.

Layout of `static/` (made to grow — a new feature adds files, it does not rewrite old ones):
- pages: `index.html` (login, also served at `/`), `register.html`, `files.html`, `settings.html`. Each page loads `css/base.css`, `css/components.css` `js/theme.js` and exactly one entry script `<script type="module" src="/js/pages/<page>.js">`; logged-in pages also load `css/dashboard.css` and use the frame `<body class="shell">` + `<nav id="sidebar">` + `.dash` (`.dash__main`, `.dash__side` with `.card`s).
- `js/api.js` — the only place that calls `fetch` (same-origin credentials, CSRF header on non-GET, `{"error"}` → `ApiError` with status and server message, 401 → login page). One small function per endpoint (`api.login`, `api.listFiles`, ...); a new endpoint = one new function.
- `js/dom.js` — the only way to build DOM: `el(tag, {class, text, attrs}, ...children)` sets text with `textContent` and refuses `on*` attributes; plus helpers (`clear`, `showError`, `formatDate`).
- `js/pages/<page>.js` — one ES module per page: wires its form/buttons with `addEventListener`, uses `api` and `dom`, nothing global.
- `js/components/<name>.js` — one file per reusable piece: `sidebar.js` (menu; a new page = one line in `PAGES`), `type-tiles.js`, `file-list.js`.
- `js/lib/` — third-party library files stored here (never a CDN), license header kept, read before adding: `qrcodegen.js` (QR codes).
- `js/file-types.js` — the file types for tiles and icons (from the extension, display only; a new type = one entry + `.icon--<id>` and `.type--<id>` in CSS).
- `SecurityConfig` permits GET only on the listed pages and on `/css/*.css`, `/js/*.js`, `/js/pages/*.js`, `/js/components/*.js`, `/js/lib/*.js`, `/img/*.svg` (one list in one place). A new page = add it to that list + its test.

Rules for every step:
- No inline JS or CSS: no `<script>` without `src`, no `on...=` attributes, no `style=` attributes or `<style>` blocks. All JS in `.js` files with `addEventListener`, all CSS in `.css` files. Never loosen the CSP.
- User data (email, file names, descriptions, error messages) goes into the page only with `textContent` / `createElement`, never `innerHTML`, `outerHTML`, `insertAdjacentHTML` or `document.write`.
- Every non-GET request sends `X-XSRF-TOKEN` (read from the `XSRF-TOKEN` cookie); after logout, call `GET /auth/csrf` again.
- Show the server's `{"error": "..."}` text to the user. Never invent or hide security errors in the client. The client does convenience checks only; the server is the real check.
- Nothing sensitive in `localStorage`/`sessionStorage`, URLs or `console.log` (the session cookie is HttpOnly; JS never needs it).

Steps:
- 5.1 Static files reachable — `SecurityConfig`: `permitAll` for GET on the page files and their `.css`/`.js`/`.svg` only (an explicit list, not `/**`, see the layout above); everything else stays deny by default. Placeholder `index.html`. Tests: the pages are 200 without login and carry the security headers (CSP, X-Frame-Options, nosniff); `/files` is still 401; POST to a static path is still blocked. Add a "no inline code" test that scans `static/` for inline scripts, `on...=` handlers, `style` attributes and `innerHTML`-style sinks, and fails the build if it finds one (guards every later step).
- 5.2 Shared client code — `js/api.js` (fetch wrapper: same-origin credentials, CSRF header on non-GET, JSON errors turned into messages, 401 → go to the login page), `js/dom.js` (safe element builder), `css/base.css` (theme variables, layout) and `css/components.css` (buttons, forms, cards, numbered list, alerts) in the template's look.
- 5.3 Register and login pages — forms with `required`/`maxlength` matching the server limits (email 254, password 8–128); show the server's error text; after login go to the files page; after register go to login.
- 5.4 (optional, backend) `GET /auth/me` also returns the user's own email, so the page can show "Logged in as ...". Test: only the logged-in user's email, 401 without login. Update Postman.
- 5.5 My files page — on load call `/auth/me` (401 → login page); list files from `GET /files` (title, description, date) built with `textContent`; logout button (`POST /auth/logout`, then new CSRF token, then login page).
- 5.6 Upload — form with file + description (`maxlength` 500); `POST /files/upload` as multipart with the CSRF header; show 400/413/415 messages; refresh the list after success.
- 5.7 Download and delete — download as a normal link to `/files/{id}` (attachment, `octet-stream`); delete with `fetch` DELETE + CSRF header after a confirm dialog; refresh the list; 404 shown as "Not found".
- 5.8 DONE (except the ZAP run, which the user does: TESTING.md section 12): Security check of the frontend — upload a file named like `<img src=x onerror=alert(1)>.txt` and a description with HTML, check they show as plain text; browser console shows no CSP violations; rerun ZAP through the browser/Postman; update `TESTING.md` (how to use the UI) and the threat model notes. (Done: code review of every file in `static/` (no unsafe sink, only `?registered=1` read from the URL, ids through `encodeURIComponent`); browser checks on the real app: HTML file name, description and email shown as text, nothing injected; CSP blocks injected inline code (`script-src-attr`/`script-src-elem` violations); session cookie invisible to JS; storage empty; Back after logout shows the login page (`no-store`); downloads `octet-stream` attachments with nosniff. New tests `ApiFlowTests.htmlInFileNameAndDescriptionIsReturnedAsPlainJsonData`, `htmlInEmailIsReturnedAsPlainJsonData`. See T15.)
- 5.9 Log in with 2FA — DONE: `login.js` must handle `{"twoFactorRequired": true}`: hide the password form, show a 6-digit code form (`method="post"`) on the same page, `POST /auth/2fa/verify` (401 `Invalid code` → stay and hint "wait for the next code"; 401 `Log in first` → back to the password form). (Done: second form `#code-form` in `index.html`, `api.verifyTwoFactor`; the password field is cleared before the code step; "Back to password" link; no backend change.)
- 5.10 New look — DONE: dashboard like the user's mockup, dark. Search and tiles filter in the browser (the list is already loaded). Also fixed: description is a single-line input (the server rejects line breaks), forms have `method="post"` (no password in the URL if JS fails), readable dates. Not shown until a backend exists: sharing, activity, storage bar (no dead buttons).
- 5.11 Settings page, split in two (the user's choice):
  - 5.11a DONE: Settings page without QR code — `settings.html` + `js/pages/settings.js`, menu entry "Settings" (`PAGES` in `sidebar.js`, gear icon `img/icon-settings.svg`). Cards: Account (email), Appearance (theme switch, moved here from the menu), Two-factor authentication: on/off state from `/auth/me`; turn on = `setup` → show the secret as text (grouped in blocks of 4) → code form → `confirm`; cancel hides the secret; turn off = password + code → `disable`. The secret lives only in the page while shown (removed after confirm/cancel), never in storage, URL or console. `settings.html` added to `PUBLIC_STATIC_FILES` and `StaticPagesTests`. The files page security card links to Settings.
  - 5.11b DONE: QR code — Nayuki's "QR Code generator" (MIT), one JS file stored in `static/js/lib/` (downloaded once from the author's GitHub, read before adding, license header kept); `/js/lib/*.js` added to `PUBLIC_STATIC_FILES` + tests; the settings page draws the `otpauthUrl` on a `<canvas>` next to the secret text. No online QR service, no CSP change. (Done: the author ships only TypeScript now, so `js/lib/qrcodegen.js` is `qrcodegen.ts` v1.8.0 with the types removed and nothing else changed (constructor parameter properties written as `this.x = x`, `QrCode.Ecc`/`QrSegment.Mode` attached at the end); checked square for square against the author's Python version (18 cases); drawing in `js/components/qr-code.js` (colors `--qr-dark`/`--qr-light`, always black on white); the canvas is wiped with the secret after confirm/cancel. Never edit the library by hand; to update it, repeat the conversion and the comparison.)
- 5.13 (LATER, only when asked) File preview in a window over the list, with download and close. One viewer per type in a list (`VIEWERS`), everything else shows "No preview, download the file". Images: load the bytes from `GET /files/{id}` and draw them on a canvas (`createImageBitmap`); text: `textContent`; so no new endpoint and no CSP change. PDF afterwards with a library stored in `static/`. Never open stored files inline as a page (stored XSS): downloads stay `application/octet-stream` attachments. Allowing more upload types is a separate decision per type.
- Login and register stay simple: only the centered form box, no description texts (the user removed them on purpose; don't add them back). The user edits HTML/CSS by hand too, so check `git diff` and keep those changes.
- 5.12 (LATER, only when asked) Public start page that describes Jiggly, with a "Log in" button in the top corner, like the Google Drive start page. The login page then moves from `/` to its own page (`login.html`), so update `LOGIN_PAGE` in `api.js`, the links, `PUBLIC_STATIC_FILES` and the tests.
- Order: ZAP run (5.8) → merge `frontend` into `main`; then new backend features on a new branch from `main`. The teammate who started the frontend has no time right now, so the user and Claude continue it.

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
- `GET /auth/me` → 200 `{"id","email","twoFactorEnabled"}`; 401 when not logged in.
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

- T15 — stored XSS through the web UI (file names, descriptions, emails, error messages) — CHECKED in 5.8, NOT POSSIBLE.
  - Threat: a user stores HTML/JS as data (a file named `<img src=x onerror=alert(1)>.txt`, an HTML description, or a quoted email like `"<img ...>"@x.com`, which `@Email` accepts) and it runs in a browser that shows it (own session; later with sharing (Roadmap 5) other users' sessions too).
  - Defenses, in layers: (1) the server returns user data only as JSON data (`application/json`, nosniff), never as HTML, and downloads only as `application/octet-stream` attachments; (2) the frontend builds the DOM only with `el()`/`textContent` (`dom.js` also refuses `on*`/`style` attributes and `javascript:` URLs), enforced by `NoInlineCodeTests`; (3) the CSP `default-src 'self'` blocks inline code even if HTML ever got in (checked: injected `<img onerror>` and `<script>` → CSP violation, not run); (4) the session cookie is HttpOnly, so even running script couldn't read it.
  - Proof: `ApiFlowTests.htmlInFileNameAndDescriptionIsReturnedAsPlainJsonData`, `htmlInEmailIsReturnedAsPlainJsonData`, `NoInlineCodeTests`, `StaticPagesTests`; manual browser checks in TESTING.md "Security checks in the UI".
  - Also checked in 5.8: Back after logout shows no old data (`Cache-Control: no-store` on every page and API answer); nothing in localStorage/sessionStorage; the only value read from the URL is the `?registered=1` flag (no open redirect, no reflected input); the 2FA secret is shown only during setup and removed from the page (text and QR canvas) after confirm/cancel; the QR code is drawn locally (no request to another site).
  - Remaining risk: third-party code `js/lib/qrcodegen.js` is a copied file with no automatic update/vulnerability alerts (low: it only computes squares, no network or DOM); forms without JS post to the page itself and get 403 (the password goes only to our own server, still plain HTTP until Phase 6).

- T16 — libraries with known vulnerabilities — FOUND by Dependabot on its first run (CI.2), FIXED.
  - Found (checked against the OSV database): Tika 3.2.0 (CVE-2025-66516, XXE, critical), Tomcat 11.0.24 (5 critical) and Jackson 3.1.5 (5 high, 2 moderate, mostly denial of service with crafted JSON). Not proven exploitable in Jiggly (several concern Tomcat features we don't use), but the app parses JSON and files from anyone.
  - Fixed: Tika 3.2.2, Spring Boot 4.1.4 (brings Tomcat 11.0.30 and Jackson 3.1.9). Spring Boot 4.2.0, which Dependabot offered, still had one vulnerable Tomcat version.
  - Proof: all 95 runtime libraries checked against OSV on 2026-12-22: none with a known vulnerability; all tests pass. New ones will be found later, so Dependabot alerts stay on.

- T17 — known vulnerabilities in the Docker base image — FOUND by the first Trivy scan (CI.4), FIXED in the `Dockerfile`.
  - Found: 11 HIGH, 0 CRITICAL, none in our Java libraries: 6 in Ubuntu packages (glibc CVE-2026-136270, shadow-utils CVE-2026-150246, both local privilege escalation) and 5 in `/usr/bin/pebble`, a service manager that comes with the base image and that nothing here uses.
  - Fixed: the runtime stage runs `apt-get upgrade` (security updates released after the base image was built) and removes `pebble` (smaller attack surface).
  - Proof: fixed package versions checked in the built image, `pebble` gone, the app starts in it as user `spring`; the Trivy run is green (2026-12-22).

- T18 — log injection — FOUND by CodeQL (CI.3, 2 medium alerts, `GlobalExceptionHandler`), not exploitable, HARDENED anyway.
  - Found: request method and path were written to the log unchecked; with a line break in them an attacker could add fake log lines.
  - Checked: seven variants (raw and encoded CR/LF in path and method) against the running app: Tomcat and Spring Security refuse them, no fake line reached the log.
  - Fixed: `oneLine` replaces CR and LF before logging, so we don't depend on the framework alone. Written as two plain `replace` calls: the first version (`replaceAll` with a character class) worked too, but CodeQL doesn't recognize it and kept both alerts open.
  - Proof: `GlobalExceptionHandlerLogTests` (fail without the fix); all alerts closed after the merge (0 open).

- ZAP false positive — "SQL injection" on `POST /auth/register` — CAUSE FIXED.
  - Cause: with several validation errors, `GlobalExceptionHandler` returned the first one, but Bean Validation reports violations in no fixed order (a HashSet). The identical request `{"email":"short@test.com AND 1=2 --","password":"1234567"}` returned sometimes "Invalid email", sometimes the password message; ZAP saw the response change with its SQL payload and reported injection. There is no SQL injection: Spring Data queries are parameterized and the request never reaches the database.
  - Fixed: errors are sorted in a fixed order before the first is picked (see the error rule above).
  - Proof: `ApiFlowTests.sameInvalidRequestAlwaysGivesSameResponse` (the ZAP request 20 times → always `{"error":"Invalid email"}`), `uploadWithSeveralDescriptionErrorsAlwaysGivesSameResponse`.
