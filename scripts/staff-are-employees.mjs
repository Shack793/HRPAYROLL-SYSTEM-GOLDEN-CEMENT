#!/usr/bin/env node
/*
 * Every member of staff is an employee in HR & Payroll: gives the `employee` realm role to every sign-in that lacks it,
 * except distributor and retailer logins (and service accounts). Manage Staff does this for new and edited staff; this
 * brings the people who were there before up to date. Nothing else about anyone changes.
 *
 *   node scripts/staff-are-employees.mjs                 # local Keycloak: lists who would get it
 *   node scripts/staff-are-employees.mjs --apply         # ...and gives it
 *   KEYCLOAK_URL=https://id.example KEYCLOAK_ADMIN_PASSWORD=... node scripts/staff-are-employees.mjs --apply
 */
const base = (process.env.KEYCLOAK_URL ?? "http://localhost:8180").replace(/\/$/, "");
const realm = process.env.KEYCLOAK_REALM ?? "pms";
const apply = process.argv.includes("--apply");
const PORTAL = new Set(["distributor", "customer", "retailer"]);
const CUSTOMER_ATTRIBUTE = "customerId";

const token = await (async () => {
  const r = await fetch(`${base}/realms/master/protocol/openid-connect/token`, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "password", client_id: "admin-cli",
      username: process.env.KEYCLOAK_ADMIN ?? "admin", password: process.env.KEYCLOAK_ADMIN_PASSWORD ?? "admin",
    }),
  });
  if (!r.ok) throw new Error(`Keycloak admin sign-in failed (${r.status}) at ${base}`);
  return (await r.json()).access_token;
})();

async function call(path, method = "GET", body) {
  const r = await fetch(`${base}/admin/realms/${realm}${path}`, {
    method,
    headers: { authorization: `Bearer ${token}`, ...(body ? { "content-type": "application/json" } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!r.ok) throw new Error(`${method} ${path}: ${r.status} ${await r.text()}`);
  const text = await r.text();
  return text ? JSON.parse(text) : null;
}

const employee = await call("/roles/employee");
const users = await call("/users?first=0&max=5000");
const give = [];
let portal = 0, already = 0;
for (const u of users) {
  if (u.username.startsWith("service-account-")) continue;
  const roles = new Set((await call(`/users/${u.id}/role-mappings/realm`)).map((r) => r.name));
  if ([...roles].some((r) => PORTAL.has(r)) || u.attributes?.[CUSTOMER_ATTRIBUTE]?.length) { portal++; continue; }
  if (roles.has("employee")) { already++; continue; }
  const others = [...roles].filter((r) => r !== "offline_access" && r !== "uma_authorization" && !r.startsWith("default-roles-"));
  give.push({ u, others });
}

console.log(`${users.length} sign-ins: ${portal} distributor or retailer logins left alone, ${already} already employees, ${give.length} to make employees.`);
for (const { u, others } of give) console.log(`  ${u.username}${others.length ? ` (${others.join(", ")})` : " (no other role)"}${u.enabled ? "" : " [disabled]"}`);
if (!apply) {
  if (give.length) console.log("Nothing changed. Run again with --apply to give them the employee role.");
  process.exit(0);
}
for (const { u } of give) await call(`/users/${u.id}/role-mappings/realm`, "POST", [{ id: employee.id, name: employee.name }]);
console.log(`Gave the employee role to ${give.length} sign-in${give.length === 1 ? "" : "s"}.`);
