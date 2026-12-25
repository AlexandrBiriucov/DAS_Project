#!/bin/sh
# Makes a private key and a self-signed certificate at the first start, and a new pair when the old one has expired.
# They live only in the Docker volume "certs": never in git, never in the image, and everybody has their own.
set -eu

KEY=/certs/jiggly.key
CERT=/certs/jiggly.crt

if [ -s "$KEY" ] && openssl x509 -in "$CERT" -noout -checkend 86400 >/dev/null 2>&1; then
    echo "certificate: using the existing one"
    exit 0
fi

umask 077   # the files are readable only by this user
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -noenc -days 365 \
    -subj "/CN=localhost" -addext "subjectAltName=DNS:localhost,IP:127.0.0.1,IP:::1" \
    -addext "basicConstraints=critical,CA:FALSE" \
    -keyout "$KEY" -out "$CERT" 2>/dev/null
echo "certificate: new self-signed one made, valid for 365 days"
