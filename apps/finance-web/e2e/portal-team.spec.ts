import { expect, test, type Page, type Request } from "@playwright/test";

// The owner's retailers page against fixed answers: add a retailer with approval and a monthly limit, approve what's
// waiting, change a retailer's rules, show prices, set a password, suspend with a reason, delete with the typed
// email, and change several retailers at once.
const base = { active: true, primary_owner: false, last_seen_at: null, suspended_at: null, suspend_reason: null, suspended_by_name: null,
  invited_by_name: "Kwame Owner", added_by_golden_cement: false, orders_total: 0, orders_30d: 0, value_30d: "0", last_order_at: null, notices_30d: 0,
  last_notice_at: null, status: "ACTIVE", last_seen: null, online: false, sessions: 0, sign_in_known: true, created_at: "2026-11-20T10:00:00Z",
  needs_approval: true, monthly_limit: null, limit_unit: null, orders_month: 0, tonnes_month: "0", value_month: "0", pending: 0 };
const people = [
  { ...base, user_id: "owner", name: "Kwame Owner", email: "kwame@tema.gh", access: "OWNER", primary_owner: true, invited_by_name: null, added_by_golden_cement: true, online: true },
  { ...base, user_id: "esi", name: "Esi Mensah", email: "esi@tema.gh", access: "BUYER", orders_month: 2, tonnes_month: "12", value_month: "21600", pending: 1, orders_total: 9,
    monthly_limit: "40", limit_unit: "TONNES" },
  { ...base, user_id: "kojo", name: "Kojo Antwi", email: "kojo@tema.gh", access: "BUYER", status: "INVITED" },
  { ...base, user_id: "ama", name: "Ama Badu", email: "ama@tema.gh", access: "BUYER", needs_approval: false },
];
const team = { access: "OWNER", me: "owner", mainOwner: true, seats: { used: 4, limit: 20 }, people, showPrices: false, pending: 1 };
const waiting = {
  order: { id: "o-1", orderNo: "SO-2612-0042", createdBy: "esi", createdName: "Esi Mensah", status: "DRAFT", reviewStatus: "PENDING", collection: "PICKUP",
    requestedDate: "2026-12-09", tonnes: "10", trucks: 1, total: "18000.00", reviewRequestedAt: "2026-12-05T09:00:00Z", updatedAt: "2026-12-05T09:00:00Z", notes: "Before noon please" },
  lines: [{ sku: "CEM-425R-50", description: "Golden 42.5R, 50 kg", quantity: "200", uom: "BAG", tonnes: "10", net: "15000.00" }],
  standing: { needsApproval: true, limitUnit: "TONNES", monthlyLimit: "40", tonnes: "12", value: "21600", orders: 2, percent: 30, remaining: "28" },
  datePassed: false,
};

type Call = { path: string; method: string; body: unknown };

async function setup(page: Page, calls: Call[]) {
  const record = (r: Request) => calls.push({ path: new URL(r.url()).pathname.replace("/api/bff/api/v1/portal", ""), method: r.method(), body: r.postDataJSON() });
  await page.route("**/api/bff/api/v1/portal/home", (r) => r.fulfill({ json: { access: "OWNER", retailer: false, approvals: 1, counts: {}, needsYou: [] } }));
  await page.route("**/api/bff/api/v1/portal/team", (r) => {
    if (r.request().method() === "POST") {
      record(r.request());
      const body = r.request().postDataJSON();
      return r.fulfill({ json: { userId: "kofi", email: body.email.toLowerCase(), access: "BUYER", passwordSet: true, invitationSent: false, temporaryPassword: null } });
    }
    return r.fulfill({ json: team });
  });
  await page.route("**/api/bff/api/v1/portal/team/*/*", (r) => { record(r.request()); return r.fulfill({ json: {} }); });
  await page.route("**/api/bff/api/v1/portal/team/esi", (r) => r.fulfill({ json: { person: people[1], orders: [], notices: [], history: [] } }));
  await page.route("**/api/bff/api/v1/portal/retailers/approvals", (r) => r.fulfill({ json: { pending: [waiting], decided: [] } }));
  await page.route("**/api/bff/api/v1/portal/retailers/approvals/*/*", (r) => { record(r.request()); return r.fulfill({ json: {} }); });
  await page.route("**/api/bff/api/v1/portal/retailers/settings", (r) => { record(r.request()); return r.fulfill({ json: { showPrices: true } }); });
  await page.goto("/api/auth/login?retry=1&returnTo=/portal/team");
  await page.locator("#username").fill("portal"); await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!"); await page.locator("#kc-login").click();
  await page.waitForURL("**/portal/team**");
}

test("the owner adds a retailer with approval and a monthly limit, and hands over the sign-in details", async ({ page }) => {
  const calls: Call[] = [];
  await setup(page, calls);
  await expect(page.getByRole("heading", { name: "Your retailers" })).toBeVisible();
  await page.getByRole("button", { name: "Add a retailer" }).first().click();
  const dialog = page.getByRole("dialog", { name: "Add a retailer" });
  await dialog.getByLabel("First name").fill("Kofi");
  await dialog.getByLabel("Last name").fill("Boateng");
  await dialog.getByLabel("Email").fill("Kofi@Tema.gh");
  const add = dialog.getByRole("button", { name: "Add retailer" });
  const password = dialog.getByLabel("Password", { exact: true });
  await password.fill("weakpass");
  await expect(add).toBeDisabled();
  await password.fill("Cement#Kofi2026");
  // nothing but retailers: no owner, accounts or viewer choices
  await expect(dialog.getByText("Accounts", { exact: true })).toHaveCount(0);
  await expect(dialog.getByRole("radio", { name: /I approve it first/ })).toBeChecked();
  await dialog.getByRole("tab", { name: "Tonnes" }).click();
  await dialog.getByLabel("Tonnes a month").fill("0");
  await expect(add).toBeDisabled();
  await dialog.getByLabel("Tonnes a month").fill("60");
  await add.click();
  await expect.poll(() => calls.length).toBe(1);
  expect(calls[0].body).toEqual({ firstName: "Kofi", lastName: "Boateng", email: "Kofi@Tema.gh", password: "Cement#Kofi2026", access: "RETAILER",
    needsApproval: true, monthlyLimit: "60", limitUnit: "TONNES" });
  const handover = page.getByRole("dialog", { name: "Kofi can sign in now" });
  await expect(handover).toContainText("kofi@tema.gh");
  await expect(handover).toContainText("Cement#Kofi2026");
});

test("the owner approves what's waiting, changes a retailer's rules, shows prices, sets a password, suspends and deletes", async ({ page }) => {
  const calls: Call[] = [];
  await setup(page, calls);
  // the main owner (themselves) is listed as an owner, never as a retailer to pick
  await expect(page.getByRole("checkbox", { name: "Select Kwame Owner" })).toHaveCount(0);
  await expect(page.getByText("Who runs this account")).toBeVisible();

  const approvals = page.locator("#approvals");
  await expect(approvals).toContainText("SO-2612-0042");
  await expect(approvals).toContainText("12 of 40 t this month");
  await approvals.getByRole("button", { name: "Approve" }).click();
  await expect.poll(() => calls.find((c) => c.path === "/retailers/approvals/o-1/approve")?.method).toBe("POST");

  await page.getByText("Waiting to sign in", { exact: true }).first().click();
  await expect(page.getByText("1 retailer waiting for their first sign-in")).toBeVisible();
  await expect(page.getByRole("button", { name: "Esi Mensah", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Show all" }).click();

  await page.getByRole("button", { name: /Esi Mensah's ordering rules/ }).click();
  const rules = page.getByRole("dialog", { name: "Ordering rules for Esi Mensah" });
  await expect(rules.getByLabel("Tonnes a month")).toHaveValue("40");
  await rules.getByText("Straight to Golden Cement", { exact: true }).click();
  await expect(rules.getByRole("radio", { name: /Straight to Golden Cement/ })).toBeChecked();
  await rules.getByRole("tab", { name: "No limit" }).click();
  await rules.getByRole("button", { name: "Save rules" }).click();
  await expect.poll(() => calls.find((c) => c.path === "/team/esi/rules")?.body).toEqual({ needsApproval: false, monthlyLimit: null, limitUnit: null });

  await page.getByRole("switch", { name: "Show prices to retailers" }).click();
  await expect.poll(() => calls.find((c) => c.path === "/retailers/settings")?.body).toEqual({ showPrices: true });

  await page.getByRole("button", { name: "Actions for Esi Mensah" }).click();
  await page.getByRole("menuitem", { name: "Set a new password" }).click();
  const pw = page.getByRole("dialog", { name: "New password for Esi Mensah" });
  await pw.getByRole("button", { name: "Suggest one" }).click();
  const suggested = await pw.getByLabel("New password", { exact: true }).inputValue();
  expect(suggested).toMatch(/^(?=.*[A-Z])(?=.*[a-z])(?=.*\d)(?=.*[^A-Za-z0-9]).{14}$/);
  await pw.getByRole("button", { name: "Set password" }).click();
  await expect(page.getByRole("dialog", { name: "Password changed" })).toContainText(suggested);
  expect(calls.find((c) => c.path === "/team/esi/password")?.body).toEqual({ password: suggested });
  await page.getByRole("button", { name: "Done" }).click();

  await page.getByRole("button", { name: "Actions for Esi Mensah" }).click();
  await page.getByRole("menuitem", { name: "Suspend…" }).click();
  const sus = page.getByRole("dialog", { name: "Suspend Esi Mensah?" });
  await sus.getByRole("button", { name: "On leave" }).click();
  await sus.getByRole("button", { name: "Suspend" }).click();
  await expect.poll(() => calls.find((c) => c.path === "/team/esi/suspend")?.body).toEqual({ reason: "On leave" });
  await expect(page.locator("[data-sonner-toast]").filter({ hasText: "suspended" }).getByRole("button", { name: "Undo" })).toBeVisible();

  await page.getByRole("button", { name: "Actions for Kojo Antwi" }).click();
  await expect(page.getByRole("menuitem", { name: /Make owner/ })).toHaveCount(0);
  await page.getByRole("menuitem", { name: "Delete…" }).click();
  const del = page.getByRole("dialog", { name: "Delete Kojo Antwi?" });
  const go = del.getByRole("button", { name: "Delete for good" });
  await expect(go).toBeDisabled();
  await del.getByRole("textbox").fill("KOJO@tema.gh");
  await go.click();
  await expect.poll(() => calls.find((c) => c.path === "/team/kojo/delete")?.body).toEqual({ confirm: "KOJO@tema.gh" });
});

test("several retailers changed at once, from the bar that stays above the phone's menu", async ({ page }) => {
  const calls: Call[] = [];
  await setup(page, calls);
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("checkbox", { name: "Select Esi Mensah" }).check();
  await page.getByRole("checkbox", { name: "Select Ama Badu" }).check();
  const bar = page.getByRole("toolbar", { name: "Change the retailers you picked" });
  await expect(bar).toContainText("2 picked");
  const box = await bar.boundingBox();
  expect(box!.y + box!.height).toBeLessThanOrEqual(844 - 60);
  // only Ama's orders change: Esi's already wait for approval, and Esi keeps her limit
  await bar.getByRole("button", { name: "Their orders…" }).click();
  await page.getByRole("menuitem", { name: "Wait for my approval" }).click();
  await expect.poll(() => calls.filter((c) => c.path.endsWith("/rules")).map((c) => [c.path, c.body])).toEqual([
    ["/team/ama/rules", { needsApproval: true, monthlyLimit: null, limitUnit: null }],
  ]);
  await bar.getByRole("button", { name: "Suspend" }).click();
  await page.getByRole("dialog", { name: "Suspend 2 people?" }).getByRole("button", { name: "Suspend" }).click();
  await expect.poll(() => calls.filter((c) => c.path.endsWith("/suspend")).map((c) => c.path).sort()).toEqual(["/team/ama/suspend", "/team/esi/suspend"]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
