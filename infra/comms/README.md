# Communications server (eMeet video and staff mail)

One VPS runs three containers from `compose.yml`, deployed to `/opt/golden-cement-comms/comms` (owned by root; the admin user can read `.env` and run Docker):

| Service | What it does | Public ports |
|---|---|---|
| caddy | HTTPS for eMeet and the certificate for mail, both renewed automatically | 80, 443 |
| livekit | eMeet's video server; reports joins and leaves to finance-api | 7881/tcp, 3478/udp, 30000-40000/udp, 50000-60000/udp |
| mailserver | Docker Mailserver (Postfix, Dovecot, Rspamd, ClamAV) built from `../mail` | 25 (everyone), 587 (the app server only) |

Until the company has a domain, the names use sslip.io (`meet.<ip>.sslip.io`, `mail.<ip>.sslip.io`, mail domain
`<ip>.sslip.io`, with the IP's dots as dashes). Staff mail between colleagues works inside the app; external sending
stays off (`WEBMAIL_DELIVERY_ENABLED=false`) because there are no SPF, DKIM or DMARC records for that name.

## Access

SSH takes keys only, as the admin user `smartprosys` (in the `sudo` and `docker` groups; sudo asks for its password).
Root can't sign in over SSH (`PermitRootLogin no` in `/etc/ssh/sshd_config.d/00-golden-cement.conf`); the provider's
console (VNC in the Contabo panel) still takes the root password. fail2ban bans an address after 5 failed sign-ins.

## Install or update

```sh
rsync -a --exclude .env --exclude mail-config --exclude data infra/comms infra/mail smartprosys@SERVER:upload/
ssh smartprosys@SERVER
sudo rsync -a --chown=root:root ~/upload/ /opt/golden-cement-comms/
cd /opt/golden-cement-comms/comms
sudo cp --update=none .env.example .env # first time only; edit the names and the app server's IP
sudo sh render.sh                       # Caddyfile, livekit.yaml, mailserver.env, mail-config/; generates secrets once
sudo sh firewall.sh                     # ufw, plus Docker's DOCKER-USER chain so only the app server reaches 587
# the admin user (and so the alias key below) reads .env through its group
sudo chgrp smartprosys /opt/golden-cement-comms .env && sudo chmod 750 /opt/golden-cement-comms && sudo chmod 640 .env
docker compose up -d caddy livekit
docker compose build mailserver
# first time: the app's mail account (the password is read twice from stdin, never from the command line)
set -a; . ./.env; set +a
printf '%s\n%s\n' "$WEBMAIL_SMTP_PASSWORD" "$WEBMAIL_SMTP_PASSWORD" | docker compose run --rm -T mailserver setup email add "webmail-service@$MAIL_DOMAIN"
docker compose up -d mailserver
```

The app server needs the values from `.env`: `WEBMAIL_DOMAIN`, `WEBMAIL_INGRESS_TOKEN` and the four
`MEET_LIVEKIT_*` settings (`wss://` and `https://` on the meet name, the key and the secret). On gc3 they are in
`/home/gnsw/comms.env`, added to infra/3in1/.env, and nginx sends `/api/v1/public/meet/livekit` and
`/api/v1/public/mail/receive` to finance-api only when they come from this server.

Incoming mail is accepted only for addresses that exist as aliases of `webmail-service@<domain>`. gc3 sends its
list of staff mailboxes here every five minutes (`push-aliases.sh` on gc3, `receive-aliases.sh` here, through a key
that can do nothing else), so new mailboxes start receiving within five minutes. The key is gnsw's
`~/.ssh/comms_aliases` on gc3; here it sits in `/home/smartprosys/.ssh/authorized_keys` as
`from="169.58.166.26",command="/opt/golden-cement-comms/comms/receive-aliases.sh",restrict ssh-ed25519 … gc3-comms-aliases`.

## When the domain arrives

1. Contabo panel: set the IP's reverse DNS (PTR) to `mail.<domain>`.
2. DNS: `mail` A record to the server's IP; `@` MX `10 mail.<domain>.`; `@` TXT `v=spf1 mx -all` (merge with any
   existing SPF); `_dmarc` TXT `v=DMARC1; p=none; rua=mailto:postmaster@<domain>`; the DKIM TXT record from step 4.
   If the domain already has mail elsewhere (for example Microsoft 365), use a subdomain for staff mail instead of
   moving the MX.
3. `.env`: set `MAIL_HOSTNAME`, `MAIL_DOMAIN` (and `MEET_HOSTNAME` if eMeet moves too), then `sudo sh render.sh`,
   `docker compose up -d caddy`, and create `webmail-service@<domain>` as above.
4. `docker compose exec mailserver setup config dkim domain <domain>` and publish the record it prints.
5. gc3: new `WEBMAIL_DOMAIN`; then point `MAIL_HOST/MAIL_PORT/MAIL_USERNAME/MAIL_PASSWORD` at this server
   (`587`, STARTTLS) and set `WEBMAIL_DELIVERY_ENABLED=true`. Staff addresses follow the new domain automatically.
6. Send to an outside address and check SPF, DKIM and DMARC pass in the received headers.

Back up `data/` (mail state) and `.env` with the database.
