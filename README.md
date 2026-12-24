# Golden Cement Ghana Ltd. · Version 1.0

Release **1.0.0** brings together finance, billing, sales, weighbridge and plant operations, the Executive cockpit, and the distributor portal in one application. The combined modules are maintained on the **`finance-billing-sales`** branch.

# Golden Cement Ghana Ltd. · Finance, Billing, Sales & Weighbridge

The integrated finance, billing, sales and weighbridge modules of Golden Cement Ghana Ltd.'s production management system for its cement plant in Ghana. It bills every delivery that crosses the weighbridge, collects and allocates payments, controls credit at dispatch, runs prepaid wallets, reconciles bank and mobile money statements, pays suppliers, keeps the general ledger, costs production, tracks budgets and produces the statutory and management reports. Sales orders, cashier payment verification, gate checks, loading, weighbridge tickets, inventory movements and billing share one workflow. External systems, including the site scale software, connect through documented APIs and events.

- **finance-api**: Java 25, Spring Boot 4.2, Spring Modulith, PostgreSQL, Flyway. A modular monolith: one deployable, one schema per module.
- **finance-web**: Next.js 16, React 19, Tailwind CSS 4, TanStack Query and Table. Staff app, customer portal, document check and read-only account links.
- **Identity**: Keycloak 26 (realm `pms`), with the web app as a backend-for-frontend so tokens never reach the browser.

Integrating another module? Start with **[docs/integration.md](docs/integration.md)**. For scale tickets, manual weighing, gate operations and the site gateway, see **[docs/weighbridge.md](docs/weighbridge.md)**.

## Run it locally

You need Java 25, Node 22 or later, PostgreSQL 16 or later (`initdb`, `pg_ctl` on the path) and `curl`/`unzip`. Docker is not required; if you prefer it, see [With Docker](#with-docker).

For an already installed local workspace, `npm run dev:stack` starts PostgreSQL, Mailpit, Keycloak,
the API and the web app, waiting until each is ready. It reuses healthy services and never resets
the databases or realm. Use `npm run dev:status` to check them; startup logs are in `.local/dev-*.log`.
`npm run dev` on its own starts only the web app. Prefix the stack command with
`FINANCE_LIVE_TRAFFIC=true` if you also want generated demo activity.

```bash
# 1. Database (cluster in .local/pgdata on port 55432; creates the finance, finance_test and keycloak databases)
scripts/dev-postgres.sh

# 2. Keycloak on http://localhost:8180 (downloads 26.8.2 the first time, imports realm "pms" and the login theme)
scripts/dev-keycloak.sh            # add --reset to wipe it and re-import the realm

# 2b. Mailpit: catches every development e-mail (password resets, security notices); inbox on http://localhost:8025
scripts/dev-mail.sh

# 3. API on http://localhost:8080 (migrates, then seeds about two months of demo activity on an empty database)
cd apps/finance-api && ./mvnw spring-boot:run
#    FINANCE_LIVE_TRAFFIC=true ./mvnw spring-boot:run   adds a delivery, payment or held load every 15-35 s

# 4. Web app on http://localhost:3000
npm install && npm run dev
```

Copy `apps/finance-web/.env.example` to `.env.local` first if it is not there. `scripts/reset-db.sh` drops and recreates the finance database (stop the API first); the next start reseeds it.

### Sign in

Every demo user's password is `Cement@2026!`. `manager` and `sysadmin` also have an authenticator, used when a
second factor is asked for (step-up before an approval, or always when `FINANCE_REQUIRE_MFA=true`):
`node scripts/totp.mjs manager` prints the current code, and `node scripts/totp.mjs --keys` the setup keys for a phone app.

| User | Role | Sees and does |
|---|---|---|
| `officer` (Abena Asante) | Finance officer | Billing runs, receipts, banking, payables, manual journals, requests corrections |
| `cashier` (Kwame Boateng) | Cashier | Records receipts and allocates cash |
| `credit` (Yaw Owusu) | Credit controller | Credit desk, holds, overrides, collections, approves small limit changes |
| `supervisor` (Akua Mensah) | Finance supervisor | Approves credit notes, refunds, journals; closes months |
| `manager` (Esi Adjei) | Finance manager | Everything above, approval rules, budgets, write-offs, period reopen |
| `auditor` (Nana Ofori) | Auditor | Read-only, audit trail and exports |
| `executive` (Kojo Darko) | Executive | Chairman cockpit, sourced insights, cash scenarios, board view and PDF packs |
| `sysadmin` (Ama Badu) | System administrator | Settings, chart of accounts, approval rules, Manage Staff |
| `multirole` (Adjoa Mensah) | Finance officer, sales officer, weighbridge operator and HR officer | Finance receipts, sales orders, plant dashboard and HR, from one sign-in |
| `receptionist` (Afua Sarpong) | Receptionist | HR front desk: visitors and their hosts, and their own tickets |
| `salesmanager` | Sales manager | Distributor approvals, orders and held-truck decisions |
| `salesofficer` | Sales officer | Assigned distributors, orders and loading release |
| `weighbridge` | Weighbridge operator | Dashboard, scale tickets, manual entries, loading bay and register |
| `gate` | Gate officer | Truck entry and exit checks |
| `finishedgoods` | Finished goods officer | Confirm bags loaded at the loading bay |
| `opsupervisor` | Operations supervisor | Review, void and correct manual weighbridge entries |
| `portal` (Dede Tetteh) | Customer of Tema Depot Distributors | The customer portal only |

The Keycloak admin console is at http://localhost:8180/admin (admin / admin, local only).

### Useful addresses

| | |
|---|---|
| Welcome and sign-in | http://localhost:3000/ |
| Finance & Billing (Command centre) | http://localhost:3000/finance |
| Sales | http://localhost:3000/sales |
| Executive cockpit | http://localhost:3000/executive |
| Weighbridge dashboard | http://localhost:3000/operations/dashboard |
| Weighbridge tickets | http://localhost:3000/operations/weighbridge |
| Manual weighbridge entry | http://localhost:3000/operations/manual-entry |
| Gate | http://localhost:3000/operations/gate |
| Loading bay | http://localhost:3000/operations/loading |
| Weighbridge register | http://localhost:3000/operations/register |
| Distributor portal | http://localhost:3000/portal |
| API docs (Swagger UI) | http://localhost:8080/swagger-ui.html |
| Contracts | [`contracts/openapi.json`](contracts/openapi.json), [`contracts/asyncapi.yaml`](contracts/asyncapi.yaml) |
| Health | http://localhost:8080/actuator/health |
| Development mail (Mailpit) | http://localhost:8025 |
| Privacy notice | http://localhost:3000/privacy |

## What is in the app

| Area | Screens |
|---|---|
| Overview | Live command centre (billed, collected, owed, dispatched; updates over Server-Sent Events), approvals inbox, 14 reports with Excel/CSV export and PMS ledger export |
| Billing | Unbilled deliveries, billing run wizard (scope, preview, drafts, issue), invoices with full detail, credit notes, write-offs and refunds |
| Receivables | Receipts (all Ghana payment methods, WHT and VAT withholding certificates), cash allocation, customers and customer 360, credit control desk, prepaid wallets, collections worklist and reminders, bank and MoMo reconciliation |
| Sales | Distributor applications and accounts, orders, approvals, loading slips, truck assignments, delivery claims and sales intelligence |
| Weighbridge & plant operations | Operator dashboard, scale ticket feed, manual entry and review, gate entry/exit, loading bay, weighbridge register, fleet appointments, warehouse and production |
| Payables | Suppliers (including foreign currency), bills with three-way match against goods received, payment runs with WHT |
| Accounting | Journals and manual journals, trial balance, month close checklist, chart of accounts, exchange rates, production costing and margins, budgets against actual |
| Administration | Price lists with approval, tax codes, settings, messages sent, role matrix, hash-chained audit trail |
| Outside the app | Customer portal, read-only account links, QR document check (`/verify/<code>`) printed on every invoice and receipt |

Every money-moving change (credit notes, write-offs, refunds, credit limit increases, overrides, manual journals, supplier bills, payment runs, price changes, budgets, receipt reversals, period reopen) goes through maker-checker approval with amount bands per role.

## Weighbridge and loading workflow

The weighbridge module records cement dispatched from the plant and raw materials received into inventory. Each ticket holds a truck's tare, gross and net weight, with its source, history and operational outcome.

- **Scale integration:** the site software sends tickets through `POST /api/v1/integration/weighbridge/tickets`. The site bridge retains pending posts across outages and reports its heartbeat so operators can monitor the connection.
- **Payment and gate checks:** cashier-verified funds and the sales loading release control whether a truck may enter for loading. Drivers and weighbridge operators receive payment and loading notifications through the configured SMS/email outbox.
- **Individual truck loading:** each truck has its own loading slip and progresses separately. Finished goods staff confirm bag quantities; weigh-out checks weight tolerance, dispatches and bills the truck, or holds it for a sales manager's decision. Other trucks can collect later.
- **Material receipts:** completed receipt tickets move the net quantity into the raw-material store and can close a booked company pickup.
- **Manual fallback:** operators can record tickets when the scale, camera or software is unavailable. Manual entries retain reasons and evidence, support offline recovery, and go through supervisor review. Corrections preserve the original record and history.
- **Operational reporting:** the register shows daily tickets, cement out, materials in, time on site and dispatch-to-billing checks, with CSV export.

Sign in as **`weighbridge`** and open **Plant → Dashboard** to start. The same development stack runs all modules; no separate weighbridge web server is needed. Connecting a physical scale requires the site software/gateway configuration described in [the weighbridge guide](docs/weighbridge.md), with an environment template in [`scripts/weighbridge/.env.example`](scripts/weighbridge/.env.example).

## Project layout

```
apps/finance-api/         Spring Boot service
  src/main/java/com/pms/finance/
    platform/             security, audit, idempotency, settings, live events, errors (shared)
    approvals/ ledger/ customers/ pricing/ documents/ notifications/
    billing/ receivables/ creditcontrol/ wallets/ banking/ collections/
    payables/ costing/ budgets/ reporting/ portal/ integration/
    sales/ weighbridge/ fleet/ inventory/ production/ operations/ staff/
    demo/                 demo data and live traffic (development only)
  src/main/resources/db/migration/   Flyway SQL and Java migrations, one schema per module
apps/finance-web/         Next.js app (src/app/(app) staff, src/app/portal, /verify, /account)
packages/ui/              design system: tokens, components, charts, formatting (GH₵, tonnes, dates)
packages/api-client/      TypeScript types generated from contracts/openapi.json
contracts/                OpenAPI and AsyncAPI
infra/                    Keycloak realm and theme, docker-compose, Postgres init
docs/                     integration guide, architecture decisions (docs/adr)
scripts/                  local stack, Keycloak and database reset
  weighbridge/            scale ticket bridge, persistent outbox and gateway configuration
```

## Tests

```bash
cd apps/finance-api && ./mvnw verify        # backend checks against local Postgres (finance_test database)
npm run typecheck && npm test               # TypeScript and unit tests
npm run e2e -w @pms/finance-web             # browser tests; needs the whole stack running
python3 -m unittest discover -s scripts/weighbridge -p 'test_*.py'  # site bridge tests
```

The backend suite checks module boundaries, the Ghana tax rules, money arithmetic (property-based), statement parsing, and end to end against PostgreSQL: billing to cash, that the database refuses an unbalanced or edited entry, that concurrent billing runs never bill a delivery twice, the prepaid wallet, and that portal users see only their own account. The browser suite signs in through Keycloak, opens every screen and fails on any runtime or API error.

After changing an API, regenerate the contract and client: start the API, then
`curl -s localhost:8080/v3/api-docs | python3 -m json.tool > contracts/openapi.json && npm run api:generate`.

## With Docker

```bash
docker compose -f infra/docker-compose.yml up -d                 # Postgres 18, Keycloak, Redis, RabbitMQ, MinIO, Mailpit
docker compose -f infra/docker-compose.yml --profile app up -d   # also builds and runs finance-api and finance-web
```

The backing services work as they are with the local scripts' ports. For the `app` profile, the browser and the containers must reach Keycloak at the same address: on a server, give Keycloak a real hostname (`KC_HOSTNAME`) and use it in `KEYCLOAK_ISSUER` and `OIDC_ISSUER`.

## Configuration

API (environment variables): `FINANCE_DB_URL`, `FINANCE_DB_USER`/`FINANCE_DB_PASSWORD` (the application's login, `finance_app`), `FINANCE_DB_OWNER`/`FINANCE_DB_OWNER_PASSWORD` (runs migrations), `KEYCLOAK_ISSUER`, `FINANCE_REQUIRE_MFA`, `FINANCE_REQUIRE_STEP_UP`, `FINANCE_PUBLIC_URL` (the web address printed in QR codes and account links), `FINANCE_DOCUMENTS_DIR`, `FINANCE_DEMO_DATA`, `FINANCE_LIVE_TRAFFIC`, `RABBITMQ_HOST`, `MAIL_HOST`, `EVAT_BASE_URL`. Profiles: `rabbit` publishes events and consumes payments; `prod` turns off demo data and the API docs, requires a second factor for staff and before approvals and staff changes, takes secrets from the environment or `/run/secrets`, and moves the actuator to port 9090.

Web (`apps/finance-web/.env.local`): `APP_URL`, `FINANCE_API_URL`, `OIDC_ISSUER`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET`, `SESSION_SECRET` (32+ random characters), `REDIS_URL` (sessions; required in production). Any of them can be read from a file instead: `SESSION_SECRET_FILE=/run/secrets/session_secret`.

Business settings (company details, terms, tax rates, credit rules, notifications) are edited in the app under **Administration → Settings** and audited.

## Before going live

**Real details needed**
- Company name, TIN, VAT number, address and bank details (Settings), printed on every document.
- GRA E-VAT credentials and endpoint; until then invoices are signed by a clearly marked sandbox.
- SMS gateway (sender ID `CEMENTCO` is a placeholder) and SMTP for statements and reminders; messages wait in the outbox until configured.
- Real bank accounts and MoMo merchant numbers (Banking), the opening balances, and the chart of accounts' PMS codes confirmed by the accountant.

**Security**
The controls are built; production needs them switched on and the secrets created. Work through the
go-live checklist in **[docs/security/README.md](docs/security/README.md)**; the incident runbook is
[docs/security/runbook.md](docs/security/runbook.md) and the data protection steps
[docs/security/data-protection.md](docs/security/data-protection.md).

## Changes from the original proposal

- **JdbcClient instead of JPA and jOOQ**: the work is set-based SQL with locks and constraint triggers; see [ADR 4](docs/adr/0004-jdbcclient-not-jpa.md).
- **npm workspaces instead of pnpm and Turborepo**: fewer tools for a two-app repository; easy to switch later.
- **Customer portal inside finance-web** (its own layout and access rules) rather than a separate app.
- **Keycloak login styled with a CSS theme** instead of Keycloakify; same look, no build step.
- **Error Prone and NullAway not added yet**; worth adding once the team agrees on nullness annotations.

## Licences

Geist and Geist Mono fonts (used in the app and embedded in PDFs) are under the SIL Open Font License 1.1. Other dependencies are under their own open-source licences (Apache 2.0, MIT).

### Executive cockpit

Open `/executive` for the Chairman's overview, a calculated briefing, dispatch-to-cash evidence,
13-week cash scenarios, an exception review queue, customer contribution and credit exposure,
board presentation mode, a downloadable PDF board pack, and supported financial Q&A.

- `executive` lands directly in the cockpit and can inspect sources and download its board pack.
- `manager` and `supervisor` have **Executive cockpit** in the sidebar and can take ownership of
  exceptions, set due dates and record next actions. Review updates are audited; they never settle
  invoices or hide still-active financial exceptions.
- Other staff and customer accounts have no cockpit navigation or API access. All demo passwords
  remain `Cement@2026!` (never use the demo credentials in production).

Revenue targets come from the latest approved monthly budget. Gross contribution is posted net
revenue less recorded standard cost of sales; incomplete costs are flagged. Forecasts start with
current GHS cash/bank/MoMo ledger balances and use open invoices and posted supplier bills, with
explicit collection-rate and delay assumptions. Future sales, payroll, taxes and unrecorded
obligations are excluded. Operational exceptions and balances are current; period metrics use the
chosen dates. Source drawers show up to 100 records, customer analysis up to 100 customers, and
exception queues are capped by category. The board PDF states its own row limits.

**Ask Golden Cement** uses bounded, calculated question matching with sources and dates. It has no
external AI dependency, does not transmit financial data to an AI provider, and explicitly declines
unsupported questions. It is not a general-purpose forecasting or conversational model.

### Distributor business lounge

The distributor portal now includes a personal home dashboard, recorded truck-stage board, interactive order journey, purchase charts with source orders, and credit/wallet planning. Updates refresh from recorded order events; truck stages are not GPS positions. Monthly charts group confirmed-through-closed orders by scheduled/requested month; product mix excludes tax and delivery charges.

Notifications read state, named order favourites, preferred sites/trucks, and animation preferences are stored per signed-in user in `sales.portal_preferences` (migration V21). Favourites copy an existing order and always use a fresh server quote before submission. Ordering actions remain restricted to owners and buyers.

Unfinished order forms are recovered from browser storage scoped to the user and distributor. Local drafts remain on that device; completed orders and preferences live on the server. Submission requires a current quote and an explicit review. Claim evidence supports previews, upload progress, and retrying remaining attachments without creating a second claim in the same dialog. The mobile portal has thumb-friendly quick navigation and honors reduced-motion preferences.

### Sales intelligence

Sales Manager and Sales Officer accounts can open **Sales → Sales intelligence** for pipeline source orders, monthly target recovery scenarios, forecast snapshots, distributor health, prioritised actions, relationship history, prospect stages, coaching, field visits, alerts, and named views. Officers are scoped to their assigned accounts; coaching notes are visible only to their authoring manager and named officer.

Forecast categories are separate recorded volumes: confirmed fulfillment, approved/credit-held likely business, and submitted potential. They are not weighted predictions or collected revenue. Snapshots compare with current dispatched actuals and follow current territory assignments. Recovery planning assumes Monday–Friday working days and does not deduct holidays. Distributor health compares consecutive 30-day windows; the decline threshold is 25%.

Prospects, coaching, forecast snapshots, preferences, visit notes, optional location and photos are persisted through migration V22. Field text drafts recover on the same device. Location is captured only on request; automated mapping/routing requires a mapping integration and reliable site coordinates. Photos are JPEG/PNG up to 5 MB.

### Distributor payments, pickup and utilities

Cashiers confirm reported payments in Receivables → Payment notices. Payment references are retained on notices and linked receipts; the tracking field filters the selected status by reference, receipt number or order number. Confirmed payments queue notices for assigned drivers and weighbridge operators when the order is confirmed or loading. Sales release queues loading instructions as well. SMS and email delivery use the configured notification outbox and gateways.

Manual loading supports multiple selected loading slips (`slipIds` on `POST /api/v1/sales/orders/{id}/mark-loaded`); the older single `slipId` request remains supported. Every selected truck is validated, then the batch dispatches in one transaction. Other trucks remain open for later pickup; weighbridge dispatch continues per truck. Bagged cement can be ordered in whole bags, including partial truckloads. Bulk orders retain the configured whole-truck rule.

Distributor Account includes a private expense register for bills, truck funding, fuel, maintenance and other costs. Owners and accounts users record costs and mark them paid; other active distributor users can view them. Records include dates, references and truck registration. This is a cost register, not a payment transfer or general-ledger posting. It displays the latest 500 expenses. Migration V40 adds its storage.

The public registration form explains the existing document, contact, email verification and management approval requirements. Commercial minimums must be supplied by the business; no new minimum has been imposed.

### Shared platform and main-branch integration

This branch includes the current `main` shared shell, white-and-gold light theme, gold dark theme, branding, sign-in and HR integration. Finance and plant pages are mounted under **`/finance`**, including `/finance/receivables/notices` and `/finance/plant/dashboard`. HR source and deployment configuration from `main` live in `apps/hr`; see [the shared SSO guide](docs/shared-sso.md) for hosting details.

The cashier verification workspace, ordering in whole bags, per-truck loading, distributor expense register and extended weighbridge workflows are retained. This branch preserves its existing Flyway migration sequence through V40 so its current databases can upgrade without resetting data. It does not adopt `main`'s alternative numbering of the same V23–V35 migrations.

### Distributor approval and payment

Distributor orders go to the sales manager first. Submission creates a pro-forma marked **do not pay yet**; approval reprints it as an approved pro-forma to pay against. The only invoice is made as each truck leaves the plant. The distributor then pays and reports the reference, and the cashier verifies the actual incoming money before loading slips issue. Partial verified payments stay reserved; existing cleared account credit and explicit credit terms remain supported. The pro-forma charges nothing, so the cement is invoiced once, at dispatch. See [the order/payment flow](docs/order-payment-flow.md). Migration V54 refreshes stored order PDFs to their current approval stage while retaining old versions.

### Distributor stock and retailer orders

Distributors buy from Golden Cement and keep their own stock. **Portal → Stock** records the opening count, confirmed deliveries, counts, damage, outside sales and corrections. Owners set their retailer prices, stock to keep back and low-stock warnings. Confirming receipt adds the actual dispatched quantities; short or broken quantities claimed on that delivery are deducted. Every movement retains the balance after it.

Retailers sign in to their own home and order only from their distributor's free stock. Waiting and approved orders set bags aside immediately. Owners approve or decline orders on **Retailer orders**, then mark them collected or delivered to deduct the bags from the store. Declining or cancelling releases the reservation. Retailers' orders never enter Golden Cement's sales queue. Monthly retailer limits count waiting, approved and delivered orders; money limits require prices for every ordered product.

Owners manage retailer sign-ins, monthly limits and suspensions on **Retailers**. Retailers see their own orders and the distributor's prices, with no access to the distributor's finances or stock management. Earlier Golden Cement orders remain available through the Earlier orders link. Migration V50 moves pending retailer orders into the new flow and adds the distributor stock record.

The weighbridge receives sales clearance, slip validity dates and loading details. Payment amounts and balances are excluded from its operational API responses and screens.


### Retailer Accounts & Payments

**Portal → Your business → Retailer accounts** is the distributor's own collections desk. Retailers have **My account** in their sidebar and mobile menu. This trade book is separate from Golden Cement's receivables and ledger: the distributor is the seller and receives the retailer's money directly.

- **Billing details:** enter the distributor's trading name, contact details and bank/mobile money destinations. The owner must confirm the recipient details. The defaults are payment before collection, a 30% deposit when deposit terms are selected, and seven days for approved credit. Individual credit accounts need an explicit credit limit; monthly purchasing limits remain separate.
- **Invoices:** approving a priced retailer order issues an invoice with the distributor's own number series and snapshots of the seller, buyer, prices and payment terms. Earlier approved or delivered orders can be invoiced from their order detail. Unpriced orders must be replaced with orders at the distributor's configured prices before approval.
- **Payments:** retailers report bank/mobile money transfers, optionally attaching up to five JPEG, PNG or PDF files (5 MB each). Reports do not reduce balances until the owner verifies the actual incoming money. Owners can record cash received directly. Confirmed payments generate receipts; partial payments, payment splitting, account advances and later allocation across invoices are supported. Duplicate request keys and transaction references prevent duplicate reports; simultaneous confirmation does not create two receipts.
- **Handover:** prepaid, deposit and collection terms require the invoice's full balance to be cleared before stock leaves the store. Deposit progress is shown separately. Credit terms permit handover within the retailer's approved limit, provided there are no overdue invoices. Bank and mobile money transfers happen outside this application; provider settlement is not automatically verified.
- **Adjustments:** owners request credit notes, refunds or payment reversals. Another account owner must approve or reject them. Approved refunds reserve unused credit; the distributor returns the money outside the portal and records the actual payout method and reference before a refund document is available. Credit notes do not automatically return stock; record any physical return separately with a stock correction and reason.
- **Documents:** invoices, receipts, credit notes, paid-refund records and retailer trade cards have QR verification. Documents identify the seller and say **Official retailer of [distributor]**. This represents the distributor's appointment, not a Golden Cement endorsement. Issued PDFs are retained; QR checks show live cancellation, reversal or retailer suspension status. Statements include the full account history, with a running balance. Activity screens show the latest 200 records; account totals are calculated from the full history.

Migration **V51** adds the private retailer trade accounts, invoice snapshots, payment evidence, append-only allocations and approval records. Billing notifications use the existing notification outbox. Before using real collections, configure and confirm actual payment destinations under Billing details. There is no automatic fund transfer or posting into Golden Cement's financial ledger.
