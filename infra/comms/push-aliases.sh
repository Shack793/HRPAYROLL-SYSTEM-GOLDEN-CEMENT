#!/bin/sh
# Runs on gc3 from gnsw's crontab every five minutes: sends the staff mailbox addresses to the comms server, which
# accepts outside mail only for those. The key can do nothing else there (see receive-aliases.sh).
#   */5 * * * * /home/gnsw/push-aliases.sh >> /home/gnsw/push-aliases.log 2>&1
set -eu
docker exec golden-cement-3in1-postgres-1 sh -c 'psql -U "$POSTGRES_USER" -d finance -At -c "SELECT email FROM mail.mailboxes"' \
  | ssh -T -i "$HOME/.ssh/comms_aliases" -o BatchMode=yes -o ConnectTimeout=20 smartprosys@192.145.37.143 \
  | sed "s/^/$(date -u +%FT%TZ) /"
