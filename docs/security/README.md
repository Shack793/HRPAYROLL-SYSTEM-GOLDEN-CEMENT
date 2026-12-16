# Security: what is in place and how to switch it on

The Golden Cement Ghana Ltd. finance system protects money and personal data. This page lists every control, where it lives,
and what operations must set for go-live. The incident runbook is in [runbook.md](runbook.md); the data
protection obligations are in [data-protection.md](data-protection.md).

## Go-live checklist

| | Step | How |
|---|---|---|
| ☐ | Use the production realm | Deploy `infra/keycloak/realm-pms.prod.json` (built by `node scripts/build-prod-realm.mjs`; CI fails if it drifts or holds development data). |
| ☐ | Generate every secret in the secret store | Client secrets for `finance-web`, `finance-admin` and the four module clients; database owner and application passwords; Redis password; `SESSION_SECRET` (32+ characters). Never reuse the `*-dev-secret` values. |
| ☐ | Run Keycloak in production mode | `infra/keycloak/Dockerfile` + `keycloak.conf`: PostgreSQL, a public sign-in hostname and an internal-only admin hostname, health and metrics on port 9000. Create a named admin with a second factor, then delete the bootstrap admin. |
| ☐ | Require a second factor | `SPRING_PROFILES_ACTIVE=prod` turns on `require-mfa` (staff need an authenticator or security key) and `require-step-up` (approvals and staff changes ask for it again). |
| ☐ | Mail | Set `SMTP_HOST`, `SMTP_FROM`, `SMTP_USER`, `SMTP_PASSWORD` for Keycloak (resets, security notices) and `MAIL_HOST`/`MAIL_PORT` for finance-api; turn on *Send e-mail* in Settings. |
| ☐ | Separate database logins | Create `finance` (owner, runs migrations) and `finance_app` (the application) as in `infra/postgres/init.sql`; set `FINANCE_DB_OWNER`/`FINANCE_DB_OWNER_PASSWORD` and `FINANCE_DB_USER`/`FINANCE_DB_PASSWORD`. |
| ☐ | TLS to PostgreSQL, pgaudit | `sslmode=verify-full` in `FINANCE_DB_URL`; `shared_preload_libraries=pgaudit`, `pgaudit.log=ddl,role` (see `infra/docker-compose.prod.yml`). |
| ☐ | Only the proxy is public | `infra/docker-compose.prod.yml` + `infra/proxy/nginx.conf`: everything else is on an internal network; Keycloak's admin console is not served on the public hostname. |
| ☐ | Backups and a first restore drill | Nightly `scripts/backup.sh` with `BACKUP_GPG_RECIPIENT`, WAL archiving for point-in-time recovery, off-site copy with object lock; run `scripts/restore-drill.sh` and record the result. |
| ☐ | Alerts | Load `infra/monitoring/prometheus-alerts.yml`; set *Send security alerts to* in Settings → Security. |
| ☐ | Data protection | Registration with the Data Protection Commission and the privacy notice review ([data-protection.md](data-protection.md)). |

## Sign-in (Keycloak realm `pms`)

- **Levels of authentication.** The browser flow `pms browser` asks for a password at level 1 and a
  second factor (authenticator code or security key) at level 2. Someone with no second factor yet is
  taken through setting up an authenticator app. Step-up (`acr_values=2`) and required MFA both use level 2.
- **Password policy.** 12–64 characters, upper and lower case, a digit, a symbol, not the username or
  e-mail, not one of the last five, and not on the blocked list (`infra/keycloak/password-blacklists/`,
  built by `scripts/build-password-blocklist.py`: company, place and team names with years and the usual
  endings).
- **Brute force.** Five failures lock an account for up to 15 minutes. The sign-in page never says
  whether a username exists, including for locked accounts.
- **Passkeys.** Passwordless passkeys are offered on the sign-in page (and by the browser in the username
  field); security keys count as a second factor.
- **Events.** Sign-in and admin events are kept 90 days, logged, and read by the security watch (below).
  Password, authenticator and passkey changes are e-mailed to the person.
- **Scope.** Every client carries only the roles it needs (`fullScopeAllowed=false` with scope mappings).
- **Theme.** `infra/keycloak/themes/pms`: the plant scene loads only on wide screens, inside a sandbox
  without same-origin access.

Development: demo users sign in with `Cement@2026!`; `manager` and `sysadmin` also have an authenticator
(`node scripts/totp.mjs manager` prints the current code, `--keys` the setup keys for a phone).

## Web app (finance-web)

- Tokens stay on the server (backend-for-frontend); the browser holds one HttpOnly cookie, named
  `__Host-pms_session` over HTTPS. Sessions live in Redis (required in production) and end after 30 minutes
  without a request or 10 hours in all; the page itself warns at 28 minutes of no activity and signs out at 30.
- Content Security Policy with a per-request nonce (`src/proxy.ts`), HSTS over HTTPS, `frame-ancestors 'none'`,
  Cross-Origin-Opener/Resource-Policy, no-store on API responses.
- Writes through `/api/bff` must be same-origin and carry `x-pms-csrf: 1`.
- Rate limits: 60 sign-in starts a minute per address, 900 API requests a minute per session.
- A staff member without a second factor, when one is required, is sent to Keycloak for it (`?mfa=1`).

## API (finance-api)

- Every request carries a Keycloak token; permissions come from the person's roles.
- `finance.security.require-mfa`: staff requests without a second factor get `403 MFA_REQUIRED`.
- `finance.security.require-step-up`: approvals and every Manage Staff change need a second factor.
- Only system and HR administrators manage staff, and every role they give applies at once, the finance manager
  and system administrator roles included; there is no approval step. Giving one of those two roles writes
  its own `staff.privileged_granted` audit line. Nobody can change their own roles.
- Rate limits per person (600/min), service account (1,200/min) and address for public endpoints (60/min);
  JSON bodies over 2 MB are refused.
- Errors never carry database or Java detail: fixed words, a `code` and a `requestId` to quote; the detail
  is in the log under that id.
- Issued documents are written read-only and checked against their SHA-256 every time they are served.
- In production the actuator (health, info, Prometheus) is on port 9090 for the monitoring network only.

### Security watch (staff module)

| Job | When | What it does |
|---|---|---|
| Audit chain | 01:15 daily | Re-checks the hash chain of `platform.audit_log`; alert and metric `finance_audit_chain_intact`. |
| Sign-in watch | every 5 minutes | Alerts on a locked manager or administrator, 10+ failed sign-ins from one address, and any change made in Keycloak's console rather than Manage Staff. |
| Dormant accounts | 02:30 daily | Suspends staff with no sign-in for *Settings → Security → days* (default 60; never the last administrator). |

Alerts are written to the audit trail (`security.alert`), the log (WARN) and e-mailed to the security
contacts. Manage Staff also offers the **Access review** CSV for the quarterly review.

## Database

- `finance` owns the schemas and runs Flyway; `finance_app` reads and writes rows only. It can't alter
  or drop tables, disable the ledger or audit triggers, truncate, or change or delete audit rows
  (`db/migration/afterMigrate.sql`; proven by `DatabaseRolesIntegrationTest`).
- Backups: `scripts/backup.sh` (encrypted with GnuPG before they touch disk, with a SHA-256 manifest);
  `scripts/restore-drill.sh` restores into a scratch database and checks the audit chain, that every
  journal balances, and that the documents archive reads. For point-in-time recovery set
  `archive_mode=on` with an `archive_command` to WAL-G or pgBackRest storage.

## Development tools

| Script | Purpose |
|---|---|
| `scripts/dev-keycloak.sh [--reset]` | Keycloak with the realm, theme and blocked-password list |
| `scripts/dev-mail.sh` | Mailpit: catches all development mail; inbox on http://localhost:8025 |
| `scripts/dev-postgres.sh` | PostgreSQL with the `finance` and `finance_app` roles |
| `node scripts/totp.mjs <user>` | Current authenticator code for the demo `manager` or `sysadmin` |
| `node scripts/build-prod-realm.mjs` | Production realm from the development one, checked |
| `scripts/backup.sh`, `scripts/restore-drill.sh` | Encrypted backup and restore drill |

To try production behaviour locally: `FINANCE_REQUIRE_MFA=true FINANCE_REQUIRE_STEP_UP=true` for finance-api.


## Authenticator setup

Profile → Sign-in and security → Set up opens an in-page, two-step dialog for staff and portal users.
The first step shows a QR code with an expandable manual setup key; the second verifies a current code
before enabling the authenticator. Setup uses the same responsive dialog frame and numbered sections as wallet top-up. Connected device names and the
actual enrollment state are shown for staff as well as distributors. Adding another device requires a
recent sign-in with the existing second factor. Enrollment does not itself authorise a wallet payment. A separate code entered in the payment
confirmation modal is verified by Keycloak, which issues a signed wallet-only confirmation.

Keycloak owns generation, verification and storage through `infra/keycloak/enrollment`, a realm resource
provider at `/realms/pms/pms-authenticator`. Only online user tokens issued to `finance-web` are accepted.
The browser calls `/api/account/authenticator`; the web server forwards its server-held token and enforces
same-origin writes, the CSRF header and per-user rate limits. No admin token or password grant is used.
Setup requires authentication within five minutes. Pending secrets are bound to the realm, user and
Keycloak session, expire after five minutes, and are consumed atomically on verification. Incorrect codes
retain the original expiry and allow five attempts. Cancel discards pending setup; it never removes a
verified credential. QR generation is local to Keycloak, and responses carry `Cache-Control: no-store`.
Successful enrollment emits Keycloak's `UPDATE_TOTP` event for the existing audit and email listeners.

Mandatory enrollment at first sign-in uses the themed `login-config-totp.ftl` native dialog. Keycloak's
required-action validation remains in control; users cannot dismiss the dialog to access the application.
Recovery guidance offers a second authenticator and the established administrator reset process.
Recovery codes are not generated or claimed by this flow.

Deployment requires **both Keycloak and finance-web images** to be rebuilt. The Keycloak Dockerfile builds
and installs the provider before `kc.sh build`. Upgrade Keycloak first, then the web app; the new modal
reports setup unavailable if it encounters an older Keycloak without the provider. Existing OTP credentials,
realm policy, MFA enforcement and approval rules are preserved. For gc3:

```sh
scripts/gc3.sh release HEAD authenticator-modal keycloak finance-web
```

Local startup (`scripts/dev-keycloak.sh`) compiles the provider against the installed Keycloak libraries
using `scripts/build-keycloak-enrollment.sh`. Restart a running local Keycloak after provider changes.
Validate with:

```sh
./apps/finance-api/mvnw -f infra/keycloak/enrollment/pom.xml test
npm run typecheck -w @pms/finance-web
cd apps/finance-web && npx playwright test e2e/authenticator-setup.spec.ts
```

Browser tests create and delete isolated test users against local Keycloak. They require a running local
stack and the development admin credentials (overridable with `E2E_KC_ADMIN`, `E2E_KC_PASSWORD`,
and `E2E_KEYCLOAK`). Never point these tests at the live server.


## Portal wallet payment confirmation

Two-factor confirmation is enabled by default (`FINANCE_WALLET_STEP_UP=true`) for payments made from
the distributor's wallet. It is also required when submitting or resubmitting an order whose selected
payment method is WALLET. Bank transfer, mobile-money and credit order submissions, and reporting wallet
top-ups, use normal sign-in. Reading balances and saving unsent drafts do not require confirmation.
The API rejects unconfirmed wallet payments before changing money or saving a wallet-funded submission.

Confirmation remains valid for 15 minutes (`FINANCE_WALLET_STEP_UP_MINUTES`). Password-only sessions,
expired confirmation and tokens without an authentication timestamp cannot authorise a wallet payment.
Authenticator enrollment alone does not satisfy this check. Staff retain their own sign-in policy.
The test profile disables the guard for ordinary business fixtures; `WalletTwoFactorIntegrationTest`
enables it and verifies both protected wallet payments and exempt payment methods.


### Wallet code entry stays on the current page

The wallet confirmation dialog accepts the authenticator code directly; it opens no sign-in window and
performs no login redirect. `POST /api/account/authenticator/confirm` is protected by the existing session,
same-origin/CSRF checks and per-user rate limits. Its server-side call to Keycloak's `pms-authenticator/confirm`
validates an enrolled OTP credential through Keycloak's credential provider, preserving the realm's OTP
policy and replay prevention. Invalid codes are subject to Keycloak brute-force protection plus a
five-attempt, five-minute wallet-code limit per realm/user.

Keycloak signs a wallet-only JWT with the realm's access-token signing key. The proof names the user,
Keycloak session, issuer, finance-api audience, wallet purpose and a maximum 15-minute lifetime. It contains
no roles, permissions or elevated ACR. The BFF keeps it in the server-side session and attaches it to API
requests itself; it does not forward a browser-supplied confirmation header or return the proof to JavaScript.
The API independently validates the signature, issuer, audience, purpose, timestamp, and binding to the
current access token's subject and session. The configured confirmation window can shorten its lifetime.
This wallet-only proof cannot satisfy staff MFA, approval step-up or other authentication requirements.
After verification, the original order/payment request is retried with the form still in place.

Deploy **Keycloak, finance-api and finance-web** for this code-entry change. An outdated or unavailable
sign-in service leaves the dialog open with an error; it does not silently navigate to sign-in.

### Turning off authenticator apps

Profile → Sign-in and security → Authenticator app → Turn off opens a confirmation modal using the
same dialog frame as wallet top-up. The user must enter a current, unused authenticator code.
`POST /api/account/authenticator/disable` applies the normal session, CSRF and rate-limit checks, then
Keycloak verifies the code using the same credential and brute-force checks as wallet confirmation.
The endpoint takes no user or credential ID from the browser: it removes only OTP credentials belonging
to the authenticated user. Passwords, passkeys and required setup actions remain unchanged.
Keycloak records `REMOVE_TOTP` through the existing event/audit and email listeners.

The web session's wallet proof is cleared after removal. The API also checks that at least one enrolled
second factor still exists before accepting an unexpired wallet confirmation, so another signed-in
session cannot keep paying with a stale proof after the last factor is removed. Wallet payment protection
and organisation MFA requirements stay enabled; setup may be required again before a wallet payment
or at the next sign-in. A user who has lost access to their authenticator uses the established administrator
reset process instead of this self-service code-confirmed removal.
