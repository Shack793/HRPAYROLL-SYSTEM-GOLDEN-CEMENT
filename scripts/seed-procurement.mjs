#!/usr/bin/env node
/*
 * Idempotently seeds the procurement demo account in an existing Keycloak realm.
 *
 * Creates procurement only when missing, ensures its procurement role, and leaves its password alone
 * unless PROCUREMENT_RESET_PASSWORD=true is explicitly set. Fresh realms get this user from
 * infra/keycloak/realm-pms.json; this script updates realms that already exist.
 *
 *   PROCUREMENT_PASSWORD='...' node scripts/seed-procurement.mjs
 *   KEYCLOAK_URL=https://id.example KEYCLOAK_ADMIN_PASSWORD=... PROCUREMENT_PASSWORD='...' \
 *     node scripts/seed-procurement.mjs
 *   PROCUREMENT_USERNAME=buyer PROCUREMENT_EMAIL=buyer@pms.local PROCUREMENT_FIRST_NAME=Procurement \
 *     PROCUREMENT_PASSWORD='...' node scripts/seed-procurement.mjs   (the same roles under another sign-in)
 */
const base = (process.env.KEYCLOAK_URL ?? 'http://localhost:8180').replace(/\/$/, '');
const realm = process.env.KEYCLOAK_REALM ?? 'pms';
const adminUser = process.env.KEYCLOAK_ADMIN ?? 'admin';
const adminPassword = process.env.KEYCLOAK_ADMIN_PASSWORD ?? 'admin';
const username = process.env.PROCUREMENT_USERNAME ?? 'procurement';
const email = process.env.PROCUREMENT_EMAIL ?? 'procurement@pms.local';
const firstName = process.env.PROCUREMENT_FIRST_NAME ?? 'Procurement';
const lastName = process.env.PROCUREMENT_LAST_NAME ?? 'Officer';
const roles = ['procurement_officer', 'employee'];
const resetPassword = process.env.PROCUREMENT_RESET_PASSWORD === 'true';
const local = ['localhost', '127.0.0.1', '[::1]'].includes(new URL(base).hostname);
const password = process.env.PROCUREMENT_PASSWORD ?? process.env.TEST_USER_PASSWORD
  ?? (local ? 'Cement@2026!' : undefined);

if (!password) {
  throw new Error('Set PROCUREMENT_PASSWORD (the demo/test sign-in password) before seeding a shared Keycloak.');
}

const token = await (async () => {
  const r = await fetch(`${base}/realms/master/protocol/openid-connect/token`, {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'password', client_id: 'admin-cli', username: adminUser, password: adminPassword }),
  });
  if (!r.ok) throw new Error(`Keycloak admin sign-in failed (${r.status}) at ${base}`);
  return (await r.json()).access_token;
})();

async function call(path, method = 'GET', body) {
  const r = await fetch(`${base}/admin/realms/${realm}${path}`, {
    method,
    headers: { authorization: `Bearer ${token}`, ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!r.ok) throw new Error(`${method} ${path}: ${r.status} ${await r.text()}`);
  const text = await r.text();
  return text ? JSON.parse(text) : null;
}

const available = new Map((await call('/roles?briefRepresentation=true&max=1000')).map((role) => [role.name, role]));
const missingRoles = roles.filter((name) => !available.has(name));
if (missingRoles.length) {
  throw new Error(`Realm ${realm} is missing roles: ${missingRoles.join(', ')}. Import/sync the current realm first.`);
}
if (available.has('default-roles-pms')) roles.push('default-roles-pms');

const findUser = async () => {
  const matches = await call(`/users?username=${encodeURIComponent(username)}&exact=true`);
  return matches.find((u) => u.username === username) ?? null;
};

let user = await findUser();
let created = false;
if (!user) {
  await call('/users', 'POST', {
    username,
    email,
    emailVerified: true,
    enabled: true,
    firstName,
    lastName,
    credentials: [{ type: 'password', value: password, temporary: false }],
    requiredActions: [],
  });
  user = await findUser();
  if (!user) throw new Error(`Keycloak did not return the newly created user ${username}`);
  created = true;
} else {
  const changes = {};
  if (user.email !== email) changes.email = email;
  if (!user.emailVerified) changes.emailVerified = true;
  if (!user.enabled) changes.enabled = true;
  if (user.firstName !== firstName) changes.firstName = firstName;
  if (user.lastName !== lastName) changes.lastName = lastName;
  if (Object.keys(changes).length) await call(`/users/${user.id}`, 'PUT', { ...user, ...changes });
}

if (resetPassword) {
  await call(`/users/${user.id}/reset-password`, 'PUT', { type: 'password', value: password, temporary: false });
}

const assigned = await call(`/users/${user.id}/role-mappings/realm`);
const have = new Set(assigned.map((role) => role.name));
const add = roles.filter((name) => !have.has(name)).map((name) => ({ id: available.get(name).id, name }));
if (add.length) await call(`/users/${user.id}/role-mappings/realm`, 'POST', add);

const roleNames = roles.filter((name) => have.has(name) || add.some((r) => r.name === name));
console.log(`${username} (${email}) ${created ? 'created' : 'already exists'}; realm roles: ${roleNames.join(', ')}.`);
console.log(created ? 'Password set on creation.'
  : resetPassword ? 'Password reset because PROCUREMENT_RESET_PASSWORD=true.'
    : 'Password unchanged.');
