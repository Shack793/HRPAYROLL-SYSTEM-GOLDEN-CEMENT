#!/usr/bin/env node
/*
 * Builds the Keycloak realm for a shared TEST server from the development realm.
 *
 * Unlike the production realm (no people at all), a test server needs the demo sign-ins, because the
 * demo data is tied to their fixed user IDs (sales officers' portfolios, the portal distributor). So it
 * keeps the demo users but:
 *   - gives every demo sign-in one shared test password (never the public development password) and
 *     drops their demo authenticator secrets;
 *   - replaces every client secret;
 *   - removes the password-grant developer client (finance-dev-cli);
 *   - points the web client, logout and e-mail at the test server.
 * The output holds secrets: write it outside the repository (the deploy script uses .local/test-server/).
 *
 *   TEST_APP_URL=https://… TEST_USER_PASSWORD=… FINANCE_WEB_CLIENT_SECRET=… … \
 *     node scripts/build-test-realm.mjs .local/test-server/realm-pms.json
 */
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const out = process.argv[2];
if (!out) throw new Error("Usage: node scripts/build-test-realm.mjs <output.json>");

const need = (name) => {
  const v = process.env[name];
  if (!v) throw new Error(`Missing ${name}`);
  return v;
};

const appUrl = need("TEST_APP_URL").replace(/\/$/, "");
const password = need("TEST_USER_PASSWORD");
const SECRETS = {
  "finance-web": need("FINANCE_WEB_CLIENT_SECRET"),
  "finance-admin": need("FINANCE_ADMIN_CLIENT_SECRET"),
  "finance-api": need("FINANCE_API_CLIENT_SECRET"),
  "inventory-service": need("INVENTORY_CLIENT_SECRET"),
  "sales-service": need("SALES_CLIENT_SECRET"),
  "payments-service": need("PAYMENTS_CLIENT_SECRET"),
  "products-service": need("PRODUCTS_CLIENT_SECRET"),
  "weighbridge-service": need("WEIGHBRIDGE_CLIENT_SECRET"),
};

const realm = JSON.parse(readFileSync(join(ROOT, "infra/keycloak/realm-pms.json"), "utf8"));
realm.sslRequired = "external";
realm.displayName = "Golden Cement Ghana Ltd.";

realm.clients = realm.clients.filter((c) => c.clientId !== "finance-dev-cli");
realm.scopeMappings = (realm.scopeMappings ?? []).filter((m) => m.client !== "finance-dev-cli");
for (const c of realm.clients) {
  if (c.secret !== undefined) {
    if (!SECRETS[c.clientId]) throw new Error(`No test secret for client ${c.clientId}`);
    c.secret = SECRETS[c.clientId];
  }
  c.directAccessGrantsEnabled = false;
  if (c.clientId === "finance-web") {
    c.rootUrl = appUrl;
    c.baseUrl = "/";
    c.redirectUris = [`${appUrl}/api/auth/callback`];
    c.webOrigins = [appUrl];
    c.attributes = {
      ...c.attributes,
      "post.logout.redirect.uris": `${appUrl}/*`,
      "backchannel.logout.url": `${appUrl}/api/auth/backchannel-logout`,
    };
  }
}

for (const u of realm.users) {
  if (u.username.startsWith("service-account-")) continue;
  u.credentials = [{ type: "password", value: password, temporary: false }];
  u.requiredActions = [];
}

realm.smtpServer = {
  ...realm.smtpServer,
  host: process.env.TEST_SMTP_HOST ?? "mailpit",
  port: process.env.TEST_SMTP_PORT ?? "1025",
  from: "no-reply@goldencement.test",
  fromDisplayName: "Golden Cement Ghana Ltd. (test)",
  ssl: "false",
  starttls: "false",
  auth: "false",
};

writeFileSync(out, JSON.stringify(realm, null, 2) + "\n", { mode: 0o600 });
const people = realm.users.filter((u) => !u.username.startsWith("service-account-")).map((u) => u.username);
console.log(`Wrote ${out}: ${realm.clients.length} clients, ${people.length} test sign-ins (${people.join(", ")}).`);
