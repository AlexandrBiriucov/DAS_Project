# How to run and test Jiggly (current state: after Phase 1)

All commands are for **Windows PowerShell**, run from `C:\DAS_Project` unless noted.
Use `curl.exe` (with `.exe`): plain `curl` in PowerShell is a different command.

> After Phase 2 (Spring Security + CSRF) the POST commands below will need a CSRF token.
> Update this file when that happens.

## 0. Requirements

```powershell
java -version      # must say 25
```
No Maven install needed: the project includes `mvnw.cmd`.

## 1. One-time setup: the `.env` file

`.env` holds the encryption key. It is in `.gitignore`, so it is never committed: everyone creates their own.

```powershell
cd C:\DAS_Project
copy .env.example .env
# generate a secure random key (32 bytes, base64):
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
notepad .env       # paste the key after JIGGLY_ENCRYPTION_KEY=  (no spaces, no quotes), save
git status         # .env must NOT appear in the list
```

## 2. Run the automated tests

```powershell
.\mvnw.cmd -pl jiggly-pocket -am test
```
Expected: `Tests run: 31, Failures: 0` (number grows as tests are added).

## 3. Start the app locally

`java -jar` does not read `.env`, so set the key in the terminal first (same key as in `.env`):

```powershell
$env:JIGGLY_ENCRYPTION_KEY = "PASTE_YOUR_KEY_HERE"
.\mvnw.cmd -pl jiggly-pocket -am package -DskipTests
java -jar jiggly-pocket\target\jiggly-pocket-1.0-SNAPSHOT.jar
```
Wait for `Started JigglyPocketApplication`. App runs at `http://localhost:8080`. Keep this window open.

## 4. Manual test: prepare test files

In a **second** PowerShell window, in a scratch folder outside the repo:

```powershell
mkdir C:\jiggly-test; cd C:\jiggly-test
'{"email":"alice@test.com","password":"supersecret123"}' | Set-Content alice.json
'{"email":"bob@test.com","password":"supersecret123"}'   | Set-Content bob.json
"hello, this is a secret" | Set-Content secret.txt
```

## 5. Register, log in, check session

```powershell
curl.exe -i -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/register
curl.exe -i -c alice-cookies.txt -H "Content-Type: application/json" --data-binary "@alice.json" http://localhost:8080/auth/login
curl.exe -i -b alice-cookies.txt http://localhost:8080/auth/me
```
Expected: `201`, then `200` with `Set-Cookie: JSESSIONID=...; HttpOnly; SameSite=Strict`, then `200` with the user id.

## 6. Upload and download

```powershell
curl.exe -i -b alice-cookies.txt -F "file=@secret.txt" http://localhost:8080/files/upload
# copy the "id" from the response:
curl.exe -b alice-cookies.txt http://localhost:8080/files/PASTE_ID -o downloaded.txt
type downloaded.txt
```
Expected: the original text.

## 7. Security checks

| Test | Command | Expected |
|---|---|---|
| Download without login | `curl.exe -i http://localhost:8080/files/PASTE_ID` | 401 |
| Other user tries Alice's file | Register + log in Bob (as in step 5, with `bob.json` / `bob-cookies.txt`), then `curl.exe -i -b bob-cookies.txt http://localhost:8080/files/PASTE_ID` | 404 |
| Wrong password | Change the password in `alice.json`, log in | 401 |
| File encrypted on disk | Open the file in `C:\DAS_Project\uploads\` in Notepad | Gibberish, no "hello" |
| Fake image | `copy secret.txt fake.png`, upload `fake.png` | 415 |
| Logout | `curl.exe -i -X POST -b alice-cookies.txt http://localhost:8080/auth/logout`, then `/auth/me` again | 204, then 401 |

## Known limitations (current state)

- Users and file records are in memory: they disappear when the app stops (encrypted files stay in `uploads\`). Fixed in Phase 3 (Postgres).
- Docker: the container will most likely crash on startup because the app can't create its `uploads` folder. Fixed in Phase 3 (volume at `/data/uploads`).
