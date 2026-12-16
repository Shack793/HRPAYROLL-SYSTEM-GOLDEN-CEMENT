import { expect, test } from "@playwright/test";

// Expectations are independent of the UI policy: these are the roles' actual jobs.
// Finance managers, credit and the executive also see the sales order book (SALES_VIEW); cashiers and officers clear payment notices.
const accounts = [
  { user: "cashier", home: "/finance/receivables/receipts", routes: ["/finance/receivables/receipts", "/finance/receivables/allocation", "/finance/receivables/notices"] },
  { user: "executive", home: "/executive", routes: ["/executive", "/finance/reports", "/finance/settings", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team", "/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications", "/corporate", "/corporate/requests", "/corporate/licences"] },
  { user: "auditor", home: "/finance/reports", routes: ["/finance/reports", "/finance/audit"] },
  { user: "sysadmin", home: "/finance/settings", routes: ["/finance/approvals", "/finance/ledger/trial-balance", "/finance/ledger/accounts", "/finance/staff", "/finance/suppliers", "/finance/settings", "/finance/audit"] },
  { user: "credit", home: "/finance", routes: ["/finance", "/finance/approvals", "/finance/reports", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team"] },
  { user: "supervisor", home: "/finance", routes: ["/finance", "/executive", "/finance/approvals", "/finance/reports", "/finance/receivables/receipts", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/finance/ledger/trial-balance", "/finance/ledger/close", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/audit", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team"] },
  { user: "manager", home: "/finance", routes: ["/finance", "/executive", "/finance/approvals", "/finance/reports", "/finance/receivables/receipts", "/finance/customers", "/finance/credit", "/finance/wallets", "/finance/collections", "/finance/ledger/trial-balance", "/finance/ledger/close", "/finance/ledger/accounts", "/finance/costing", "/finance/budgets", "/finance/pricing", "/finance/audit", "/sales", "/sales/orders", "/sales/plan", "/sales/distributors", "/sales/claims", "/sales/team"] },
  { user: "officer", home: "/finance", routes: ["/finance", "/finance/approvals", "/finance/reports", "/finance/billing/unbilled", "/finance/billing/runs", "/finance/billing/invoices", "/finance/billing/corrections", "/finance/receivables/receipts", "/finance/receivables/allocation", "/finance/customers", "/finance/wallets", "/finance/collections", "/finance/banking", "/finance/payables/suppliers", "/finance/payables/bills", "/finance/payables/runs", "/finance/ledger/journals", "/finance/ledger/trial-balance", "/finance/receivables/notices"] },
  { user: "hse", home: "/operations/hse", routes: ["/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards"] },
  { user: "hsemanager", home: "/operations/hse", routes: ["/operations/hse", "/operations/hse/incidents", "/operations/hse/permits", "/operations/hse/risks", "/operations/hse/environment", "/operations/hse/standards"] },
  { user: "lab", home: "/operations/lab", routes: ["/operations/hse/report", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications"] },
  { user: "quality", home: "/operations/lab", routes: ["/operations/hse/report", "/operations/lab", "/operations/lab/samples", "/operations/lab/bags", "/operations/lab/specifications"] },
  { user: "corpaffairs", home: "/corporate", routes: ["/corporate", "/corporate/requests", "/corporate/licences"] },
  { user: "cahead", home: "/corporate", routes: ["/corporate", "/corporate/requests", "/corporate/licences"] },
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
      await expect(page.getByRole("heading", { name: "Distributor accounts", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "New distributor" })).toHaveCount(0);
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
