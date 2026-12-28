# How to run and test Jiggly (current state: Phase 2FA done in the API; Phase 5 frontend: login (incl. the 2FA code step), register, my files, settings (theme, 2FA on/off with QR code))

All commands are for **Windows PowerShell**, run from `C:\DAS_Project` unless noted.
Use `curl.exe` (with `.exe`): plain `curl` in PowerShell is a different command.

There are two ways to run the app. Both use the same Postgres container and the same database:

| | A. Local (`java -jar`) | B. Full Docker (`docker compose up --build`) |
|---|---|---|
| Postgres | `docker compose up -d postgres` | started by compose |
| App | `java -jar ...` on Windows | `jiggly-pocket` container |
| URL | `http://localhost:8080` | `https://localhost` (through nginx) |
| Encrypted files | `C:\DAS_Project\uploads\` | Docker volume `uploads` (`/data/uploads` in the container) |
| Good for | quick runs while developing | the real setup (non-root user, volumes, only needed variables) |

## 0. Requirements

```powershell
java -version      # must say 25
docker version     # must show a "Server" part: Docker Desktop is running
```
- **Docker Desktop must be running** for both ways of running *and* for the automated tests.
- No Maven install needed: the project includes `mvnw.cmd`.
- Mode B builds inside Docker, so it doesn't even need Java on the machine; mode A and the tests do.

## 1. One-time setup on a new machine: the `.env` file

`.env` holds the secrets. It is in `.gitignore`, so it is never committed: everyone creates their own.
**Keep a copy of this file in a safe place (e.g. a password manager).** Without `JIGGLY_ENCRYPTION_KEY` nobody can ever open
the uploaded files again, not even with the database.

It needs **these 4 values** (the first admin is optional, see below):

| Variable | Value |
|---|---|
| `JIGGLY_ENCRYPTION_KEY` | random 32 bytes, base64 (generate below) |
| `POSTGRES_DB` | `jiggly` (already filled in by the template) |
| `POSTGRES_USER` | `jiggly` (already filled in by the template) |
| `POSTGRES_PASSWORD` | a second random value (generate below) |

```powershell
cd C:\DAS_Project
copy .env.example .env
# run this twice: once for the key, once for the password (32 random bytes, base64)
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
notepad .env       # paste after JIGGLY_ENCRYPTION_KEY= and POSTGRES_PASSWORD=  (no spaces, no quotes), save
git status         # .env must NOT appear in the list
```

Good to know:
- `docker compose` checks all 4 values even when you start only Postgres; a missing one stops it with
  `set ... in .env`.
- The commands in this file use `-U jiggly -d jiggly`. If you chose other `POSTGRES_USER` / `POSTGRES_DB`
  values, use yours (and the app's `JIGGLY_DB_URL` in `compose.yaml` ends in the database name).
- Postgres reads `POSTGRES_PASSWORD` only when its volume is **created** (first start). Changing it in `.env`
  later breaks the login (see Troubleshooting).
- Never lose or change `JIGGLY_ENCRYPTION_KEY` once files are uploaded: files encrypted with the old key
  can't be decrypted any more.

### The first admin (optional)

Two more lines in `.env` (generate the password, at least 16 characters):

```powershell
$b = New-Object byte[] 24; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```
```
JIGGLY_ADMIN_EMAIL=admin@jiggly.local
JIGGLY_ADMIN_PASSWORD=<the generated password>
```
Save the password in a password manager; you can change it after the first login. Then start the app and look at the log:

| Situation | Log |
|---|---|
| no admin yet, both values set | `First admin created. ...` → now remove `JIGGLY_ADMIN_PASSWORD` from `.env` |
| there is an admin already | the values are ignored (a warning if the password is still in `.env`) |
| nothing set | `There is no admin ...`, the app runs normally |
| only one value set, bad email or password shorter than 16 characters | the app **doesn't start**: `Set both ...` / `JIGGLY_ADMIN_PASSWORD must have ...` |
| the email belongs to an existing account | `No admin created: ...`, that account stays a normal user. Use another email |

Check: `docker compose exec postgres psql -U jiggly -d jiggly -c "select email, role from users where role = 'ADMIN';"`

Then log in as admin and turn on 2FA (Settings) right away: until then the admin functions stay closed.

## 2. Run the automated tests

```powershell
.\mvnw.cmd -pl jiggly-pocket -am test
```
Expected: `Tests run: 326, Failures: 0, Errors: 0` and `BUILD SUCCESS` (the number grows as tests are added).
The Spring tests start their own temporary Postgres 17 container (Testcontainers) and remove it at the
end; they never touch the compose database or your uploads. Docker Desktop must be running.

### The same tests on GitHub (CI)

`.github/workflows/ci.yml` makes GitHub build the project and run all tests on every push and pull request, on a
fresh Linux machine (Docker is already there for Testcontainers). Nothing changes in your terminal: see the result at
<https://github.com/AlexandrBiriucov/DAS_Project/actions>, or as a symbol next to the commit.

| Symbol | Meaning | What to do |
|---|---|---|
| yellow circle | running (about 1-2 minutes) | wait |
| green check | build and all tests passed | nothing |
| red cross | build or a test failed | open the run → `build-and-test` → the red step shows the error; the full reports are at the bottom of the run page under **Artifacts** → `test-reports` (kept 7 days) |

The first step, **Check the JavaScript of the pages** (`.github/scripts/check-javascript.mjs`), takes a second: it finds files
that a browser couldn't even start (syntax errors, a name declared twice, an import that doesn't exist). It doesn't click
through the pages, so still open every page after a change. The same on your PC (Docker instead of installing Node.js):

```powershell
docker run --rm -v "${PWD}:/w:ro" -w /w node:24-alpine node --no-warnings --experimental-vm-modules .github/scripts/check-javascript.mjs
```
Expected: `38 files checked, 0 with problems` (the number grows).

No run at all after a push: the file must be in `.github/workflows/`, GitHub ignores workflow files anywhere else.

To see that CI really catches a weakened security rule: on a throwaway branch, disable one check (e.g. CSRF in
`SecurityConfig`), push, and the run must turn red and name the failing test. Delete the branch afterwards, never merge it.

### Library updates (Dependabot)

`.github/dependabot.yml`: every Monday GitHub looks for new versions of the Java libraries, the GitHub Actions and the
Docker images, and opens pull requests. It works only once the file is on `main`.

One-time switches on GitHub: repository → **Settings** → **Advanced Security**: turn on **Dependency graph**,
**Automatic dependency submission** (also finds libraries that come in through Spring, e.g. Tomcat),
**Dependabot alerts** and **Dependabot security updates**.

| Where | What |
|---|---|
| **Pull requests** tab | the updates; look at the CI symbol: green → read what changed, then merge; red → don't merge, the update breaks something |
| **Security** tab → **Dependabot** | known vulnerabilities in our libraries |
| **Insights** → **Dependency graph** → **Dependabot** | last check, errors in the file, button **Check for updates** |

### Code analysis (CodeQL)

`.github/workflows/codeql.yml`: GitHub reads our Java, JavaScript and workflow files and looks for security mistakes
(injection, path traversal, XSS, ...). It runs on pull requests into `main`, on `main` itself and every Monday, not on
pushes to other branches.

- Findings: **Security** tab → **Code scanning**. In a pull request they also show up next to the code.
- A green run means the analysis finished, not that it found nothing: look at the list.
- For each finding: real → fix it (and note it in CLAUDE.md, "Threat model notes"); not real → **Dismiss alert** with a reason.

### Docker image scan (Trivy)

`.github/workflows/dockerimage-scan.yml`: builds our Docker images (app and nginx) and looks for known vulnerabilities in them (Linux
packages, Java libraries, other programs). It runs on pull requests into `main`, on `main` and every Monday. Red means:
a HIGH or CRITICAL vulnerability **that already has a fix**. The tables at the end of the log show what and where.

- Finding in an Ubuntu package: usually just run the job again (**Re-run all jobs**); the build installs the newest updates.
- Finding in `app/BOOT-INF/lib/...`: update that library (or Spring Boot) in the `pom.xml`.

Docker on your PC keeps old build steps. To get the newest updates in your local image:
`docker compose build --pull --no-cache jiggly-pocket`

### Images for the server (D.2)

After every merge into `main`, the job **publish-images** (in `ci.yml`, after `build-and-test`) builds the app and nginx
images, scans them and stores them on GitHub. See them on the repository page on the right under **Packages**. After the very
first run open each package → **Package settings** and check that it is **Public** (otherwise the server can't download it).

Try the server setup on your PC (downloads instead of building; stop the normal one first with `docker compose down`,
never with `-v`):

```powershell
docker compose -f compose.yaml -f compose.server.yaml pull
docker compose -f compose.yaml -f compose.server.yaml up -d
```
Go back to an older version: `JIGGLY_VERSION=<hash of the commit>` in `.env`, then the same `up -d`. Afterwards the normal way
again with `docker compose up --build -d`.

### `main` is protected

Nobody can push to `main` directly. Every change: branch → push → pull request → all checks green → merge
(rules: repository → **Settings** → **Rules** → **Rulesets**). To see it: on a throwaway branch run
`git commit --allow-empty -m "test"` and `git push origin HEAD:main`. Expected: `push declined due to repository rule
violations`. Then `git checkout main` and `git branch -D <branch>`.

If a pull request waits forever for a check ("Expected — Waiting for status to be reported"), a job in
`.github/workflows` was probably renamed: update its name in the ruleset.

## 3A. Start the app locally (mode A, port 8080)

The app reads `.env` from the folder it is started in, so start it from `C:\DAS_Project`.
First start only Postgres (in Docker, reachable on `127.0.0.1:5432` only):

```powershell
docker compose up -d postgres
docker compose ps                 # jiggly-postgres must show "(healthy)"
```

Then build and start the app (keep this window open):

```powershell
.\mvnw.cmd -pl jiggly-pocket -am package -DskipTests
java -jar jiggly-pocket\target\jiggly-pocket-1.0-SNAPSHOT.jar
```
Wait for `Started JigglyPocketApplication`. On an empty database Flyway logs
`Successfully applied 7 migrations`; later starts log `Schema "public" is up to date`.
Stop it with Ctrl+C.

**Working on the frontend:** start the jar like this instead, and Spring reads the pages from the source folder.
Change a file in `static\`, refresh the browser, done (no rebuild):

```powershell
java -jar jiggly-pocket\target\jiggly-pocket-1.0-SNAPSHOT.jar --spring.web.resources.static-locations=file:jiggly-pocket/src/main/resources/static/
```

## 3B. Start the full stack in Docker (mode B, https://localhost)

```powershell
docker compose up --build -d
docker compose ps                 # jiggly-postgres "(healthy)", jiggly-pocket "Up" (8080/tcp, not published), jiggly-nginx 0.0.0.0:80->8080/tcp, 0.0.0.0:443->8443/tcp
docker compose logs jiggly-pocket | Select-String "Flyway|Schema|Started"
docker volume ls                  # das_project_postgres-data, das_project_uploads, das_project_certs
```
The first build downloads Maven dependencies inside Docker and takes a few minutes; later builds are faster.
The app container waits until Postgres is healthy, then Flyway runs, then the app starts.
Rebuild after code changes with the same `docker compose up --build -d`.

**HTTPS** (H.1): nginx is the only way in. The browser warns the first time ("Your connection is not private"), because we
made the certificate ourselves: **Advanced → Continue to localhost**. The connection is encrypted anyway. The certificate
is made at the first start and valid for a year. While the app starts (about 20 seconds) nginx answers `502`.

```powershell
curl.exe -k -i https://localhost/                                     # 200; -k: accept our own certificate
curl.exe https://localhost/                                           # refused: nobody has confirmed the certificate
curl.exe http://localhost:8081/                                       # can't connect: the app isn't reachable directly
curl.exe -i http://localhost/                                         # 301, Location: https://localhost/ (H.2)
docker compose logs nginx | Select-String certificate                 # "new self-signed one made", later "using the existing one"
docker compose exec nginx id                                          # uid=101(nginx): not root
docker compose exec nginx ls -l /certs                                # the private key: -rw------- nginx
```
In the browser (H.2): `http://localhost` leads to `https://localhost`. Log in, F12 → **Application** → Cookies:
`JSESSIONID` and `XSRF-TOKEN` have a tick at **Secure** (the browser never sends them over plain http). In mode A (port 8080)
there is no tick, on purpose: plain http on this computer. The cookie `theme` has none either (only the colors). Old TLS
versions are refused:

```powershell
docker compose exec nginx sh -c "echo | openssl s_client -connect 127.0.0.1:8443 -tls1_1 -cipher ALL:@SECLEVEL=0 2>&1 | grep alert"   # protocol version
docker compose exec nginx sh -c "echo | openssl s_client -connect 127.0.0.1:8443 -tls1_3 2>&1 | grep New"                              # TLSv1.3
```
The visitor's address (H.3): faked addresses don't help against the login limit. In PowerShell, in a scratch folder with
`Get-Xsrf` and `bob.json` from section 4 (put a wrong password into `bob.json`):

```powershell
curl.exe -k -s -c x.txt https://localhost/auth/csrf
1..6 | ForEach-Object { curl.exe -k -s -b x.txt -H "X-XSRF-TOKEN: $(Get-Xsrf x.txt)" -H "Content-Type: application/json" -H "X-Real-IP: 9.9.9.$_" -H "X-Forwarded-For: 9.9.9.$_" --data-binary "@bob.json" https://localhost/auth/login; "" }
```
Expected: 5 times `Invalid credentials`, then `Too many attempts`, although every request claims another address.
Docker Desktop on Windows hides the visitors' addresses: nginx sees Docker's own address for requests from this computer,
so different visitors can still look like one here. On a Linux server nginx should see the real ones (check after deploying).

Too many uploads at once (H.4): one visitor may have 10 `POST` requests running at the same time, the next one gets `429`
`Too many requests at the same time`. To see it (with `alice-docker.txt` logged in, section 4; a file of about 1 MB, e.g. `big.txt`):

```powershell
"some ordinary text " * 50000 | Set-Content big.txt
$t = Get-Xsrf alice-docker.txt
1..15 | ForEach-Object { Start-Process curl.exe -NoNewWindow -ArgumentList "-k -s -b alice-docker.txt -H `"X-XSRF-TOKEN: $t`" -F file=@big.txt --limit-rate 200K -w `" %{http_code}\n`" https://localhost/files/upload" }
```
Expected after a few seconds: 10 times `201`, 5 times `429`.

For big transfers (from 1 MB, and every download of a file) the limit is lower: 3 at once per visitor, 5 for everybody (T27).
The same test with `50000` replaced by `100000` (about 2 MB): 3 times `201`, 12 times `429`.

HSTS (H.4) is **off** locally and must stay off: `docker compose logs nginx | Select-String HSTS` → `HSTS: off`. On the real
server it is switched on in `.env` with `JIGGLY_HSTS_SECONDS` (first `300`, later `31536000`); then
`curl.exe -s -D - -o NUL https://<domain>/` shows `Strict-Transport-Security: max-age=...`.

On the real server `JIGGLY_DOMAIN` is set: nginx gets a real certificate from Let's Encrypt and renews it by itself
(`docker compose logs nginx | Select-String certificate`). On your PC leave it empty: Let's Encrypt can't reach your PC.

A new self-signed certificate: `docker compose rm -sf nginx`, `docker volume rm das_project_certs`, `docker compose up -d`.

Check what the container gets and how it runs (no secrets are printed, only names):
```powershell
docker compose exec jiggly-pocket id                                  # uid=...(spring): not root
docker compose exec jiggly-pocket ls -ld /data/uploads                # drwx------ spring spring
docker compose exec jiggly-pocket sh -c "env | cut -d= -f1 | sort"    # JIGGLY_* and POSTGRES_USER/PASSWORD, no POSTGRES_DB
```

## 4. Manual test: prepare test files and a helper

In a **second** PowerShell window, in a scratch folder outside the repo (skip `mkdir` if it already exists):

```powershell
mkdir C:\jiggly-test; cd C:\jiggly-test
'{"email":"alice@test.com","password":"supersecret123"}' | Set-Content alice.json
'{"email":"bob@test.com","password":"supersecret123"}'   | Set-Content bob.json
"hello, this is a secret" | Set-Content secret.txt

# reads the current CSRF token from a curl cookie file (paste again in every new window)
function Get-Xsrf($jar) { ((Select-String -Path $jar -Pattern "XSRF-TOKEN").Line -split "`t")[-1] }
```

Sections 5–7 use **8080** (mode A). For mode B, replace `http://localhost:8080` with
**`https://localhost`**, add **`-k`** to every `curl.exe`, and use new cookie file names (e.g. `alice-docker.txt`).

### How CSRF works

Every `POST` and `DELETE` (including register and login) needs the CSRF token in the `X-XSRF-TOKEN` header,
matching the `XSRF-TOKEN` cookie. Without it the answer is `403 {"error":"Forbidden"}`.

- Get a token first: `GET /auth/csrf` (sets the cookie and also returns it in the body).
- Always use **both** `-b` (send cookies) and `-c` (save new cookies) with the same file, because
  **login gives a new CSRF token** (and a new session): `Get-Xsrf` then reads the new one.

## 5. Register, log in, check session

```powershell
curl.exe -i -c alice-cookies.txt http://localhost:8080/auth/csrf
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/register
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/login
curl.exe -i -b alice-cookies.txt http://localhost:8080/auth/me
```
Expected:
1. `200`, `{"headerName":"X-XSRF-TOKEN","token":"..."}` and `Set-Cookie: XSRF-TOKEN=...; SameSite=Strict` (no HttpOnly, on purpose).
2. `201` with the new user id. (`409 {"error":"Email already registered"}` if Alice already exists in the
   database, e.g. from an earlier run or the other mode: that's fine, just log in.)
3. `200` with the user id, `Set-Cookie: JSESSIONID=...; HttpOnly; SameSite=Strict` and a new `XSRF-TOKEN`.
4. `200` with the user id.

Every response also has the security headers: `Content-Security-Policy: default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'`,
`X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.

## 6. Upload and download

```powershell
curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -F "file=@secret.txt" -F "description=my notes" http://localhost:8080/files/upload
# copy the "id" from the response (the document id, not the user id):
curl.exe -b alice-cookies.txt http://localhost:8080/files/PASTE_ID -o downloaded.txt
type downloaded.txt
```
Expected: `201`, then the original text.

### List my files (`GET /files`)

```powershell
curl.exe -i -b alice-cookies.txt http://localhost:8080/files
```
Expected: `200` and a JSON array of **only the logged-in user's** files, newest first, for example:
```json
[{"id":"3f2c…","title":"secret.txt","description":"my notes","createdAt":"2026-12-08T10:15:30.123456Z","favourite":false,"folderId":null}]
```
- Exactly six fields per file: `id`, `title`, `description`, `createdAt` (ISO-8601, UTC), `favourite` (star, from RF.2), `folderId` (from FO.3, `null` = in no folder).
- `description` is always present; it is `null` when the file was uploaded without one.
- Never `path` (the stored file name) and never the owner id.
- A user without files gets `[]`. There is no way to ask for someone else's list: the owner comes from the session.

### Delete my file (`DELETE /files/{id}`)

```powershell
curl.exe -i -X DELETE -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" http://localhost:8080/files/PASTE_ID
curl.exe -i -b alice-cookies.txt http://localhost:8080/files/PASTE_ID
curl.exe -i -b alice-cookies.txt http://localhost:8080/files
```
Expected: `204` with no body; then download `404 {"error":"Not found"}`; the file is no longer in the list.
- Deletes the database row **first** (committed), **then** the encrypted file. Once the row is gone the file is
  gone for everyone; if removing the encrypted file fails afterwards, only an unreadable file that nothing
  points to is left (logged with the document id only). If the encrypted file was already missing, the row is
  still deleted (`204`).
- "Not found", "not yours" and an invalid id all give the same `404 {"error":"Not found"}`, like download.
- The encrypted file is gone too: mode A, look in `C:\DAS_Project\uploads\`; mode B, from `C:\DAS_Project` run
  `docker compose exec jiggly-pocket ls /data/uploads`.

### Folders (FO.2–FO.6)

On the page (**My files**):
1. **New folder** → a name → **Create**. The same name again ("photos" for "Photos"): the window stays open and says why.
2. **...** next to a file → **Move to folder**, or tick several files → **Move**. The window can create a new folder too.
3. Click a folder: only its files, and **Add files to this folder** uploads straight into it. **← My files** or the browser's
   Back button leads back. Moving a file to **My files** takes it out again.
4. The star and **...** of a folder: starred folders come first and are listed under **Favourites** (tabs All, Folders, Files);
   rename; **Delete folder** keeps the files, they are in My files afterwards.
5. **Search** looks in all folders and shows where a file is ("in Photos").

The same by hand. Logged in as a normal user, F12 → Console:

```js
const xsrf = document.cookie.match(/XSRF-TOKEN=([^;]+)/)[1];
const create = async (name) => { const r = await fetch('/folders', {method: 'POST', body: JSON.stringify({name}),
  headers: {'X-XSRF-TOKEN': xsrf, 'Content-Type': 'application/json'}}); return [r.status, await r.text()]; };
await create('University')      // 201 and the id
await create('UNIVERSITY')      // 409, the name is taken
await create('a/b')             // 400
console.table(await (await fetch('/folders')).json())
```
Logged in as somebody else, the same `fetch('/folders')` doesn't show these folders.

Move the newest file into the first folder and out again (FO.3; same console, at least one uploaded file):
```js
const token = () => decodeURIComponent(document.cookie.match(/XSRF-TOKEN=([^;]+)/)[1])
const [file] = await (await fetch('/files')).json(), [folder] = await (await fetch('/folders')).json()
const move = async (folderId) => (await fetch(`/files/${file.id}/folder`, {method: 'PUT', body: JSON.stringify({folderId}),
  headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': token()}})).status
await move(folder.id)               // 204
await move(crypto.randomUUID())     // 404: no such folder (the same for somebody else's)
console.table(await (await fetch('/files')).json())   // folderId is filled
(await fetch(`/files/${file.id}/folder`, {method: 'DELETE', headers: {'X-XSRF-TOKEN': token()}})).status   // 204, folderId is null again
```

Rename, star and delete the first folder (FO.4; same console, after the lines above):
```js
const change = async (method, path, body) => (await fetch(`/folders/${folder.id}${path}`, {method,
  body: body && JSON.stringify(body), headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': token()}})).status
await change('PUT', '/name', {name: 'Holidays'})        // 204
await change('PUT', '/favourite', {favourite: true})    // 204
console.table(await (await fetch('/folders')).json())   // new name, favourite is true
await change('DELETE', '')                              // 204, its files are still in /files with folderId null
await change('DELETE', '')                              // 404, already gone
```

### Star a file (`PUT /files/{id}/favourite`)

On the page: click the star of a file in **My files**: it moves to the top, also after a reload, and is listed under
**Favourites**. There every file has the same buttons as in My files: preview, download, star, rename and delete (also
several at once with the checkboxes); a click on the star takes it off the list. The same by hand (F12 → Console):

```js
const token = document.cookie.match(/XSRF-TOKEN=([^;]+)/)[1];
const {id} = (await (await fetch('/files')).json())[0];
(await fetch(`/files/${id}/favourite`, {method: 'PUT', headers: {'X-XSRF-TOKEN': token, 'Content-Type': 'application/json'},
  body: JSON.stringify({favourite: true})})).status                                   // 204
console.table(await (await fetch('/files')).json(), ['title', 'favourite'])           // true for this file
```
The same with `favourite: false` removes it. With the id of somebody else's file → 404, without the token → 403.

### Rename a file (`PUT /files/{id}/name`)

On the page: **...** → **Rename**. Only the name can be typed, the ending is shown behind the field. A name like `a/b` → the
server's text in the window. The same by hand, with `token` and `id` from above; the server keeps the old ending:

```js
(await fetch(`/files/${id}/name`, {method: 'PUT', headers: {'X-XSRF-TOKEN': token, 'Content-Type': 'application/json'},
  body: JSON.stringify({name: 'contract'})})).status                                  // 204
console.table(await (await fetch('/files')).json(), ['title'])                        // contract.txt (if it was a .txt)
```
`name: 'virus.exe'` → `virus.exe.txt`. `name: ''`, `'a/b'` or `'..'` → 400. The menu **Recent** says "File renamed", never a name.

### 2FA: the authenticator app (read this first)

2FA (two-factor authentication) = password **plus** a 6-digit code from a phone app. The code is TOTP (RFC 6238):
app and server share one secret, and both compute `HMAC-SHA1(secret, seconds since 1970 / 30)` → 6 digits.
Nothing is sent to the phone; a new code appears every 30 seconds.

1. Install an app: Google Authenticator, Microsoft Authenticator or Aegis (Android, open source).
2. `POST /auth/2fa/setup` (below, or Postman folder 6) answers with `secret` and `otpauthUrl`.
3. Add it to the app, one of:
   - **Type the key (simplest):** app → **+** → **Enter a setup key** → any account name (e.g. `Jiggly alice`),
     key = the 32-character `secret`, type **Time based**.
   - **QR code, made on your own PC** (needs the Python package `qrcode`, downloaded by pip from PyPI):
     ```powershell
     python -m pip install "qrcode[pil]"
     python -c "import qrcode,sys; qrcode.make(sys.argv[1]).save('totp-qr.png')" "PASTE_THE_otpauthUrl_HERE"
     start totp-qr.png
     ```
     Scan it with the app (**+** → **Scan a QR code**), then `Remove-Item totp-qr.png` (it contains the secret).
   - **Never** paste the secret or the `otpauthUrl` into an online QR-code website: whoever runs it could make
     Alice's codes forever.
4. `POST /auth/2fa/confirm` with the code the app shows **now** turns 2FA on.

Good to know:
- A code is valid for about 90 seconds (the server accepts the previous, current and next 30-second step).
- **Each code works only once** (replay protection): after confirm or a login, wait for the next code.
- `401 Invalid code` with a fresh code: the phone's clock is off (turn on automatic time) or the code ran out
  while typing (use the next one).
- After `disable`, delete the Jiggly entry in the app: the next setup creates a new secret.

### 2FA: turn it on (`POST /auth/2fa/setup`, `POST /auth/2fa/confirm`)

Needs Alice logged in (step 5) and an authenticator app on your phone (Google/Microsoft Authenticator, Aegis).

```powershell
curl.exe -i -X POST -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" http://localhost:8080/auth/2fa/setup
```
Expected: `200 {"otpauthUrl":"otpauth://totp/Jiggly:alice%40test.com?secret=...","secret":"<32 letters/digits>"}`
and `Cache-Control: no-cache, no-store, ...`. In the app choose "enter a setup key", type the `secret`
(type "time-based"). The database now has an encrypted `totp_pending_secret`; 2FA is not on yet.

```powershell
'{"code":"123456"}' | Set-Content code.json
curl.exe -i -X POST -b alice-cookies.txt -c alice-cookies.txt -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" --data-binary "@code.json" http://localhost:8080/auth/2fa/confirm
```
Replace `123456` with the code the app shows right now (it changes every 30 seconds). Expected: `204` with the right code; `400 {"error":"Invalid code"}`
with a wrong one; `400 {"error":"Code must be exactly 6 digits"}` for anything that isn't 6 digits.
Then `curl.exe -s -b alice-cookies.txt http://localhost:8080/auth/me` shows `"twoFactorEnabled":true`, and setup again
gives `409 {"error":"2FA is already enabled"}`.

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select email, totp_enabled, totp_secret, totp_pending_secret from users;"
```
Expected for Alice: `totp_enabled = t`, `totp_secret` is Base64 gibberish (encrypted), never the secret the app shows.

To start over, turn it off with the `disable` endpoint (next section), or by hand in the database:
`docker compose exec postgres psql -U jiggly -d jiggly -c "update users set totp_enabled = false, totp_secret = null, totp_pending_secret = null, totp_last_step = null where email = 'alice@test.com';"`

### 2FA: log in with a code (`POST /auth/login`, then `POST /auth/2fa/verify`)

With 2FA on for Alice (previous section), log in again with a fresh cookie file:

```powershell
curl.exe -s -c alice2fa.txt http://localhost:8080/auth/csrf
curl.exe -i -b alice2fa.txt -c alice2fa.txt -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $(Get-Xsrf alice2fa.txt)" --data-binary "@alice.json" http://localhost:8080/auth/login
curl.exe -i -b alice2fa.txt http://localhost:8080/auth/me
```
Expected: `200 {"twoFactorRequired":true}` (no `id`: not logged in yet), then `/auth/me` gives `401`.
Put the code the app shows **now** into `code.json` and send it within 30 seconds:

```powershell
'{"code":"123456"}' | Set-Content code.json
curl.exe -i -b alice2fa.txt -c alice2fa.txt -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $(Get-Xsrf alice2fa.txt)" --data-binary "@code.json" http://localhost:8080/auth/2fa/verify
curl.exe -i -b alice2fa.txt http://localhost:8080/auth/me
```
Expected: `200 {"id":"..."}` with a new `JSESSIONID` and a new `XSRF-TOKEN` cookie, then `/auth/me` gives `200`.
A wrong code gives `401 {"error":"Invalid code"}` (still logged out); verify without the password step gives
`401 {"error":"Log in first"}`. Users without 2FA log in exactly as before (`200 {"id":"..."}`).

Limits:
- 5 wrong codes per password step: the 5th answers `401 Invalid code`, after that even the right code gives
  `401 {"error":"Log in first"}`; log in with the password again for 5 new tries.
- The pending login expires 5 minutes after the password step (`401 {"error":"Log in first"}`).
- Each code works only once: send the same code again (after logging out and in) → `401 Invalid code`.
  Wait for the app's next code (up to 30 seconds).

### 2FA: turn it off (`POST /auth/2fa/disable`)

Needs the session, the password **and** a new code from the app:

```powershell
'{"password":"supersecret123","code":"123456"}' | Set-Content disable.json
curl.exe -i -b alice2fa.txt -c alice2fa.txt -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $(Get-Xsrf alice2fa.txt)" --data-binary "@disable.json" http://localhost:8080/auth/2fa/disable
```
Expected: `204`; `/auth/me` shows `"twoFactorEnabled":false`; `totp_secret` in the database is empty; the next
login is one step again. Wrong password or code: `401 {"error":"Invalid password or code"}` (doesn't say which).
2FA not on: `409 {"error":"2FA is not enabled"}`.

## 7. Security checks

| Test | Command | Expected |
|---|---|---|
| POST without CSRF token | `curl.exe -i -H "Content-Type: application/json" --data-binary "@bob.json" http://localhost:8080/auth/register` | 403 `{"error":"Forbidden"}` |
| Upload without CSRF token (logged in) | `curl.exe -i -b alice-cookies.txt -F "file=@secret.txt" http://localhost:8080/files/upload` | 403 |
| Download without login | `curl.exe -i http://localhost:8080/files/PASTE_ID` | 401 `{"error":"Not logged in"}`, no redirect |
| Start page without login | `curl.exe -i http://localhost:8080/` | 200, HTML, with the `Content-Security-Policy` header |
| Frontend folder is public, the API isn't | `curl.exe -i http://localhost:8080/js/nothing.js`, then `curl.exe -i http://localhost:8080/files` | 404 (allowed, but no such file), then 401 |
| Unknown URL without login | `curl.exe -i http://localhost:8080/whatever` | 401 (deny by default) |
| Other user tries Alice's file | Register + log in Bob (as in step 5, with `bob.json` / `bob-cookies.txt`), then `curl.exe -i -b bob-cookies.txt http://localhost:8080/files/PASTE_ID` | 404 |
| List without login | `curl.exe -i http://localhost:8080/files` | 401 `{"error":"Not logged in"}` |
| Bob lists files | `curl.exe -i -b bob-cookies.txt http://localhost:8080/files` | 200, only Bob's files (`[]` if he has none), never Alice's |
| Bob deletes Alice's file | `curl.exe -i -X DELETE -b bob-cookies.txt -c bob-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf bob-cookies.txt)" http://localhost:8080/files/PASTE_ID` | 404 `{"error":"Not found"}`; Alice can still download it |
| Delete without CSRF token (logged in) | `curl.exe -i -X DELETE -b alice-cookies.txt http://localhost:8080/files/PASTE_ID` | 403 `{"error":"Forbidden"}`, file not deleted |
| Delete without login | first `curl.exe -s -c anon.txt http://localhost:8080/auth/csrf`, then `curl.exe -i -X DELETE -b anon.txt -H "X-XSRF-TOKEN: $(Get-Xsrf anon.txt)" http://localhost:8080/files/PASTE_ID` | 401 `{"error":"Not logged in"}` |
| Wrong password | Change the password in `alice.json`, log in | 401 `{"error":"Invalid credentials"}` |
| Invalid input | Register with a 7-character password, or upload with a description over 500 characters | 400 JSON |
| Several validation errors at once | Register with `{"email":"short@test.com AND 1=2 --","password":"1234567"}` several times | always 400 `{"error":"Invalid email"}` (fields checked in a fixed order: email, password, description) |
| 2FA endpoints without login | `curl.exe -s -c anon.txt http://localhost:8080/auth/csrf`, then `curl.exe -i -X POST -b anon.txt -H "X-XSRF-TOKEN: $(Get-Xsrf anon.txt)" http://localhost:8080/auth/2fa/setup` | 401 `{"error":"Not logged in"}` |
| 2FA setup without CSRF token (logged in) | `curl.exe -i -X POST -b alice-cookies.txt http://localhost:8080/auth/2fa/setup` | 403, no pending secret created |
| 2FA: protected endpoints after the password step | log in a 2FA user, then `curl.exe -i -b alice2fa.txt http://localhost:8080/files` | 401: the password alone is not a login |
| 2FA: code without password step | fresh cookie file + CSRF token, then `POST /auth/2fa/verify` with a valid code | 401 `{"error":"Log in first"}` |
| 2FA: brute force the code | after the password step, send 6 wrong codes | 5× `401 Invalid code`, then `401 Log in first` (also with the right code) |
| 2FA: replay a code | log in with a code, log out, log in again with the same code | 401 `Invalid code` |
| 2FA: disable with stolen session only | `POST /auth/2fa/disable` with a wrong password | 401 `Invalid password or code`, 2FA stays on |
| Broken JSON | `--data-binary "{ not json"` on register (with token) | 400 `{"error":"Malformed request body"}`, no stack trace |
| NUL byte in email (ZAP T14) | `'{"email":"a\u0000b@test.com","password":"supersecret123"}' \| Set-Content nul.json`, then `curl.exe -i -b alice-cookies.txt -c alice-cookies.txt -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" --data-binary "@nul.json" http://localhost:8080/auth/login` (same for `/auth/register`) | 400 `{"error":"Email must not contain control characters"}`, never 500; app log: one `WARN Client error 400 ...` line, no stack trace, no email |
| Broken multipart upload (ZAP T14) | `curl.exe -i -b alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: multipart/form-data; boundary=xyz" --data-binary "garbage" http://localhost:8080/files/upload` | 400 `{"error":"Bad request"}`, never 500 |
| Error with a strange `Accept` header (ZAP T24) | `curl.exe -i -H "Accept: image/png" http://localhost:8080/auth/activity?page=-1 -b alice-cookies.txt` | 400 `{"error":"Page must not be negative"}`, never an empty answer or a 500 |
| Broken URL parameters (ZAP T25) | `curl.exe -i "http://localhost:8080/auth/activity?=" -b alice-cookies.txt` | 400 `{"error":"Bad request"}`, never a 500 |
| Upload that is not multipart (ZAP T14) | `curl.exe -i -b alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" -H "Content-Type: application/json" --data-binary "{}" http://localhost:8080/files/upload` | 400 `{"error":"Bad request"}` |
| File encrypted on disk (mode A) | Open the newest file in `C:\DAS_Project\uploads\` in Notepad | Gibberish, no "hello" |
| File encrypted on disk (mode B) | `docker compose exec jiggly-pocket sh -c "ls /data/uploads; grep -l hello /data/uploads/* || echo no-plaintext"` | UUID names, then `no-plaintext` |
| 2FA: password only | user with 2FA: log in with the right password, then open `/files.html` in a new tab | sent back to the login page: the password alone is not a login |
| 2FA: wrong code | on **Enter code** type `000000` | red box "Invalid code. Wait for the next code in the app and try again.", the code form stays |
| 2FA: code with letters | type `12ab56` | the browser refuses it (pattern); the server would answer 400 anyway |
| 2FA: same code twice | log in with a code, log out, log in again with the same code (within 30 s) | "Invalid code" (replay protection) |
| 2FA: too many wrong codes | 5 wrong codes, then a 6th (even the right one) | 5× "Invalid code", then back to the password form with "Log in first. Enter your password again." |
| 2FA: wait too long | password step, wait more than 5 minutes, then a right code | back to the password form with "Log in first. ..." |
| Settings: turn on with a wrong code | **Turn on**, then `000000` | "Invalid code", the key stays shown, 2FA stays off |
| Settings: turn off with a wrong password | password `wrongpass1` + a right code | "Invalid password or code" (the same message for a wrong code), 2FA stays on |
| Settings: secret not kept | after **Turn on 2FA** or **Cancel**: F12 → Elements, search for the key | not in the page, the QR canvas is empty (0×0); Application → Storage empty; not in the URL |
| Settings: QR code made locally | F12 → Network, click **Turn on** | only `POST /auth/2fa/setup` to this app; no request to any other site (the QR code is drawn by `js/lib/qrcodegen.js`) |
| Settings without login | log out, open `/settings.html` | sent to the login page |
| Fake image | `copy secret.txt fake.png`, upload `fake.png` | 415 |
| Who am I | `curl.exe -i -b alice-cookies.txt http://localhost:8080/auth/me` | 200 `{"id":"...","email":"alice@...","role":"USER","twoFactorEnabled":false}`: only the logged-in user's own data, never the password hash or the 2FA secret |
| Logout | `curl.exe -i -X POST -b alice-cookies.txt -c alice-cookies.txt -H "X-XSRF-TOKEN: $(Get-Xsrf alice-cookies.txt)" http://localhost:8080/auth/logout`, then `/auth/me` again | 204, then 401 |

### Roles (USER and ADMIN)

| | not logged in | USER | ADMIN |
|---|---|---|---|
| `/files...` (list, upload, download, delete) | 401 | own files | 403 `{"error":"Forbidden"}`: admins have no files |
| `/admin/...` | 401 | 403 | `/admin/stats`, `/admin/users`, `/admin/events` |
| `/auth/me`, 2FA settings, logout | 401 | yes | yes |

In the browser: log in as admin → you land on **Settings**, the menu has no "My files". Then F12 → Console:
`(await fetch('/files')).status` → `403` (the server refuses, not only the menu), `(await fetch('/admin/users')).status`
→ `200` (with 2FA). The same two lines as a normal user → `200` and `403`.

**The admin area needs 2FA** (R.5). Without it every `/admin/...` request gives 403 `Turn on two-factor authentication
first`: log in as admin → Settings → turn on 2FA → try again. If 2FA was turned on in another browser, an older session
gets 403 `Log in again with your two-factor code`. Phone lost: switch 2FA off in the database (command in the 2FA section,
with the admin's email), log in and turn it on again.

Statistics, as admin in the same console: `await (await fetch('/admin/stats')).json()` → for example
`{users: 13, locked: 0, withTwoFactor: 4, files: 611, failedLogins: 2}` (`users` counts all accounts, also the admin;
`failedLogins`: wrong passwords and 2FA codes in the last 24 hours). As a normal user:
`{error: 'Forbidden'}`.

User list, as admin: `await (await fetch('/admin/users')).json()` → 20 accounts per page, sorted by email; the next page
with `?page=1`. Each has only `id, email, role, locked, twoFactorEnabled, createdAt, fileCount` (never a password hash, a 2FA
secret or a file name). `?page=-1`, `?page=abc` and `?page=2147483647` → 400, `?size=1000` is ignored.

Search by a part of the email: `/admin/users?search=ali` (upper/lower case doesn't matter, combine with `&page=1`).
Empty → all accounts, no match → empty list, over 254 characters or control characters (`?search=%00`) → 400. `%`, `_`
and `' or 1=1 --` are ordinary text: they find only emails that really contain them.

Lock an account, as admin (a POST needs the CSRF token). Best seen with two browsers (or a second device): Alice logged
in in one, the admin in the other.

```js
const {id} = (await (await fetch('/admin/users?search=alice@test.com')).json()).users[0];
const token = document.cookie.match(/XSRF-TOKEN=([^;]+)/)[1];
(await fetch(`/admin/users/${id}/lock`, {method: 'POST', headers: {'X-XSRF-TOKEN': token}})).status   // 204
```
`/unlock` works the same way. An admin account → 409, an unknown id → 404, without the header → 403.

Then, as Alice: the next click or reload leads to the login page. Correct password → `Account locked` (403), wrong
password → `Invalid credentials` like for everyone. After `/unlock` she can log in again (the old session stays ended)
and her files are still there.

Security events of all accounts, as admin: log in once with a wrong password in another browser, then menu **Security log**.
Only failed or refused attempts and what admins did: normal logins, logouts and file actions of other people are not shown.
"Unknown account": a failed login with an email that isn't registered. An admin without 2FA sees the text of the server with
a link to Settings. As a normal user `(await fetch('/admin/events')).status` → 403.

The role is read from the database on every request. To see it, stay logged in as Alice, run
`docker compose exec postgres psql -U jiggly -d jiggly -c "update users set role = 'ADMIN' where email = 'alice@test.com';"`
and reload "My files": she lands on Settings, without logging in again. **Change it back** with `role = 'USER'`.

### Frontend files (Phase 5)

The pages are served by the app itself from `jiggly-pocket/src/main/resources/static/`. Open
`http://localhost:8080/` (mode A) or `https://localhost/` (mode B) in the browser.
From another computer in the same network: `https://<this PC's IP>/` in mode B (`ipconfig` shows the IP; the Windows firewall must allow port 443).

#### Using the web UI
1. `https://localhost/` → **Create one** → email + password (8–128 characters, twice) → **Create account**.
   You land on the login page with "Account created".
   Every password field (login, register, turning 2FA off) has a **Show** button: it shows the typed password as text,
   **Hide** turns it back into dots. Sending the form always turns it back into dots first.
2. Log in → **My files** page. A user with 2FA on (turned on in **Settings**, see step 5)
   gets a second form after the password, **Enter code**: type the 6 digits from the authenticator app → **Verify**.
   **Back to password** returns to the first form.
   Then: **My files** page: menu on the left with your email at the bottom (from `GET /auth/me`), upload and security cards on the right.
3. **Add files**: choose or drop one or more PNG/JPG/GIF/PDF/TXT (max 10 MB each), optional description (max 500, one line, the same for all) → **Upload**.
   Every file has its own progress line; a refused file shows the server's reason, the others are still uploaded.
   The list refreshes, newest first, with an icon per file type, title, description and date.
   **Search** filters by name and description; a click on a **file type** tile shows only that type; several can be on, a second click turns one off.
   **Sort** (above the list, right): Newest first (default), Oldest first, Name A–Z, Name Z–A. Sorting happens in the
   browser on the list that is already loaded (no request to the server); names compare like people expect
   (`a2.txt` before `a10.txt`, upper and lower case the same). After a page reload it is "Newest first" again.
4. The **download** icon saves the original file (served as `application/octet-stream` attachment).
   A click on the **name** shows images and text in a window. **...** → **Delete** (or tick several files → **Delete**)
   asks for confirmation, then removes the rows and the encrypted files for good.
   **Planned features** (sharing, trash, storage, delete account) are hidden until their server
   part exists: `js/features.js`. To see their screens with sample data, set the switch to `true` there and refresh (don't
   commit that). `allScreens: true` also shows a page with every screen. An admin lands on the real **Users** page.
5. **Settings** (menu): your email; **Appearance**: six themes, the new colors spread from the clicked card (kept in this browser, cookie `theme`);
   **Sound and motion**: sounds, sound on hover (off at first), volume, animations (cookies `sound`, `hover`, `volume`, `motion`).
   **Sound on / Sound off** in the menu does the same on every page. The first sound comes with the first click (browser rule).
   **Two-factor authentication**:
   - off → **Turn on** → the page shows a **QR code**: scan it with the authenticator app (or, if you can't scan,
     choose "Enter a setup key" in the app and type the key shown below it, 32 characters in blocks of 4, "Time based")
     → type the app's current code → **Turn on 2FA**. The QR code and the key disappear from the page. **Cancel** hides the key; 2FA stays off (the next **Turn on** makes a new key).
   - on → password + a **new** code (not one already used) → **Turn off 2FA**.
   The **Change** link in the Security card of My files opens this page.
6. **Log out** ends the session; opening `/files.html` afterwards sends you back to the login page.

#### Security checks in the UI
| Test | How | Expected |
|---|---|---|
| Wrong password | log in with a wrong password | red box "Invalid credentials" (the server's text) |
| Passwords differ | register with two different passwords | "The two passwords are not the same.", nothing sent |
| Email taken | register the same email again | "Email already registered" |
| Fake image | upload a text file renamed to `fake.png` | "File content does not match its extension" (415) |
| Not allowed type | upload a `.zip` or `.exe` | "File type not allowed: ..." (415) |
| XSS in file name | in F12 → Console on `/files.html`, run `const d=new DataTransfer();d.items.add(new File(['hi'],'<img src=x onerror=alert(1)>.txt'));document.querySelector('#file-input').files=d.files`, type `<script>alert(1)</script>` as description, upload | the name and description are shown **as text**; no alert, no image |
| No CSP errors | F12 → Console on every page | no "Content Security Policy" messages |
| Pages without login | log out, open `/files.html` | redirected to the login page; `/files` and `/auth/me` answer 401 |
| Nothing stored in the browser | F12 → Application → Local/Session Storage | empty; the session cookie is HttpOnly (JS can't read it) |
| Session cookie hidden from JS | F12 → Console: `document.cookie` | only `XSRF-TOKEN` and the display choices (`theme`, `motion`, `sound`, `hover`, `volume`), never `JSESSIONID` |
| HTML in the email (5.8, D.1) | register `"<img src=x onerror=alert(1)>"@x58.com` with curl or Postman | 400 `Invalid email`. An account from before D.1 with such an address is still shown as plain text |
| CSP as second layer (5.8) | F12 → Console on `/files.html`: `const d=document.createElement('div');d.innerHTML='<img src=/x onerror=alert(1)>';document.body.append(d)` (the unsafe way, on purpose) | **no alert**; the Console shows a CSP error "Refused to execute inline event handler": even if HTML slipped in, its code would not run |
| Back after logout (5.8) | log in, open My files, **Log out**, press the browser's **Back** button | the login page again, never the old file list (pages are `no-store`, so the browser reloads them, gets 401, goes to login) |
| Shown password goes back to dots (UX.1) | type a password, click **Show**, then submit (a wrong password is fine) | the field is a password field again (dots, button says **Show**) before anything is sent; on login the field is also emptied |
| Edited display cookies are harmless (UX.5) | F12 → Console: `document.cookie='theme=<b>x; Path=/'; document.cookie='volume=abc; Path=/'`, reload | default colors, normal volume, no error; the value is never shown on the page |
| No sound or motion when off (UX.5) | Settings: turn off **Sounds** and **Animations**, click around, reload | silent, nothing moves, still off after the reload |
| Preview never runs a file (UX.6) | upload a `.txt` with `<script>alert(1)</script>`, click its name | the text is shown, no alert |
| Sample features send nothing (UX.6) | switch `sharing` on in `js/features.js`, F12 → Network, share a file | no request at all |
| Folder names are only text (FO.6) | create a folder called `<img src=x onerror=alert(1)>`, open it, rename it, move a file into it | shown as exactly that text everywhere, no alert |
| Folders of others (FO.6) | open `/files.html#folder/` + the id of somebody else's folder (or any other id) | "This folder doesn't exist any more", back in My files |
| Session ended (UX.6) | log out in a second tab, reload `/files.html` in the first | login page with "Please log in. Your session has ended ..." |
| Sort does not ask the server (UX.1) | F12 → Network on `/files.html`, change **Sort** | no new request; the list is reordered |
| Download is never opened as a page | download the XSS file from the row above, look at F12 → Network → its response headers | `Content-Type: application/octet-stream`, `Content-Disposition: attachment; ...`, `X-Content-Type-Options: nosniff` |

#### Frontend code layout (see CLAUDE.md, Phase 5)
`index.html` (login), `register.html`, `files.html`, `settings.html`; `css/base.css` (themes: all colors), `css/components.css`,
`css/dashboard.css` (frame of the logged-in pages), `css/views.css` (screens, windows, menus), `css/motion.css` (hover, press and appear effects); `js/router.js` (screens after `#`), `js/demo.js` (sample data); `js/api.js` (all server calls, CSRF header), `js/dom.js` (safe element builder, text only),
`js/pages/*.js` (one module per page), `js/components/*.js` (menu, type tiles, file list, QR code, password "Show" button, theme cards, sound and motion settings), `js/sound.js`, `js/motion.js`, `js/prefs.js` (display cookies), `js/file-types.js`, `js/file-sort.js` (sort orders), `js/lib/qrcodegen.js` (QR Code generator, Project Nayuki, MIT, see its header); icons in `img/*.svg`.

Only GET on an explicit list is public (`SecurityConfig.PUBLIC_STATIC_FILES`): `/`, `/index.html`,
`/register.html`, `/files.html`, `/settings.html`, `/css/*.css`, `/js/*.js`, `/js/pages/*.js`, `/js/components/*.js`, `/js/lib/*.js`, `/img/*.svg`.

| Test | Command | Expected |
|---|---|---|
| Page without login, with security headers | `curl.exe -i http://localhost:8080/` | 200, `Content-Security-Policy: default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff` |
| Stylesheet / logo without login | `curl.exe -i http://localhost:8080/css/base.css` and `/img/logo.svg` | 200 |
| Listed path, file missing | `curl.exe -i http://localhost:8080/js/pages/missing.js` | 404, not 401 and never 500 |
| Path not on the list | `curl.exe -i http://localhost:8080/js/deep/x.js` or `/application.yaml` | 401 `{"error":"Not logged in"}` |
| POST to a page | `curl.exe -i -X POST http://localhost:8080/index.html` | 403 (no CSRF token); with a token and no login: 401 |
| API still closed | `curl.exe -i http://localhost:8080/files` | 401 |
| No inline code in `static/` | `.\mvnw.cmd -pl jiggly-pocket -am test "-Dtest=NoInlineCodeTests" "-Dsurefire.failIfNoSpecifiedTests=false"` (no Docker needed) | green; it fails if any page gets inline `<script>`, `on...=`, `style=`, `innerHTML`, `localStorage`, CDN links, ... |
| No CSP errors | open the page, F12 → Console | no "Content Security Policy" errors |

## 8. Look at the database

Works in both modes (Postgres is the same container):

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "\dt"
docker compose exec postgres psql -U jiggly -d jiggly -c "\d users"
docker compose exec postgres psql -U jiggly -d jiggly -c "\d documents"
docker compose exec postgres psql -U jiggly -d jiggly -c "select version, description, success from flyway_schema_history;"
```
Expected: tables `users`, `documents`, `folders` (from V9) and `flyway_schema_history`; Flyway versions 1 to 9, all `t`. From V4 also
`pending_logins`: logins that still wait for the 2FA code, with the number of codes tried (5 at most).

Sessions (from V5, table `spring_session`): log in, stop the app (Ctrl+C), start it again, reload the page → still logged
in. The stored sessions:

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select session_id, principal_name, to_timestamp(last_access_time/1000) as last_access from spring_session where principal_name is not null;"
```
`principal_name` is the user's id. The `session_id` alone doesn't work as a cookie: the real cookie also has a signature.

Too many wrong passwords: on the login page, type a wrong password 5 times → `Invalid credentials`; from the 6th try on
`Too many attempts. Try again in 1 minute`, also with the correct password. Another email, or another device in the
network, can still log in. Changing the password and turning off 2FA count together with the login; wrong 2FA codes are
counted over several logins (10, then waiting). What is stored (only hashes, no email, no IP address):

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select left(key, 12) as key, attempts, blocked_until from login_attempts;"
```
Don't want to wait: `docker compose exec postgres psql -U jiggly -d jiggly -c "delete from login_attempts;"`

Audit log: log in with a wrong password, log in correctly, change something (2FA, password, lock an account), log out, then:

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select e.created_at, u.email as account, e.type, e.browser, e.system, a.email as done_by from audit_events e left join users u on u.id = e.user_id left join users a on a.id = e.actor_id order by e.id desc limit 20;"
```
The emails come from `users`; the log itself holds only ids. An empty account: failed login with an unknown email.
`done_by` is filled only if an admin did it.

Recent activity: the same log, but only the user's own events: menu **Recent**. Upload, open and delete a file, type a wrong
password once at the login: each is a new line, newest first, 20 per page. The tabs show only logins and security, or only
files (never a file name). "By an admin" if an admin did it; it never says which admin. In the console
`(await fetch('/auth/activity?kind=FILES')).json()`; `?page=-1` → 400 "Page must not be negative", after logging out → 401. Log in as somebody else → only their events.

Time limits: 30 minutes without a request, 12 hours in any case. To see the 12 hours without waiting, log in as Alice
and make her login older, then reload the page → login page:

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "update spring_session set creation_time = creation_time - 12*3600*1000 where principal_name = (select id::text from users where email = 'alice@test.com');"
```
For the 30 minutes: the same with `last_access_time = last_access_time - 31*60*1000`.

Where am I logged in: log in as the same user in two browsers (or devices), then in one of them open **Settings** →
"Where you're logged in". **Log out** next to the other one, then reload the other browser → login page. "Log out all
others" ends all of them at once. The server only guesses browser and system; there is no IP address on purpose.

Turning 2FA on or off (Settings) does the same automatically: logged in with two browsers, turn on 2FA in one → the other
one is logged out and needs a code from now on.

Change the password: **Settings** → "Change password". Wrong current password → "Current password is wrong", the same
password again → "The new password must be different", 5 wrong ones → "Too many attempts" (admins need 16 characters).
Other browsers of this user are logged out, the old password doesn't work any more. With 2FA on, the window also asks for a
code; a wrong or already used one → "Current password or code is wrong" (it doesn't say which).

`\d users` also shows the 2FA columns from V2: `totp_secret`, `totp_enabled` (`not null default false`),
`totp_pending_secret`, `totp_last_step`, and the checks `users_totp_enabled_needs_secret`, `users_totp_last_step_not_negative`.
From V3: `role` (`USER` or `ADMIN`, check `users_role_known`) and `locked` (`role` decides who may do what, `locked` accounts can't log in).
Every account must be a normal, unlocked user, except the first admin:

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select email, role, locked from users;"
```

The database refuses any other role (expected: `violates check constraint "users_role_known"`):

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "update users set role = 'SUPERADMIN';"
```

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select email, totp_enabled, totp_secret is null as no_secret from users;"
```
Expected (2FA.1): every user has `totp_enabled = f` and `no_secret = t`: 2FA is off until the user turns it on (from 2FA.2).

```powershell
docker compose exec postgres psql -U jiggly -d jiggly -c "select id, email, password_hash from users;"
docker compose exec postgres psql -U jiggly -d jiggly -c "select id, user_id, title, path from documents;"
```
Expected: lowercase emails; `password_hash` starting with `$2a$10$` (BCrypt, 60 characters), never the password;
each document's `user_id` is its owner's id, `path` is the random UUID name of the encrypted file.

## 9. Data survives restarts and rebuilds

### Mode A: app restart

1. Register/log in Alice, upload `secret.txt` (steps 5–6), copy the document id.
2. Stop the app (Ctrl+C) and start it again with the same `java -jar` command.
3. Download with the **old** cookie file, without logging in again (sessions are stored in the database):
   ```powershell
   curl.exe -b alice-cookies.txt http://localhost:8080/files/PASTE_ID -o downloaded.txt
   type downloaded.txt
   ```
   Expected: the original text.

### Mode B: containers removed and recreated

1. On **https://localhost**, log in Alice and upload `secret.txt`, copy the document id.
2. Remove the containers but **keep the volumes** (no `-v`), then start again:
   ```powershell
   docker compose down
   docker compose up -d
   ```
3. Wait for `Started` (`docker compose logs jiggly-pocket`), log in again with a fresh cookie file
   (as in mode A, step 3, with `-k` and `https://localhost`) and download the same id: `200` and the original content.

`docker compose down -v` (with `-v`) also deletes both volumes: all users, records and encrypted files are gone.

### Local run vs Docker: separate upload folders

Both modes use the **same** database, but mode A writes encrypted files to `C:\DAS_Project\uploads\` and
mode B to the `uploads` volume. A file uploaded in one mode has a database row, but its encrypted file is
not visible to the other mode: downloading it there gives `404 {"error":"Not found"}` (never a 500).
Users work in both modes.

## 10. Stop everything

```powershell
# mode A: Ctrl+C in the app window, then:
docker compose stop postgres
# mode B:
docker compose down        # removes containers, keeps the data (volumes)
```

## 11. Postman

Import `postman/Jiggly.postman_collection.json` (Postman: **Import** → pick the file). `{{base}}` is
`https://localhost` (mode B); change it in the collection's **Variables** tab to `http://localhost:8080` for mode A.
For mode B turn off **Settings → General → SSL certificate verification** (we made the certificate ourselves); turn it on
again afterwards.
A collection script saves the `XSRF-TOKEN` cookie into `{{xsrf}}` after every response, and every POST, PUT and DELETE sends it.
Run the folders top to bottom (Postman has one cookie jar, so one session at a time); each request has a test on the expected status (see the **Test Results** tab).

| Folder | Requests | Expected |
|---|---|---|
| 1. Alice: account | Get CSRF token → Register Alice → Login Alice → Who am I | 200, 201 (or 409), 200, 200 |
| 2. Alice: files | Upload file (pick a file in Body) → Star the file (204) → Rename the file (204) → a refused name (400) → Create a folder (201), the same name again (409), put the file in (204), star and rename the folder (204), List my folders → Download file → **List my files** | 201 (id saved in `{{fileId}}`), 200, 200 with the file in the list, only `id`/`title`/`description`/`createdAt`/`favourite`/`folderId` |
| 3. Security demos | 400, 415, **null byte in email 400**, **broken upload 400**, 403, 404, delete without CSRF 403, logout 204, then 401, 401, 401 | as in each request's name |
| 4. Bob | Get CSRF token → Register Bob → Login Bob → Demo: Bob downloads Alice's file → Demo: Bob lists files -> only his own → **Demo: Bob deletes Alice's file -> 404** → the same with Alice's folder → Bob uploads his own file → **Demo: Bob puts his own file into Alice's folder -> 404** | 200, 201 (or 409), 200, 404, 200 without `{{fileId}}`, 404, 201, 404 |
| 5. Alice: delete her file | Get CSRF token → Login Alice → take the file out of the folder and put it back → **Delete the folder** → the file outlives its folder → Download file (still there after Bob's delete) → **Delete file** → Demo: download after delete -> 404 → List my files (deleted file is gone) | 200, 200, 204, 204, 204, 200, 200, 204, 404, 200 without `{{fileId}}` |
| 6. 2FA (Carol) | see below | as in each request's name |

**Folder 6: 2FA demo.** Its own user Carol (`{{carolEmail}}`), so Alice and Bob keep logging in without a code.
It needs an authenticator app (see "2FA: the authenticator app"). Run it **by hand**, one request at a time:
every request that sends `{{totpCode}}` says "BEFORE SENDING": open the collection's **Variables** tab, put the
code the app shows into `totpCode` (Current value), **Save**, then Send.

1. Get CSRF token → Register Carol (201 or 409) → Login Carol → **2FA setup**: the Test Results show
   `Secret for the app: ...` (also saved in `{{totpSecret}}`); add it to the app.
2. Demo: confirm with wrong code -> 400 → Demo: code with letters -> 400 → **2FA confirm** (code 1) → Who am I
   (`twoFactorEnabled: true`, no secret in the response) → Demo: setup when 2FA is on -> 409.
3. Logout → Get CSRF token → Login Carol (password step: `{"twoFactorRequired":true}`) → Demo: Who am I after
   password only -> 401 → Demo: verify with wrong code -> 401 → **2FA verify** (wait for code 2) → Who am I (200).
4. Logout → Get CSRF token → Login (password step) → **Demo: replayed code -> 401** (leave `totpCode` as it is) →
   Demo: wrong code until the limit (click Send 4 times) → **Demo: right code after 5 wrong codes -> 401**
   (code 3: `{"error":"Log in first"}`).
5. Get CSRF token → Login (password step) → 2FA verify (code 3 still works: it was refused above, not used) →
   Demo: disable with wrong password -> 401 → **2FA disable** (wait for code 4) → Who am I (`twoFactorEnabled: false`).

Then the folder can run again. If a run stopped half-way and "Login Carol" answers `{"twoFactorRequired":true}`,
do step 5 first (or reset Carol with the SQL command in "2FA: turn it on", with `carol@test.com`).

## 12. OWASP ZAP scan through the browser (step 5.8)

An automatic scan of every endpoint was done on 2026-12-27 (D.3, results: CLAUDE.md, T24 to T26). The way below, with the
ZAP window, is good for showing it in a presentation.

ZAP listens as a proxy between the browser and the app. ZAP's own default port is 8080 like the app, so ZAP
uses **8090**: ZAP → Tools → Options → Network → Local Servers/Proxies → Port `8090`.

1. Start the app (mode A, `http://localhost:8080`). Use **test accounts only** (the active scan registers odd
   accounts and uploads files, see Known limitations).
2. ZAP → **Manual Explore** → URL `http://localhost:8080/` → browser Chrome or Firefox → **Launch Browser**.
   This browser already goes through ZAP.
3. In that browser, use every page once: register → log in → upload a file (with a description) → search, click a
   file type tile → download → delete → **Settings**: choose another theme, **Turn on** 2FA (scan, confirm), log out,
   log in with a code, **Turn off** 2FA → log out. ZAP now knows all pages and API calls (Sites tree on the left).
4. Passive results: the **Alerts** tab (filled while browsing, nothing is attacked yet).
5. Active scan: right-click `http://localhost:8080` in the Sites tree → **Attack → Active Scan** → Start.
   It sends attack requests (SQL injection, XSS, path traversal, ...) to every request it saw.
6. Save the report: **Report → Generate Report** (HTML). For every alert: is it real? Write real ones into
   "Threat model notes" in CLAUDE.md (found / fixed / proof), like T14.

Expected: no High or Medium alerts about XSS or injection. Low/informational alerts that are known and accepted:
plain HTTP and cookies without `Secure` (only mode A, for development); `XSRF-TOKEN` cookie without `HttpOnly` (on purpose: JS must read it, it's the CSRF
design).

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| Tests fail with `Could not find a valid Docker environment` | Docker Desktop isn't running. Start it, wait until it says "running", run the tests again. |
| `docker compose ...` says `set JIGGLY_ENCRYPTION_KEY in .env` (or another variable) | `.env` is missing that value, or you're not in `C:\DAS_Project`. See section 1. |
| Mode A: `Connection to localhost:5432 refused` | Postgres isn't running: `docker compose up -d postgres`. |
| `password authentication failed for user "jiggly"` | `POSTGRES_PASSWORD` in `.env` differs from the one the volume was created with. Put the old one back, or (deletes all data!) `docker compose down -v` and start again. |
| `Port 8080 was already in use` / port 80 or 443 busy | Another app (or a second copy of Jiggly) is running. Stop it, or stop the other mode. |
| Mode A: login gives `403 Forbidden` right after using mode B in the same browser | Cookies ignore the port, so both modes share them. Delete the cookies of `localhost` (F12 → Application), or open `http://127.0.0.1:8080`. |
| `502 Bad Gateway` on `https://localhost` | The app is still starting (about 20 seconds) or has stopped: `docker compose logs jiggly-pocket`. |
| Every POST gives `403 Forbidden` | The CSRF header is empty: run `Get-Xsrf alice-cookies.txt`; if it prints nothing, get a token first (`/auth/csrf`) or paste the `Get-Xsrf` function into this window. |
| `Internal server error` only in your own jar, the tests are green | VS Code compiled into `target\classes` with its own compiler. Stop the app and build from zero: `.\mvnw.cmd -pl jiggly-pocket -am clean package -DskipTests` |
| Download gives 404 for your own file | Uploaded in the other mode (separate upload folders, section 9), or wrong id (use the document id from the upload response). |
| psql prints `>>` or does nothing | The command was cut off; copy the whole line, ending with the closing `"`. |

## Input limits

| Field | Rule |
|---|---|
| email | a plain address like `alice@test.com`, max 254 characters (only checked for new accounts) |
| password | 8–128 characters **and** at most 72 bytes (BCrypt limit; 72 ASCII characters) |
| description | max 500 characters |
| file name (title) | max 255 characters |

## Known limitations (current state)

- Sessions are stored in the database: after an app restart everyone stays logged in. Only a new `JIGGLY_ENCRYPTION_KEY` or deleting the volume ends them all.
- Local runs and Docker runs share the database but not the upload folder (section 9).
- The app connects as the database owner (`POSTGRES_USER`); a separate low-privilege role would be extra hardening.
- The database volume is not encrypted (emails, hashes, file names readable on the Docker host; file contents are encrypted).
- The certificate is self-signed (browser warning) until the deployment with a real domain. Mode A (port 8080) is plain HTTP, only for development.
- New accounts need a plain email address like `alice@test.com`: `bob@test.com'`, `bob@localhost` or `"<b>"@x.com` → "Invalid email".
  Nobody checks that the address belongs to the user (no mails are sent). An odd address from an older account can still log in,
  but only through the API: the browser's email field refuses quotes.
- `js/lib/qrcodegen.js` is a copied third-party file: nothing warns automatically about new versions or security
  problems; check the author's page now and then (it only computes squares: no network, no DOM).





































1. Start Postgres and the app (--build rebuilds the code, -d runs in the background)

cd C:\DAS_Project; docker compose up --build -d
2. Go to your test folder (alice.json and secret.txt are already there)

cd C:\jiggly-test
3. Define the helper that reads the CSRF token from a cookie file

function Get-Xsrf($jar) { ((Select-String -Path $jar -Pattern "XSRF-TOKEN").Line -split "`t")[-1] }
4. Get a CSRF token, saved in a.txt → 200

curl.exe -k -i -c a.txt https://localhost/auth/csrf
5. Register Alice → 201, or 409 if she already exists (fine)

curl.exe -k -i -b a.txt -c a.txt -H "X-XSRF-TOKEN: $(Get-Xsrf a.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" https://localhost/auth/register
6. Log in → 200, plus a session cookie and a new CSRF token

curl.exe -k -i -b a.txt -c a.txt -H "X-XSRF-TOKEN: $(Get-Xsrf a.txt)" -H "Content-Type: application/json" --data-binary "@alice.json" https://localhost/auth/login
7. Upload a file → 201 and an id; copy it

curl.exe -k -i -b a.txt -c a.txt -H "X-XSRF-TOKEN: $(Get-Xsrf a.txt)" -F "file=@secret.txt" https://localhost/files/upload
8. Download it (replace PASTE_ID) → hello, this is a secret

curl.exe -k -b a.txt https://localhost/files/PASTE_ID
9. Check the protection

Without the login cookie → 401

curl.exe -k -i https://localhost/files/PASTE_ID
Logged in, but without the CSRF header → 403

curl.exe -k -i -b a.txt -F "file=@secret.txt" https://localhost/files/upload
10. Check that data survives: remove the containers, keep the volumes, start again

cd C:\DAS_Project; docker compose down; docker compose up -d; cd C:\jiggly-test





docker compose exec jiggly-pocket ls -l /data/uploads



docker compose exec jiggly-pocket cat /data/uploads/PASTE_NAME
