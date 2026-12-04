import { financePath } from "../src/lib/paths";
import { expect, type Page, test } from "@playwright/test";

const PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";

async function signIn(page: Page, user: string, returnTo = "/") {
  await page.goto(financePath(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`));
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#kc-login").click();
  await expect(page.locator(".workspace-header")).toBeVisible();
  await page.waitForLoadState("networkidle");
}

async function openProfileFromMenu(page: Page, name: string) {
  await page.locator("#desktop-sidebar").getByRole("button", { name: new RegExp(name) }).click();
  const items = page.getByRole("menuitem");
  // Profile sits directly beside Sign out.
  const labels = await items.allInnerTexts();
  expect(labels.indexOf("Sign out") - labels.indexOf("Profile")).toBe(1);
  await page.getByRole("menuitem", { name: "Profile" }).click();
}

async function setLastName(page: Page, lastName: string) {
  await page.getByRole("link", { name: "Edit name and email" }).click();
  await page.locator("#lastName").fill(lastName);
  await page.locator("input[type=submit], button[type=submit]").first().click();
  await page.waitForURL((url) => url.pathname === financePath("/profile"));
}

test("staff open their profile from the menu beside Sign out, at the shared workspace width", async ({ page }) => {
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await signIn(page, "officer");
  await openProfileFromMenu(page, "Abena Asante");
  await expect(page).toHaveURL(/\/profile$/);
  await expect(page.getByRole("heading", { name: "Profile", level: 1 })).toBeVisible();
  await expect(page.locator(".workspace-header")).toContainText("Profile");
  for (const section of ["Personal details", "Sign-in and security", "What you can open", "This session", "Appearance"]) {
    await expect(page.getByRole("heading", { name: section })).toBeVisible();
  }
  await expect(page.getByText("Finance officer", { exact: true }).first()).toBeVisible();
  // Only pages the officer may open are offered.
  const main = page.getByRole("main");
  await expect(main.getByRole("link", { name: "Billing runs" })).toBeVisible();
  await expect(main.getByRole("link", { name: "Settings" })).toHaveCount(0);
  const ratio = await page.locator(".workspace-main").evaluate((m) => m.getBoundingClientRect().width / m.parentElement!.getBoundingClientRect().width);
  expect(ratio).toBeGreaterThanOrEqual(0.949);
  expect(errors).toEqual([]);
});

test("name changes are made on Keycloak's page and come straight back", async ({ page }) => {
  test.setTimeout(90_000);
  await signIn(page, "officer", "/profile");
  try {
    await setLastName(page, "Asante-Mensah");
    await expect(page.getByText("Your details are updated")).toBeVisible();
    await expect(page).toHaveURL(/\/profile$/);
    await expect(page.getByText("Abena Asante-Mensah").first()).toBeVisible();
  } finally {
    await page.goto(financePath("/profile"));
    await setLastName(page, "Asante");
  }
  await expect(page.getByText("Abena Asante", { exact: true }).first()).toBeVisible();
});

test("cancelling a password change returns to the profile without signing out", async ({ page }) => {
  await signIn(page, "cashier", "/profile");
  await page.getByRole("link", { name: "Change password" }).click();
  await expect(page.locator("#password-new")).toBeVisible();
  await page.getByRole("button", { name: /cancel/i }).click();
  await page.waitForURL((url) => url.pathname === financePath("/profile"));
  await expect(page.getByText("Your password was not changed")).toBeVisible();
  await expect(page.getByRole("heading", { name: "Profile", level: 1 })).toBeVisible();
});

test("customers have their own profile inside the portal", async ({ page }) => {
  await signIn(page, "portal", "/portal");
  await openProfileFromMenu(page, "Dede Tetteh");
  await expect(page).toHaveURL(/\/portal\/profile$/);
  await expect(page.getByText("Tema Depot Distributors · CUS-00001")).toBeVisible();
  await expect(page.getByRole("heading", { name: "What you can open" })).toHaveCount(0);
  await page.goto(financePath("/profile"));
  await expect(page).toHaveURL(/\/portal$/);
});
