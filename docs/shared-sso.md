# Golden Cement shared sign-in

The HR and Finance apps use the same Keycloak `pms` realm, but keep their authorization systems
separate:

- Each module has its own address. One Next.js app (`apps/finance-web`) serves `/` (the welcome page and
  sign-in), `/finance` (Finance & Billing), `/operations` (the plant), `/sales`, `/portal` (distributors) and
  `/executive`, plus `/api` for its sign-in and data. Until December 2026 all of these were under `/finance`
  (the plant at `/finance/plant`); the app redirects those old addresses.
- HR & Payroll is served under `/hr`; its Laravel routes, including login, use that prefix. It also serves a few
  files from the site root (`/build`, `/storage`, `/js` and others): see `infra/3in1/nginx-site.conf.template`.
- Keycloak is reached at `/auth` in the production single-host setup.

`/hr/portal/login` signs in once through `hr-web`, reads the realm roles from the access token,
and sends the person straight to their only workspace, or to the chooser when several match. HR
matches on an active linked HR account; Finance and Plant match on their Keycloak realm roles.

Keycloak SSO shares the browser's Keycloak session between the apps. Each app still creates and
validates its own local session.

## Keycloak clients

Create two confidential clients in realm `pms` and use exact redirect URIs:

| Client | Redirect URI |
|---|---|
| `hr-web` | `https://goldencementhrpayroll.jesghana.com/hr/sso/keycloak/callback` |
| `finance-web` | `https://goldencementhrpayroll.jesghana.com/api/auth/callback` |

Use the imported `infra/keycloak/realm-pms.json` for local testing. Its client secrets are
development-only; replace them with generated secrets before production and configure the matching
value in each app's secret store. The production realm import reads `FINANCE_WEB_CLIENT_SECRET` and
`HR_WEB_CLIENT_SECRET` from the Keycloak service environment; keep the Finance and HR app-side
client secret values matched to those. Do not enable implicit flow or direct access grants. The HR
client uses authorization code flow with PKCE.

For production, configure Keycloak with `KC_HTTP_RELATIVE_PATH=/auth`,
`KC_HOSTNAME=https://goldencementhrpayroll.jesghana.com/auth`, and trusted forwarded headers. Keep
the admin console private. The public issuer is:

`https://goldencementhrpayroll.jesghana.com/auth/realms/pms`

## Application configuration

Laravel's `.env` should use the root URL for `APP_URL` and these Keycloak values:

```dotenv
APP_URL=https://goldencementhrpayroll.jesghana.com
WEBAUTHN_RP_ID=goldencementhrpayroll.jesghana.com
KEYCLOAK_BASE_URL=https://goldencementhrpayroll.jesghana.com/auth
KEYCLOAK_REALM=pms
KEYCLOAK_CLIENT_ID=hr-web
KEYCLOAK_CLIENT_SECRET=<secret for hr-web>
KEYCLOAK_REDIRECT_URI=https://goldencementhrpayroll.jesghana.com/hr/sso/keycloak/callback
KEYCLOAK_ADMIN_CLIENT_ID=hr-role-admin
KEYCLOAK_ADMIN_CLIENT_SECRET=<secret for hr-role-admin>
KEYCLOAK_ADMIN_URL=http://keycloak:8080
FINANCE_APP_URL=/finance
PLANT_APP_URL=/operations
```

`hr-role-admin` is a service account used only to list and update the finance, sales and plant
realm roles attached to a linked HR user. It never carries a password or a browser sign-in. The
client must keep the `kc-admin-api` default client scope and its `realm-management` client-scope
mappings, and its service account needs the `realm-management` roles `view-users`, `query-users`,
`manage-users` and `view-realm`; without the scope Keycloak rejects Admin API requests with HTTP
401, and without the mappings the token omits the roles and the request returns HTTP 403.

Plant uses the Finance Keycloak client and the Finance API; there is no separate Plant client. Its
roles are `appointment_officer`, `weighbridge_operator`, `raw_material_officer`,
`finished_goods_officer`, `operations_supervisor` and `operations_viewer`.

Finance's `apps/finance-web/.env.local` should contain:

```dotenv
APP_URL=https://goldencementhrpayroll.jesghana.com
OIDC_ISSUER=https://goldencementhrpayroll.jesghana.com/auth/realms/pms
OIDC_CLIENT_ID=finance-web
OIDC_CLIENT_SECRET=<secret for finance-web>
```

Keep its existing `SESSION_SECRET`, `REDIS_URL`, and `FINANCE_API_URL` production settings.
For local development, use `http://localhost:8000` for Laravel, `http://localhost:3000`
for the web app, and `http://localhost:8180` as Keycloak's base URL/issuer. Set Laravel's
`FINANCE_LOCAL_APP_URL` to the local Finance URL if it is not using port 3000 (for example,
`http://localhost:3100/finance`). When `FINANCE_APP_URL` is a same-host path such as `/finance`,
the chooser uses this local URL only in the local environment; production continues to use the
same-host `/finance` path. The same pattern applies to `PLANT_APP_URL`/`PLANT_LOCAL_APP_URL`
(`/operations` in production, `http://localhost:3000/operations` locally).

Apply the Laravel migration with `php artisan migrate --force` before enabling HR SSO. Then use
**Users Management → Edit User → Keycloak Subject ID** to explicitly link each existing HR account
to the Keycloak user's immutable `sub` value. Linking is unique and must be performed by an HR
administrator with user-edit permission. The callback never creates users or matches accounts by
email; an unlinked or inactive user is denied. HR permissions continue to come from Laravel roles,
while Finance permissions continue to come from Keycloak Finance roles. Do not translate Finance
`system_admin` into an HR administrator role.

## Reverse proxy

The single-host Nginx example routes `/hr/` (and HR's files at the site root) to the Laravel app,
`/auth/` to Keycloak, and everything else to Next.js. The example currently targets Laravel at the host's private port `8000`; adjust
that upstream to the existing Laravel service on the server. Keep that listener private and expose
only Nginx's TLS ports. Do not run Laravel's development server as a public production service.

Validate the proxy upstream and Keycloak issuer/redirect URIs in staging before production.
