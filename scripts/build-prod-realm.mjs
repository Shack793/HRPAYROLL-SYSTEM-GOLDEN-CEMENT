#!/usr/bin/env node
/*
 * Builds infra/keycloak/realm-pms.prod.json from the development realm, then checks it.
 *
 * The production realm is the same sign-in design (theme, levels of authentication, password policy,
 * events, passkeys, scope mappings) without anything that only belongs on a workstation:
 *   - no demo people (service accounts stay) and no password-grant test client (finance-dev-cli);
 *   - every client secret, address and mail setting comes from the environment when Keycloak imports
 *     the file (${VAR} placeholders), never from git;
 *   - HTTPS everywhere (sslRequired=all) and the mail server over STARTTLS with a login.
 *
 *   node scripts/build-prod-realm.mjs           build and check
 *   node scripts/build-prod-realm.mjs --check   check the committed file only (CI)
 */
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const DEV = join(ROOT, "infra/keycloak/realm-pms.json");
const PROD = join(ROOT, "infra/keycloak/realm-pms.prod.json");

const SECRETS = {
  "hr-web": "HR_WEB_CLIENT_SECRET",
  "hr-role-admin": "HR_ROLE_ADMIN_CLIENT_SECRET",
  "finance-web": "FINANCE_WEB_CLIENT_SECRET",
  "finance-admin": "FINANCE_ADMIN_CLIENT_SECRET",
  "finance-api": "FINANCE_API_CLIENT_SECRET",
  "weighbridge-service": "WEIGHBRIDGE_CLIENT_SECRET",
  "weighbridge-entry": "WEIGHBRIDGE_ENTRY_CLIENT_SECRET",
  "weighbridge-exit": "WEIGHBRIDGE_EXIT_CLIENT_SECRET",
  "inventory-service": "INVENTORY_CLIENT_SECRET",
  "sales-service": "SALES_CLIENT_SECRET",
  "payments-service": "PAYMENTS_CLIENT_SECRET",
  "products-service": "PRODUCTS_CLIENT_SECRET",
};

function build() {
  const realm = JSON.parse(readFileSync(DEV, "utf8"));
  realm.sslRequired = "all";
  realm.users = realm.users.filter((u) => u.username.startsWith("service-account-"));
  realm.clients = realm.clients.filter((c) => c.clientId !== "finance-dev-cli");
  realm.scopeMappings = (realm.scopeMappings ?? []).filter((m) => m.client !== "finance-dev-cli");
  for (const c of realm.clients) {
    if (c.secret !== undefined) c.secret = `\${${SECRETS[c.clientId] ?? `${c.clientId.toUpperCase().replace(/-/g, "_")}_SECRET`}}`;
    c.directAccessGrantsEnabled = false;
    if (c.clientId === "hr-web") {
      c.rootUrl = "${APP_URL}";
      c.baseUrl = "/hr";
      c.redirectUris = ["${APP_URL}/hr/sso/keycloak/callback"];
      c.webOrigins = ["${APP_URL}"];
      c.attributes = {
        ...c.attributes,
        "post.logout.redirect.uris": "${APP_URL}/##${APP_URL}##${APP_URL}/hr/*",
        "backchannel.logout.url": "${APP_URL}/hr/sso/keycloak/backchannel-logout",
      };
    }
    if (c.clientId === "finance-web") {
      c.rootUrl = "${APP_URL}";
      c.baseUrl = "/";
      c.redirectUris = ["${APP_URL}/api/auth/callback"];
      c.webOrigins = ["${APP_URL}"];
      c.attributes = {
        ...c.attributes,
        "post.logout.redirect.uris": "${APP_URL}/",
        "backchannel.logout.url": "${APP_URL}/api/auth/backchannel-logout",
      };
    }
  }
  realm.smtpServer = {
    host: "${SMTP_HOST}", port: "${SMTP_PORT:587}", from: "${SMTP_FROM}", fromDisplayName: "Golden Cement Ghana Ltd.",
    replyTo: "${SMTP_REPLY_TO:}", ssl: "false", starttls: "true", auth: "true", user: "${SMTP_USER}", password: "${SMTP_PASSWORD}",
  };
  realm.attributes = { ...realm.attributes, frontendUrl: "${KC_FRONTEND_URL:}" };
  return realm;
}

function check(realm) {
  const text = JSON.stringify(realm);
  const problems = [];
  if (/dev-secret|Cement@2026|PmsDemo/i.test(text)) problems.push("development secrets, passwords or authenticator keys are present");
  if (realm.sslRequired !== "all") problems.push("sslRequired must be 'all'");
  for (const u of realm.users ?? []) if (!u.username.startsWith("service-account-")) problems.push(`demo user ${u.username}`);
  for (const c of realm.clients ?? []) {
    if (c.directAccessGrantsEnabled) problems.push(`${c.clientId} accepts passwords directly (direct access grants)`);
    if (c.fullScopeAllowed !== false) problems.push(`${c.clientId} has full scope`);
    if (c.secret && !/^\$\{[A-Z0-9_]+\}$/.test(c.secret)) problems.push(`${c.clientId} has a literal secret`);
    if (c.publicClient && c.clientId !== "account-console") problems.push(`${c.clientId} is a public client`);
    for (const uri of c.redirectUris ?? []) if (uri === "*" || /^(\$\{[A-Za-z0-9_]+\}|https?:\/\/[^/]+)\/\*$/.test(uri)) problems.push(`${c.clientId} accepts any redirect address (${uri})`);
    if ((c.webOrigins ?? []).includes("*")) problems.push(`${c.clientId} allows every web origin`);
    for (const uri of [...(c.redirectUris ?? []), ...(c.webOrigins ?? [])]) if (/localhost|127\.0\.0\.1/.test(uri)) problems.push(`${c.clientId} points at ${uri}`);
  }
  if (realm.bruteForceProtected !== true) problems.push("brute-force protection must be on");
  if (!(realm.failureFactor <= 10)) problems.push("failureFactor must be 10 or fewer");
  if (!realm.browserFlow || realm.browserFlow === "browser") problems.push("the levels-of-authentication browser flow is not in use");
  if (!realm.eventsEnabled || !realm.adminEventsEnabled) problems.push("sign-in and admin events must be on");
  if (!/passwordBlacklist/.test(realm.passwordPolicy ?? "")) problems.push("the password policy has no blocked-password list");
  return problems;
}

const checkOnly = process.argv.includes("--check");
const realm = checkOnly ? JSON.parse(readFileSync(PROD, "utf8")) : build();
const problems = check(realm);
if (problems.length) {
  console.error(`realm-pms.prod.json is not fit for production:\n  - ${problems.join("\n  - ")}`);
  process.exit(1);
}
if (!checkOnly) {
  writeFileSync(PROD, JSON.stringify(realm, null, 2) + "\n");
  console.log(`Wrote ${PROD.replace(ROOT + "/", "")}: ${realm.clients.length} clients, ${realm.users.length} service accounts, no demo data.`);
} else {
  console.log("realm-pms.prod.json: OK");
}
