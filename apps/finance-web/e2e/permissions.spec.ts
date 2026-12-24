import { expect, test } from "@playwright/test";

const HR = new URL("hr/dashboard", process.env.MODULE_CHOOSER_URL ?? `${process.env.APP_URL ?? "http://localhost:3000"}/`).toString();

// Expectations are independent of the UI policy: these are the roles' actual jobs.
// Finance managers, credit and the executive also see the sales order book (SALES_VIEW); cashiers and officers clear payment notices.
const accounts = [
  { user: "cashier", home: "/finance/receivables/receipts", routes: ["/finance/receivables/receipts", "/finance/receivables/allocation", "/finance/receivables/notices", "/procurement/requisitions", HR] },
  { user: "executive", home: "/executive", routes: ["/sales/complaints", "/executive", "/finance/reports", "/finance/settings", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team", "/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards", "/operations/hse/documents", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications", "/corporate", "/corporate/requests", "/corporate/licences", "/procurement", "/procurement/requisitions", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/procurement/suppliers", "/procurement/stock", "/finance/approvals", HR, "/procurement/delivery-appointments", "/finance/profitability"] },
  { user: "auditor", home: "/finance/reports", routes: ["/finance/reports", "/finance/audit", "/procurement", "/procurement/requisitions", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/procurement/suppliers", "/procurement/stock", HR, "/procurement/delivery-appointments"] },
  { user: "sysadmin", home: "/finance", routes: ["/finance", "/finance/approvals", "/finance/ledger/trial-balance", "/finance/ledger/accounts", "/finance/staff", "/finance/suppliers", "/finance/materials", "/finance/settings", "/finance/audit", "/procurement/requisitions", HR] },
  { user: "credit", home: "/finance", routes: ["/finance", "/finance/approvals", "/finance/reports", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team", "/procurement/requisitions", HR] },
  { user: "supervisor", home: "/finance", routes: ["/sales/complaints", "/finance", "/finance/approvals", "/finance/reports", "/finance/receivables/receipts", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/finance/ledger/trial-balance", "/finance/ledger/close", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/audit", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team", "/procurement/requisitions", HR, "/finance/profitability"] },
  { user: "manager", home: "/finance", routes: ["/sales/complaints", "/finance", "/finance/approvals", "/finance/reports", "/finance/receivables/receipts", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/finance/ledger/trial-balance", "/finance/ledger/close", "/finance/ledger/accounts", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/audit", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team", "/procurement", "/procurement/requisitions", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/procurement/suppliers", "/procurement/stock", "/finance/payables/advances", "/finance/payables/bills", "/finance/payables/received", "/finance/payables/suppliers", HR, "/procurement/delivery-appointments", "/finance/receivables/rebates", "/finance/payables/purchase-invoices", "/finance/profitability"] },
  { user: "officer", home: "/finance", routes: ["/finance", "/finance/approvals", "/finance/reports", "/finance/billing/unbilled", "/finance/billing/runs", "/finance/billing/invoices", "/finance/billing/corrections", "/finance/receivables/receipts", "/finance/receivables/allocation", "/finance/customers", "/finance/wallets", "/finance/collections", "/finance/banking", "/finance/payables/suppliers", "/finance/payables/bills", "/finance/payables/runs", "/finance/ledger/journals", "/finance/ledger/trial-balance", "/finance/receivables/notices", "/procurement/requisitions", "/procurement/invoices", "/finance/payables/advances", "/finance/payables/received", HR, "/procurement/delivery-appointments", "/finance/receivables/rebates", "/finance/payables/purchase-invoices", "/finance/profitability"] },
  { user: "hse", home: "/operations/hse", routes: ["/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards", "/operations/hse/documents", "/procurement/requisitions", HR] },
  { user: "hsemanager", home: "/operations/hse", routes: ["/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards", "/operations/hse/documents", "/procurement/requisitions", HR] },
  { user: "lab", home: "/operations/lab", routes: ["/operations/hse/report", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications", "/procurement/requisitions", HR, "/operations/mill-log"] },
  { user: "quality", home: "/operations/lab", routes: ["/operations/hse/report", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications", "/procurement/requisitions", HR, "/operations/mill-log"] },
  { user: "procurement", home: "/procurement", routes: ["/operations/hse/report", "/procurement", "/procurement/requisitions", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/procurement/suppliers", HR, "/procurement/stock", "/procurement/delivery-appointments"] },
  { user: "gm", home: "/management", routes: ["/operations", "/operations/appointments", "/operations/bulk", "/operations/gate", "/operations/weighbridge", "/operations/manual-records", "/operations/loading", "/operations/register", "/operations/warehouse", "/operations/production", "/operations/planning", "/operations/tracking", "/operations/routes", "/operations/fuel", "/operations/fleet", "/operations/supply", "/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards", "/operations/hse/documents", "/operations/hse/report", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications", "/procurement", "/procurement/requisitions", "/procurement/quotes", "/procurement/orders", "/procurement/receiving", "/procurement/invoices", "/procurement/suppliers", "/management", HR, "/procurement/stock", "/procurement/delivery-appointments", "/management/profitability", "/operations/mill-log"] },
  { user: "controlroom", home: "/operations/mill-log", routes: ["/operations/hse/report", "/operations/mill-log", "/procurement/requisitions", HR] },
  { user: "corpaffairs", home: "/corporate", routes: ["/corporate", "/corporate/requests", "/corporate/licences", "/procurement/requisitions", HR] },
  { user: "cahead", home: "/corporate", routes: ["/corporate", "/corporate/requests", "/corporate/licences", "/procurement/requisitions", HR] },
];

for (const account of accounts) {
  test(`${account.user} sees only their modules and cannot open unrelated pages or forms`, async ({ page }) => {
    test.setTimeout(90_000);
    const errors: string[] = [];
    page.on("pageerror", error => errors.push(error.message));
    await page.goto("/api/auth/login");
    await page.locator("#username").fill(account.user);
    await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
    await page.locator("#kc-login").click();
    await page.waitForURL(url => url.origin === "http://localhost:3000" && url.pathname.replace(/\/$/, "") === account.home.replace(/\/$/, ""));
    await page.waitForLoadState("networkidle");
    const links = await page.locator("#desktop-sidebar nav a").evaluateAll(elements => elements.map(element => {
      const href = element.getAttribute("href") ?? "";
      return href;
    }).sort());
    expect(links).toEqual([...account.routes].sort());
    // Search shortcuts must have the same role boundaries as the sidebar.
    await page.getByRole("button", { name: /Search anything/ }).click();
    if (!account.routes.includes("/finance/billing/runs")) await expect(page.getByText("Start a billing run", { exact: true })).toHaveCount(0);
    if (!account.routes.includes("/finance/customers")) await expect(page.getByText("Add a customer", { exact: true })).toHaveCount(0);
    await page.keyboard.press("Escape");
    const denied = ["/finance/settings", "/finance/billing/runs", "/finance/credit", "/finance/ledger/accounts", "/finance/banking", "/finance/payables/bills"].filter(route => !account.routes.includes(route));
    for (const route of denied.slice(0, 3)) {
      await page.goto(`${route}?new=1`);
      await expect(page).toHaveURL(url => url.pathname === account.home);
      await expect(page.getByRole("dialog")).toHaveCount(0);
    }
    if (["manager", "supervisor"].includes(account.user)) {
      await page.goto("/finance/receivables/receipts?new=1");
      await expect(page.getByRole("heading", { name: "Receipts", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "Record receipt", exact: true })).toHaveCount(0);
      await expect(page.getByRole("dialog", { name: "Record a receipt" })).toHaveCount(0);
    }
    if (account.user === "credit") {
      await page.goto("/finance/customers?new=1");
      await expect(page.getByRole("heading", { name: "Customers", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "New customer" })).toHaveCount(0);
      await expect(page.getByRole("dialog", { name: "Open a distributor account" })).toHaveCount(0);
    }
    if (account.user === "executive") {
      await page.goto("/finance/reports/income-statement");
      await expect(page.getByRole("button", { name: "Excel", exact: true })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "CSV", exact: true })).toHaveCount(0);
      await page.goto("/finance");
      await page.waitForLoadState("networkidle");
      await expect(page.locator(".workflow-step")).toHaveCount(0);
      await expect(page.locator('main a[href^="/finance/customers"],main a[href^="/finance/billing"],main a[href^="/finance/receivables"]')).toHaveCount(0);
    }
    if (["officer", "sysadmin"].includes(account.user)) {
      await page.goto("/finance/approvals?tab=waiting");
      await expect(page.getByRole("tab", { name: /Waiting for me/ })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "Approve", exact: true })).toHaveCount(0);
    }
    expect(errors).toEqual([]);
  });
}
