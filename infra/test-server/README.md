# Shared test server

The whole Golden Cement stack on one Linux host, for the team to test, next to other applications on
the same machine (today: the ICUMS / SmartPort server, `169.58.166.26`). Demo data only.

| Address | What it is |
| --- | --- |
| `https://goldencement.169-58-166-26.sslip.io` | the application (finance, sales and the distributor portal) |
| `https://id.goldencement.169-58-166-26.sslip.io` | sign-in (Keycloak); the admin console is blocked from the internet |
| `https://mail.goldencement.169-58-166-26.sslip.io` | every e-mail the system sends (password-protected) |

`sslip.io` names resolve to the IP written in them, so no DNS change was needed. To use a nicer name
later (for example `finance-test.example.com`), point an A record at the server and redeploy with
`TEST_APP_HOST=finance-test.example.com scripts/deploy-test-server.sh setup`.

## How it runs

- Docker Compose project `golden-cement-test` (`docker-compose.yml` here): PostgreSQL, Redis,
  Keycloak, the API, the web app and Mailpit. Only three loopback ports are published
  (3310 app, 3311 sign-in, 3312 mail); the host's nginx site `golden-cement-test` proxies them and
  certbot manages its certificate. Nothing else on the server is changed.
- The API runs the production profile, with demo data on and the second-factor requirement off for
  testers (`FINANCE_SEED_DEMODATA`, `FINANCE_SECURITY_REQUIREMFA` in the compose file).
- The realm comes from `scripts/build-test-realm.mjs`: the demo sign-ins with one shared test
  password, fresh client secrets, and no password-grant developer client.

## Deploying

From a workstation with SSH access to the server:

```bash
scripts/deploy-test-server.sh setup    # first time: Docker, nginx site, certificate, then deploy
scripts/deploy-test-server.sh          # ship the current working tree and rebuild; data is kept
scripts/deploy-test-server.sh status   # containers and the latest API log lines
```

Secrets are generated on the first run into `.local/test-server/secrets.env` (git-ignored) and reused.
`.local/test-server/team-access.txt` holds the addresses and test sign-ins to send to the team.
`https://goldencement.169-58-166-26.sslip.io/finance/staff-test` lists every job's username and opens the sign-in with it filled in (the compose file sets `STAFF_TEST_SITE`; production never does).

To start again with fresh demo data, on the server:

```bash
cd /opt/golden-cement-test/src/infra/test-server && docker compose down -v && docker compose up -d
```

To remove it completely: `docker compose down -v`, delete `/opt/golden-cement-test`, remove
`/etc/nginx/sites-enabled/golden-cement-test` and reload nginx, then `certbot delete` its certificate.
