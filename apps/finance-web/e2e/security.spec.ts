import { createHmac } from "node:crypto";
import { type Browser, expect, type Page, test } from "@playwright/test";

const PASSWORD = process.env.E2E_PASSWORD ?? "Cement@2026!";
/** The demo authenticator secrets in infra/keycloak/realm-pms.json (see scripts/totp.mjs). */
const OTP = { manager: "PmsDemoManagerTotp26", sysadmin: "PmsDemoSysadminTotp6" };

function totp(secret: string, at = Date.now()) {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(at / 30_000)));
  const mac = createHmac("sha1", Buffer.from(secret, "utf8")).update(counter).digest();
  const offset = mac[mac.length - 1] & 0x0f;
  return String((mac.readUInt32BE(offset) & 0x7fffffff) % 1_000_000).padStart(6, "0");
}

async function signIn(page: Page, user: string, returnTo = "/") {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/"));
}

async function fresh(browser: Browser) {
  const context = await browser.newContext();
  return { context, page: await context.newPage() };
}

test("the sign-in screen helps: Caps Lock, show password, one clear error, a busy button", async ({ page }) => {
  await page.goto("/api/auth/login");
  await expect(page.getByRole("img", { name: "Golden Cement" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Welcome back" })).toBeVisible();
  const password = page.locator("#password");
  await password.click();
  // Headless browsers don't track the Caps Lock key itself, so send the key event a real keyboard would.
  const key = (caps: boolean) => password.evaluate((el, on) => el.dispatchEvent(new KeyboardEvent("keyup", { key: on ? "A" : "a", bubbles: true, modifierCapsLock: on } as KeyboardEventInit)), caps);
  await key(true);
  await expect(page.getByText("Caps Lock is on.")).toBeVisible();
  await key(false);
  await expect(page.getByText("Caps Lock is on.")).toBeHidden();
  const eye = page.getByRole("button", { name: "Show password" });
  await eye.click();
  await expect(password).toHaveAttribute("type", "text");
  await expect(page.getByRole("button", { name: "Hide password" })).toHaveAttribute("aria-pressed", "true");

  await page.locator("#username").fill("officer");
  await password.fill("not-the-password");
  await page.locator("#kc-login").click();
  const alert = page.getByRole("alert");
  await expect(alert).toContainText("That username and password don't match.");
  await expect(alert).toContainText("After 5 failed attempts");
  await expect(page.locator("#password")).toHaveAttribute("aria-invalid", "true");
});

test("a remembered username shows as a chip, with Not you? to change it", async ({ page, browser }) => {
  await page.goto("/api/auth/login?returnTo=/");
  await page.locator("#username").fill("officer");
  await page.locator("#password").fill(PASSWORD);
  await page.getByText("Remember my username on this device").click();
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/"));
  // Coming back after the session has expired: only Keycloak's remember-me cookie is left.
  // (Signing out on purpose forgets the username too, which is Keycloak's design.)
  const remembered = (await page.context().cookies()).filter((c) => c.name === "KEYCLOAK_REMEMBER_ME");
  expect(remembered).toHaveLength(1);
  const later = await browser.newContext();
  await later.addCookies(remembered);
  page = await later.newPage();
  await page.goto("/api/auth/login");
  await expect(page.getByText("Welcome back").last()).toBeVisible();
  await expect(page.locator("[data-pms-remembered]")).toContainText("officer");
  await expect(page.locator("#username")).toBeHidden();
  await page.getByRole("button", { name: "Not you?" }).click();
  await expect(page.locator("#username")).toBeVisible();
  await expect(page.locator("#username")).toHaveValue("");
  await later.close();
});

test("step-up asks for the authenticator code and the session then shows a second factor", async ({ page }) => {
  await signIn(page, "manager", "/profile");
  await expect(page.getByText("Signed in with password")).toBeVisible();
  await page.goto("/api/auth/login?prompt=login&returnTo=/profile");
  await page.locator("#password").fill(PASSWORD);
  await page.locator("#kc-login").click();
  await expect(page.getByRole("heading", { name: "Enter your code" })).toBeVisible();
  const boxes = page.getByRole("group", { name: "Six-digit code" }).locator("input");
  await expect(boxes).toHaveCount(6);
  // A wrong code is explained and the boxes are cleared.
  await boxes.first().click();
  await page.keyboard.type("000000");
  await expect(page.getByText("That code didn't work.")).toBeVisible();
  // Pasting the right code fills every box and submits.
  await boxes.first().click();
  await page.evaluate((code) => {
    const data = new DataTransfer();
    data.setData("text", code);
    document.activeElement?.dispatchEvent(new ClipboardEvent("paste", { clipboardData: data, bubbles: true, cancelable: true }));
  }, totp(OTP.manager));
  await page.waitForURL((u) => u.pathname === "/profile");
  await expect(page.getByText("Signed in with a second factor")).toBeVisible();
});

test("giving someone the finance manager role waits for the finance manager to approve", async ({ page, browser }) => {
  test.setTimeout(180_000);
  const stamp = Date.now().toString(36);
  const username = `adwoa.lead${stamp}`;
  await signIn(page, "sysadmin", "/finance/staff");
  await page.getByRole("button", { name: "Add staff member" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Adwoa");
  await dialog.getByLabel("Last name").fill(`Lead${stamp}`);
  await dialog.getByLabel("Email").fill(`${username}@pms.local`);
  await dialog.getByText("Finance manager", { exact: true }).click();
  await dialog.getByText("Auditor", { exact: true }).click();
  await dialog.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText(/waits for the finance manager.s approval \(APR-/)).toBeVisible();
  await page.getByRole("button", { name: "Done" }).click();
  const row = page.locator("tbody tr").filter({ hasText: username });
  await expect(row).toContainText("Auditor");
  await expect(row).toContainText("Finance manager: awaiting approval");

  // The finance manager approves it.
  {
    const { context, page: manager } = await fresh(browser);
    await signIn(manager, "manager", "/finance/approvals");
    const item = manager.getByRole("button", { name: new RegExp(`Give Adwoa Lead${stamp} the Finance manager role`) }).first();
    await item.click();
    await manager.getByRole("button", { name: "Approve" }).click();
    await expect(manager.getByText(/Approved APR-/)).toBeVisible();
    await context.close();
  }

  await page.reload();
  const after = page.locator("tbody tr").filter({ hasText: username });
  await expect(after).not.toContainText("awaiting approval");
  await expect(after).toContainText("Finance manager");
  await page.goto("/finance/audit?entity=user");
  await expect(page.getByText("staff.role_granted").first()).toBeVisible();

  // Clean up.
  await page.goto("/finance/staff");
  await page.locator("tbody tr").filter({ hasText: username }).getByRole("button", { name: /Actions for/ }).click();
  await page.getByRole("menuitem", { name: "Delete" }).click();
  await page.getByRole("dialog").getByRole("textbox").fill(username);
  await page.getByRole("dialog").getByRole("button", { name: "Delete for good" }).click();
  await expect(page.locator("tbody tr").filter({ hasText: username })).toHaveCount(0);
});

test("choosing a new password shows the rules as they are met", async ({ page, browser }) => {
  test.setTimeout(120_000);
  const stamp = Date.now().toString(36);
  const username = `yaw.rules${stamp}`;
  await signIn(page, "sysadmin", "/finance/staff");
  await page.getByRole("button", { name: "Add staff member" }).click();
  const dialog = page.getByRole("dialog");
  await dialog.getByLabel("First name").fill("Yaw");
  await dialog.getByLabel("Last name").fill(`Rules${stamp}`);
  await dialog.getByLabel("Email").fill(`${username}@pms.local`);
  await dialog.getByText("Cashier", { exact: true }).click();
  await dialog.getByText("Require an authenticator app").click(); // on by default; this test is about the password page
  await dialog.getByRole("button", { name: "Create account" }).click();
  const temporary = (await page.locator("dd span.font-mono").first().innerText()).trim();
  await page.getByRole("button", { name: "Done" }).click();
  {
    const { context, page: them } = await fresh(browser);
    await them.goto("/api/auth/login");
    await them.locator("#username").fill(username);
    await them.locator("#password").fill(temporary);
    await them.locator("#kc-login").click();
    await expect(them.getByRole("heading", { name: "Choose your password" })).toBeVisible();
    const rules = them.getByRole("list", { name: "Password rules" });
    await them.locator("#password-new").fill("short");
    await expect(rules.locator("li.is-met")).toHaveCount(1); // a lower-case letter
    await expect(rules.getByText(/No more than/)).toHaveCount(0); // the maximum only shows once a password goes over it
    await them.locator("#password-new").fill("x".repeat(70));
    await expect(them.getByText("That's more than 64 characters.", { exact: false })).toBeVisible();
    // A commonly guessed password meets every other rule: the list says so as you type, and Keycloak refuses it in plain words.
    await them.locator("#password-new").fill("Welcome@2026!");
    await expect(them.getByText("That's more than 64 characters.", { exact: false })).toBeHidden();
    await expect(rules.locator("li.is-over")).toHaveText("Not a common password");
    await them.locator("#password-confirm").fill("Welcome@2026!");
    await expect(them.getByText("Passwords match.")).toBeVisible();
    await them.locator("#kc-submit").click();
    await expect(them.getByRole("alert")).toContainText("too common");
    await them.locator("#password-new").fill("Kente#Weave2026");
    await expect(rules.locator("li:not(.is-met)")).toHaveCount(0);
    await them.locator("#password-confirm").fill("Kente#Weave2026");
    await them.locator("#kc-submit").click();
    await them.waitForURL((u) => u.origin === "http://localhost:3000");
    await context.close();
  }
  await page.reload();
  // Find the account by search: the list shows one page of people at a time.
  await page.getByPlaceholder("Name, username, email or distributor").fill(username);
  await page.locator("tbody tr").filter({ hasText: username }).getByRole("button", { name: /Actions for/ }).click();
  await page.getByRole("menuitem", { name: "Delete" }).click();
  await page.getByRole("dialog").getByRole("textbox").fill(username);
  await page.getByRole("dialog").getByRole("button", { name: "Delete for good" }).click();
});

test("pages carry a nonce-based CSP, and writes from elsewhere are refused", async ({ page }) => {
  await signIn(page, "officer", "/");
  const res = await page.goto("/finance/billing/invoices");
  const csp = res?.headers()["content-security-policy"] ?? "";
  expect(csp).toMatch(/script-src 'self' 'nonce-[^']+' 'strict-dynamic'/);
  expect(csp).toContain("frame-ancestors 'none'");
  expect(res?.headers()["cross-origin-opener-policy"]).toBe("same-origin");
  const statuses = await page.evaluate(async () => {
    const bare = await fetch("/finance/api/bff/api/v1/approvals/00000000-0000-0000-0000-000000000000/withdraw", { method: "POST" });
    const marked = await fetch("/finance/api/bff/api/v1/approvals/00000000-0000-0000-0000-000000000000/withdraw", { method: "POST", headers: { "x-pms-csrf": "1" } });
    return [bare.status, marked.status];
  });
  expect(statuses[0]).toBe(403); // no anti-forgery header
  expect(statuses[1]).not.toBe(403); // reaches the API (which says the request doesn't exist)
});

test("after 28 quiet minutes the app warns, and at 30 it signs out", async ({ page }) => {
  await signIn(page, "officer", "/");
  await expect(page.locator(".workspace-header")).toBeVisible();
  await page.waitForLoadState("networkidle");
  // The last activity in any tab is shared through localStorage: pretend it was 28 minutes ago.
  const quietFor = (minutes: number) => page.evaluate((m) => localStorage.setItem("pms-last-activity", String(Date.now() - m * 60_000)), minutes);
  await quietFor(28.1);
  await expect(page.getByRole("dialog", { name: "Are you still there?" })).toBeVisible();
  await page.getByRole("button", { name: "Stay signed in" }).click();
  await expect(page.getByRole("dialog", { name: "Are you still there?" })).toBeHidden();
  await quietFor(30.1);
  // Signed out for inactivity: straight back to the shared sign-in page, no in-between page.
  await page.waitForURL(/\/protocol\/openid-connect\/auth/, { timeout: 30_000 });
  await expect(page.locator("#kc-login")).toBeVisible();
});

test("forgot password e-mails a reset link (development mail goes to Mailpit)", async ({ page, request }) => {
  const MAILPIT = process.env.MAILPIT_URL ?? "http://localhost:8025";
  test.skip(!(await request.get(`${MAILPIT}/api/v1/info`).then((r) => r.ok()).catch(() => false)), "Mailpit is not running (scripts/dev-mail.sh)");
  await request.delete(`${MAILPIT}/api/v1/messages`);
  await page.goto("/api/auth/login");
  await page.getByRole("link", { name: "Forgot password?" }).click();
  await expect(page.getByRole("heading", { name: "Reset your password" })).toBeVisible();
  await page.locator("#username").fill("officer");
  await page.locator("input[type=submit], button[type=submit]").first().click();
  await expect(page.getByText("If that account exists, an email is on its way")).toBeVisible();
  await expect.poll(async () => {
    const list = await (await request.get(`${MAILPIT}/api/v1/messages`)).json();
    return list.messages?.find((m: { To: { Address: string }[]; Subject: string }) => m.To[0]?.Address === "officer@pms.local")?.Subject ?? "";
  }, { timeout: 15_000 }).toBe("Reset password");
  const list = await (await request.get(`${MAILPIT}/api/v1/messages`)).json();
  const message = await (await request.get(`${MAILPIT}/api/v1/message/${list.messages[0].ID}`)).json();
  expect(message.Text).toMatch(/http:\/\/localhost:8180\/realms\/pms\/login-actions\/action-token\?key=/);
});

test("the privacy notice is public", async ({ page }) => {
  await page.goto("/privacy");
  await expect(page.getByRole("heading", { name: "Privacy notice" })).toBeVisible();
  await expect(page.getByText("Data Protection Act, 2012 (Act 843)")).toBeVisible();
});
