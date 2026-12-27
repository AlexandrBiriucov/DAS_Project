# The real server

How Jiggly gets onto a server and stays up to date.

```
you merge into main -> GitHub tests, builds, scans and stores the images -> the server looks every 5 minutes
   -> backup of the database -> new version starts -> it answers? -> done, otherwise back to the version before 
```
GitHub has no key to the server. A merge into `main` goes online by itself, so `main` must always be ready for users
(unfinished features stay hidden in `js/features.js`).

## Once: set it up

1. **Rented the server**: DigitalOcean → Create → Droplet: Ubuntu 24.04 LTS, Frankfurt, Basic, 1 CPU / 2 GB, Authentication
   **SSH key** (paste the content of `$HOME\.ssh\jiggly_server.pub`), no IPv6, no extras. It costs money until it is **destroyed**.
2. **Name**: put its IPv4 address into duckdns.org → `jiggly-vault` → "update ip".
3. **Log in** (PowerShell on your PC, asks for the passphrase of the key):
   ```powershell
   ssh -i $HOME\.ssh\jiggly_server root@jiggly-vault.duckdns.org
   ```
4. **On the server** (the email is the one of the first admin):
   ```bash
   curl -fsSLO https://raw.githubusercontent.com/AlexandrBiriucov/DAS_Project/main/server/setup.sh
   bash setup.sh jiggly-vault.duckdns.org YOUR@EMAIL
   ```    
5. **Save the secrets**: `cat /opt/jiggly/.env` → copy everything into the password manager. Without `JIGGLY_ENCRYPTION_KEY`
   nobody can ever open the uploaded files again.
6. Open `https://jiggly-vault.duckdns.org`, log in as admin with `JIGGLY_ADMIN_PASSWORD` from the file, **turn on 2FA at once**,
   then change the password and remove its value from the file.
7. When the certificate is fine: `JIGGLY_HSTS_SECONDS=300` in the file and apply it ("Changed .env" below). A few days later
   `31536000`.

## Every day

| What | On the server |
|---|---|
| What did the last update do? | `journalctl -u jiggly-update -n 50` |
| Update right now | `systemctl start jiggly-update` |
| Is everything running? | `docker ps` |
| Errors of the app | `docker logs --tail 100 jiggly-pocket` |
| Certificate problems | `docker logs jiggly-nginx` |
| Back to an older version | `JIGGLY_VERSION=<hash of the commit>` in `/opt/jiggly/.env`, then `systemctl start jiggly-update`; `main` = newest again |

**Changed .env** (e.g. HSTS): `cd /opt/jiggly && JIGGLY_VERSION=$(cat /var/lib/jiggly/current) docker compose -f compose.yaml -f compose.server.yaml up -d`

An update means about 40 seconds of "502 Bad Gateway", so don't merge into `main` right before a presentation.
Don't run `do-release-upgrade` (Ubuntu offers it at every login): everything was tested on 24.04.

**Memory**: `free -m; docker stats --no-stream`. Look at "available" and at the limit of each container (`compose.server.yaml`).
A container that needs more than its limit is stopped and started again by Docker, the others don't notice it.

## Backups

Before every update the database goes to `/var/backups/jiggly` (the last 14, readable only by root). Restore one, everything
since then is lost:

```bash
docker stop jiggly-pocket
docker exec -i jiggly-postgres pg_restore --clean --if-exists --exit-on-error --single-transaction -U jiggly -d jiggly < /var/backups/jiggly/<file>
docker start jiggly-pocket
```
They are on the same server: if it is gone, they are gone too. Before destroying the server copy what you need, also the
uploads (volume `jiggly_uploads`, encrypted) and `.env`.

An update that doesn't work goes back to the old **version**, the database stays as it is. New columns don't disturb the old
version; if a migration changes or removes something, a person must decide about the restore.

## What setup.sh does

Security updates every night (restart at 4:00 if needed), SSH only with a key and slowed down after many tries, firewall with
only 22, 80 and 443, 2 GB swap (only for the system, not for the containers), Docker with limited logs, new random secrets, the update timer. Running it again is safe.
