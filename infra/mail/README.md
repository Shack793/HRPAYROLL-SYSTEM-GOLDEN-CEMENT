# Golden Cement Ghana Ltd: staff mail and the new VPS

The built-in webmail is `/webmail`. Finance, plant and management sidebars link to it, and HR's shared sign-in sidebar links to it for employees and managers. The same Keycloak login opens it; no separate mailbox passwords are distributed to employees. Portal customers and service accounts cannot open staff mailboxes. Mailboxes, drafts, folders, attachment bytes and the durable delivery queue live in the existing PostgreSQL database (`mail` schema, Flyway V127).

This implementation follows the durable queue and database mailbox pattern in the Desktop `smtp` project. The Ghana deployment is independent: no Gambia credentials, keys, production data or DNS records were copied. The existing Spring stack handles submission and authenticated MIME ingestion, and Postfix/Dovecot/Rspamd handle public SMTP, authentication, signing and spam filtering on the new VPS. Docker Mailserver bundles those established services. Domain and hostname remain placeholders until confirmed.

## Application behavior

- Automatic staff addresses have the form `username.<stable-id>@domain` to avoid claiming somebody else's official address. A settings administrator can assign an official address using the person's immutable Keycloak subject ID under Webmail → Settings. A personal login email is never treated as proof of mailbox ownership. Automatic addresses adapt when the configured domain changes; explicitly assigned official addresses are retained.
- Provision each intended recipient before accepting real mail. The directory lists provisioned mailboxes; a mailbox is also created on first use. Queueing to an unknown address on the company domain is refused.
- Compose supports To/Cc/Bcc, plain text, signatures, saved drafts, attachments, reply, forwarding, searching, stars, Inbox, Sent, Outbox, Archive, Spam and Trash. Attachments are limited to 10 files and 10 MB combined, and downloads always use attachment disposition. Incoming HTML is shown as inert text, so email cannot run scripts or load tracking images.
- Outbox means queued; Sent means every recipient was accepted by a mail transport, not proof the recipient read it. Local staff delivery writes directly to the recipient's inbox. Bcc is retained only in the sender's copy and omitted from received copies and external message headers.
- Delivery retries up to eight times with backoff; failed messages can be retried. Per-recipient checkpoints and stable Message-ID values limit duplicates. SMTP has an ambiguous acceptance window: a server crash after remote acceptance but before the database commit can cause a duplicate on retry. This is at-least-once delivery, not an exactly-once guarantee.
- The preferred inbound path is a Postfix pipe that supplies the actual envelope recipient over authenticated HTTPS. Postfix retains the message and retries if the API is down; a success response means the database transaction committed. Raw content plus the envelope recipient is used as a stable receipt key, so delivery retries are idempotent. Bcc routing never depends on visible To/Cc headers.
- Optional IMAPS fallback polls every 30 seconds. It uses peek mode, imports in a database transaction, deduplicates by server/folder/UIDVALIDITY/UID, and marks the source message Seen only after the import commits. Messages that cannot be parsed remain on the server for investigation; oversized or malformed messages require operator action. Imported raw mail remains on the IMAP server for recovery. Back up both PostgreSQL and the VPS mail volumes.
- The default domain is reserved `golden-cement.invalid`, sending is refused until a real domain is set, and delivery is disabled by default. A real configured domain may queue messages while delivery is paused.

## VPS preparation

1. Choose the company domain and `mail.<domain>`. Obtain a static public IP, outbound TCP 25 access, and set the IP's PTR to that mail hostname. Point the hostname's A record at the VPS. Publish AAAA only if IPv6 is actually configured with working reverse DNS.
2. Install Docker Engine and Compose on the VPS. Copy this directory there. Copy `.env.example` to `.env`, `mailserver.env.example` to `mailserver.env`, and `api.env.example` to `api.env`. Replace every `example.com`; keep environment files private (`chmod 600`). Reserve at least 4 GB RAM for the antivirus-enabled stack, plus disk for mail and backups.
3. Obtain a publicly trusted certificate for the mail hostname using Certbot with DNS validation or your existing reverse proxy. The compose file mounts all of `/etc/letsencrypt`, including certificate symlink targets. Set up automated renewal. Do not expose an HTTP mail UI: the UI is already inside the production management system.
4. Permit inbound 25, 587 and 993, and allow outbound SMTP/DNS. Restrict 587 and 993 to the application server's IP or private VPN where practical. Port 25 must accept public server-to-server mail. Keep `DMS_TRUSTED_NETWORKS=none`; submission requires credentials.

Run from this directory:

```sh
cp .env.example .env
cp mailserver.env.example mailserver.env
cp api.env.example api.env
# Edit the three files before proceeding.
chmod 600 .env mailserver.env api.env
mkdir -p config
docker compose -f compose.yml config --quiet
docker compose -f compose.yml build
cp deliver.py user-patches.sh config/
cp ingress.json.example config/ingress.json
# Edit config/ingress.json: set the production API URL and a new randomly generated token.
# Set the SAME token as WEBMAIL_INGRESS_TOKEN in the API secret store.
# DMS's vmail user must be able to read it; nobody else should be able to.
chmod 755 config/user-patches.sh config/deliver.py
sudo chown 5000:5000 config/ingress.json
sudo chmod 600 config/ingress.json
docker compose -f compose.yml run --rm mailserver setup email add webmail-service@YOUR_DOMAIN
```

The interactive account command prompts for the service password; use that password for SMTP in the API's secret store. Do not put it on a command line. This account is the transport account, not an employee mailbox. Do not enable a catch-all in production: publish explicit aliases for provisioned staff addresses so unknown recipients are rejected at SMTP time.

## Routing and sender permissions

For each staff address provisioned in the application, add an alias to the transport mailbox. For example:

```sh
docker compose -f compose.yml run --rm mailserver setup alias add ama@YOUR_DOMAIN webmail-service@YOUR_DOMAIN
# Route operational addresses to a monitored external administrative address, or provision dedicated
# staff accounts/mailboxes for these exact addresses before routing them through the app.
docker compose -f compose.yml run --rm mailserver setup alias add postmaster@YOUR_DOMAIN YOUR_MONITORED_EXTERNAL_EMAIL
docker compose -f compose.yml run --rm mailserver setup alias add abuse@YOUR_DOMAIN YOUR_MONITORED_EXTERNAL_EMAIL
```

For operational addresses routed through the app, provision a mailbox for each exact original recipient, owned by a dedicated staff account. The pipe routes using the original envelope address; an alias chain to a differently named app mailbox does not change that ownership mapping. Alias management on the separate VPS is an operator task; the app does not have Docker or SSH privileges. Keep aliases synchronized whenever an administrator changes an official address. Local app delivery does not need SMTP aliases; external incoming mail does.

`SPOOF_PROTECTION=1` permits sending as aliases of the authenticated service account. Test each employee alias before enabling external delivery. Users never receive the service credential. Only this application should be allowed to authenticate as the service account.

The included `user-patches.sh` adds a Postfix pipe transport for the service mailbox and limits it to one recipient per invocation. Alias expansion retains `${original_recipient}`; `deliver.py` sends it in an authenticated header, independently of MIME headers. The pipe runs as an unprivileged mail user. The derived Docker image adds Python's standard library for this bridge. Transport failures exit 75, so Postfix retries from its durable queue instead of acknowledging lost mail.

Expose only the dedicated `/api/v1/public/mail/receive` path to this bridge over HTTPS. The production nginx configuration includes an exact route to `finance-api`; restrict that route to the new mail VPS IP at the network/proxy level when the IP is known. The endpoint verifies `X-Mail-Ingress-Key` before reading the bounded message stream, accepts only provisioned recipients and deduplicates committed deliveries. Do not enable the optional IMAPS importer at the same time: each input path has its own receipt identifiers.

If choosing IMAPS instead of the pipe, remove `user-patches.sh` from the mounted config and restart DMS so messages are delivered to its mailbox. Configure `WEBMAIL_IMAP_*`, and verify original-recipient headers and Bcc routing before use; shared-mailbox LMTP headers differ by server configuration. The provided pipe is the default because it carries the actual original envelope recipient explicitly.
Start the server after accounts, aliases and certificates exist:

```sh
docker compose -f compose.yml up -d
docker compose -f compose.yml ps
docker compose -f compose.yml logs --tail=100 mailserver
```

Rspamd handles DKIM signing in this configuration. Generate its keys using the version's documented DKIM setup command and publish the emitted TXT records; do not reuse the Gambia key. Confirm selector and signing domain against the generated configuration.

## DNS

Use the actual domain/IP and generated public key; these examples are not live records:

| Name | Type | Value |
| --- | --- | --- |
| `mail` | A | VPS IPv4 |
| `@` | MX | `10 mail.YOUR_DOMAIN.` |
| `@` | TXT | `v=spf1 mx -all` if this VPS is the only sender |
| `<selector>._domainkey` | TXT | Generated DKIM public key |
| `_dmarc` | TXT | `v=DMARC1; p=none; rua=mailto:postmaster@YOUR_DOMAIN` initially |

Publish all actual authorized senders in one SPF record. Confirm authentication and alignment in received message headers before tightening DMARC policy. PTR is set by the VPS provider, not as a forward DNS record in the company zone.

## Connect the application

Apply `api.env` values to the running `finance-api` service (or mount secret files as `spring.mail.password` and `webmail.ingress-token`; the production profile already imports `/run/secrets`). Keep `WEBMAIL_DELIVERY_ENABLED=false` initially. For the production compose layout, an optional overlay supplies the API environment and an outbound mail network:

```sh
# Run from the repository root, after filling infra/mail/api.env.
docker compose -f infra/docker-compose.prod.yml -f infra/mail/application.compose.yml up -d --build finance-api finance-web proxy
```

The production API normally sits on internal-only networks; the overlay adds egress for SMTP/DNS without publishing the API port. For another deployment layout, provide the equivalent route explicitly. No browser connection to mail ports is needed.

Rebuild/restart the API so Flyway applies V127, deploy the web and HR builds, then:

1. Open `/webmail` as an employee and as a manager; confirm both sidebar links and mailbox isolation.
2. Assign official staff addresses, add matching SMTP aliases, save a draft with an attachment, and queue a test message.
3. Verify STARTTLS on 587 and IMAPS on 993 with valid hostname certificates. Confirm an unauthenticated relay attempt to an external domain is refused.
4. Enable delivery and send internal and external messages. Check Bcc privacy, attachment downloads, reply/forward and retries. Check SPF/DKIM/DMARC in external recipients' headers.
5. Send incoming mail from outside to each staff alias, including a Bcc-only message; verify exact mailbox routing and one copy after stopping/restarting the API. Confirm Postfix retains and retries mail during the outage. Confirm unknown recipients are rejected. Check spam arrives in the app's Spam folder.
6. Test password recovery/notifications separately; their existing outbox uses the same `MAIL_*` credentials, so their configured From address also needs an authorized alias.

Keep the API mail queue, mail volumes, signing keys and database in the backup plan. Monitor Outbox failures, disk space, service health and certificate expiry. The separate VPS is not provisioned by this code change, and internet delivery cannot be validated until the domain, server and DNS are available.

References: [Docker Mailserver deployment](https://docker-mailserver.github.io/docker-mailserver/latest/examples/tutorials/basic-installation/), [TLS configuration](https://docker-mailserver.github.io/docker-mailserver/latest/config/security/ssl/), [Postfix virtual domains](https://www.postfix.org/VIRTUAL_README.html).
