#!/bin/sh
# Which certificate nginx uses, decided at every start:
#   JIGGLY_DOMAIN empty (your computer): a self-signed one for localhost, made here.
#   JIGGLY_DOMAIN set (the real server): nginx itself gets a real one from Let's Encrypt and renews it in time.
# Keys and certificates live only in the Docker volume "certs": never in git, never in the image.
set -eu

HTTP=/tmp/certificate-http.conf        # included in nginx.conf outside the servers
SERVER=/tmp/certificate-server.conf    # included in the https server
DOMAIN="${JIGGLY_DOMAIN:-}"
ACME_URL="${JIGGLY_ACME_URL:-https://acme-v02.api.letsencrypt.org/directory}"

umask 077   # everything made here is readable only by this user

if [ -n "$DOMAIN" ]; then
    # both values end up in the configuration: only what can be a name or an address, nothing else
    case "$DOMAIN" in *[!a-z0-9.-]*|.*|-*|*..*) echo "certificate: JIGGLY_DOMAIN is not a domain name" >&2; exit 1 ;; esac
    case "$ACME_URL" in https://*[!A-Za-z0-9./:_-]*|"") echo "certificate: JIGGLY_ACME_URL is not an address" >&2; exit 1 ;; https://*) ;; *) echo "certificate: JIGGLY_ACME_URL must start with https://" >&2; exit 1 ;; esac
    mkdir -p /certs/acme
    cat > "$HTTP" <<EOF
acme_issuer letsencrypt {
    uri $ACME_URL;
    state_path /certs/acme;
    accept_terms_of_service;
}
# Requests with another name (scanners that only try IP addresses) get no answer at all.
server {
    listen 8080 default_server;
    return 444;
}
server {
    listen 8443 ssl default_server;
    ssl_reject_handshake on;
}
EOF
    cat > "$SERVER" <<EOF
server_name $DOMAIN;
acme_certificate letsencrypt;
ssl_certificate \$acme_certificate;
ssl_certificate_key \$acme_certificate_key;
ssl_certificate_cache max=2;
EOF
    echo "server_name $DOMAIN;" > /tmp/name.conf
    echo "certificate: real one for $DOMAIN, nginx gets and renews it"
    exit 0
fi

KEY=/certs/jiggly.key
CERT=/certs/jiggly.crt
: > "$HTTP"
echo "server_name _;" > /tmp/name.conf
cat > "$SERVER" <<EOF
server_name _;
ssl_certificate $CERT;
ssl_certificate_key $KEY;
EOF

if [ -s "$KEY" ] && openssl x509 -in "$CERT" -noout -checkend 86400 >/dev/null 2>&1; then
    echo "certificate: using the existing self-signed one"
    exit 0
fi
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -noenc -days 365 \
    -subj "/CN=localhost" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1,IP:::1" \
    -addext "basicConstraints=critical,CA:FALSE" \
    -keyout "$KEY" -out "$CERT" 2>/dev/null
echo "certificate: new self-signed one made, valid for 365 days"
