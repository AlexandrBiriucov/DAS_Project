#!/bin/bash
# Prepares an empty Ubuntu server (24.04) for Jiggly. Run once as root; running it again changes nothing that is fine.
#   bash setup.sh jiggly-vault.duckdns.org admin@example.com
# Afterwards the server keeps itself up to date: the system (unattended-upgrades) and Jiggly (server/update.sh).
set -euo pipefail

DOMAIN="${1:?usage: setup.sh <domain> <email of the first admin>}"
ADMIN_EMAIL="${2:?usage: setup.sh <domain> <email of the first admin>}"
REPO="${JIGGLY_REPO:-https://github.com/AlexandrBiriucov/DAS_Project.git}"
HOME_DIR=/opt/jiggly

[ "$(id -u)" = 0 ] || { echo "Run this as root" >&2; exit 1; }
# Without a key nobody could log in any more after step 2
[ -s /root/.ssh/authorized_keys ] || { echo "No SSH key in /root/.ssh/authorized_keys: add yours first" >&2; exit 1; }

echo "== 1. system updates and Docker"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get upgrade -yq
apt-get install -yq docker.io docker-compose-v2 git curl openssl ufw unattended-upgrades openssh-server
# container logs must not fill the disk
if [ ! -e /etc/docker/daemon.json ]; then
    mkdir -p /etc/docker
    echo '{"log-driver": "json-file", "log-opts": {"max-size": "10m", "max-file": "3"}}' > /etc/docker/daemon.json
    systemctl restart docker
fi
# security updates every night, with a restart at 4 o'clock if one needs it
cat > /etc/apt/apt.conf.d/52jiggly <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "04:00";
EOF

echo "== 2. SSH only with a key"
cat > /etc/ssh/sshd_config.d/00-jiggly.conf <<'EOF'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin prohibit-password
EOF
mkdir -p /run/sshd    # missing as long as nobody has ever connected; the check below needs it
sshd -t               # a mistake in the settings must not lock us out
systemctl reload ssh 2>/dev/null || systemctl restart ssh

echo "== 3. firewall: only SSH (slowed down after many tries), http and https"
ufw --force reset >/dev/null
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw limit 22/tcp >/dev/null
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null

echo "== 4. swap, so that a short peak doesn't kill the app"
if [ -z "$(swapon --show)" ] && [ ! -e /swapfile ]; then
    if fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile; then
        echo '/swapfile none swap sw 0 0' >> /etc/fstab
    else
        rm -f /swapfile
        echo "no swap possible here, going on without"
    fi
fi

echo "== 5. Jiggly"
[ -d "$HOME_DIR/.git" ] || git clone -q "$REPO" "$HOME_DIR"
if [ ! -e "$HOME_DIR/.env" ]; then
    # new secrets, only for this server
    (
        umask 077
        cat > "$HOME_DIR/.env" <<EOF
JIGGLY_ENCRYPTION_KEY=$(openssl rand -base64 32)
POSTGRES_DB=jiggly
POSTGRES_USER=jiggly
POSTGRES_PASSWORD=$(openssl rand -hex 32)
JIGGLY_ADMIN_EMAIL=$ADMIN_EMAIL
JIGGLY_ADMIN_PASSWORD=$(openssl rand -base64 24)
JIGGLY_DOMAIN=$DOMAIN
JIGGLY_ACME_URL=
JIGGLY_HSTS_SECONDS=
JIGGLY_VERSION=main
EOF
    )
    echo "new secrets in $HOME_DIR/.env: SAVE A COPY in your password manager"
fi

cat > /etc/systemd/system/jiggly-update.service <<EOF
[Unit]
Description=Get and start the newest version of Jiggly
After=docker.service network-online.target
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=$HOME_DIR/server/update.sh
EOF
cat > /etc/systemd/system/jiggly-update.timer <<'EOF'
[Unit]
Description=Look for a new version of Jiggly every 5 minutes

[Timer]
OnBootSec=2min
OnUnitInactiveSec=5min

[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload

echo "== 6. first start"
"$HOME_DIR/server/update.sh"
systemctl enable -q --now jiggly-update.timer
echo "done: https://$DOMAIN"
