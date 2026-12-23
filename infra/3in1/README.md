# Golden Cement 3-in-1 test deployment

This package runs HR & Payroll, Finance & Billing, and Plant Operations as an isolated
test stack. It does not replace the existing Finance test stack or SmartPort. The
default test host is `gc3.169-58-166-26.sslip.io`; it is not the production
`goldencementhrpayroll.jesghana.com` hostname.

## Day to day on gc3

gc3 (`https://gc3.169-58-166-26.sslip.io/`) is the team's live test site. Its own settings (`.env`, Keycloak realm,
compose) exist only on the server, under `/opt/golden-cement-3in1/current/src/infra/3in1`, and carry over from
release to release. From the admin's machine:

```sh
scripts/gc3.sh status                                   # live release, containers, main pages
scripts/gc3.sh release HEAD <label> finance-web hr      # build beside the live release, then switch
scripts/gc3.sh rollback <release-id>                    # back to the release it replaced
scripts/gc3.sh reset-finance --yes                      # fresh Finance & Plant demo data; HR is kept
scripts/gc3.sh seed-admin                               # idempotently seed platformadmin in live Keycloak and HR
```

HR & Payroll runs from `apps/hr` on the shared PostgreSQL database (login and schema `hr` in database `finance`)
since 4 Dec 2026; its uploaded files live on the `hr-storage` volume. Because HR shares the database, never drop
the `finance` database to reset Finance: `reset-finance` drops only Finance's own schemas. Releases always start
services with `--no-deps` from `current`, so PostgreSQL and Keycloak are never recreated by accident.

## Prepare a release

Run `scripts/package-3in1.sh` from the published Finance/Plant release checkout.
The script packages this repository alone: Finance/Plant and HR (`apps/hr`). It stores generated secrets and the generated Keycloak
realm under the ignored `.local/3in1/` directory, then creates
`.local/3in1/golden-cement-3in1.tar.gz`. Do not commit or share the generated `.env`
or realm file.

HR builds from `apps/hr`. On first start, the HR container runs migrations and demo seeders, then links the seeded
manager and employee to their Keycloak subjects. Database seeders run only when the HR users table is empty;
`PlatformAdminSeeder` also runs idempotently on every `IS_DEMO=true` start to keep the seeded administrator and
its HR Employee profile ready. Startup fails visibly if migrations, seeding, or identity linking fail.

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
Face clocking works without a configured work-area network; to limit it to the factory, a company
administrator enables IP Restriction in HR settings and adds the factory's public egress IP/CIDR. The HR app trusts proxy
headers only because Nginx is the sole public entry point and overwrites the forwarded
client-IP header; the Compose app ports remain loopback-only.

The installer refuses to overwrite an existing unrelated site, uses a separate
Let's Encrypt webroot, enables HTTP-to-HTTPS redirects, and installs a reload hook
for certificate renewals. It does not edit the existing Finance site or SmartPort.
Mailpit has HTTP authentication enabled via `MP_UI_AUTH`; keep TLS enabled on its
hostname. The template sends `/hr` and HR's files at the site root to HR, and every other
address (`/`, `/finance`, `/operations`, `/sales`, `/portal`, `/executive`, `/api`) to the web app.

## Test identities

All non-service-account Keycloak demo identities share the generated
`TEST_USER_PASSWORD` in the private `.env`. HR specifically provisions
`manager@example.com` and `employee@example.com`; these are linked to the matching
Keycloak `manager` and `employee` identities. The remaining Finance/Plant demo
identities are in the generated realm. The generated realm also includes
`platformadmin` (`platformadmin@pms.local`) with `hr_admin`, `system_admin`,
`operations_supervisor`, and `employee`; HR's idempotent `PlatformAdminSeeder`
creates its local HR account and Employee attendance setup. Normal
`scripts/gc3.sh release` runs the Keycloak seeder idempotently after switching;
`scripts/gc3.sh seed-admin` runs both the Keycloak and HR seeders. They also
seed `chef` (`chef@pms.local`, realm role `employee`), whose HR account gets HR's
own chef role from `ChefSignInSeeder` (Meal Menus, Chef Submissions). Existing
shared Keycloak realms can also be brought in line directly with
`scripts/seed-platform-admin.mjs`.
Retrieve credentials locally from the private state directory after deployment;
do not put them in Git or public logs.
