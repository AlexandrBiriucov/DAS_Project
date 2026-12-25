# nginx in front of the app: the only container that can be reached from outside.
# "unprivileged": nginx runs as the user "nginx" (uid 101), never as root.
FROM nginxinc/nginx-unprivileged:1.30-alpine

USER root
# security updates since the image was built, and openssl to make the certificate
RUN apk upgrade --no-cache && apk add --no-cache openssl \
    && rm /etc/nginx/conf.d/default.conf \
    && mkdir /certs && chown nginx:nginx /certs && chmod 700 /certs
# a new, empty "certs" volume copies owner and mode of /certs, so only "nginx" can read the private key

COPY nginx/nginx.conf /etc/nginx/nginx.conf
# the image runs every script in this folder before nginx starts
COPY --chmod=755 nginx/40-certificate.sh /docker-entrypoint.d/

USER nginx
EXPOSE 8080 8443
