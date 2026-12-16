import { createHmac, randomUUID } from "node:crypto";
import { expect, test, type Page, type APIRequestContext } from "@playwright/test";

const issuer = process.env.E2E_KEYCLOAK ?? "http://127.0.0.1:8180";
const password = "Violet$River49!Quartz";
let adminToken: string;
let userId: string;
let username: string;

function totp(base32: string) {
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  let bits = "";
  for (const character of base32.replace(/[\s=]/g, "").toUpperCase()) bits += alphabet.indexOf(character).toString(2).padStart(5, "0");
  const key = Buffer.from((bits.match(/.{8}/g) ?? []).map((byte) => parseInt(byte, 2)));
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const hash = createHmac("sha1", key).update(counter).digest();
  const offset = hash[hash.length - 1] & 15;
  return ((hash.readUInt32BE(offset) & 0x7fffffff) % 1000000).toString().padStart(6, "0");
}

async function login(page: Page, target = "/profile") {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(target)}`);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
}

test.beforeEach(async ({ request }) => {
  const token = await request.post(`${issuer}/realms/master/protocol/openid-connect/token`, { form: {
    grant_type: "password", client_id: "admin-cli", username: process.env.E2E_KC_ADMIN ?? "admin", password: process.env.E2E_KC_PASSWORD ?? "admin",
  } });
  expect(token.ok()).toBeTruthy();
  adminToken = (await token.json()).access_token;
  username = `enrollment.${randomUUID().slice(0, 8)}`;
  const headers = { authorization: `Bearer ${adminToken}` };
  const created = await request.post(`${issuer}/admin/realms/pms/users`, { headers, data: {
    username, firstName: "Enrollment", lastName: "Test", email: `${username}@pms.local`, enabled: true, emailVerified: true,
    credentials: [{ type: "password", value: password, temporary: false }], requiredActions: [],
  } });
  expect(created.status()).toBe(201);
  userId = created.headers().location.split("/").at(-1)!;
  const role = await request.get(`${issuer}/admin/realms/pms/roles/finance_officer`, { headers });
  expect(role.ok()).toBeTruthy();
  expect((await request.post(`${issuer}/admin/realms/pms/users/${userId}/role-mappings/realm`, { headers, data: [await role.json()] })).ok()).toBeTruthy();
});

test.afterEach(async ({ request }) => {
  if (userId) await request.delete(`${issuer}/admin/realms/pms/users/${userId}`, { headers: { authorization: `Bearer ${adminToken}` } });
});

test("profile setup stays in a modal, rejects wrong codes, enables a real authenticator and blocks replay", async ({ page }) => {
  await login(page);
  await expect(page.getByRole("heading", { name: "Profile", exact: true })).toBeVisible();
  await expect(page.getByText("Not set up", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Set up", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("img")).toBeVisible();
  await expect(page).toHaveURL(/\/profile$/);
  await dialog.getByRole("button", { name: /Can’t scan/ }).click();
  const secret = await dialog.locator("code").innerText();
  await dialog.getByRole("button", { name: "I've added it" }).click();
  const code = dialog.getByLabel("6-digit code");
  const valid = totp(secret);
  await code.fill(((Number(valid) + 100) % 1000000).toString().padStart(6, "0"));
  await dialog.getByRole("button", { name: "Verify and enable" }).click();
  await expect(dialog.getByRole("alert")).toContainText("That code didn't work");
  await dialog.getByLabel("Device name").fill("Test phone");
  await code.fill(totp(secret));
  await dialog.getByRole("button", { name: "Verify and enable" }).click();
  await expect(dialog.getByRole("heading", { name: "Two-factor authentication enabled" })).toBeVisible();
  await dialog.getByRole("button", { name: "Done", exact: true }).click();
  await expect(page.getByText("Enabled", { exact: true })).toBeVisible();
  await expect(page.getByText("Connected authenticators: Test phone")).toBeVisible();
  const replay = await page.request.post("/api/account/authenticator/verify", { headers: { "x-pms-csrf": "1" }, data: { id: "old", code: totp(secret) } });
  expect([403, 410]).toContain(replay.status());
});

test("mobile setup uses the wallet dialog frame and cancellation does not enable 2FA", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page);
  await page.getByRole("button", { name: "Set up", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("img")).toBeVisible();
  await expect.poll(async () => Math.round((await dialog.boundingBox())!.width)).toBe(358);
  await expect.poll(async () => Math.round((await dialog.boundingBox())!.y)).toBe(68);
  await expect(dialog).toHaveCSS("border-radius", "16px");
  await dialog.getByRole("button", { name: "Cancel", exact: true }).click();
  await expect(dialog).not.toBeVisible();
  const status = await page.request.get("/api/account/authenticator");
  expect((await status.json()).enabled).toBe(false);
  const refused = await page.request.post("/api/account/authenticator/begin", { data: {} });
  expect(refused.status()).toBe(403);
});

test("mandatory first sign-in uses a setup dialog and verifies with Keycloak", async ({ page, request }) => {
  await request.put(`${issuer}/admin/realms/pms/users/${userId}`, { headers: { authorization: `Bearer ${adminToken}` }, data: { requiredActions: ["CONFIGURE_TOTP"] } });
  await login(page);
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await expect(dialog.getByRole("img")).toBeVisible();
  await dialog.getByText("Can't scan the code?").click();
  const secret = await dialog.locator("#pms-setup-key").innerText();
  await dialog.getByRole("button", { name: "I have added it" }).click();
  await dialog.locator("#totp").fill(totp(secret));
  await dialog.getByRole("button", { name: "Verify and enable" }).click();
  await expect(page.getByRole("heading", { name: "Profile", exact: true })).toBeVisible();
  await expect(page.getByText("Enabled", { exact: true })).toBeVisible();
});

test("expired setup clears the key and offers a restart", async ({ page }) => {
  await login(page);
  await page.route("**/api/account/authenticator/begin", async (route) => {
    const response = await route.fetch();
    const body = await response.json();
    await route.fulfill({ response, json: { ...body, expiresIn: 1 } });
  });
  await page.getByRole("button", { name: "Set up", exact: true }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("alert")).toContainText("This setup has expired");
  await expect(dialog.getByRole("img")).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: "Start again" })).toBeVisible();
  await dialog.getByRole("button", { name: "Cancel", exact: true }).click();
  expect((await (await page.request.get("/api/account/authenticator")).json()).enabled).toBe(false);
});

test("adding another device requires confirmation with the existing authenticator", async ({ page }) => {
  await login(page);
  await expect(page.getByRole("heading", { name: "Profile", exact: true })).toBeVisible();
  const first = await (await page.request.post("/api/account/authenticator/begin", { headers: { "x-pms-csrf": "1" }, data: {} })).json();
  const enrollmentCode = totp(first.secret);
  const verified = await page.request.post("/api/account/authenticator/verify", { headers: { "x-pms-csrf": "1" }, data: { id: first.id, code: enrollmentCode, name: "First phone" } });
  expect(verified.ok()).toBeTruthy();
  await page.reload();
  await page.getByRole("button", { name: "Add another authenticator" }).click();
  await expect(page.getByRole("dialog").getByRole("alert")).toContainText("Confirm your sign-in");
  await page.getByRole("button", { name: "Confirm sign-in and continue" }).click();
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
  // Keycloak prevents reuse of the enrollment code for sign-in; wait for the next time slot.
  await expect.poll(() => totp(first.secret), { timeout: 35000, intervals: [1000] }).not.toBe(enrollmentCode);
  await page.locator("#otp").fill(totp(first.secret));
  await page.locator("#kc-otp-login-form button[type=submit]").click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("img")).toBeVisible();
  await dialog.getByRole("button", { name: /Can’t scan/ }).click();
  const second = await dialog.locator("code").innerText();
  await dialog.getByRole("button", { name: "I've added it" }).click();
  await dialog.getByLabel("6-digit code").fill(totp(second));
  await dialog.getByLabel("Device name").fill("Second phone");
  await dialog.getByRole("button", { name: "Verify and enable" }).click();
  await expect(dialog.getByRole("heading", { name: "Two-factor authentication enabled" })).toBeVisible();
  expect((await (await page.request.get("/api/account/authenticator")).json()).devices).toHaveLength(2);
});

async function makePortal(request: APIRequestContext) {
  const headers = { authorization: `Bearer ${adminToken}` };
  const portalUsers = await (await request.get(`${issuer}/admin/realms/pms/users?username=portal&exact=true`, { headers })).json();
  expect(portalUsers).toHaveLength(1);
  const portalUser = await (await request.get(`${issuer}/admin/realms/pms/users/${portalUsers[0].id}`, { headers })).json();
  const financeRole = await (await request.get(`${issuer}/admin/realms/pms/roles/finance_officer`, { headers })).json();
  await request.delete(`${issuer}/admin/realms/pms/users/${userId}/role-mappings/realm`, { headers, data: [financeRole] });
  const distributor = await (await request.get(`${issuer}/admin/realms/pms/roles/distributor`, { headers })).json();
  await request.post(`${issuer}/admin/realms/pms/users/${userId}/role-mappings/realm`, { headers, data: [distributor] });
  await request.put(`${issuer}/admin/realms/pms/users/${userId}`, { headers, data: { username, firstName: "Enrollment", lastName: "Test", email: `${username}@pms.local`, emailVerified: true, enabled: true, attributes: portalUser.attributes } });
}

test("distributors use the same setup modal inside their portal", async ({ page, request }) => {
  await makePortal(request);
  await login(page, "/portal/profile");
  await page.getByRole("button", { name: "Set up", exact: true }).click();
  await expect(page.getByRole("dialog").getByRole("img")).toBeVisible();
  await expect(page).toHaveURL(/\/portal\/profile$/);
  await page.getByRole("dialog").getByRole("button", { name: "Cancel", exact: true }).click();
  expect((await (await page.request.get("/api/account/authenticator")).json()).enabled).toBe(false);


});


test("a wallet-funded order verifies a real code in-page and retries without opening sign-in", async ({ page, request }) => {
  test.setTimeout(120000);
  await makePortal(request);
  await login(page, "/portal/profile");
  await expect(page.getByRole("heading", { name: "Profile", exact: true })).toBeVisible();
  const csrf = { "x-pms-csrf": "1" };
  const setup = await (await page.request.post("/api/account/authenticator/begin", { headers: csrf, data: {} })).json();
  const enrolledCode = totp(setup.secret);
  expect((await page.request.post("/api/account/authenticator/verify", { headers: csrf, data: { id: setup.id, code: enrolledCode, name: "Order confirmation phone" } })).ok()).toBeTruthy();
  const catalog = await (await page.request.get("/api/bff/api/v1/portal/catalog")).json();
  expect(catalog.length).toBeGreaterThan(0);
  const date = new Date(); date.setUTCDate(date.getUTCDate() + 1);
  const draft = await page.request.post("/api/bff/api/v1/portal/orders", { headers: csrf, data: {
    lines: [{ sku: catalog[0].sku, quantity: Number(catalog[0].perTruck ?? 600) }], collection: "PICKUP",
    requestedDate: date.toISOString().slice(0, 10), paymentMethod: "WALLET", submit: false,
  } });
  expect(draft.ok(), await draft.text()).toBeTruthy();
  const order = await draft.json();
  try {
    await page.goto(`/portal/orders/${order.id}`);
    const popups: unknown[] = [];
    const navigation: string[] = [];
    page.on("popup", (popup) => popups.push(popup));
    page.on("framenavigated", (frame) => { if (frame === page.mainFrame()) navigation.push(frame.url()); });
    await page.getByRole("button", { name: "Send for approval", exact: true }).click();
    const dialog = page.getByRole("dialog", { name: "Confirm it's you", exact: true });
    await expect(dialog.getByLabel("6-digit code")).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`/portal/orders/${order.id}$`));
    await dialog.getByRole("button", { name: "Cancel", exact: true }).click();
    expect((await (await page.request.get(`/api/bff/api/v1/portal/orders/${order.id}`)).json()).order.status).toBe("DRAFT");
    await page.getByRole("button", { name: "Send for approval", exact: true }).click();
    await dialog.getByLabel("6-digit code").fill(((Number(totp(setup.secret)) + 123) % 1000000).toString().padStart(6, "0"));
    await dialog.getByRole("button", { name: "Verify and continue" }).click();
    await expect(dialog.getByRole("alert")).toContainText("That code didn't work");
    await expect.poll(() => totp(setup.secret), { timeout: 35000, intervals: [1000] }).not.toBe(enrolledCode);
    const validCode = totp(setup.secret);
    await dialog.getByLabel("6-digit code").fill(validCode);
    const confirmation = page.waitForResponse((response) => response.url().endsWith("/api/account/authenticator/confirm") && response.request().method() === "POST");
    await dialog.getByRole("button", { name: "Verify and continue" }).click();
    const confirmed = await confirmation;
    expect(confirmed.ok(), await confirmed.text()).toBeTruthy();
    expect(await confirmed.json()).not.toHaveProperty("proof");
    await expect.poll(async () => (await (await page.request.get(`/api/bff/api/v1/portal/orders/${order.id}`)).json()).order.status).toBe("SUBMITTED");
    await expect(dialog).not.toBeVisible();
    expect(popups).toHaveLength(0);
    expect(navigation.filter((url) => url.includes("/api/auth/login") || url.includes("/realms/"))).toHaveLength(0);
    expect((await (await page.request.get("/api/bff/api/v1/portal/second-factor")).json()).confirmedUntil).toBeTruthy();
    const replay = await page.request.post("/api/account/authenticator/confirm", { headers: csrf, data: { code: validCode } });
    expect(replay.ok()).toBe(false);

    await page.goto("/portal/profile");
    await page.getByRole("button", { name: "Turn off", exact: true }).click();
    const remove = page.getByRole("dialog", { name: "Turn off authenticator?", exact: true });
    await expect(remove.getByText(/Payments from your wallet still require/)).toBeVisible();
    await remove.getByRole("button", { name: "Cancel", exact: true }).click();
    expect((await (await page.request.get("/api/account/authenticator")).json()).enabled).toBe(true);
    await page.getByRole("button", { name: "Turn off", exact: true }).click();
    await remove.getByLabel("6-digit code").fill(((Number(totp(setup.secret)) + 123) % 1000000).toString().padStart(6, "0"));
    await remove.getByRole("button", { name: "Turn off authenticator", exact: true }).click();
    await expect(remove.getByRole("alert")).toContainText("That code didn't work");
    expect((await (await page.request.get("/api/account/authenticator")).json()).enabled).toBe(true);
    await expect.poll(() => totp(setup.secret), { timeout: 35000, intervals: [1000] }).not.toBe(validCode);
    await remove.getByLabel("6-digit code").fill(totp(setup.secret));
    await remove.getByRole("button", { name: "Turn off authenticator", exact: true }).click();
    await expect(remove).not.toBeVisible();
    await expect(page.getByRole("button", { name: "Set up", exact: true })).toBeVisible();
    await expect(page.getByRole("button", { name: "Turn off", exact: true })).toHaveCount(0);
    expect((await (await page.request.get("/api/bff/api/v1/portal/second-factor")).json()).confirmedUntil).toBeNull();
    const disabled = await page.request.post("/api/account/authenticator/confirm", { headers: csrf, data: { code: totp(setup.secret) } });
    expect((await disabled.json()).code).toBe("AUTHENTICATOR_REQUIRED");
    const credentials = await (await request.get(`${issuer}/admin/realms/pms/users/${userId}/credentials`, { headers: { authorization: `Bearer ${adminToken}` } })).json();
    expect(credentials.some((credential: { type: string }) => credential.type === "password")).toBe(true);
    expect(credentials.some((credential: { type: string }) => credential.type === "otp")).toBe(false);
  } finally {
    await page.request.post(`/api/bff/api/v1/portal/orders/${order.id}/cancel`, { headers: csrf, data: { note: "Completed isolated modal confirmation test" } });
  }
});
