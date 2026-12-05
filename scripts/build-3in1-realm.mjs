#!/usr/bin/env node
/*
 * Builds the Keycloak realm for the shared 3-in-1 test server (HR + Finance + Plant).
 *
 * The base realm holds the demo people, roles and clients. This script keeps the demo people but:
 *   - gives every demo sign-in one shared test password and drops their authenticator secrets;
 *   - replaces every client secret;
 *   - removes the password-grant developer client;
 *   - points both web clients (hr-web and finance-web) at the 3-in-1 public URLs;
 *   - adds an HR-only demo sign-in (`employee`);
 *   - gives `manager` the plant supervisor role so one login opens all three workspaces.
 *
 * Output contains secrets. Write it outside the repository.
 *
 *   PORTAL_URL=https://gc3.example TEST_USER_PASSWORD=... FINANCE_WEB_CLIENT_SECRET=... \
 *     HR_WEB_CLIENT_SECRET=... node scripts/build-3in1-realm.mjs .local/3in1/realm-pms.json
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const out = process.argv[2];
if (!out) throw new Error('Usage: node scripts/build-3in1-realm.mjs <output.json>');

const need = (name) => {
  const v = process.env[name];
  if (!v) throw new Error(`Missing ${name}`);
  return v;
};

const portalUrl = need('PORTAL_URL').replace(/\/$/, '');
const financeUrl = (process.env.FINANCE_URL || `${portalUrl}/finance`).replace(/\/$/, '');
const password = need('TEST_USER_PASSWORD');
const SECRETS = {
  'finance-web': need('FINANCE_WEB_CLIENT_SECRET'),
  'finance-admin': need('FINANCE_ADMIN_CLIENT_SECRET'),
  'finance-api': need('FINANCE_API_CLIENT_SECRET'),
  'inventory-service': need('INVENTORY_CLIENT_SECRET'),
  'sales-service': need('SALES_CLIENT_SECRET'),
  'payments-service': need('PAYMENTS_CLIENT_SECRET'),
  'products-service': need('PRODUCTS_CLIENT_SECRET'),
  'weighbridge-service': need('WEIGHBRIDGE_CLIENT_SECRET'),
  'hr-web': need('HR_WEB_CLIENT_SECRET'),
};

const realm = JSON.parse(readFileSync(join(ROOT, 'infra/keycloak/realm-pms.json'), 'utf8'));
realm.sslRequired = 'external';
realm.displayName = 'Golden Cement Ghana Ltd. (3-in-1 test)';

realm.clients = realm.clients.filter((c) => c.clientId !== 'finance-dev-cli');
realm.scopeMappings = (realm.scopeMappings ?? []).filter((m) => m.client !== 'finance-dev-cli');

for (const c of realm.clients) {
  if (c.secret !== undefined) {
    if (!SECRETS[c.clientId]) throw new Error(`No test secret for client ${c.clientId}`);
    c.secret = SECRETS[c.clientId];
  }
  c.directAccessGrantsEnabled = false;
  if (c.clientId === 'finance-web') {
    c.rootUrl = financeUrl;
    c.baseUrl = '/';
    c.redirectUris = [`${financeUrl}/api/auth/callback`];
    c.webOrigins = [portalUrl];
    c.attributes = {
      ...c.attributes,
      'post.logout.redirect.uris': `${portalUrl}/*`,
      'backchannel.logout.url': `${financeUrl}/api/auth/backchannel-logout`,
    };
  }
  if (c.clientId === 'hr-web') {
    c.rootUrl = portalUrl;
    c.baseUrl = '/hr';
    c.redirectUris = [`${portalUrl}/hr/sso/keycloak/callback`];
    c.webOrigins = [portalUrl];
    c.attributes = {
      ...c.attributes,
      'post.logout.redirect.uris': `${portalUrl}/*`,
      'backchannel.logout.url': `${portalUrl}/hr/sso/keycloak/backchannel-logout`,
    };
  }
}

for (const u of realm.users) {
  if (u.username.startsWith('service-account-')) continue;
  u.credentials = [{ type: 'password', value: password, temporary: false }];
  u.requiredActions = [];
}

const manager = realm.users.find((u) => u.username === 'manager');
if (manager) {
  manager.realmRoles = Array.from(new Set([...(manager.realmRoles ?? []), 'operations_supervisor', 'hr_manager', 'employee']));
}

const employeeId = '9f1c2b3a-4d5e-4f60-8a71-2b3c4d5e6f70';
if (!realm.users.some((u) => u.username === 'employee')) {
  realm.users.push({
    id: employeeId,
    username: 'employee',
    email: 'employee@example.com',
    emailVerified: true,
    firstName: 'Demo',
    lastName: 'Employee',
    enabled: true,
    credentials: [{ type: 'password', value: password, temporary: false }],
    requiredActions: [],
    realmRoles: ['default-roles-pms'],
  });
}

realm.smtpServer = {
  ...realm.smtpServer,
  host: process.env.TEST_SMTP_HOST ?? 'mailpit',
  port: process.env.TEST_SMTP_PORT ?? '1025',
  from: 'no-reply@goldencement.test',
  fromDisplayName: 'Golden Cement Ghana Ltd. (3-in-1 test)',
  ssl: 'false',
  starttls: 'false',
  auth: 'false',
};

writeFileSync(out, JSON.stringify(realm, null, 2) + '\n', { mode: 0o600 });
const people = realm.users.filter((u) => !u.username.startsWith('service-account-')).map((u) => u.username);
console.log(`Wrote ${out}: ${realm.clients.length} clients, ${people.length} test sign-ins (${people.join(', ')}).`);
