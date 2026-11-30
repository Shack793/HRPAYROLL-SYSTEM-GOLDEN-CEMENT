import { financePath } from "../src/lib/paths";
import { expect, type Page, test } from "@playwright/test";

async function signIn(page: Page, user: string, returnTo: string) {
  await page.goto(financePath(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`));
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await expect(page.locator(".workspace-header")).toBeVisible();
  await page.waitForLoadState("networkidle");
}

test("lists that had no search can now be searched and filtered", async ({ page }) => {
  test.setTimeout(120_000);
  await signIn(page, "manager", "/credit");
  // Credit desk: search narrows the rows, and is kept in the address.
  await page.getByPlaceholder("Customer, code or order").fill("Kumasi");
  await expect(page).toHaveURL(/q=Kumasi/);
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await expect(page.locator("tbody tr").first()).toContainText("Kumasi Building Supplies");

  // Trial balance: find an account; grand totals stay whole.
  await page.goto(financePath("/ledger/trial-balance"));
  await page.getByPlaceholder("Account code or name").fill("receivable");
  await expect(page.getByText("the totals below are for the whole trial balance")).toBeVisible();
  await expect(page.locator("tbody tr").filter({ hasText: "Trade receivables" })).toHaveCount(1);
  await expect(page.locator("tbody tr").filter({ hasText: "Cash on hand" })).toHaveCount(0);

  // Reports catalogue.
  await page.goto(financePath("/reports"));
  await page.getByPlaceholder(/Find a report/).fill("VAT");
  await expect(page.getByRole("link", { name: /VAT, NHIL and GETFund return/ })).toBeVisible();
  await expect(page.getByRole("link", { name: /Aged receivables/ })).toHaveCount(0);
});

test("bank lines are searched on the server, across every page", async ({ page }) => {
  await signIn(page, "officer", "/banking?status=");
  const lines = page.waitForResponse((r) => r.url().includes("/api/v1/banking/lines") && r.url().includes("q=VOLTA"));
  await page.getByPlaceholder("Narration, reference, customer or invoice").fill("VOLTA");
  await lines;
  await expect(page.locator("tbody tr").first()).toContainText(/VOLTA/i);
  await page.getByRole("tab", { name: "Money out" }).click();
  await expect(page).toHaveURL(/dir=OUT/);
});

test("customers can find an invoice in the portal", async ({ page }) => {
  await signIn(page, "portal", "/portal");
  const first = (await page.locator("tbody tr td").first().innerText()).trim();
  await page.getByPlaceholder("Invoice or order number").fill(first);
  await expect(page.locator("tbody tr")).toHaveCount(1);
  await page.getByPlaceholder("Invoice or order number").fill("");
  await page.getByRole("tab", { name: "Paid" }).click();
  await expect(page.locator("tbody tr").first()).toContainText("Paid");
});
