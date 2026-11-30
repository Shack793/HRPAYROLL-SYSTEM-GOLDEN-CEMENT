# Golden Cement 3-in-1 test deployment

This package runs HR & Payroll, Finance & Billing, and Plant Operations as an isolated
test stack. It does not replace the existing Finance test stack or SmartPort. The
default test host is `gc3.169-58-166-26.sslip.io`; it is not the production
`goldencementhrpayroll.jesghana.com` hostname.

## Prepare a release

Run `scripts/package-3in1.sh` from the published Finance/Plant release checkout.
By default, the script packages the current Finance/Plant branch and the published
HR `origin/master` revision. It stores generated secrets and the generated Keycloak
realm under the ignored `.local/3in1/` directory, then creates
`.local/3in1/golden-cement-3in1.tar.gz`. Do not commit or share the generated `.env`
or realm file.

The package includes the published HR source plus the HR Docker configuration. On
first start, the HR container runs migrations and demo seeders, then links the seeded
manager and employee to their Keycloak subjects. Seeders run only when the HR users
table is empty. Startup fails visibly if migrations, seeding, or identity linking
fail.

## Install on the test host

Upload and unpack the archive into a new release directory under
`/opt/golden-cement-3in1`. Keep the `.env` file private (`chmod 600`) and do not
replace `/opt/golden-cement-test` or any SmartPort files. From the unpacked release:

```sh
cd /opt/golden-cement-3in1/src/infra/3in1
docker compose build --parallel 1
docker compose up -d
```

The Compose project and named volumes are dedicated to this stack. Only loopback
ports 3320–3323 are published. Before starting it on a host, confirm those ports are
free and that Docker Compose is available.

Configure a separate Nginx site from `nginx-site.conf.template`, replacing the
portal, Keycloak, and Mailpit host/port placeholders from `.env`. Add TLS certificates
for the portal, `id.<portal-host>`, and `mail.<portal-host>` with the host's existing
Certbot installation. Mailpit has its own HTTP authentication enabled via `MP_UI_AUTH`;
keep TLS enabled on its public hostname. Validate the new Nginx site with `nginx -t`
before reloading Nginx.

## Test identities

All non-service-account Keycloak demo identities share the generated
`TEST_USER_PASSWORD` in the private `.env`. HR specifically provisions
`manager@example.com` and `employee@example.com`; these are linked to the matching
Keycloak `manager` and `employee` identities. The remaining Finance/Plant demo
identities are in the generated realm. Retrieve credentials locally from the
private state directory after deployment; do not put them in Git or public logs.
