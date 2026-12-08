#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ "$(id -u)" -ne 0 ]]; then
    printf 'Run this script as root.\n' >&2
    exit 1
fi

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ENV_FILE="$ROOT/infra/3in1/.env"
TEMPLATE="$ROOT/infra/3in1/nginx-site.conf.template"
AVAILABLE=/etc/nginx/sites-available/golden-cement-3in1
ENABLED=/etc/nginx/sites-enabled/golden-cement-3in1
WEBROOT=/var/www/letsencrypt
HOOK=/etc/letsencrypt/renewal-hooks/deploy/golden-cement-3in1-nginx
EMAIL="${CERTBOT_EMAIL:-shadrackacquah793@gmail.com}"

[[ -r "$ENV_FILE" ]] || { printf 'Missing private environment file: %s\n' "$ENV_FILE" >&2; exit 1; }
[[ -r "$TEMPLATE" ]] || { printf 'Missing Nginx template: %s\n' "$TEMPLATE" >&2; exit 1; }

# The deployment package writes this file with generated, shell-safe values.
. "$ENV_FILE"

for name in PORTAL_HOST ID_HOST MAIL_HOST PORTAL_URL HR_PORT ID_PORT MAIL_UI_PORT FINANCE_PORT; do
    [[ -n "${!name:-}" ]] || { printf 'Missing %s in deployment environment.\n' "$name" >&2; exit 1; }
done

if [[ -e "$AVAILABLE" ]] && ! grep -q 'Dedicated HTTPS front door for the isolated Golden Cement 3-in-1 test stack' "$AVAILABLE"; then
    printf 'Refusing to overwrite an unrelated Nginx site: %s\n' "$AVAILABLE" >&2
    exit 1
fi
if [[ -e "$ENABLED" || -L "$ENABLED" ]]; then
    [[ -L "$ENABLED" && "$(readlink -f "$ENABLED")" == "$AVAILABLE" ]] || {
        printf 'Refusing to replace an unrelated Nginx site link: %s\n' "$ENABLED" >&2
        exit 1
    }
fi
if [[ -e "$HOOK" ]] && ! grep -q 'Golden Cement 3-in-1' "$HOOK"; then
    printf 'Refusing to overwrite an unrelated Certbot renewal hook: %s\n' "$HOOK" >&2
    exit 1
fi

install -d -m 0755 "$WEBROOT/.well-known/acme-challenge"

if [[ ! -L "$ENABLED" ]]; then
    BOOTSTRAP="$(mktemp /etc/nginx/sites-available/golden-cement-3in1.bootstrap.XXXXXX)"
    cat >"$BOOTSTRAP" <<EOF
# Dedicated HTTPS front door for the isolated Golden Cement 3-in-1 test stack.
server {
    listen 80;
    listen [::]:80;
    server_name $PORTAL_HOST $ID_HOST $MAIL_HOST;
    location ^~ /.well-known/acme-challenge/ { root $WEBROOT; }
    location / { return 404; }
}
EOF
    install -m 0644 "$BOOTSTRAP" "$AVAILABLE"
    rm -f "$BOOTSTRAP"
    ln -s "$AVAILABLE" "$ENABLED"
    nginx -t
    systemctl reload nginx
fi

certbot certonly \
    --webroot --webroot-path "$WEBROOT" \
    --cert-name "$PORTAL_HOST" \
    --domains "$PORTAL_HOST,$ID_HOST,$MAIL_HOST" \
    --email "$EMAIL" --agree-tos --non-interactive --expand

[[ -r "/etc/letsencrypt/live/$PORTAL_HOST/fullchain.pem" ]] || {
    printf 'TLS certificate was not created for %s.\n' "$PORTAL_HOST" >&2
    exit 1
}

RENDERED="$(mktemp /etc/nginx/sites-available/golden-cement-3in1.final.XXXXXX)"
BACKUP="$(mktemp /etc/nginx/sites-available/golden-cement-3in1.backup.XXXXXX)"
trap 'rm -f "$RENDERED" "$BACKUP"' EXIT

sed \
    -e "s|__PORTAL_HOST__|$PORTAL_HOST|g" \
    -e "s|__ID_HOST__|$ID_HOST|g" \
    -e "s|__MAIL_HOST__|$MAIL_HOST|g" \
    -e "s|__HR_PORT__|$HR_PORT|g" \
    -e "s|__ID_PORT__|$ID_PORT|g" \
    -e "s|__MAIL_PORT__|$MAIL_UI_PORT|g" \
    -e "s|__FINANCE_PORT__|$FINANCE_PORT|g" \
    "$TEMPLATE" >"$RENDERED"

cp -p "$AVAILABLE" "$BACKUP"
install -m 0644 "$RENDERED" "$AVAILABLE"
if ! nginx -t; then
    cp -p "$BACKUP" "$AVAILABLE"
    nginx -t
    systemctl reload nginx
    exit 1
fi

systemctl reload nginx

install -d -m 0755 "$(dirname "$HOOK")"
printf '#!/bin/sh\n# Golden Cement 3-in-1 certificate renewal.\nsystemctl reload nginx\n' >"$HOOK"
chmod 0755 "$HOOK"

printf 'Nginx and TLS configured for %s, %s, and %s.\n' "$PORTAL_HOST" "$ID_HOST" "$MAIL_HOST"
