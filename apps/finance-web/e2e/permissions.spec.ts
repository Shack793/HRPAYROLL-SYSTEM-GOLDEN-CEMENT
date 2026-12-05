import { financePath } from "../src/lib/paths";
import { expect, test } from "@playwright/test";

// Expectations are independent of the UI policy: these are the roles' actual jobs.
const accounts = [
  { user: "cashier", home: "/receivables/receipts", routes: ["/receivables/receipts", "/receivables/allocation"] },
  { user: "executive", home: "/executive", routes: ["/executive", "/reports", "/settings"] },
  { user: "auditor", home: "/reports", routes: ["/reports", "/audit"] },
  { user: "sysadmin", home: "/settings", routes: ["/approvals", "/ledger/trial-balance", "/ledger/accounts", "/staff", "/settings", "/audit"] },
  { user: "credit", home: "/", routes: ["/", "/approvals", "/reports", "/customers", "/credit", "/wallets", "/collections"] },
  { user: "supervisor", home: "/", routes: ["/", "/executive", "/approvals", "/reports", "/receivables/receipts", "/customers", "/credit", "/wallets", "/collections", "/ledger/trial-balance", "/ledger/close", "/costing", "/budgets", "/pricing", "/audit"] },
  { user: "manager", home: "/", routes: ["/", "/executive", "/approvals", "/reports", "/receivables/receipts", "/customers", "/credit", "/wallets", "/collections", "/ledger/trial-balance", "/ledger/close", "/ledger/accounts", "/costing", "/budgets", "/pricing", "/audit"] },
  { user: "officer", home: "/", routes: ["/", "/approvals", "/reports", "/billing/unbilled", "/billing/runs", "/billing/invoices", "/billing/corrections", "/receivables/receipts", "/receivables/allocation", "/customers", "/wallets", "/collections", "/banking", "/payables/suppliers", "/payables/bills", "/payables/runs", "/ledger/journals", "/ledger/trial-balance"] },
];

for (const account of accounts) {
  test(`${account.user} sees only their modules and cannot open unrelated pages or forms`, async ({ page }) => {
    test.setTimeout(90_000);
    const errors: string[] = [];
    page.on("pageerror", error => errors.push(error.message));
    await page.goto(financePath("/api/auth/login"));
    await page.locator("#username").fill(account.user);
    await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
    await page.locator("#kc-login").click();
    await page.waitForURL(url => url.origin === "http://localhost:3000" && url.pathname.replace(/\/$/, "") === financePath(account.home).replace(/\/$/, ""));
    await page.waitForLoadState("networkidle");
    const links = await page.locator("#desktop-sidebar nav a").evaluateAll(elements => elements.map(element => {
      const href = element.getAttribute("href") ?? "";
      return href.startsWith("/finance") ? href.slice("/finance".length) || "/" : href;
    }).sort());
    expect(links).toEqual([...account.routes].sort());
    // Search shortcuts must have the same role boundaries as the sidebar.
    await page.getByRole("button", { name: /Search anything/ }).click();
    if (!account.routes.includes("/billing/runs")) await expect(page.getByText("Start a billing run", { exact: true })).toHaveCount(0);
    if (!account.routes.includes("/customers")) await expect(page.getByText("Add a customer", { exact: true })).toHaveCount(0);
    await page.keyboard.press("Escape");
    const denied = ["/settings", "/billing/runs", "/credit", "/ledger/accounts", "/banking", "/payables/bills"].filter(route => !account.routes.includes(route));
    for (const route of denied.slice(0, 3)) {
      await page.goto(financePath(`${route}?new=1`));
      await expect(page).toHaveURL(url => url.pathname === financePath(account.home));
      await expect(page.getByRole("dialog")).toHaveCount(0);
    }
    if (["manager", "supervisor"].includes(account.user)) {
      await page.goto(financePath("/receivables/receipts?new=1"));
      await expect(page.getByRole("heading", { name: "Receipts", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "Record receipt", exact: true })).toHaveCount(0);
      await expect(page.getByRole("dialog", { name: "Record a receipt" })).toHaveCount(0);
    }
    if (account.user === "credit") {
      await page.goto(financePath("/customers?new=1"));
      await expect(page.getByRole("heading", { name: "Customers", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "New customer" })).toHaveCount(0);
      await expect(page.getByRole("dialog", { name: "Open a customer account" })).toHaveCount(0);
    }
    if (account.user === "executive") {
      await page.goto(financePath("/reports/income-statement"));
      await expect(page.getByRole("button", { name: "Excel", exact: true })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "CSV", exact: true })).toHaveCount(0);
      await page.goto(financePath("/"));
      await page.waitForLoadState("networkidle");
      await expect(page.locator(".workflow-step")).toHaveCount(0);
      await expect(page.locator('main a[href^="/finance/customers"],main a[href^="/finance/billing"],main a[href^="/finance/receivables"]')).toHaveCount(0);
    }
    if (["officer", "sysadmin"].includes(account.user)) {
      await page.goto(financePath("/approvals?tab=waiting"));
      await expect(page.getByRole("tab", { name: /Waiting for me/ })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "Approve", exact: true })).toHaveCount(0);
    }
    expect(errors).toEqual([]);
  });
}
