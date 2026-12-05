import { expect, test, type Page, type Request } from "@playwright/test";

// The owner's team page against fixed answers: add with a password, filter by the figure cards, change access,
// set a password, suspend with a reason, delete with the typed email, and suspend several at once.
const base = { active: true, primary_owner: false, last_seen_at: null, suspended_at: null, suspend_reason: null, suspended_by_name: null,
  invited_by_name: "Kwame Owner", added_by_golden_cement: false, orders_total: 0, orders_30d: 0, value_30d: "0", last_order_at: null, notices_30d: 0,
  last_notice_at: null, status: "ACTIVE", last_seen: null, online: false, sessions: 0, sign_in_known: true, created_at: "2026-11-20T10:00:00Z" };
const people = [
  { ...base, user_id: "owner", name: "Kwame Owner", email: "kwame@tema.gh", access: "OWNER", primary_owner: true, invited_by_name: null, added_by_golden_cement: true, online: true, orders_30d: 4, value_30d: "240000" },
  { ...base, user_id: "esi", name: "Esi Mensah", email: "esi@tema.gh", access: "BUYER", orders_30d: 6, value_30d: "360000", orders_total: 9 },
  { ...base, user_id: "kojo", name: "Kojo Antwi", email: "kojo@tema.gh", access: "ACCOUNTS", status: "INVITED" },
  { ...base, user_id: "ama", name: "Ama Badu", email: "ama@tema.gh", access: "VIEWER" },
];
const team = { access: "OWNER", me: "owner", mainOwner: true, seats: { used: 4, limit: 20 }, people };

async function setup(page: Page, calls: { path: string; method: string; body: unknown }[]) {
  const record = (r: Request) => calls.push({ path: new URL(r.url()).pathname.replace("/api/bff/api/v1/portal/team", ""), method: r.method(), body: r.postDataJSON() });
  await page.route("**/api/bff/api/v1/portal/home", async (r) => { const res = await r.fetch(); r.fulfill({ json: { ...(await res.json()), access: "OWNER" } }); });
  await page.route("**/api/bff/api/v1/portal/team", (r) => {
    if (r.request().method() === "POST") {
      record(r.request());
      const body = r.request().postDataJSON();
      return r.fulfill({ json: { userId: "kofi", email: body.email.toLowerCase(), access: body.access, passwordSet: true, invitationSent: false, temporaryPassword: null } });
    }
    return r.fulfill({ json: team });
  });
  await page.route("**/api/bff/api/v1/portal/team/*/*", (r) => { record(r.request()); return r.fulfill({ status: 200, body: "" }); });
  await page.route("**/api/bff/api/v1/portal/team/esi", (r) => r.fulfill({ json: { person: people[1], orders: [], notices: [], history: [] } }));
  await page.goto("/api/auth/login?retry=1&returnTo=/portal/team");
  await page.locator("#username").fill("portal"); await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!"); await page.locator("#kc-login").click();
  await page.waitForURL("**/portal/team**");
}

test("the owner adds someone with a password and hands over the sign-in details", async ({ page }) => {
  const calls: { path: string; method: string; body: unknown }[] = [];
  await setup(page, calls);
  await page.getByRole("button", { name: "Add someone" }).first().click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Kofi");
  await dialog.getByLabel("Last name").fill("Boateng");
  await dialog.getByLabel("Email").fill("Kofi@Tema.gh");
  const add = dialog.getByRole("button", { name: "Add", exact: true });
  const password = dialog.getByLabel("Password", { exact: true });
  await password.fill("weakpass");
  await expect(dialog.getByRole("listitem").filter({ hasText: "A number" })).toContainText("(not yet)");
  await expect(add).toBeDisabled();
  await password.fill("Cement#Kofi2026");
  for (const rule of ["12 or more characters", "Capital and small letters", "A number", "A symbol"]) {
    await expect(dialog.getByRole("listitem").filter({ hasText: rule })).toContainText("(met)");
  }
  await expect(dialog.getByRole("radio", { name: /Retailer/ })).toBeChecked();
  await dialog.getByText("Accounts", { exact: true }).click();
  await add.click();
  await expect.poll(() => calls.length).toBe(1);
  expect(calls[0].body).toEqual({ firstName: "Kofi", lastName: "Boateng", email: "Kofi@Tema.gh", access: "ACCOUNTS", password: "Cement#Kofi2026" });
  const handover = page.getByRole("dialog", { name: "Kofi can sign in now" });
  await expect(handover).toContainText("kofi@tema.gh");
  await expect(handover).toContainText("Cement#Kofi2026");
});

test("figure cards filter, and the owner changes access, sets a password, suspends and deletes", async ({ page }) => {
  const calls: { path: string; method: string; body: unknown }[] = [];
  await setup(page, calls);
  await expect(page.getByText("Retailer", { exact: true }).first()).toBeVisible();
  // the main owner (themselves) can't be picked or changed
  await expect(page.getByRole("checkbox", { name: "Select Kwame Owner" })).toHaveCount(0);

  await page.getByText("Waiting to sign in", { exact: true }).first().click();
  await expect(page.getByText("1 person waiting for their first sign-in")).toBeVisible();
  await expect(page.getByRole("button", { name: "Esi Mensah", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Show all" }).click();

  await page.getByRole("button", { name: /Ama Badu is Viewer/ }).click();
  await page.getByRole("menuitem", { name: /Retailer/ }).click();
  await expect.poll(() => calls.find((c) => c.path === "/ama/access")?.body).toEqual({ access: "BUYER" });

  await page.getByRole("button", { name: "Actions for Esi Mensah" }).click();
  await page.getByRole("menuitem", { name: "Set a new password" }).click();
  const pw = page.getByRole("dialog", { name: "New password for Esi Mensah" });
  await pw.getByRole("button", { name: "Suggest one" }).click();
  const suggested = await pw.getByLabel("New password", { exact: true }).inputValue();
  expect(suggested).toMatch(/^(?=.*[A-Z])(?=.*[a-z])(?=.*\d)(?=.*[^A-Za-z0-9]).{14}$/);
  await pw.getByRole("button", { name: "Set password" }).click();
  await expect(page.getByRole("dialog", { name: "Password changed" })).toContainText(suggested);
  expect(calls.find((c) => c.path === "/esi/password")?.body).toEqual({ password: suggested });
  await page.getByRole("button", { name: "Done" }).click();

  await page.getByRole("button", { name: "Actions for Esi Mensah" }).click();
  await page.getByRole("menuitem", { name: "Suspend…" }).click();
  const sus = page.getByRole("dialog", { name: "Suspend Esi Mensah?" });
  await sus.getByRole("button", { name: "On leave" }).click();
  await sus.getByRole("button", { name: "Suspend" }).click();
  await expect.poll(() => calls.find((c) => c.path === "/esi/suspend")?.body).toEqual({ reason: "On leave" });
  await expect(page.locator("[data-sonner-toast]").filter({ hasText: "suspended" }).getByRole("button", { name: "Undo" })).toBeVisible();

  await page.getByRole("button", { name: "Actions for Kojo Antwi" }).click();
  await page.getByRole("menuitem", { name: "Delete…" }).click();
  const del = page.getByRole("dialog", { name: "Delete Kojo Antwi?" });
  const go = del.getByRole("button", { name: "Delete for good" });
  await expect(go).toBeDisabled();
  await del.getByRole("textbox").fill("KOJO@tema.gh");
  await go.click();
  await expect.poll(() => calls.find((c) => c.path === "/kojo/delete")?.body).toEqual({ confirm: "KOJO@tema.gh" });
});

test("several people suspended at once, from the bar that stays above the phone's menu", async ({ page }) => {
  const calls: { path: string; method: string; body: unknown }[] = [];
  await setup(page, calls);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("checkbox", { name: "Select Esi Mensah" }).check();
  await page.getByRole("checkbox", { name: "Select Ama Badu" }).check();
  const bar = page.getByRole("toolbar", { name: "Change the people you picked" });
  await expect(bar).toContainText("2 picked");
  const box = await bar.boundingBox();
  expect(box!.y + box!.height).toBeLessThanOrEqual(844 - 60);
  await bar.getByRole("button", { name: "Suspend" }).click();
  await page.getByRole("dialog", { name: "Suspend 2 people?" }).getByRole("button", { name: "Suspend" }).click();
  await expect.poll(() => calls.filter((c) => c.path.endsWith("/suspend")).map((c) => c.path).sort()).toEqual(["/ama/suspend", "/esi/suspend"]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
