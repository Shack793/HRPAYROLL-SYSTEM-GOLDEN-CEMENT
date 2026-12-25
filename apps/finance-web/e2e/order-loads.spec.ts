import { expect, test, type Page } from "@playwright/test";

async function login(page: Page, user: string, returnTo: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
}

test("bagged cement: type the bags, see the trucks; amounts that can't be shared offer the nearest ones", async ({ page }) => {
  await login(page, "portal", "/portal/order");
  await expect(page).toHaveURL(/\/portal\/order$/);
  await expect(page.getByRole("img", { name: /Golden Cement .* 50 kg bag/ }).first()).toBeVisible();
  await expect(page.getByRole("button", { name: /One more truck/ })).toHaveCount(0);

  const bags = page.getByRole("textbox", { name: /^Bags/ }).first();
  await bags.fill("1800");
  await expect(page.getByText("2 trucks", { exact: true }).first()).toBeVisible();
  await expect(page.getByText(/900 \+ 900 bags · 90 t/).first()).toBeVisible();

  await bags.fill("1500");
  await expect(page.getByText(/1,500 bags can't be shared over trucks of 800 to 1,000 bags/).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "View order", exact: true })).toBeDisabled();
  await page.getByRole("button", { name: "1,600 bags · 2 trucks" }).first().click();
  await expect(bags).toHaveValue("1,600");
  await expect(page.getByText(/800 \+ 800 bags/).first()).toBeVisible();

  await bags.fill("799");
  await expect(page.getByText("At least 800 bags fill a truck.").first()).toBeVisible();

  await page.getByRole("button", { name: /^3 trucks · 3,000/ }).first().click();
  await expect(bags).toHaveValue("3,000");
  await expect(page.getByText(/3 × 1,000 bags/).first()).toBeVisible();
});

test("bulk cement goes in 30 t and 50 t tankers", async ({ page }) => {
  await login(page, "portal", "/portal/order");
  const large = page.getByRole("textbox", { name: /^50 tonne tankers of/ }).first();
  const small = page.getByRole("textbox", { name: /^30 tonne tankers of/ }).first();
  await expect(large).toBeVisible();
  await large.fill("1");
  await small.fill("1");
  await expect(page.getByText(/^80 t$/).first()).toBeVisible();
  await expect(page.getByText(/· 2 trucks/).first()).toBeVisible();
});

test("a sales officer finds the distributor by name or ID", async ({ page }) => {
  await login(page, "salesofficer", "/sales/orders/new");
  await expect(page).toHaveURL(/\/sales\/orders\/new/);
  const list = await (await page.request.get("/api/bff/api/v1/sales/distributors")).json() as { id: string; name: string; code: string }[];
  expect(list.length).toBeGreaterThan(0);
  const d = list[0]!;
  const search = page.getByRole("combobox", { name: "Distributor" });
  await search.fill(d.code.replace(/^CUS-0*/, ""));
  await expect(page.getByRole("option", { name: new RegExp(d.name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")) }).first()).toBeVisible();
  await search.press("Enter");
  await expect(page).toHaveURL(new RegExp(`customer=${d.id}`));
  await expect(page.getByRole("button", { name: new RegExp(`Distributor: .*${d.code}`) })).toBeVisible();

  await page.getByRole("button", { name: new RegExp(`Distributor: .*${d.code}`) }).click();
  await page.getByRole("combobox", { name: "Distributor" }).fill("zzzz-nobody");
  await expect(page.getByText("No distributor matches “zzzz-nobody”.")).toBeVisible();
});

test("a sales officer registers a customer on the full form, straight to the sales manager", async ({ page }) => {
  await login(page, "salesofficer", "/sales/applications");
  await page.getByRole("link", { name: "Register a customer" }).click();
  await expect(page).toHaveURL(/\/sales\/applications\/new$/);
  await expect(page.getByRole("heading", { name: "Register a customer" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "What happens next" })).toBeVisible();

  // Nothing filled in: every required field says so, and nothing is sent.
  // Clicked before the page's scripts load, the browser would send the form itself: retry until the page checks it.
  await expect(async () => {
    await page.getByRole("button", { name: "Send to the sales manager" }).click();
    await expect(page.getByText("Enter the name as registered.")).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 15_000 });
  await expect(page.getByText("Attach the business registration certificate.")).toBeVisible();

  let sent: string | null = null;
  await page.route("**/api/bff/api/v1/sales/applications/register", async (route) => {
    sent = route.request().postData() ?? "";
    await route.fulfill({ json: { id: "00000000-0000-0000-0000-000000000001", app_no: "DA-2026-TEST" } });
  });
  await page.getByLabel("Legal name", { exact: true }).fill("Browser Test Building Supplies");
  await page.getByLabel("TIN", { exact: true }).fill("C0099887766");
  await page.getByLabel("Pays", { exact: true }).selectOption("CASH");
  await page.getByLabel("First name", { exact: true }).fill("Ama");
  await page.getByLabel("Last name", { exact: true }).fill("Mensah");
  await page.getByLabel("Email", { exact: true }).fill("ama.browser.test@example.com");
  await page.getByLabel("Phone", { exact: true }).fill("0244123456");
  await page.getByLabel("Region", { exact: true }).selectOption("Volta");
  await page.getByLabel("Address", { exact: true }).fill("Ho, Volta");
  const pdf = { mimeType: "application/pdf", buffer: Buffer.from("%PDF-1.4\n%test\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n") };
  const pickers = page.locator('input[type="file"]');
  await pickers.nth(0).setInputFiles({ name: "registration.pdf", ...pdf });
  await pickers.nth(1).setInputFiles({ name: "ghana-card.pdf", ...pdf });
  await page.getByRole("button", { name: "Send to the sales manager" }).click();
  await expect(page).toHaveURL(/\/sales\/applications\?status=SUBMITTED&open=/);
  expect(sent).toContain("Browser Test Building Supplies");
  expect(sent).toContain('name="accountType"');
  expect(sent).toContain('name="category"');
  expect(sent).toContain('filename="registration.pdf"');
  expect(sent).toContain('filename="ghana-card.pdf"');
});
