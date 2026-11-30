import { financePath } from "../src/lib/paths";
import { expect, test } from "@playwright/test";

test("every workspace, staff and customer, uses the same 95% width", async ({ browser }) => {
  test.setTimeout(180_000);
  for (const username of ["manager", "officer", "cashier", "credit", "supervisor", "auditor", "executive", "sysadmin", "portal"]) {
    const context = await browser.newContext({ viewport: { width: 1920, height: 1080 } });
    const page = await context.newPage();
    const staffRequests: string[] = [];
    page.on("request", request => {
      if (username === "portal" && /\/api\/bff\/api\/v1\/(approvals|billing|customers|command-centre|live)\b/.test(request.url())) staffRequests.push(request.url());
    });
    await page.goto(financePath(`/api/auth/login?returnTo=${username === "portal" ? "/portal" : "/"}`));
    await page.locator("#username").fill(username);
    await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
    await page.locator("#kc-login").click();
    await expect(page.locator(".workspace-header")).toBeVisible();
    await page.waitForLoadState("networkidle");
    await expect(page.locator(".finance-sidebar").first()).toBeVisible();
    const ratio = await page.locator(".workspace-main").evaluate(element => element.getBoundingClientRect().width / element.parentElement!.getBoundingClientRect().width);
    expect(ratio, username).toBeGreaterThanOrEqual(.949);
    expect(ratio, username).toBeLessThanOrEqual(.951);
    if (username === "portal") {
      await page.getByRole("link", { name: "Payments", exact: true }).click();
      await expect(page.getByRole("tab", { name: "Payments" })).toHaveAttribute("aria-selected", "true");
      await page.getByRole("link", { name: "Statement", exact: true }).click();
      await expect(page.getByRole("tab", { name: "Statement" })).toHaveAttribute("aria-selected", "true");
      await page.getByRole("tab", { name: /^Invoices/ }).click();
      await expect(page.getByRole("tab", { name: /^Invoices/ })).toHaveAttribute("aria-selected", "true");
      await page.screenshot({ path: "/private/tmp/portal-shared-shell.png", fullPage: true });
      expect(staffRequests).toEqual([]);
    }
    if (username === "manager" || username === "portal") {
      await page.setViewportSize({ width: 390, height: 844 });
      await expect(page.locator(".workspace-header")).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      await page.getByRole("button", { name: "Open navigation" }).click();
      await expect(page.getByRole("button", { name: "Close navigation" })).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(page.getByRole("button", { name: "Close navigation" })).toHaveCount(0);
    }
    await context.close();
  }
});
