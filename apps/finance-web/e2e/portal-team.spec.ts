import { expect, test, type Page } from "@playwright/test";

// The owner adds someone with a password they set (no email needed), and gives an existing member a new one.
const people = [
  { user_id: "owner", name: "Kwame Owner", email: "kwame@tema.gh", access: "OWNER", active: true, created_at: "2026-11-01T10:00:00Z" },
  { user_id: "esi", name: "Esi Mensah", email: "esi@tema.gh", access: "BUYER", active: true, created_at: "2026-11-20T10:00:00Z" },
];

async function setup(page: Page, added: Record<string, unknown>[], reset: Record<string, unknown>[]) {
  await page.route("**/api/bff/api/v1/portal/home", async (r) => { const res = await r.fetch(); r.fulfill({ json: { ...(await res.json()), access: "OWNER" } }); });
  await page.route("**/api/bff/api/v1/portal/team", (r) => {
    if (r.request().method() === "POST") {
      const body = r.request().postDataJSON();
      added.push(body);
      return r.fulfill({ json: { userId: "kofi", email: body.email.toLowerCase(), access: body.access, passwordSet: true, invitationSent: false, temporaryPassword: null } });
    }
    return r.fulfill({ json: { access: "OWNER", me: "owner", people } });
  });
  await page.route("**/api/bff/api/v1/portal/team/esi/password", (r) => { reset.push(r.request().postDataJSON()); return r.fulfill({ status: 200, body: "" }); });
  await page.goto("/api/auth/login?retry=1&returnTo=/portal/team");
  await page.locator("#username").fill("portal"); await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!"); await page.locator("#kc-login").click();
  await page.waitForURL("**/portal/team");
}

test("the owner adds someone with a password and hands over the sign-in details", async ({ page }) => {
  const added: Record<string, unknown>[] = [];
  await setup(page, added, []);
  await expect(page.getByText("Retailer", { exact: true }).first()).toBeVisible();
  await page.getByRole("button", { name: "Add someone" }).first().click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Kofi");
  await dialog.getByLabel("Last name").fill("Boateng");
  await dialog.getByLabel("Email").fill("Kofi@Tema.gh");
  const add = dialog.getByRole("button", { name: "Add", exact: true });
  await expect(add).toBeDisabled();

  const password = dialog.getByLabel("Password", { exact: true });
  await expect(password).toHaveAttribute("type", "password");
  await password.fill("weakpass");
  await expect(dialog.getByRole("listitem").filter({ hasText: "A number" })).toContainText("(not yet)");
  await expect(add).toBeDisabled();
  await password.fill("Cement#Kofi2026");
  for (const rule of ["12 or more characters", "Capital and small letters", "A number", "A symbol"]) {
    await expect(dialog.getByRole("listitem").filter({ hasText: rule })).toContainText("(met)");
  }
  await dialog.getByRole("button", { name: "Show password" }).click();
  await expect(password).toHaveAttribute("type", "text");
  await expect(dialog.getByLabel("What they may do")).toHaveValue("BUYER");
  await expect(dialog.getByLabel("What they may do").locator("option:checked")).toHaveText("Retailer");
  await add.click();

  await expect.poll(() => added.length).toBe(1);
  expect(added[0]).toEqual({ firstName: "Kofi", lastName: "Boateng", email: "Kofi@Tema.gh", access: "BUYER", password: "Cement#Kofi2026" });
  const handover = page.getByRole("dialog", { name: "Kofi can sign in now" });
  await expect(handover).toBeVisible();
  await expect(handover).toContainText("kofi@tema.gh");
  await expect(handover).toContainText("Cement#Kofi2026");
  await expect(handover.getByRole("button", { name: "Copy sign-in details" })).toBeVisible();
});

test("a suggested password meets every rule, and the owner can give a member a new one", async ({ page }) => {
  const reset: Record<string, unknown>[] = [];
  await setup(page, [], reset);
  await page.getByRole("button", { name: "Set a new password for Esi Mensah" }).click();
  const dialog = page.getByRole("dialog", { name: "New password for Esi Mensah" });
  await dialog.getByRole("button", { name: "Suggest one" }).click();
  const field = dialog.getByLabel("New password", { exact: true });
  await expect(field).toHaveAttribute("type", "text");
  const suggested = await field.inputValue();
  expect(suggested).toMatch(/^(?=.*[A-Z])(?=.*[a-z])(?=.*\d)(?=.*[^A-Za-z0-9]).{14}$/);
  await dialog.getByRole("button", { name: "Set password" }).click();
  await expect.poll(() => reset.length).toBe(1);
  expect(reset[0]).toEqual({ password: suggested });
  await expect(page.getByRole("dialog", { name: "Password changed" })).toContainText(suggested);
});
