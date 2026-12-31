#!/bin/sh
# The server's firewall: ufw for the host's own ports, and Docker's DOCKER-USER chain (which ufw can't see on its
# own) so that only the app server can reach mail submission on 587. Port 25 stays open to the world: other mail
# servers deliver there. Safe to run again.
set -eu
cd "$(dirname "$0")"
set -a; . ./.env; set +a
ufw allow 22/tcp comment 'ssh' >/dev/null
ufw allow 80/tcp comment 'certificates (Caddy)' >/dev/null
ufw allow 443/tcp comment 'eMeet (Caddy)' >/dev/null
ufw allow 7881/tcp comment 'eMeet media over TCP' >/dev/null
ufw allow 3478/udp comment 'eMeet TURN' >/dev/null
ufw allow 30000:40000/udp comment 'eMeet TURN relays' >/dev/null
ufw allow 50000:60000/udp comment 'eMeet media' >/dev/null
rules=/etc/ufw/after.rules
sed -i '/^# BEGIN golden-cement-comms/,/^# END golden-cement-comms/d' "$rules"
cat >> "$rules" <<RULES
# BEGIN golden-cement-comms
*filter
:DOCKER-USER - [0:0]
-A DOCKER-USER -p tcp -m conntrack --ctorigdstport 587 --ctdir ORIGINAL ! -s ${APP_SERVER_IP} -j DROP
-A DOCKER-USER -j RETURN
COMMIT
# END golden-cement-comms
RULES
ufw --force enable >/dev/null
ufw reload >/dev/null
iptables -S DOCKER-USER
