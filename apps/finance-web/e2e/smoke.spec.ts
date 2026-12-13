import { expect, type Page, test } from "@playwright/test";

/**
 * Signs in through the real Keycloak page, opens every screen with live data, and fails on any
 * uncaught error, React error or failed API call. Screenshots go to SHOTS (if set) for review.
 */
const PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";
const SHOTS = process.env.SHOTS;

const STAFF_PAGES = [
  "/finance", "/finance/approvals", "/finance/reports", "/finance/reports/aged-receivables", "/finance/reports/income-statement", "/finance/reports/vat-return",
  "/finance/billing/unbilled", "/finance/billing/runs", "/finance/billing/invoices", "/finance/billing/corrections",
  "/finance/receivables/receipts", "/finance/receivables/allocation", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/finance/banking",
  "/finance/payables/suppliers", "/finance/payables/bills", "/finance/payables/runs",
  "/finance/ledger/journals", "/finance/ledger/trial-balance", "/finance/ledger/close", "/finance/ledger/accounts", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/settings", "/finance/audit",
];

async function signIn(page: Page, username: string, returnTo = "/") {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(username);
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === new URL(page.url()).origin && !u.pathname.startsWith("/realms"), { timeout: 20_000 }).catch(() => {});
  await page.waitForLoadState("networkidle");
}

function watch(page: Page) {
  const problems: string[] = [];
  page.on("pageerror", (e) => problems.push(`page error: ${e.message}`));
  page.on("console", (m) => {
    if (m.type() === "error" && !/Download the React DevTools|favicon|EventSource|net::ERR_ABORTED/.test(m.text())) problems.push(`console: ${m.text()}`);
  });
  page.on("response", (r) => {
    if (r.url().includes("/api/bff/") && r.status() >= 500) problems.push(`API ${r.status()}: ${r.url()}`);
  });
  return problems;
}

async function settle(page: Page) {
  await page.waitForLoadState("networkidle", { timeout: 15_000 }).catch(() => {});
  await page.waitForTimeout(600);
}

test("staff can open every screen without errors", async ({ page }) => {
  test.setTimeout(240_000);
  const problems = watch(page);
  // Who opens which page: the officer by default, the manager for these, and Settings as an executive
  // (since v1.0 settings belong to executives and system administrators, not finance managers).
  const managerPages = new Set(["/finance/credit", "/finance/ledger/close", "/finance/ledger/accounts", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/audit"]);
  const executivePages = new Set(["/finance/settings"]);
  const opener = (path: string) => (executivePages.has(path) ? "executive" : managerPages.has(path) ? "manager" : "officer");
  for (const username of ["officer", "manager", "executive"]) {
    await page.context().clearCookies();
    await signIn(page, username);
    if (username !== "executive") await expect(page.getByRole("heading", { name: "Command centre" })).toBeVisible();
    for (const path of STAFF_PAGES.filter(path => opener(path) === username)) {
      const before = problems.length;
      await page.goto(path);
      await settle(page);
      await expect(page).toHaveURL(url => url.pathname.replace(/\/$/, "") === path.replace(/\/$/, ""));
      await expect(page.locator("h1").first()).toBeVisible();
      if (SHOTS) await page.screenshot({ path: `${SHOTS}/staff${path.replace(/\//g, "_") || "_home"}.png`, fullPage: true });
      if (problems.length > before) problems.splice(before, 0, `--- on ${path}`);
    }
  }
  expect(problems, problems.join("\n")).toEqual([]);
});

test("detail panels and wizards open", async ({ page }) => {
  test.setTimeout(120_000);
  const problems = watch(page);
  await signIn(page, "officer");
  await page.goto("/finance/billing/invoices");
  await settle(page);
  await page.locator("tbody tr").first().click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await settle(page);
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/detail_invoice.png` });
  await page.keyboard.press("Escape");

  await page.goto("/finance/customers");
  await settle(page);
  await page.locator("tbody tr").first().click();
  await page.waitForURL(/\/customers\/.+/);
  await settle(page);
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/detail_customer.png`, fullPage: true });

  await page.goto("/finance/billing/runs?new=1");
  await settle(page);
  await page.getByRole("button", { name: "Preview" }).click();
  await settle(page);
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/wizard_run_preview.png` });

  await page.goto("/finance/receivables/receipts?new=1");
  await settle(page);
  await expect(page.getByRole("dialog", { name: "Record a receipt" })).toBeVisible();
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/dialog_receipt.png` });
  expect(problems, problems.join("\n")).toEqual([]);
});

test("a customer sees only the portal", async ({ page }) => {
  const problems = watch(page);
  await signIn(page, "portal", "/portal");
  await expect(page).toHaveURL(/\/portal/);
  await settle(page);
  await expect(page.getByText("Outstanding balance")).toBeVisible();
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/portal.png`, fullPage: true });
  await page.goto("/finance/billing/invoices");
  await expect(page).toHaveURL(/\/portal/);
  expect(problems, problems.join("\n")).toEqual([]);
});

test("dark mode renders the command centre", async ({ page }) => {
  await page.emulateMedia({ colorScheme: "dark" });
  await signIn(page, "manager");
  await settle(page);
  await expect(page.locator("html")).toHaveClass(/dark/);
  if (SHOTS) await page.screenshot({ path: `${SHOTS}/staff_home_dark.png`, fullPage: true });
});
