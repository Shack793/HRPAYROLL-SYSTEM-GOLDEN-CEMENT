#!/usr/bin/env node
/*
 * Brings an existing Keycloak realm up to date with a realm file, without resetting anyone.
 *
 * Keycloak imports a realm file only when the realm doesn't exist yet, so roles, users, clients and
 * role scopes added to infra/keycloak/realm-pms.json later never reach a running Keycloak on their own.
 * This adds what is missing and leaves everything that exists alone: no user, password, secret or
 * session is changed.
 *
 *   node scripts/sync-realm.mjs                      # local development Keycloak, infra/keycloak/realm-pms.json
 *   KEYCLOAK_URL=https://id.example KEYCLOAK_ADMIN_PASSWORD=... node scripts/sync-realm.mjs path/to/realm.json
 *
 * Adds: realm roles, clients and users missing from the realm (users get their roles and the password in
 * the file); realm and client roles missing from each client's role scope; client roles missing from service accounts.
 */
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const file = process.argv[2] ?? join(ROOT, "infra/keycloak/realm-pms.json");
const base = (process.env.KEYCLOAK_URL ?? "http://localhost:8180").replace(/\/$/, "");
const adminUser = process.env.KEYCLOAK_ADMIN ?? "admin";
const adminPassword = process.env.KEYCLOAK_ADMIN_PASSWORD ?? "admin";
const realm = JSON.parse(readFileSync(file, "utf8"));
const name = realm.realm ?? "pms";

const token = await (async () => {
  const r = await fetch(`${base}/realms/master/protocol/openid-connect/token`, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "password", client_id: "admin-cli", username: adminUser, password: adminPassword }),
  });
  if (!r.ok) throw new Error(`Keycloak admin sign-in failed (${r.status}) at ${base}`);
  return (await r.json()).access_token;
})();

async function call(path, method = "GET", body) {
  const r = await fetch(`${base}/admin/realms/${name}${path}`, {
    method,
    headers: { authorization: `Bearer ${token}`, ...(body ? { "content-type": "application/json" } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!r.ok) throw new Error(`${method} ${path}: ${r.status} ${await r.text()}`);
  const text = await r.text();
  return text ? JSON.parse(text) : null;
}

// 1. Roles, clients and users that don't exist yet.
const imported = await call("/partialImport", "POST", {
  ifResourceExists: "SKIP",
  roles: { realm: realm.roles?.realm ?? [], client: realm.roles?.client ?? {} },
  clients: realm.clients ?? [],
  users: realm.users ?? [],
});
const added = (imported.results ?? []).filter((x) => x.action === "ADDED").map((x) => `${x.resourceType.toLowerCase()} ${x.resourceName}`);
console.log(added.length ? `Added: ${added.join(", ")}` : "Roles, clients and users: nothing missing");

// 2. Each client's realm-role scope (which roles reach its tokens).
const realmRoles = new Map((await call("/roles?max=1000")).map((r) => [r.name, r]));
for (const m of realm.scopeMappings ?? []) {
  if (!m.client) continue;
  const [client] = await call(`/clients?clientId=${encodeURIComponent(m.client)}`);
  if (!client) continue;
  const have = new Set((await call(`/clients/${client.id}/scope-mappings/realm`)).map((r) => r.name));
  const missing = m.roles.filter((r) => !have.has(r) && realmRoles.has(r)).map((r) => ({ id: realmRoles.get(r).id, name: r }));
  if (missing.length) {
    await call(`/clients/${client.id}/scope-mappings/realm`, "POST", missing);
    console.log(`${m.client}: role scope now includes ${missing.map((r) => r.name).join(", ")}`);
  }
}

// 2b. Each client's client-role scope (which roles of finance-api and others reach its tokens).
for (const [roleClientId, mappings] of Object.entries(realm.clientScopeMappings ?? {})) {
  const [roleClient] = await call(`/clients?clientId=${encodeURIComponent(roleClientId)}`);
  if (!roleClient) continue;
  const available = new Map((await call(`/clients/${roleClient.id}/roles`)).map((r) => [r.name, r]));
  for (const m of mappings) {
    if (!m.client) continue;
    const [client] = await call(`/clients?clientId=${encodeURIComponent(m.client)}`);
    if (!client) continue;
    const have = new Set((await call(`/clients/${client.id}/scope-mappings/clients/${roleClient.id}`)).map((r) => r.name));
    const missing = m.roles.filter((r) => !have.has(r) && available.has(r)).map((r) => available.get(r));
    if (missing.length) {
      await call(`/clients/${client.id}/scope-mappings/clients/${roleClient.id}`, "POST", missing);
      console.log(`${m.client}: ${roleClientId} role scope now includes ${missing.map((r) => r.name).join(", ")}`);
    }
  }
}

// 3. Client roles on service accounts (what each integration may call).
for (const u of realm.users ?? []) {
  if (!u.username?.startsWith("service-account-") || !u.clientRoles) continue;
  const [user] = await call(`/users?username=${encodeURIComponent(u.username)}&exact=true`);
  if (!user) continue;
  for (const [clientId, roles] of Object.entries(u.clientRoles)) {
    const [client] = await call(`/clients?clientId=${encodeURIComponent(clientId)}`);
    if (!client) continue;
    const have = new Set((await call(`/users/${user.id}/role-mappings/clients/${client.id}`)).map((r) => r.name));
    const available = new Map((await call(`/clients/${client.id}/roles`)).map((r) => [r.name, r]));
    const missing = roles.filter((r) => !have.has(r) && available.has(r)).map((r) => available.get(r));
    if (missing.length) {
      await call(`/users/${user.id}/role-mappings/clients/${client.id}`, "POST", missing);
      console.log(`${u.username}: now has ${clientId} ${missing.map((r) => r.name).join(", ")}`);
    }
  }
}
console.log(`Realm ${name} at ${base} is up to date with ${file.replace(ROOT + "/", "")}.`);
