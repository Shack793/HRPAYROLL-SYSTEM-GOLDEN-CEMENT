#!/bin/bash
set -eu
# WEBMAIL_DOMAIN comes from compose configuration, never a mail header.
if [[ ! "${WEBMAIL_DOMAIN:-}" =~ ^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}$ ]]; then
  echo 'Set WEBMAIL_DOMAIN to the company domain.' >&2
  exit 1
fi
# Arguments are passed directly to Python by Postfix; no shell evaluates mail addresses.
postconf -M 'webmail/unix=webmail unix - n n - 5 pipe flags=Rq user=vmail argv=/usr/bin/python3 /tmp/docker-mailserver/deliver.py ${original_recipient}'
postconf 'webmail_destination_recipient_limit = 1'
current_maps="$(postconf -h transport_maps)"
route="inline:{ { webmail-service@${WEBMAIL_DOMAIN} = webmail: } }"
if [[ "$current_maps" != *"webmail-service@${WEBMAIL_DOMAIN} = webmail:"* ]]; then
  if [[ -n "$current_maps" ]]; then route="${route}, ${current_maps}"; fi
  postconf "transport_maps = ${route}"
fi
