import { financePath } from "../src/lib/paths";
import { expect, test, type Page } from "@playwright/test";

test("saved theme applies without a React script warning", async ({ page }) => {
  const errors: string[] = [];
  page.on("console", message => {
    if (message.type() === "error") errors.push(message.text());
  });
  page.on("pageerror", error => errors.push(error.message));
  await page.addInitScript(() => localStorage.setItem("pms-theme", "dark"));
  await page.goto(financePath("/signed-out?error=auth-unavailable"));
  await expect(page.locator("html")).toHaveClass(/dark/);
  await expect.poll(() => page.evaluate(() => document.cookie.includes("pms-theme=dark"))).toBe(true);
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(250);
  expect(errors.filter(error => error.includes("Encountered a script tag while rendering React component"))).toEqual([]);
});

async function signIn(page: Page, user: string, returnTo: string) {
  await page.goto(financePath(`/api/auth/login?returnTo=${returnTo}`));
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await expect(page.locator(".workspace-header")).toBeVisible();
  await page.waitForLoadState("networkidle");
}

test("theme choice follows device initially, persists, syncs tabs and supports keyboard", async ({ page, context }) => {
  await page.emulateMedia({ colorScheme: "dark" });
  await signIn(page, "manager", "/settings");
  await expect(page.getByRole("button", { name: "Use dark mode" })).toHaveAttribute("aria-pressed", "true");
  await page.getByRole("button", { name: "Use light mode" }).click();
  await expect(page.locator("html")).not.toHaveClass(/dark/);
  await expect.poll(() => page.evaluate(() => localStorage.getItem("pms-theme"))).toBe("light");
  await page.reload();
  await expect(page.getByRole("button", { name: "Use light mode" })).toHaveAttribute("aria-pressed", "true");
  const other = await context.newPage();
  await other.goto(financePath("/settings"));
  await other.waitForLoadState("networkidle");
  await other.getByRole("button", { name: "Use dark mode" }).click();
  await expect(page.locator("html")).toHaveClass(/dark/);
  await expect(page.getByRole("button", { name: "Use dark mode" })).toHaveAttribute("aria-pressed", "true");
  await page.screenshot({ path: "/private/tmp/theme-dark-topbar.png" });
  const light = page.getByRole("button", { name: "Use light mode" });
  await light.focus();
  await page.keyboard.press("Space");
  await expect(page.locator("html")).not.toHaveClass(/dark/);
  await expect(other.locator("html")).not.toHaveClass(/dark/);
  await page.screenshot({ path: "/private/tmp/theme-light-topbar.png" });
  await other.close();
});

test("theme controls stay visible and fit phones in both dashboard layouts", async ({ browser }) => {
  for (const user of ["manager", "portal"]) {
    const context = await browser.newContext({ viewport: { width: 320, height: 844 }, reducedMotion: "reduce" });
    const page = await context.newPage();
    await signIn(page, user, user === "portal" ? "/portal" : "/settings");
    for (const mode of ["dark", "light"]) {
      const button = page.getByRole("button", { name: `Use ${mode} mode` });
      await expect(button).toBeInViewport();
      await button.click();
      await expect(button).toHaveAttribute("aria-pressed", "true");
      expect(await page.locator(".workspace-header").evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true);
    }
    await page.screenshot({ path: `/private/tmp/theme-${user}-mobile.png` });
    await context.close();
  }
});

test("light and dark palettes keep text, statuses and action labels readable", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await signIn(page, "manager", "/settings");
  for (const mode of ["light", "dark"] as const) {
    await page.getByRole("button", { name: `Use ${mode} mode` }).click();
    await expect(page.getByRole("button", { name: `Use ${mode} mode` })).toHaveAttribute("aria-pressed", "true");
    const contrast = await page.evaluate(() => {
      const style = getComputedStyle(document.documentElement);
      const luminance = (token: string) => {
        const raw = style.getPropertyValue(`--${token}`).trim().replace("#", "");
        const hex = raw.length === 3 ? raw.split("").map(value => value + value).join("") : raw;
        const channels = [0, 2, 4].map(index => parseInt(hex.slice(index, index + 2), 16) / 255).map(value => value <= .04045 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4);
        return channels[0] * .2126 + channels[1] * .7152 + channels[2] * .0722;
      };
      const pairs = [
        ["fg", "surface"], ["ink", "surface"], ["muted", "surface"], ["faint", "surface-2"], ["faint", "surface-3"],
        ["accent-ink", "accent-soft"], ["good", "good-soft"], ["bad", "bad-soft"], ["warn", "warn-soft"], ["violet", "violet-soft"],
        ["accent-fg", "accent"], ["bad-fg", "bad"], ["good-fg", "good"],
      ];
      return pairs.map(([fg, bg]) => {
        const a = luminance(fg), b = luminance(bg);
        return { pair: `${fg} / ${bg}`, ratio: (Math.max(a, b) + .05) / (Math.min(a, b) + .05) };
      });
    });
    for (const check of contrast) expect(check.ratio, `${mode}: ${check.pair}`).toBeGreaterThanOrEqual(4.5);
    await expect(page.locator(".premium-card").first()).toBeVisible();
    const backgrounds = await page.locator(".premium-card").evaluateAll(elements => elements.map(element => getComputedStyle(element).backgroundColor));
    expect(new Set(backgrounds)).toEqual(new Set([mode === "dark" ? "rgb(19, 34, 26)" : "rgb(255, 255, 255)"]));
    await page.screenshot({ path: `/private/tmp/theme-${mode}-verified.png` });
    await page.goto(financePath("/customers"));
    await expect(page.locator("thead")).toBeVisible();
    await page.goto(financePath("/customers?new=1"));
    await expect(page.getByRole("dialog", { name: "Open a customer account" })).toBeVisible();
    await page.screenshot({ path: `/private/tmp/theme-${mode}-dialog.png` });
    await page.goto(financePath("/settings"));
  }
});
