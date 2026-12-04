import { financePath } from "../src/lib/paths";
import { expect, test, type Locator, type Page } from "@playwright/test";

async function signIn(page: Page, user: string, target: string) {
  await page.goto(financePath(`/api/auth/login?returnTo=${target}`));
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForLoadState("networkidle");
}
async function expectUncovered(item: Locator) {
  await item.scrollIntoViewIfNeeded();
  await expect(item).toBeInViewport();
  await expect.poll(() => item.evaluate(element => {
    const r = element.getBoundingClientRect();
    const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return !!top && element.contains(top);
  })).toBe(true);
}

test("customer profile actions stay above stats cards on desktop and phone", async ({ page }) => {
  await signIn(page, "manager", "/customers");
  await page.locator("tbody tr").first().click();
  await page.waitForURL(/\/customers\/.+/);
  await page.waitForLoadState("networkidle");
  for (const viewport of [{ width: 1440, height: 1000 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport);
    for (const mode of ["light", "dark"]) {
      await page.getByRole("button", { name: `Use ${mode} mode` }).click();
      await page.getByRole("button", { name: "More", exact: true }).click();
      const menu = page.getByRole("menu");
      await expect(menu).toBeVisible();
      const items = menu.getByRole("menuitem");
      for (let i = 0; i < await items.count(); i++) await expectUncovered(items.nth(i));
      await page.screenshot({ path: `/private/tmp/customer-menu-${mode}-${viewport.width}.png` });
      await menu.getByRole("menuitem", { name: "Edit details" }).click();
      const dialog = page.getByRole("dialog", { name: /^Edit / });
      await expect(dialog).toBeVisible();
      await dialog.getByRole("button", { name: "Cancel", exact: true }).click();
      await expect(dialog).not.toBeVisible();
    }
  }
});

test("customer selectors escape scroll containers and stay usable inside dialogs", async ({ page }) => {
  await signIn(page, "officer", "/receivables/receipts?new=1");
  const dialog = page.getByRole("dialog", { name: "Record a receipt" });
  await expect(dialog).toBeVisible();
  const list = page.getByRole("listbox", { name: "Customers", exact: true });
  await expect(list.getByRole("option").first()).toBeVisible();
  const last = list.getByRole("option").last();
  await expectUncovered(last);
  await last.click();
  await expect(list).not.toBeVisible();
  await expect(dialog).toBeVisible();
  for (const viewport of [{ width: 1440, height: 650 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport);
    await dialog.getByRole("button").filter({ hasText: /CUS-/ }).click();
    await expect(list.getByRole("option").first()).toBeVisible();
    await expectUncovered(list.getByRole("option").last());
    const input = dialog.getByRole("combobox");
    await input.focus();
    await page.keyboard.press("Escape");
    await expect(list).not.toBeVisible();
    await expect(dialog).toBeVisible();
    await dialog.getByRole("button").filter({ hasText: /CUS-/ }).click();
    await input.press("ArrowDown");
    await expect(list).toBeVisible();
    await input.press("Enter");
    await expect(list).not.toBeVisible();
    await expect(dialog).toBeVisible();
  }
});

test("menus in invoice sheets render above the sheet and its overlay", async ({ page }) => {
  await signIn(page, "officer", "/billing/invoices");
  await page.locator("tbody tr").first().click();
  const sheet = page.getByRole("dialog");
  await expect(sheet).toBeVisible();
  await sheet.getByRole("button", { name: "More actions" }).click();
  const menu = page.getByRole("menu");
  await expect(menu).toBeVisible();
  const items = menu.getByRole("menuitem");
  for (let i = 0; i < await items.count(); i++) await expectUncovered(items.nth(i));
  await page.keyboard.press("Escape");
  await expect(menu).not.toBeVisible();
  await expect(sheet).toBeVisible();
});
