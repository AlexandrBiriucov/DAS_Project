#!/bin/bash
# Starts the newest version of Jiggly if there is one. Runs every 5 minutes on the server (jiggly-update.timer).
# The server asks GitHub, GitHub has no key to the server. Only versions whose tests were green have images (ci.yml).
#
#   new version? -> backup of the database -> start it -> does it answer? -> if not: back to the version before
#
# JIGGLY_VERSION in .env: "main" = always the newest; the hash of a commit = stay on exactly this version.
# See what it did: journalctl -u jiggly-update
set -euo pipefail

HOME_DIR=/opt/jiggly
STATE=/var/lib/jiggly  
BACKUPS=/var/backups/jiggly
KEEP_BACKUPS=14
IMAGES="${JIGGLY_IMAGES:-ghcr.io/alexandrbiriucov}"
WAIT_SECONDS="${JIGGLY_WAIT_SECONDS:-180}"

setting() { sed -n "s/^$1=//p" "$HOME_DIR/.env" | tail -1; }

compose() {   # compose <version> <arguments>
    local version="$1"; shift
    JIGGLY_VERSION="$version" JIGGLY_IMAGES="$IMAGES" docker compose --project-directory "$HOME_DIR" \
        -f "$HOME_DIR/compose.yaml" -f "$HOME_DIR/compose.server.yaml" "$@"
}

revision_of() { docker image inspect "$1" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}'; }

# answers <version>: does the app answer (it only runs with its database), and does nginx send visitors to https?
# The certificate is not part of it: a problem at Let's Encrypt must not make a good version look broken.
answers() {
    local domain end; domain="$(setting JIGGLY_DOMAIN)"; end=$((SECONDS + WAIT_SECONDS))
    while [ $SECONDS -lt $end ]; do
        if compose "$1" exec -T nginx curl -fs -m 5 -o /dev/null http://jiggly-pocket:8080/auth/csrf 2>/dev/null &&
                [ "$(curl -s -m 5 -o /dev/null -w '%{http_code}' -H "Host: $domain" http://127.0.0.1/)" = 301 ]; then
            return 0
        fi
        sleep 3
    done
    return 1
}

check_certificate() {
    local domain; domain="$(setting JIGGLY_DOMAIN)"
    curl -fs -m 5 -o /dev/null --retry 6 --retry-delay 5 --retry-all-errors --resolve "$domain:443:127.0.0.1" "https://$domain/" ||
        echo "no valid certificate yet, the reason is in: docker logs jiggly-nginx" >&2
}

start() {     # the compose files must belong to the same version as the images
    git -C "$HOME_DIR" checkout -q --detach "$1" &&
        compose "$1" up -d --no-build --remove-orphans --quiet-pull
}

backup() {    # backup <new version> <running version>; bash ignores "set -e" in here, so every step checks itself
    local file; file="$BACKUPS/$(date -u +%Y%m%d-%H%M%S)-before-${1:0:12}.dump"
    install -d -m 700 "$BACKUPS" || return 1
    # shellcheck disable=SC2016   # the variables belong to the database container
    if ! ( umask 077; compose "$2" exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$file.part" ) ||
            [ ! -s "$file.part" ]; then
        rm -f "$file.part"
        return 1
    fi
    mv "$file.part" "$file" || return 1
    echo "backup: $file ($(stat -c %s "$file") bytes)"
    find "$BACKUPS" -name '*.dump' | sort -r | tail -n +$((KEEP_BACKUPS + 1)) | xargs -r rm --
}

remove_old_images() {   # keeps the running version and the one before
    local image
    for image in $(docker image ls --format '{{.Repository}}:{{.Tag}}' | grep "^$IMAGES/jiggly-" || true); do
        case "$image" in *":$1"|*":${2:-none}"|*:main) ;; *) docker image rm "$image" >/dev/null || true ;; esac
    done
    docker image prune -f >/dev/null
}

main() {
    mkdir -p "$STATE"
    exec 9> "$STATE/lock"
    flock -n 9 || { echo "another update is running"; exit 0; }

    local wanted current version name
    wanted="$(setting JIGGLY_VERSION)"; wanted="${wanted:-main}"
    current="$(cat "$STATE/current" 2>/dev/null || true)"

    for name in jiggly-pocket jiggly-nginx; do docker pull -q "$IMAGES/$name:$wanted" >/dev/null; done
    version="$(revision_of "$IMAGES/jiggly-pocket:$wanted")"
    [[ "$version" =~ ^[0-9a-f]{40}$ ]] || { echo "image without a version" >&2; exit 1; }
    if [ "$version" != "$(revision_of "$IMAGES/jiggly-nginx:$wanted")" ]; then
        echo "GitHub is just storing a new version, next time"; exit 0
    fi
    [ "$version" != "$current" ] || exit 0
    if [ "$wanted" = main ] && grep -qx "$version" "$STATE/failed" 2>/dev/null; then
        exit 0    # didn't work last time: wait for the next version instead of trying it every 5 minutes
    fi

    echo "new version $version (now: ${current:-none})"
    git -C "$HOME_DIR" fetch -q origin
    for name in jiggly-pocket jiggly-nginx; do docker pull -q "$IMAGES/$name:$version" >/dev/null; done
    if [ -n "$current" ] && ! backup "$version" "$current"; then
        echo "no backup, so no update" >&2; exit 1
    fi

    if start "$version" && answers "$version"; then
        echo "$version" > "$STATE/current"
        remove_old_images "$version" "$current"
        echo "running: $version"
        check_certificate
        exit 0
    fi

    echo "$version" >> "$STATE/failed"
    echo "version $version does not answer" >&2
    compose "$version" logs --tail 30 jiggly-pocket >&2 || true
    if [ -n "$current" ]; then
        # The database stays as it is: restoring the backup would throw away what users did meanwhile. That is only
        # needed if the old version can't work with a changed table, and then a person must decide (TESTING.md).
        if start "$current" && answers "$current"; then echo "back to $current" >&2; else echo "$current does not answer either!" >&2; fi
    fi
    exit 1
}

main "$@"; exit    # read completely before it runs: "start" may replace this very file
