import { financePath } from "../src/lib/paths";
import { expect, test } from "@playwright/test";

test("sidebar collapses, persists and stays accessible across desktop and mobile", async ({ browser }) => {
  test.setTimeout(120_000);
  for (const user of ["manager", "portal"]) {
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
    const page = await context.newPage();
    await page.goto(financePath(`/api/auth/login?returnTo=${user === "portal" ? "/portal" : "/settings"}`));
    await page.locator("#username").fill(user);
    await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
    await page.locator("#kc-login").click();
    await page.waitForURL(user === "portal" ? /\/portal$/ : /\/settings$/);
    await page.waitForLoadState("networkidle");
    const navigationLabel = user === "portal" ? "Invoices" : "Customers";
    const sidebar = page.locator("#desktop-sidebar");
    await page.getByRole("button", { name: "Collapse navigation", exact: true }).click();
    await expect(sidebar).toHaveAttribute("data-collapsed", "true");
    await expect.poll(() => sidebar.evaluate(element => Math.round(element.getBoundingClientRect().width))).toBe(76);
    await expect(sidebar.getByRole("link", { name: navigationLabel, exact: true })).toBeVisible();
    await sidebar.getByRole("link", { name: navigationLabel, exact: true }).hover();
    await expect(page.getByRole("tooltip", { name: navigationLabel, exact: true })).toBeVisible();
    await page.reload();
    await page.waitForLoadState("networkidle");
    await expect(sidebar).toHaveAttribute("data-collapsed", "true");
    await page.screenshot({ path: `/private/tmp/sidebar-${user}-collapsed.png` });
    const expand = page.getByRole("button", { name: "Expand navigation", exact: true });
    await expand.focus();
    await page.keyboard.press("Enter");
    await expect(sidebar).toHaveAttribute("data-collapsed", "false");
    await expect.poll(() => sidebar.evaluate(element => Math.round(element.getBoundingClientRect().width))).toBe(252);
    await page.getByRole("button", { name: "Collapse navigation", exact: true }).click();
    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole("button", { name: "Open navigation" }).click();
    const drawer = page.getByRole("dialog", { name: "Navigation menu" });
    await expect(drawer).toBeVisible();
    await expect.poll(() => drawer.evaluate(element => Math.round(element.getBoundingClientRect().left))).toBe(0);
    await expect(drawer.getByRole("link", { name: navigationLabel, exact: true })).toHaveText(navigationLabel);
    // Tab remains inside the modal; Escape restores focus to the mobile trigger.
    await page.keyboard.press("Shift+Tab");
    expect(await drawer.evaluate(element => element.contains(document.activeElement))).toBe(true);
    await page.keyboard.press("Escape");
    await expect(drawer).not.toBeVisible();
    await expect(page.getByRole("button", { name: "Open navigation" })).toBeFocused();
    await page.getByRole("button", { name: "Open navigation" }).click();
    await drawer.getByRole("link", { name: navigationLabel, exact: true }).click();
    await expect(drawer).not.toBeVisible();
    await page.getByRole("button", { name: "Open navigation" }).click();
    await expect.poll(() => drawer.evaluate(element => Math.round(element.getBoundingClientRect().left))).toBe(0);
    await expect(drawer.getByRole("link", { name: navigationLabel, exact: true })).toBeInViewport();
    await page.screenshot({ path: `/private/tmp/sidebar-${user}-mobile.png` });
    await page.setViewportSize({ width: 1440, height: 1000 });
    await expect(drawer).not.toBeVisible();
    await expect(sidebar).toHaveAttribute("data-collapsed", "true");
    expect(await page.evaluate(() => localStorage.getItem("pms-nav"))).toBe("collapsed");
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await context.close();
  }
});
