# nginx in front of the app: the only container that can be reached from outside.
# The official image, because it gets new nginx versions first. It would start as root, so "USER nginx" below: our
# nginx.conf needs no root rights (ports above 1024, temporary files only in /tmp).
FROM nginx:1.30-alpine

# security updates since the image was built, and openssl to make the certificate
RUN apk upgrade --no-cache && apk add --no-cache openssl \
    && rm /etc/nginx/conf.d/default.conf \
    && mkdir /certs && chown nginx:nginx /certs && chmod 700 /certs
# a new, empty "certs" volume copies owner and mode of /certs, so only "nginx" can read the private key

COPY nginx/nginx.conf /etc/nginx/nginx.conf
# the image runs every script in this folder before nginx starts
COPY --chmod=755 nginx/40-certificate.sh nginx/50-hsts.sh /docker-entrypoint.d/

USER nginx
EXPOSE 8080 8443
