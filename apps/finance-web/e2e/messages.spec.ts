import { expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";

/**
 * Messages, live between two people signed in at the same time: a distributor and the Sales desk, and the loading bay
 * and the weighbridge. Nothing is reloaded: each message arrives on the other screen by itself.
 */
// Each test's browsers close when it ends: one left open with a conversation on screen would read the next test's messages.
const contexts: BrowserContext[] = [];
test.afterEach(async () => { await Promise.all(contexts.splice(0).map((c) => c.close())); });

async function signIn(browser: Browser, user: string, path: string, landing = true): Promise<Page> {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, locale: "en-GB", timezoneId: "Africa/Accra" });
  contexts.push(ctx);
  const page = await ctx.newPage();
  await page.goto(`/api/auth/login?retry=1&returnTo=${encodeURIComponent(path)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL(`**${path}**`);
  if (landing) await expect(page.getByRole("heading", { name: "Live Chat", exact: true })).toBeVisible();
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
  // Each desk has one-tap answers above the box.
  await bridge.getByRole("group", { name: "Quick replies" }).getByRole("button", { name: "Weighed out. Go to the gate." }).click();
  await bridge.getByLabel("Message", { exact: true }).press("Enter");
  await expect(bay.getByRole("log")).toContainText("Weighed out. Go to the gate.", { timeout: 15_000 });
});

test("the chat in the bottom right corner: written from the portal home, answered from the Sales dashboard", async ({ browser }) => {
  test.setTimeout(120_000);
  const token = Math.random().toString(36).slice(2, 8);
  const portal = await signIn(browser, "portal", "/portal", false);
  const sales = await signIn(browser, "salesofficer", "/sales", false);
  await expect(portal.locator("#desktop-sidebar nav").getByRole("link", { name: /^Live Chat/ })).toHaveCount(0);
  await expect(sales.locator("#desktop-sidebar nav").getByRole("link", { name: /^Live Chat/ })).toHaveCount(0);

  // The button sits in the bottom right corner of an ordinary page.
  const launcher = portal.getByRole("button", { name: /^Live Chat/ });
  await expect(launcher).toBeVisible();
  const box = (await launcher.boundingBox())!;
  expect(box.x + box.width).toBeGreaterThan(1440 - 40);
  expect(box.y + box.height).toBeGreaterThan(900 - 40);

  await launcher.click();
  const chat = portal.getByRole("dialog", { name: "Chat" });
  await chat.getByRole("button", { name: "New", exact: true }).click();
  await portal.getByRole("dialog", { name: "New message" }).getByRole("button", { name: /^Sales/ }).click();
  await write(portal, `Corner chat ${token}`);

  // Sales sees the unread count on its own button, opens the window and answers there.
  const salesLauncher = sales.getByRole("button", { name: /^Live Chat, \d+ unread/ });
  await expect(salesLauncher).toBeVisible({ timeout: 15_000 });
  await salesLauncher.click();
  const salesChat = sales.getByRole("dialog", { name: "Chat" });
  await salesChat.getByRole("button", { name: new RegExp(`Corner chat ${token}`) }).click();
  await expect(sales.getByRole("log")).toContainText(`Corner chat ${token}`);
  const take = salesChat.getByRole("button", { name: "Take it" });
  if (await take.isVisible()) await take.click();
  await write(sales, `Answered from the corner ${token}`);
  await expect(portal.getByRole("log")).toContainText(`Answered from the corner ${token}`, { timeout: 15_000 });
  await expect(portal.getByRole("dialog", { name: "Chat" }).getByText(/Efua.*Online/)).toBeVisible();
  await expect(salesChat.getByText(/Dede.*Online/)).toBeVisible();

  // Back to the list, then closed; Messages itself has no corner button.
  await salesChat.getByRole("button", { name: "Back to conversations" }).click();
  await expect(salesChat.getByRole("heading", { name: "Live Chat" })).toBeVisible();
  await salesChat.getByRole("button", { name: "Close chat" }).click();
  await expect(salesChat).toBeHidden();
  await sales.goto("/messages");
  await expect(sales.getByRole("heading", { name: "Live Chat", exact: true })).toBeVisible();
  await expect(sales.getByRole("button", { name: /^Live Chat/ })).toHaveCount(0);
});

test("a new message rings loud on the other screen, even before anyone has opened the chat", async ({ browser }) => {
  test.setTimeout(120_000);
  const token = Math.random().toString(36).slice(2, 8);
  const portal = await signIn(browser, "portal", "/portal", false);
  const sales = await signIn(browser, "salesofficer", "/sales", false);
  // Listen in on the Sales screen's sound: each note's loudest point, and whether the browser let it play.
  await sales.context().addInitScript(() => {
    const w = window as unknown as { __sound: { peaks: number[]; ctx?: AudioContext }; AudioContext: typeof AudioContext };
    w.__sound = { peaks: [] };
    const Real = w.AudioContext;
    w.AudioContext = class extends Real {
      constructor(options?: AudioContextOptions) { super(options); w.__sound.ctx = this; }
      createGain() {
        const gain = super.createGain();
        const ramp = gain.gain.exponentialRampToValueAtTime.bind(gain.gain);
        gain.gain.exponentialRampToValueAtTime = (value: number, at: number) => {
          if (value > 0.01) w.__sound.peaks.push(value);
          return ramp(value, at);
        };
        return gain;
      }
    };
  });
  await sales.reload();
  await expect(sales.getByRole("button", { name: /^Live Chat/ })).toBeVisible();
  // Whoever sits at the Sales desk has clicked somewhere on the page; the chat itself stays closed.
  await sales.locator("main").click({ position: { x: 4, y: 4 } });

  await portal.getByRole("button", { name: /^Live Chat/ }).click();
  await portal.getByRole("dialog", { name: "Chat" }).getByRole("button", { name: "New", exact: true }).click();
  await portal.getByRole("dialog", { name: "New message" }).getByRole("button", { name: /^Sales/ }).click();
  await write(portal, `Ring for me ${token}`);

  // Three rising bell notes, rung twice, loud, and actually playing.
  await expect.poll(() => sales.evaluate(() => (window as unknown as { __sound: { peaks: number[] } }).__sound.peaks.length),
    { timeout: 15_000 }).toBeGreaterThanOrEqual(18);
  const heard = await sales.evaluate(() => {
    const s = (window as unknown as { __sound: { peaks: number[]; ctx?: AudioContext } }).__sound;
    return { loudest: Math.max(...s.peaks), state: s.ctx?.state };
  });
  expect(heard.loudest).toBeGreaterThanOrEqual(0.6);
  expect(heard.state).toBe("running");
  await expect(sales.getByRole("status").filter({ hasText: `Ring for me ${token}` })).toBeVisible();
});
