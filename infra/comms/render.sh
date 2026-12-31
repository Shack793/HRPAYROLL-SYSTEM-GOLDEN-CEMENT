#!/bin/sh
# Writes Caddyfile, livekit.yaml and mail-config/ingress.json from .env, generating any secret that is still empty.
# Safe to run again: existing secrets are kept. Never prints a secret.
set -eu
cd "$(dirname "$0")"
[ -f .env ] || { echo "copy .env.example to .env first" >&2; exit 1; }
chmod 600 .env
gen() { head -c 64 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "$1"; }
fill() { grep -q "^$1=." .env || { sed -i "/^$1=/d" .env; echo "$1=$2" >> .env; }; }
fill LIVEKIT_API_KEY "API$(gen 12)"
fill LIVEKIT_API_SECRET "$(gen 48)"
fill WEBMAIL_INGRESS_TOKEN "$(gen 48)"
fill WEBMAIL_SMTP_PASSWORD "$(gen 32)"
set -a; . ./.env; set +a

cat > Caddyfile <<CADDY
{
	# Let's Encrypt only, so the mail server always finds the certificate at the same path.
	acme_ca https://acme-v02.api.letsencrypt.org/directory
}

${MEET_HOSTNAME} {
	reverse_proxy 127.0.0.1:7880
}

# Only here so Caddy keeps a certificate for the mail server; there is no mail website.
${MAIL_HOSTNAME} {
	respond "Golden Cement mail server" 200
}
CADDY

umask 077
cat > livekit.yaml <<LK
port: 7880
bind_addresses:
  - 127.0.0.1
rtc:
  tcp_port: 7881
  port_range_start: 50000
  port_range_end: 60000
  use_external_ip: true
turn:
  enabled: true
  domain: ${MEET_HOSTNAME}
  udp_port: 3478
keys:
  ${LIVEKIT_API_KEY}: ${LIVEKIT_API_SECRET}
room:
  empty_timeout: 300
  departure_timeout: 20
webhook:
  api_key: ${LIVEKIT_API_KEY}
  urls:
    - ${APP_URL}/api/v1/public/meet/livekit
logging:
  level: info
LK
chmod 644 livekit.yaml   # read by the container's user; the folder itself is root-only

mkdir -p mail-config
cat > mail-config/ingress.json <<JSON
{
  "url": "${APP_URL}/api/v1/public/mail/receive",
  "token": "${WEBMAIL_INGRESS_TOKEN}"
}
JSON
# The mail server's settings: Codex's template with the domain filled in. The certificate settings are in
# compose.yml (Caddy's certificate), so the template's own SSL_TYPE is dropped.
sed -e "s/example\.com/${MAIL_DOMAIN}/g" -e '/^SSL_TYPE=/d' ../mail/mailserver.env.example > mailserver.env
cp ../mail/deliver.py ../mail/user-patches.sh mail-config/
chmod 755 mail-config   # the bridge runs as vmail and must reach its files
chmod 755 mail-config/deliver.py mail-config/user-patches.sh
# The bridge runs as the mail server's vmail user (5000), the only one that may read the ingress secret.
chown 5000:5000 mail-config/ingress.json
chmod 600 mail-config/ingress.json
echo "rendered Caddyfile, livekit.yaml, mailserver.env and mail-config/"
