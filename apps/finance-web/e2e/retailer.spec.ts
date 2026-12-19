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
  for (const path of ["summary", "statement", "expenses", "stock"]) {
    expect((await page.request.get(`/api/bff/api/v1/portal/${path}`)).status(), path).toBeGreaterThanOrEqual(400);
  }
  expect((await page.request.get("/api/bff/api/v1/portal/team")).status()).toBeGreaterThanOrEqual(400);
  await page.goto("/portal/account");
  await page.waitForURL("**/portal/retailer");
  await page.goto("/portal/team");
  await page.waitForURL("**/portal/retailer");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole("heading", { name: /Good (morning|afternoon|evening)|My orders/ }).first()).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/retailer-home-mobile.png", fullPage: true, animations: "disabled" });
  await page.close();
});

async function stockForRetailer(owner: Page) {
  const stock = await (await owner.request.get("/api/bff/api/v1/portal/stock")).json();
  const product = stock.products.find((p: { uom: string }) => p.uom === "BAG");
  expect(product).toBeTruthy();
  const sku = encodeURIComponent(product.sku);
  const settings = await owner.request.put(`/api/bff/api/v1/portal/stock/${sku}`, { headers: CSRF, data: { price: "95", keepBack: "0", alertBelow: "20" } });
  expect(settings.ok(), await settings.text()).toBeTruthy();
  const counted = await owner.request.post("/api/bff/api/v1/portal/stock/count", { headers: CSRF, data: { lines: [{ sku: product.sku, counted: "1000" }], note: "Browser test opening count" } });
  expect(counted.ok(), await counted.text()).toBeTruthy();
  return product;
}

async function placeOrder(page: Page, product: { name: string }, quantity = "10") {
  await page.goto("/portal/order");
  const tile = page.getByRole("article", { name: product.name, exact: true });
  await expect(tile).toBeVisible();
  await expect(tile).toContainText("95");
  await tile.getByRole("textbox").fill(quantity);
  await page.getByRole("button", { name: /^Send to / }).click();
  const follow = page.getByRole("link", { name: "Follow this order" });
  await expect(follow).toBeVisible();
  const href = await follow.getAttribute("href");
  await follow.click();
  await expect(page.getByText(/^Waiting for /).first()).toBeVisible();
  const id = href!.split("/").pop()!;
  const detail = await (await page.request.get(`/api/bff/api/v1/portal/retailer-orders/${id}`)).json();
  return detail.order;
}

test("retailer stock orders reserve bags, stay unseen by sales, and return a decline reason", async ({ browser }) => {
  const owner = await ownerWithRetailer(browser);
  const product = await stockForRetailer(owner);
  const page = await browser.newPage();
  await retailerSignIn(page);
  const before = await (await page.request.get("/api/bff/api/v1/portal/shop")).json();
  const available = Number(before.products.find((p: { sku: string }) => p.sku === product.sku).available);
  const order = await placeOrder(page, product);
  const after = await (await page.request.get("/api/bff/api/v1/portal/shop")).json();
  expect(Number(after.products.find((p: { sku: string }) => p.sku === product.sku).available)).toBe(available - 10);
  await salesCantSee(browser, order.id, order.order_no);
  expect((await page.request.get("/api/bff/api/v1/portal/stock")).status()).toBeGreaterThanOrEqual(400);

  await owner.goto("/portal/retailer-orders");
  const row = owner.getByRole("article", { name: order.order_no, exact: true });
  await row.getByRole("button", { name: "Decline", exact: true }).click();
  const decline = owner.getByRole("dialog", { name: `Decline ${order.order_no}?` });
  await decline.getByRole("button", { name: "Call me about this order" }).click();
  await decline.getByRole("button", { name: "Decline", exact: true }).click();
  await expect.poll(async () => (await (await page.request.get(`/api/bff/api/v1/portal/retailer-orders/${order.id}`)).json()).order.status).toBe("DECLINED");
  await page.reload();
  await expect(page.getByText("Call me about this order").first()).toBeVisible();
  const freed = await (await page.request.get("/api/bff/api/v1/portal/shop")).json();
  expect(Number(freed.products.find((p: { sku: string }) => p.sku === product.sku).available)).toBe(available);
  await page.close();
  await owner.close();
});

test("owner approves and hands over an order, deducting stock with a permanent record", async ({ browser }) => {
  test.setTimeout(120_000);
  const owner = await ownerWithRetailer(browser);
  const product = await stockForRetailer(owner);
  const page = await browser.newPage();
  await retailerSignIn(page);
  const order = await placeOrder(page, product, "25");
  await owner.goto(`/portal/retailer-orders/${order.id}`);
  await owner.getByRole("button", { name: "Approve", exact: true }).click();
  await expect.poll(async () => (await (await owner.request.get(`/api/bff/api/v1/portal/retailer-orders/${order.id}`)).json()).order.status).toBe("APPROVED");
  const approved = await (await owner.request.get(`/api/bff/api/v1/portal/retailer-orders/${order.id}`)).json();
  const invoice = approved.invoice;
  expect(invoice.invoice_no).toBeTruthy();
  expect((await owner.request.post(`/api/bff/api/v1/portal/retailer-orders/${order.id}/hand-over`, { headers: CSRF, data: {} })).status()).toBe(422);

  // The retailer pays the distributor, uploads evidence, and receives a receipt only after verification.
  await page.goto(`/portal/retailer-billing/invoices/${invoice.id}`);
  await expect(page.getByText(/Official retailer of/)).toBeVisible();
  const invoiceView = await (await page.request.get(`/api/bff/api/v1/portal/retailer-billing/invoices/${invoice.id}`)).json();
  expect(invoiceView.owner).toBe(false);
  expect(Number(invoiceView.invoice.balance)).toBe(2375);
  await page.screenshot({ path: "test-results/retailer-invoice-before-payment.png", fullPage: true, animations: "disabled" });
  await page.getByRole("button", { name: "Report payment", exact: true }).click();
  const report = page.getByRole("dialog", { name: "Report your payment" });
  await report.getByLabel("Amount (GHS)", { exact: true }).fill("1000");
  const reference = `RETAIL-BANK-${Date.now()}`;
  await report.getByLabel("Payment reference number", { exact: true }).fill(reference);
  await report.getByLabel("Payment evidence (optional)", { exact: true }).setInputFiles({ name: "bank-transfer.png", mimeType: "image/png", buffer: Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9ZQmcAAAAASUVORK5CYII=", "base64") });
  await report.getByRole("button", { name: "Report payment", exact: true }).click();
  await expect(report).not.toBeVisible();
  const beforeVerification = await (await page.request.get(`/api/bff/api/v1/portal/retailer-billing/invoices/${invoice.id}`)).json();
  expect(Number(beforeVerification.invoice.balance)).toBe(2375);
  const reported = beforeVerification.payments.find((p: { reference: string }) => p.reference === reference);
  expect(reported.status).toBe("REPORTED");
  expect((await page.request.get(`/api/bff/api/v1/portal/retailer-billing/payments/${reported.id}/receipt.pdf`)).status()).toBe(422);

  await owner.goto(`/portal/retailer-billing?retailer=${order.retailer_id}&tab=payments`);
  await owner.getByRole("button").filter({ hasText: reference }).click();
  const check = owner.getByRole("dialog");
  await expect(check.getByRole("link", { name: "bank-transfer.png" })).toBeVisible();
  await check.getByRole("checkbox").check();
  await check.getByRole("button", { name: "Confirm received", exact: true }).click();
  await expect(check).not.toBeVisible();
  await expect.poll(async () => Number((await (await page.request.get(`/api/bff/api/v1/portal/retailer-billing/invoices/${invoice.id}`)).json()).invoice.balance)).toBe(1375);
  const receipt = await page.request.get(`/api/bff/api/v1/portal/retailer-billing/payments/${reported.id}/receipt.pdf`);
  expect(receipt.ok(), await receipt.text()).toBeTruthy();
  expect((await receipt.body()).subarray(0,4).toString()).toBe("%PDF");
  const pdf = await page.request.get(`/api/bff/api/v1/portal/retailer-billing/invoices/${invoice.id}/pdf`);
  expect(pdf.ok(), await pdf.text()).toBeTruthy();

  // The balance is paid in cash at collection; the owner records actual cash received.
  await owner.goto(`/portal/retailer-billing/invoices/${invoice.id}`);
  await owner.getByRole("button", { name: "Record payment", exact: true }).click();
  const cash = owner.getByRole("dialog", { name: "Record a retailer payment" });
  await cash.getByLabel("Payment method", { exact: true }).selectOption("CASH");
  await cash.getByRole("button", { name: "Record cash received", exact: true }).click();
  await expect(cash).not.toBeVisible();
  await expect(owner.getByText("This invoice is settled.")).toBeVisible();
  await page.reload();
  await expect(page.getByText("This invoice is settled.")).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/retailer-invoice-mobile.png", fullPage: true, animations: "disabled" });
  await page.goto("/portal/retailer-billing?tab=statement");
  await expect(page.getByRole("columnheader", { name: "Balance", exact: true })).toBeVisible();
  await expect(page.locator("main")).toContainText(invoice.invoice_no);
  await page.screenshot({ path: "test-results/retailer-statement-mobile.png", fullPage: true, animations: "disabled" });
  await owner.goto(`/portal/retailer-billing?retailer=${order.retailer_id}`);
  await expect(owner.getByRole("heading", { name: "Retailer accounts & payments" })).toBeVisible();
  await expect(owner.getByText("Official retailer of", { exact: false })).toBeVisible();
  await owner.screenshot({ path: "test-results/retailer-collections-desktop.png", fullPage: true, animations: "disabled" });
  await owner.goto(`/portal/retailer-orders/${order.id}`);
  await expect(owner.getByRole("button", { name: "Mark collected", exact: true })).toBeVisible();
  await owner.getByRole("button", { name: "Mark collected", exact: true }).click();
  await owner.getByRole("dialog").getByRole("button", { name: "Yes, collected" }).click();
  await expect.poll(async () => (await (await page.request.get(`/api/bff/api/v1/portal/retailer-orders/${order.id}`)).json()).order.status).toBe("DELIVERED");
  const stock = await (await owner.request.get("/api/bff/api/v1/portal/stock")).json();
  expect(Number(stock.products.find((p: { sku: string }) => p.sku === product.sku).inStock)).toBe(975);
  const moves = await (await owner.request.get(`/api/bff/api/v1/portal/stock/moves?sku=${encodeURIComponent(product.sku)}&kind=DELIVERED`)).json();
  expect(moves.items.some((m: { retailer_order_id: string; quantity: string }) => m.retailer_order_id === order.id && Number(m.quantity) === -25)).toBe(true);
  await owner.goto("/portal/stock");
  await expect(owner.getByRole("heading", { name: "Stock", exact: true })).toBeVisible();
  await expect(owner.getByRole("button", { name: /Count stock/ }).first()).toBeVisible();
  await expect(owner.getByText(product.name, { exact: true }).first()).toBeVisible();
  await owner.setViewportSize({ width: 390, height: 844 });
  expect(await owner.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await owner.screenshot({ path: "test-results/distributor-stock-mobile.png", fullPage: true, animations: "disabled" });
  await page.goto("/portal/retailer-orders");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole("heading", { name: /Good (morning|afternoon|evening)|My orders/ }).first()).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: "test-results/retailer-orders-mobile.png", fullPage: true, animations: "disabled" });
  await page.close();
  await owner.close();
});
