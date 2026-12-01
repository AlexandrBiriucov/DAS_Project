# How to run and test Jiggly (current state: Phase 3, step 3.5 — Postgres + uploads volume, full Docker run)

All commands are for **Windows PowerShell**, run from `C:\DAS_Project` unless noted.
Use `curl.exe` (with `.exe`): plain `curl` in PowerShell is a different command.

## 0. Requirements

```powershell
java -version      # must say 25
docker version     # Docker Desktop must be running (for Postgres and for the tests)
```
No Maven install needed: the project includes `mvnw.cmd`.

## 1. One-time setup: the `.env` file

`.env` holds the encryption key and the Postgres credentials. It is in `.gitignore`, so it is never committed: everyone creates their own.

```powershell
cd C:\DAS_Project
copy .env.example .env
# generate a secure random key (32 bytes, base64):
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
notepad .env       # paste the key after JIGGLY_ENCRYPTION_KEY=  (no spaces, no quotes);
                   # generate a second value the same way for POSTGRES_PASSWORD=, save
git status         # .env must NOT appear in the list
```

## 2. Run the automated tests

```powershell
.\mvnw.cmd -pl jiggly-pocket -am test
```
Expected: `Tests run: 62, Failures: 0` (number grows as tests are added).
The `@SpringBootTest` tests start a temporary Postgres 17 container (Testcontainers), so Docker Desktop
must be running. It does not touch the compose database.

## 3. Start the app locally

The app reads `.env` from the folder it is started in, so start it from `C:\DAS_Project`.
First start Postgres (only Postgres, in Docker; reachable on `127.0.0.1:5432` only):

```powershell
docker compose up -d postgres
docker compose ps                 # postgres must show "healthy"
```

Then build and start the app. At startup Flyway creates the tables (log: `Successfully applied 1 migration`).

```powershell
.\mvnw.cmd -pl jiggly-pocket -am package -DskipTests
java -jar jiggly-pocket\target\jiggly-pocket-1.0-SNAPSHOT.jar
```
Wait for `Started JigglyPocketApplication`. App runs at `http://localhost:8080`. Keep this window open.
(Setting `$env:JIGGLY_ENCRYPTION_KEY` in the terminal still works too, and wins over `.env`.)

## 4. Manual test: prepare test files and a helper

In a **second** PowerShell window, in a scratch folder outside the repo:

```powershell
mkdir C:\jiggly-test; cd C:\jiggly-test
'{"email":"alice@test.com","password":"supersecret123"}' | Set-Content alice.json
'{"email":"bob@test.com","password":"supersecret123"}'   | Set-Content bob.json
"hello, this is a secret" | Set-Content secret.txt

# reads the current CSRF token from a curl cookie file
function Get-Xsrf($jar) { ((Select-String -Path $jar -Pattern "XSRF-TOKEN").Line -split "`t")[-1] }
```

### How CSRF works now

Every `POST` (including register and login) needs the CSRF token in the `X-XSRF-TOKEN` header,
matching the `XSRF-TOKEN` cookie. Without it the answer is `403 {"error":"Forbidden"}`.

- Get a token first: `GET /auth/csrf` (sets the cookie and also returns it in the body).
- Always use **both** `-b` (send cookies) and `-c` (save new cookies) with the same file, because
  **login gives a new CSRF token** (and a new session): read it again with `Get-Xsrf` after logging in.

## 5. Register, log in, check session

```powershell
curl.exe -i -c alice-cookies.txt http://localhost:8080/auth/csrf
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/register
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/login
curl.exe -i -b alice-cookies.txt http://localhost:8080/auth/me
```
Expected:
1. `200`, `{"headerName":"X-XSRF-TOKEN","token":"..."}` and `Set-Cookie: XSRF-TOKEN=...; SameSite=Strict` (no HttpOnly, on purpose).
2. `201` with the new user id.
3. `200`, `Set-Cookie: JSESSIONID=...; HttpOnly; SameSite=Strict` and a new `XSRF-TOKEN`.
4. `200` with the user id.

Every response also has the security headers: `Content-Security-Policy: default-src 'self'; frame-ancestors 'none'`,
`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.

## 6. Upload and download

```powershell
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -F "file=@secret.txt" -F "description=my notes" http://localhost:8080/files/upload
# copy the "id" from the response:
curl.exe -b alice-cookies.txt http://localhost:8080/files/PASTE_ID -o downloaded.txt
type downloaded.txt
```
Expected: `201`, then the original text.

## 7. Security checks

| Test | Command | Expected |
|---|---|---|
| POST without CSRF token | `curl.exe -i -H "Content-Type: application/json" --data-binary "@bob.json" http://localhost:8080/auth/register` | 403 `{"error":"Forbidden"}` |
| Upload without CSRF token (logged in) | `curl.exe -i -b alice-cookies.txt -F "file=@secret.txt" http://localhost:8080/files/upload` | 403 |
| Download without login | `curl.exe -i http://localhost:8080/files/PASTE_ID` | 401 `{"error":"Not logged in"}`, no redirect |
| Unknown URL without login | `curl.exe -i http://localhost:8080/whatever` | 401 (deny by default) |
| Other user tries Alice's file | Register + log in Bob (as in step 5, with `bob.json` / `bob-cookies.txt`), then `curl.exe -i -b bob-cookies.txt http://localhost:8080/files/PASTE_ID` | 404 |
| Wrong password | Change the password in `alice.json`, log in | 401 |
| Invalid input | Register with a 7-character password, or upload with a description over 500 characters | 400 JSON |
| Broken JSON | `--data-binary "{ not json"` on register (with token) | 400 `{"error":"Malformed request body"}`, no stack trace |
| File encrypted on disk | Open the file in `C:\DAS_Project\uploads\` in Notepad | Gibberish, no "hello" |
| Fake image | `copy secret.txt fake.png`, upload `fake.png` | 415 |
| Logout | `curl.exe -i -X POST -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" http://localhost:8080/auth/logout`, then `/auth/me` again | 204, then 401 |

## 8. Look at the database

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "\dt"
docker compose exec postgres psql -U jiggly -d jiggly -c "\d users"
docker compose exec postgres psql -U jiggly -d jiggly -c "\d documents"
```
Expected: tables `users`, `documents` and `flyway_schema_history`.

### Users survive a restart

1. Register and log in Alice (step 5).
2. Stop the app (Ctrl+C in its window) and start it again with the same `java -jar` command.
3. Log in again (fresh cookie file, because the old session is gone):
   ```powershell
   curl.exe -s -c alice2.txt http://localhost:8080/auth/csrf
   curl.exe -i -b alice2.txt -c alice2.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice2.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/login
   ```
   Expected: `200` with the same user id as before the restart.
4. Look at the row:
   ```powershell
   docker compose exec postgres psql -U jiggly -d jiggly -c "select id, email, password_hash from users;"
   ```
   Expected: lowercase email, and `password_hash` starting with `$2a$10$` (BCrypt, 60 characters), never the password.

### Files survive a restart

1. Logged in as Alice, upload `secret.txt` (step 6) and copy the `id` from the response.
2. Restart the app, log in again with a fresh cookie file (as above, `alice2.txt`).
3. Download it again:
   ```powershell
   curl.exe -b alice2.txt http://localhost:8080/files/PASTE_ID -o downloaded.txt
   type downloaded.txt
   ```
   Expected: the original text. Bob (or any other user) still gets `404` for this id.
4. Look at the rows:
   ```powershell
   docker compose exec postgres psql -U jiggly -d jiggly -c "select id, user_id, title, path from documents;"
   ```
   Expected: `user_id` is Alice's id, `title` is `secret.txt`, `path` is the random UUID name of the
   encrypted file in `uploads\` (same name on disk, content unreadable).

## 9. Full stack in Docker (port 8081)

Both containers: Postgres and the app. The app waits until Postgres is healthy, runs Flyway, and is
reachable on `http://localhost:8081` (port 8080 inside the container).

```powershell
docker compose up --build -d
docker compose ps          # jiggly-postgres "healthy", jiggly-pocket "Up"
docker compose logs jiggly-pocket | Select-String "Flyway|Schema|Started"
docker volume ls           # das_project_postgres-data and das_project_uploads
```

Then run steps 4–6 against **8081** instead of 8080 (use new cookie files, e.g. `alice-docker.txt`).

### Files survive a container rebuild

1. Upload a file on 8081 and copy its id.
2. Stop and remove the containers, keep the volumes (no `-v`!), start again:
   ```powershell
   docker compose down
   docker compose up -d
   ```
3. Log in again (fresh cookie file) and download the same id: `200` and the original content.

`docker compose down -v` would also delete both volumes: all users, records and files are gone.

### Local run vs Docker: separate upload folders

Local `java -jar` writes encrypted files to `C:\DAS_Project\uploads\`; the Docker app writes to the
`uploads` volume (`/data/uploads` inside the container). Both use the **same** Postgres database.
So a file uploaded in one mode is listed in the database but its encrypted file is not visible to the
other mode: downloading it there gives `404 {"error":"Not found"}` (never a 500).

## Input limits

| Field                 |   Rule |
|---|---|
| email           | valid format, max 254 characters |
| password        | 8–128 characters **and** at most 72 bytes (BCrypt limit; 72 ASCII characters) |
| description           | max 500 characters |
| file name (title)     | max 255 characters |

## Known limitations (current state)

- Sessions are still in memory: after an app restart everyone has to log in again (accounts and files are kept).
- Local runs and Docker runs share the database but not the upload folder (see section 9).
- The app connects as the database owner (`POSTGRES_USER`); a separate low-privilege role would be extra hardening.
