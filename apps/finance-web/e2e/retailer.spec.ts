import { expect, test, type Browser, type Page } from "@playwright/test";

// A real retailer, added by the distributor's owner ("portal"): their own home, no money and no account pages, an
// order without prices that waits for the owner, and the owner's decline coming back to them.
test.describe.configure({ mode: "serial" });

const OWNER_PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";
const EMAIL = "e2e.retailer@example.gh";
let handed = ""; // what the owner hands over: new each time (the sign-in service remembers the last five)
const CSRF = { "x-pms-csrf": "1" };

async function signIn(page: Page, username: string, password: string, returnTo: string) {
  await page.goto(`/api/auth/login?retry=1&returnTo=${returnTo}`);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
}

/** The owner signs in and makes sure the e2e retailer exists, is active, has no limit, and has the handed-over password. */
async function ownerWithRetailer(browser: Browser): Promise<Page> {
  handed = `Retail#Hand${Date.now()}x`;
  const owner = await browser.newPage();
  await signIn(owner, "portal", OWNER_PASSWORD, "/portal/team");
  await owner.waitForURL("**/portal/team**");
  const team = await (await owner.request.get("/api/bff/api/v1/portal/team")).json();
  const found = team.people.find((p: { email: string }) => p.email === EMAIL);
  if (!found) {
    const added = await owner.request.post("/api/bff/api/v1/portal/team", { headers: CSRF,
      data: { firstName: "Efua", lastName: "Retail", email: EMAIL, password: handed, access: "RETAILER" } });
    expect(added.ok(), await added.text()).toBeTruthy();
  } else {
    if (!found.active) expect((await owner.request.post(`/api/bff/api/v1/portal/team/${found.user_id}/resume`, { headers: CSRF, data: {} })).ok()).toBeTruthy();
    expect((await owner.request.put(`/api/bff/api/v1/portal/team/${found.user_id}/rules`, { headers: CSRF, data: { monthlyLimit: null, limitUnit: null } })).ok()).toBeTruthy();
    const reset = await owner.request.post(`/api/bff/api/v1/portal/team/${found.user_id}/password`, { headers: CSRF, data: { password: handed } });
    expect(reset.ok(), await reset.text()).toBeTruthy();
  }
  return owner;
}

/** Golden Cement's sales manager can neither find nor open the order: it is still the distributor's business. */
async function salesCantSee(browser: Browser, orderId: string, orderNo: string) {
  const sales = await browser.newPage();
  await signIn(sales, "salesmanager", OWNER_PASSWORD, "/sales");
  await sales.waitForURL("**/sales**");
  expect((await (await sales.request.get("/api/bff/api/v1/sales/orders?status=ALL")).json()).total).toBeGreaterThan(0); // they do see orders
  for (const status of ["ALL", "DRAFT", "ACTIVE"]) {
    const found = await (await sales.request.get(`/api/bff/api/v1/sales/orders?status=${status}&q=${orderNo}`)).json();
    expect(found.items, status).toHaveLength(0);
  }
  expect((await sales.request.get(`/api/bff/api/v1/sales/orders/${orderId}`)).status()).toBe(404);
  await sales.close();
}

/** First sign-in with the handed-over password, then their own (a new one each run). */
async function retailerSignIn(page: Page) {
  await signIn(page, EMAIL, handed, "/portal");
  const chosen = `Retail#${Date.now()}x`;
  const next = page.locator("#password-new");
  await next.or(page.locator(".overview-hero, main")).first().waitFor();
  if (await next.isVisible()) {
    await next.fill(chosen);
    await page.locator("#password-confirm").fill(chosen);
    await page.locator("input[type=submit], button[type=submit]").first().click();
  }
  await page.waitForURL("**/portal/retailer");
}

test("a retailer lands on their own home and never reaches the account's money", async ({ browser }) => {
  const owner = await ownerWithRetailer(browser);
  await owner.close();
  const page = await browser.newPage();
  await retailerSignIn(page);
  await expect(page.locator(".overview-hero h1, .overview-hero h2").first()).toHaveText(/^Good (morning|afternoon|evening), Efua$/);
  await expect(page.locator(".overview-hero")).not.toContainText("ordering through");
  const nav = page.getByRole("navigation").first();
  await expect(page.getByRole("link", { name: "My orders" }).first()).toBeVisible();
  await expect(nav.getByRole("link", { name: "Retailers" })).toHaveCount(0);
  await expect(nav.getByRole("link", { name: "Invoices" })).toHaveCount(0);
  for (const path of ["summary", "statement", "expenses"]) {
    expect((await page.request.get(`/api/bff/api/v1/portal/${path}`)).status(), path).toBe(403);
  }
  expect((await page.request.get("/api/bff/api/v1/portal/team")).status()).toBeGreaterThanOrEqual(400);
  await page.goto("/portal/account");
  await page.waitForURL("**/portal/retailer");
  await page.goto("/portal/team");
  await page.waitForURL("**/portal/retailer");
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/retailer-home-mobile.png", fullPage: true, animations: "disabled" });
  await page.close();
});

test("a retailer orders without prices, it waits for the owner unseen by sales, and the owner's decline comes back", async ({ browser }) => {
  const owner = await ownerWithRetailer(browser);
  // prices stay hidden unless the owner shows them
  expect((await owner.request.put("/api/bff/api/v1/portal/retailers/settings", { headers: CSRF, data: { showPrices: false } })).ok()).toBeTruthy();
  const page = await browser.newPage();
  await retailerSignIn(page);

  await page.goto("/portal/order");
  const product = page.locator(".portal-product").first();
  await expect(product).toBeVisible();
  await expect(product).not.toContainText("GH₵");
  await product.getByRole("button", { name: /One more truck/ }).click();
  await expect(page.getByText("Load", { exact: true })).toBeVisible();
  const send = page.getByRole("button", { name: /^Send to / });
  await expect(send).toBeEnabled();
  await send.click();
  const review = page.getByRole("dialog", { name: "Review your order" });
  await expect(review).toContainText("Paid by");
  await expect(review).not.toContainText("Total including tax");
  await review.getByRole("button", { name: "Confirm and send" }).click();
  await page.waitForURL(/\/portal\/orders\/[0-9a-f-]{36}/);
  const orderId = page.url().split("/portal/orders/")[1].split(/[?#]/)[0];
  await expect(page.getByText(/^Waiting for /).first()).toBeVisible();
  await expect(page.locator("main")).not.toContainText("GH₵");
  const orderNo = (await (await page.request.get(`/api/bff/api/v1/portal/orders/${orderId}`)).json()).order.orderNo as string;
  await salesCantSee(browser, orderId, orderNo);

  await owner.goto("/portal/team?show=approvals");
  const approvals = owner.locator("#approvals");
  await expect(approvals).toContainText(orderNo);
  const row = approvals.getByRole("listitem").filter({ hasText: orderNo });
  await row.getByRole("button", { name: "Decline" }).click();
  const decline = owner.getByRole("dialog", { name: `Decline ${orderNo}?` });
  await decline.getByRole("button", { name: "Talk to me first" }).click();
  await decline.getByRole("button", { name: "Decline" }).click();
  await expect(row.getByRole("button", { name: "Approve" })).toHaveCount(0); // it moves to "decided"
  await salesCantSee(browser, orderId, orderNo); // declined: still never reached Golden Cement

  await page.reload();
  await expect(page.getByText(/Declined by /).first()).toBeVisible();
  await expect(page.getByText("Talk to me first").first()).toBeVisible();
  await page.close();
  await owner.close();
});
