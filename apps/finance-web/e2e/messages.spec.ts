import { expect, test, type Browser, type Page } from "@playwright/test";

/**
 * Messages, live between two people signed in at the same time: a distributor and the Sales desk, and the loading bay
 * and the weighbridge. Nothing is reloaded: each message arrives on the other screen by itself.
 */
async function signIn(browser: Browser, user: string, path: string): Promise<Page> {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, locale: "en-GB", timezoneId: "Africa/Accra" });
  const page = await ctx.newPage();
  await page.goto(`/api/auth/login?retry=1&returnTo=${encodeURIComponent(path)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL(`**${path}**`);
  await expect(page.getByRole("heading", { name: "Messages", exact: true })).toBeVisible();
  return page;
}

async function write(page: Page, text: string) {
  const box = page.getByLabel("Message", { exact: true });
  await box.fill(text);
  await box.press("Enter");
  await expect(page.getByRole("log")).toContainText(text);
}

test("a distributor and the Sales desk talk live: taken, answered, seen", async ({ browser }) => {
  test.setTimeout(120_000);
  const token = Math.random().toString(36).slice(2, 8);
  const portal = await signIn(browser, "portal", "/portal/messages");
  const sales = await signIn(browser, "salesofficer", "/messages");

  await portal.getByRole("button", { name: "New", exact: true }).click();
  const dialog = portal.getByRole("dialog", { name: "New message" });
  // A truck's desks are reached from the truck itself.
  await expect(dialog.getByRole("button", { name: /^Gate/ })).toBeDisabled();
  await dialog.getByRole("button", { name: /^Sales/ }).click();
  await write(portal, `Is my order approved? ${token}`);

  // It reaches Sales by itself, unread. (The distributor's general conversation with Sales is always the same one: the
  // first time, someone at the desk takes it.)
  const row = sales.getByRole("button", { name: new RegExp(`Is my order approved\\? ${token}`) });
  await expect(row).toBeVisible({ timeout: 15_000 });
  await expect(sales.getByRole("link", { name: /^Messages/ })).toContainText(/\d/);
  await row.click();
  // The conversation is open before asking whether it still needs taking.
  await expect(sales.getByRole("log")).toContainText(`Is my order approved? ${token}`);
  const take = sales.getByRole("button", { name: "Take it" });
  if (await take.isVisible()) {
    await take.click();
    await expect(sales.getByRole("log")).toContainText("took this conversation");
  }
  // Taking it adds a line to the conversation, which then leads the row: the open row is the one to check.
  await expect(sales.locator('button[aria-current="true"]')).toContainText(/You have it|·/);
  await write(sales, `Approved this morning. ${token}`);

  // The distributor sees the answer and Sales sees it was read.
  await expect(portal.getByRole("log")).toContainText(`Approved this morning. ${token}`, { timeout: 15_000 });
  await expect(sales.getByText("Seen")).toBeVisible({ timeout: 15_000 });

  // Search reaches into what was said.
  await sales.getByLabel("Search messages").fill(`morning. ${token}`);
  await expect(sales.getByRole("button", { name: new RegExp(token) })).toHaveCount(1);
});

test("the loading bay and the weighbridge talk desk to desk", async ({ browser }) => {
  test.setTimeout(120_000);
  const token = Math.random().toString(36).slice(2, 8);
  const bay = await signIn(browser, "finishedgoods", "/messages");
  const bridge = await signIn(browser, "weighbridge", "/messages");

  await bay.getByRole("button", { name: "New", exact: true }).click();
  await bay.getByRole("dialog", { name: "New message" }).getByRole("button", { name: /^Weighbridge/ }).click();
  await write(bay, `Truck on lane 2 is loaded ${token}`);

  const row = bridge.getByRole("button", { name: new RegExp(`Truck on lane 2 is loaded ${token}`) });
  await expect(row).toBeVisible({ timeout: 15_000 });
  await row.click();
  await expect(bridge.getByRole("heading", { name: "Loading bay" })).toBeVisible();
  // Each desk has one-tap answers.
  await bridge.getByRole("button", { name: "Quick replies" }).click();
  await bridge.getByRole("menuitem", { name: "Weighed out. Go to the gate." }).click();
  await bridge.getByLabel("Message", { exact: true }).press("Enter");
  await expect(bay.getByRole("log")).toContainText("Weighed out. Go to the gate.", { timeout: 15_000 });
});
