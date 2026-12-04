# Golden Cement 3-in-1 test deployment

This package runs HR & Payroll, Finance & Billing, and Plant Operations as an isolated
test stack. It does not replace the existing Finance test stack or SmartPort. The
default test host is `gc3.169-58-166-26.sslip.io`; it is not the production
`goldencementhrpayroll.jesghana.com` hostname.

## Prepare a release

Run `scripts/package-3in1.sh` from the published Finance/Plant release checkout.
By default, the script packages the current Finance/Plant branch and the published
HR `origin/deploy/3in1-trusted-proxy` revision. It stores generated secrets and the generated Keycloak
realm under the ignored `.local/3in1/` directory, then creates
`.local/3in1/golden-cement-3in1.tar.gz`. Do not commit or share the generated `.env`
or realm file.

The package includes the published HR source plus the HR Docker configuration. On
first start, the HR container runs migrations and demo seeders, then links the seeded
manager and employee to their Keycloak subjects. Seeders run only when the HR users
table is empty. Startup fails visibly if migrations, seeding, or identity linking
fail.

## Install on the test host

Upload the archive and `scripts/install-3in1-release.sh` to `/home/gnsw/`. The
installer creates a versioned release under `/opt/golden-cement-3in1`, builds it
before switching the `current` symlink, starts the isolated Compose project, and
configures its dedicated HTTPS Nginx site. It leaves earlier releases in place for
rollback. Keep the `.env` file private and do not replace `/opt/golden-cement-test`
or any SmartPort files:

```sh
sudo bash /home/gnsw/install-3in1-release.sh \
  /home/gnsw/golden-cement-3in1.tar.gz <release-id>
```

The Compose project and named volumes are dedicated to this stack. Only loopback
ports 3320–3323 are published. The release installer builds images sequentially,
starts the services, then installs the HTTPS vhost and obtains the TLS certificate.
Before face clocking can succeed, a company administrator must enable IP Restriction
in HR settings and add the factory's public egress IP/CIDR. The HR app trusts proxy
headers only because Nginx is the sole public entry point and overwrites the forwarded
client-IP header; the Compose app ports remain loopback-only.

The installer refuses to overwrite an existing unrelated site, uses a separate
Let's Encrypt webroot, enables HTTP-to-HTTPS redirects, and installs a reload hook
for certificate renewals. It does not edit the existing Finance site or SmartPort.
Mailpit has HTTP authentication enabled via `MP_UI_AUTH`; keep TLS enabled on its
hostname. The template's live-stream route includes the Finance app's `/finance`
base path.

## Test identities

All non-service-account Keycloak demo identities share the generated
`TEST_USER_PASSWORD` in the private `.env`. HR specifically provisions
`manager@example.com` and `employee@example.com`; these are linked to the matching
Keycloak `manager` and `employee` identities. The remaining Finance/Plant demo
identities are in the generated realm. Retrieve credentials locally from the
private state directory after deployment; do not put them in Git or public logs.
