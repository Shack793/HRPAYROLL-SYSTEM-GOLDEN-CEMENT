import { expect, test, type Page } from "@playwright/test";

const PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";

async function login(page: Page, user: string, returnTo: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => !u.toString().includes("/realms/"));
}

function watch(page: Page) {
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  page.on("response", (r) => { if (r.url().includes("/api/bff/") && r.status() >= 500) errors.push(`${r.status()} ${r.url()}`); });
  return errors;
}

// A wide range, so the local data has sales in it.
const RANGE = "period=custom&from=2026-11-01&to=2026-12-24";

test("sales manager sees every sale: cards, filters, the list and one sale", async ({ page }) => {
  test.setTimeout(120_000);
  const errors = watch(page);
  await login(page, "salesmanager", "/sales");
  await expect(page.getByRole("heading", { name: "Sales overview" })).toBeVisible();
  await expect(page.locator(".sales-quick-nav")).toHaveCount(0);
  await expect(page.getByText("Every sale", { exact: true })).toBeVisible();

  // Today with nothing sold explains when a sale is made.
  const today = page.locator(".rt-empty");
  if (await today.count()) await expect(today).toContainText("truck leaves the gate");

  await page.goto(`/sales?${RANGE}`);
  await expect(page.locator(".rt-sum").first()).toBeVisible();
  const rows = page.locator(".rt-row");
  await expect(rows.first()).toBeVisible();
  await expect(page.getByRole("columnheader", { name: "Officer · payment" })).toBeVisible();

  // Search and a filter go into the address and show as chips.
  const name = (await rows.first().locator(".rt-name").innerText()).split(" ")[0];
  await page.getByRole("textbox", { name: "Search sales" }).fill(name);
  await expect(page).toHaveURL(new RegExp(`q=${name}`));
  await page.getByRole("combobox", { name: "Paid" }).selectOption("PAID");
  await expect(page).toHaveURL(/paid=PAID/);
  await expect(page.locator(".register-chip")).toHaveCount(2);
  await page.getByRole("button", { name: "Clear all" }).click();
  await expect(page.locator(".register-chip")).toHaveCount(0);

  // Enter on a row opens the sale, which says when it was sold.
  await rows.first().focus();
  await page.keyboard.press("Enter");
  const sale = page.getByRole("dialog");
  await expect(sale).toBeVisible();
  await expect(sale.locator(".sale-step").filter({ hasText: "Sold · invoiced" })).toBeVisible();
  const box = await sale.boundingBox();
  const vw = page.viewportSize()!.width;
  expect(Math.abs(box!.x + box!.width / 2 - vw / 2)).toBeLessThan(4);
  await page.keyboard.press("Escape");
  await expect(sale).toBeHidden();

  // Nothing spills sideways on a laptop or a phone.
  for (const width of [1100, 390]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1), `width ${width}`).toBe(true);
  }
  await page.setViewportSize({ width: 1280, height: 900 });

  // The export downloads the filtered list.
  const pdf = await page.request.get("/api/bff/api/v1/sales/register/export?format=pdf&from=2026-11-01&to=2026-12-24");
  expect(pdf.status()).toBe(200);
  expect(pdf.headers()["content-type"]).toContain("application/pdf");
  const csv = await page.request.get("/api/bff/api/v1/sales/register/export?format=csv&from=2026-11-01&to=2026-12-24");
  expect(csv.status()).toBe(200);
  expect(csv.headers()["content-type"]).toContain("text/csv");

  // The pipeline keeps today's queue and the team.
  await page.getByRole("tab", { name: /Pipeline and team/ }).click();
  await expect(page.getByText("Waiting for you")).toBeVisible();
  expect(errors).toEqual([]);
});

test("sales officer sees their own sales on My day", async ({ page }) => {
  test.setTimeout(90_000);
  const errors = watch(page);
  await login(page, "salesofficer", "/sales/day");
  await page.goto(`/sales/day?s_${RANGE.replaceAll("&", "&s_")}`);
  await expect(page.getByText("Every sale", { exact: true })).toBeVisible();
  await expect(page.getByRole("columnheader", { name: "Officer · payment" })).toHaveCount(0);
  const summary = await (await page.request.get("/api/bff/api/v1/sales/register/summary?from=2026-11-01&to=2026-12-24")).json();
  expect(summary.period.scope).toBe("MINE");
  expect(errors).toEqual([]);
});

test("cashiers cannot read the sales register", async ({ page }) => {
  await login(page, "cashier", "/finance/receivables/receipts");
  const r = await page.request.get("/api/bff/api/v1/sales/register");
  expect(r.status()).toBe(403);
});
