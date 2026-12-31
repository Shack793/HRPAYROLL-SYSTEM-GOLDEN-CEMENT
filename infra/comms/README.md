# Communications server (eMeet video and staff mail)

One VPS runs three containers from `compose.yml`, deployed to `/opt/golden-cement-comms/comms` (owned by root; the admin user can read `.env` and run Docker):

| Service | What it does | Public ports |
|---|---|---|
| caddy | HTTPS for eMeet and the certificate for mail, both renewed automatically | 80, 443 |
| livekit | eMeet's video server; reports joins and leaves to finance-api | 7881/tcp, 3478/udp, 30000-40000/udp, 50000-60000/udp |
| mailserver | Docker Mailserver (Postfix, Dovecot, Rspamd, ClamAV) built from `../mail` | 25 (everyone), 587 (the app server only) |

Names (since 31 Dec 2026): eMeet `meet.goldencementghana.com`, mail server `mail.goldencementghana.com`, mail domain
`staff.goldencementghana.com` (staff My MailBox, `no-reply@`, `hr@`, `webmail-service@`). The company's own email
(`name@goldencementghana.com`) stays on Microsoft 365, so this server only ever handles the `staff.` subdomain; never
point the main domain's MX here. The DNS records are listed under "Domain" below.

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

## Domain

DNS at the registrar (Hostinger), next to Microsoft 365's records, which stay untouched:

| Type | Name | Value |
|---|---|---|
| A | `mail` | the server's IP |
| A | `meet` | the server's IP |
| MX | `staff` | `10 mail.goldencementghana.com` |
| TXT | `staff` | `v=spf1 ip4:<server IP> -all` |
| TXT | `mail._domainkey.staff` | the DKIM record: `docker exec golden-cement-comms-mailserver-1 cat /tmp/docker-mailserver/rspamd/dkim/staff.goldencementghana.com-mail.public.dns.txt` |

The main domain keeps a single SPF record and a single DMARC record (Microsoft 365's); a second one of either breaks
company email. Reverse DNS (PTR) for the IP is `mail.goldencementghana.com`, set in the Contabo panel.

DKIM is signed by Rspamd. `setup config dkim ... domain staff.goldencementghana.com` writes
`mail-config/rspamd/override.d/dkim_signing.conf` with `use_esld = true`, which signs as the parent domain and finds no
key; it is set to `use_esld = false` so mail is signed as `staff.goldencementghana.com`. `check_pubkey = true` means
nothing is signed until the DNS record matches.

To change the names: set `MEET_HOSTNAME`, `MAIL_HOSTNAME`, `MAIL_DOMAIN` in `.env`, `sudo sh render.sh`,
`docker compose exec caddy caddy reload --config /etc/caddy/Caddyfile` (wait for both certificates),
`sudo docker compose up -d mailserver`, `docker compose restart livekit`; create `webmail-service@`, `no-reply@` and
`hr@` on the new domain, then on gc3 change `WEBMAIL_DOMAIN`, `MEET_LIVEKIT_URL`, `MEET_LIVEKIT_API_URL` and move the
automatic mailbox addresses (`UPDATE mail.mailboxes SET email = split_part(email,'@',1) || '@<new domain>' WHERE automatic`).

gc3 sends staff mail to outside addresses through this server as `webmail-service@staff.goldencementghana.com`
(`WEBMAIL_SMTP_HOST/PORT/USERNAME/PASSWORD/STARTTLS`, port 587); `WEBMAIL_DELIVERY_ENABLED=true` switches it on once
SPF, DKIM and the PTR check out. Check SPF, DKIM and DMARC pass in a received message's headers.

Back up `data/` (mail state) and `.env` with the database.
