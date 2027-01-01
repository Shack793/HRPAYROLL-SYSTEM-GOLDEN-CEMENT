import { type Browser, expect, type Page, test } from "@playwright/test";

const PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";
const NEW_PASSWORD = "Kente#Weave2026";

async function signIn(page: Page, user: string, password = PASSWORD, returnTo = "/") {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(password);
  await page.locator("#kc-login").click();
}

async function openStaff(page: Page) {
  await signIn(page, "sysadmin", PASSWORD, "/finance/staff");
  await expect(page.getByRole("heading", { name: "Manage Staff", level: 1 })).toBeVisible();
  await page.waitForLoadState("networkidle");
}

function row(page: Page, text: string) {
  return page.locator("tbody tr").filter({ hasText: text });
}

// The list pages at 15 people and test runs leave accounts behind, so narrow it to the person first.
async function find(page: Page, text: string) {
  await page.getByPlaceholder("Name, username, email or distributor").fill(text);
  await expect(row(page, text)).toHaveCount(1);
}

async function rowAction(page: Page, name: string, action: string) {
  await row(page, name).getByRole("button", { name: `Actions for ${name}` }).click();
  await page.getByRole("menuitem", { name: action }).click();
}

async function freshContext(browser: Browser) {
  const context = await browser.newContext();
  return { context, page: await context.newPage() };
}

test("finance managers do not have Manage Staff", async ({ page }) => {
  await signIn(page, "manager");
  await expect(page.locator(".workspace-header")).toBeVisible();
  await expect(page.locator("#desktop-sidebar").getByRole("link", { name: "Manage Staff" })).toHaveCount(0);
  await page.goto("/finance/staff");
  await expect(page).toHaveURL((u) => u.pathname === "/finance");
});

test("an HR administrator manages every sign-in from Manage Staff", async ({ page }) => {
  await signIn(page, "hradmin", PASSWORD, "/finance/staff");
  await expect(page.getByRole("heading", { name: "Manage Staff", level: 1 })).toBeVisible();
  await expect(page.locator("#desktop-sidebar").getByRole("link", { name: "Manage Staff" })).toBeVisible();
  await expect(page.locator("#desktop-sidebar").getByRole("link", { name: "Invoices" })).toHaveCount(0);
});

test("an administrator creates, edits, suspends, reactivates, resets and deletes a staff sign-in", async ({ page, browser }) => {
  test.setTimeout(180_000);
  const stamp = Date.now().toString(36);
  const first = "Efua";
  const last = `Test${stamp}`;
  const username = `efua.test${stamp}`;
  await openStaff(page);
  await expect(page.locator("#desktop-sidebar").getByRole("link", { name: "Manage Staff" })).toBeVisible();

  // Create: a cashier, username suggested from the name; they are emailed a link to choose their password.
  await page.getByRole("button", { name: "Add staff member" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill(first);
  await dialog.getByLabel("Last name").fill(last);
  await dialog.getByLabel("Email").fill(`${username}@pms.local`);
  await expect(dialog.getByLabel("Username")).toHaveValue(username);
  await dialog.getByText("Cashier", { exact: true }).click();
  await dialog.getByText("Require an authenticator app").click();
  await dialog.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByRole("heading", { name: `${first} ${last} can now sign in` })).toBeVisible();
  await expect(page.getByRole("dialog")).toContainText(`We emailed ${username}@pms.local a link`);
  await page.getByRole("button", { name: "Done" }).click();
  await find(page, username);
  await expect(row(page, username)).toContainText("Needs setup");

  // The new person opens the emailed link (development mail goes to Mailpit), chooses a password, then signs in.
  {
    const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
    let link = "";
    await expect.poll(async () => {
      const list = await (await page.request.get(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:${username}@pms.local`)}`)).json();
      const id = list.messages?.[0]?.ID;
      if (!id) return "";
      const message = await (await page.request.get(`${MAILPIT}/api/v1/message/${id}`)).json();
      expect(message.Subject).toBe("Your Golden Cement sign-in: set your password");
      link = message.Text.match(/https?:\/\/\S+login-actions\/action-token\?key=\S+/)?.[0] ?? "";
      return link;
    }, { timeout: 20_000 }).not.toBe("");
    const { context, page: them } = await freshContext(browser);
    await them.goto(link);
    // Keycloak first lists what the link is for, then opens the password form.
    await them.getByRole("link", { name: "Continue" }).click();
    await them.locator("#password-new").fill(NEW_PASSWORD);
    await them.locator("#password-confirm").fill(NEW_PASSWORD);
    await them.locator("input[type=submit], button[type=submit]").first().click();
    await expect(them.getByText("Your password is set. You can sign in now.")).toBeVisible();
    await signIn(them, username, NEW_PASSWORD);
    await them.waitForURL((u) => u.origin === "http://localhost:3000" && u.pathname === "/finance/receivables/receipts");
    await context.close();
  }

  // Edit: add a second role.
  await page.reload();
  await find(page, username);
  await rowAction(page, `${first} ${last}`, "Edit details");
  await page.getByRole("dialog").getByText("Auditor", { exact: true }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Save" }).click();
  await expect(row(page, username)).toContainText("Cashier");
  await expect(row(page, username)).toContainText("Auditor");
  await expect(row(page, username)).toContainText("Active");

  // Suspend: sign-in is refused.
  await rowAction(page, `${first} ${last}`, "Suspend");
  await page.getByRole("button", { name: "Left the company" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Suspend" }).click();
  await expect(row(page, username)).toContainText("Suspended");
  {
    const { context, page: them } = await freshContext(browser);
    await signIn(them, username, NEW_PASSWORD);
    await expect(them.getByText(/suspended/i)).toBeVisible();
    await context.close();
  }

  // Reactivate, then reset the password: a new one-time password.
  await rowAction(page, `${first} ${last}`, "Reactivate");
  await expect(row(page, username)).toContainText("Active");
  await rowAction(page, `${first} ${last}`, "Reset password");
  await page.getByRole("dialog").getByRole("button", { name: "Reset password" }).click();
  await expect(page.getByRole("heading", { name: "New temporary password" })).toBeVisible();
  await page.getByRole("button", { name: "Done" }).click();
  await expect(row(page, username)).toContainText("Needs setup");

  // The detail panel explains roles and offers security actions.
  await row(page, username).click();
  const sheet = page.getByRole("dialog");
  await expect(sheet.getByText("Records distributor payments and allocates them to invoices.")).toBeVisible();
  await expect(sheet.getByRole("button", { name: "Reset password" })).toBeVisible();
  await page.keyboard.press("Escape");

  // Delete needs the username typed.
  await rowAction(page, `${first} ${last}`, "Delete");
  const confirm = page.getByRole("dialog");
  await expect(confirm.getByRole("button", { name: "Delete for good" })).toBeDisabled();
  await confirm.getByRole("textbox").fill(username);
  await confirm.getByRole("button", { name: "Delete for good" }).click();
  await expect(row(page, username)).toHaveCount(0);

  // It is all in the audit trail.
  await page.goto("/finance/audit?entity=user");
  await expect(page.getByRole("cell", { name: "Staff deleted", exact: true }).first()).toBeVisible();
});

test("administrators can't suspend or delete themselves, and customer logins link to a customer", async ({ page }) => {
  test.setTimeout(120_000);
  await openStaff(page);
  await row(page, "sysadmin").getByRole("button", { name: /Actions for/ }).click();
  await expect(page.getByRole("menuitem", { name: "Suspend" })).toHaveCount(0);
  await expect(page.getByRole("menuitem", { name: "Delete" })).toHaveCount(0);
  await page.keyboard.press("Escape");

  const stamp = Date.now().toString(36);
  await page.getByRole("button", { name: "Add distributor login" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Kojo");
  await dialog.getByLabel("Last name").fill(`Buyer${stamp}`);
  await dialog.getByLabel("Email").fill(`kojo.${stamp}@customer.example`);
  await dialog.getByPlaceholder("Search customers…").fill("Kumasi");
  await page.getByRole("option", { name: /Kumasi Building Supplies/ }).click();
  await dialog.getByRole("button", { name: "Create account" }).click();
  await page.getByRole("button", { name: "Done" }).click();
  await page.getByRole("tab", { name: /Distributor logins/ }).click();
  const created = row(page, `Buyer${stamp}`);
  await expect(created).toContainText("Kumasi Building Supplies");
  await rowAction(page, `Kojo Buyer${stamp}`, "Delete");
  await page.getByRole("dialog").getByRole("textbox").fill(`kojo.buyer${stamp}`);
  await page.getByRole("dialog").getByRole("button", { name: "Delete for good" }).click();
  await expect(created).toHaveCount(0);
});

test("long tables are paged in the browser and by the server", async ({ page }) => {
  await signIn(page, "officer", PASSWORD, "/finance/billing/runs");
  await page.waitForLoadState("networkidle");
  // Browser-side: billing runs.
  const pager = page.getByRole("navigation", { name: "Pages" });
  await expect(pager).toContainText("1–15 of");
  await expect(page.locator("tbody tr")).toHaveCount(15);
  const firstRun = await page.locator("tbody tr").first().innerText();
  await pager.getByRole("button", { name: "Page 2" }).click();
  await expect(pager).toContainText("16–30 of");
  expect(await page.locator("tbody tr").first().innerText()).not.toEqual(firstRun);
  // Server-side: invoices, with a rows-per-page choice kept in the address.
  await page.goto("/finance/billing/invoices");
  await page.waitForLoadState("networkidle");
  await expect(page.locator("tbody tr")).toHaveCount(25);
  await page.getByLabel("Rows per page").selectOption("10");
  await expect(page).toHaveURL(/size=10/);
  await expect(page.locator("tbody tr")).toHaveCount(10);
  await page.getByRole("navigation", { name: "Pages" }).getByRole("button", { name: "Next page" }).click();
  await expect(page).toHaveURL(/page=1/);
  await expect(page.getByRole("navigation", { name: "Pages" })).toContainText("11–20 of");
});
