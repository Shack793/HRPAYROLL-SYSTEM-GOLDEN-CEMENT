#!/bin/sh
# Runs on the comms server as the forced command of gc3's alias key: reads the app's staff mailbox addresses from
# stdin and makes the mail server's aliases (address -> webmail-service@MAIL_DOMAIN) match them, so mail from outside
# is accepted for exactly those addresses. Lines that aren't an address on MAIL_DOMAIN are ignored. An empty list
# changes nothing, so a failed database read on gc3 can't remove everyone's address.
set -eu
cd "$(dirname "$0")"
set -a; . ./.env; set +a
box=golden-cement-comms-mailserver-1
target="webmail-service@${MAIL_DOMAIN}"
domain_re=$(printf '%s' "$MAIL_DOMAIN" | sed 's/[.]/\\./g')
want=$(head -n 5000 | tr 'A-Z' 'a-z' | tr -d '\r' | grep -E "^[a-z0-9][a-z0-9._+-]{0,63}@${domain_re}\$" | sort -u || true)
[ -n "$want" ] || { echo "no addresses received; nothing changed"; exit 0; }
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
printf '%s\n' "$want" > "$tmp/want"
docker exec "$box" setup alias list 2>/dev/null | sed -n "s/^\* \([^ ]*\) ${target}\$/\1/p" | sort -u > "$tmp/have"
added=0; removed=0
for a in $(comm -23 "$tmp/want" "$tmp/have"); do
  docker exec "$box" setup alias add "$a" "$target" >/dev/null && added=$((added + 1))
done
for a in $(comm -13 "$tmp/want" "$tmp/have"); do
  case "$a" in postmaster@*|abuse@*) continue;; esac
  docker exec "$box" setup alias del "$a" "$target" >/dev/null && removed=$((removed + 1))
done
echo "aliases: $(printf '%s\n' "$want" | wc -l | tr -d ' ') wanted, $added added, $removed removed"
