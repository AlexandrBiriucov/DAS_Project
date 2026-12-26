#!/bin/sh
# HSTS: tells the browser "for this site only ever use HTTPS, for this many seconds". Off unless JIGGLY_HSTS_SECONDS is
# set: only for the real server. On localhost it could also block the local app on http://localhost:8080.
set -eu

case "${JIGGLY_HSTS_SECONDS:-}" in
    "")
        : > /tmp/hsts.conf
        echo "HSTS: off" ;;
    *[!0-9]*)
        echo "HSTS: JIGGLY_HSTS_SECONDS must be a whole number of seconds" >&2
        exit 1 ;;
    *)
        echo "add_header Strict-Transport-Security \"max-age=${JIGGLY_HSTS_SECONDS}\" always;" > /tmp/hsts.conf
        echo "HSTS: on for ${JIGGLY_HSTS_SECONDS} seconds" ;;
esac
