import { financePath } from "../src/lib/paths";
import { expect, test, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';

async function signIn(page: Page, user: string) {
  await page.goto(financePath('/api/auth/login?returnTo=/'));
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.locator('.workspace-header')).toBeVisible();
}

test('Chairman cockpit provides briefing, evidence, scenarios, Q&A and a PDF board pack', async ({ page }) => {
  test.setTimeout(120000);
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('response', response => { if (response.url().includes('/api/bff/') && response.status() >= 500) errors.push(`${response.status()} ${response.url()}`); });
  await signIn(page, 'executive');
  await expect(page).toHaveURL(/\/executive$/);
  await expect(page.getByRole('heading', { name: /Chairman’s cockpit/ })).toBeVisible();
  await expect(page.locator('.executive-metric')).toHaveCount(4);
  await expect(page.locator('.executive-briefing-grid > button')).toHaveCount(3);
  await expect(page.locator('.executive-flow-step')).toHaveCount(4);
  await expect(page.getByRole('button', { name: 'Take ownership', exact: true })).toHaveCount(0);
  await page.locator('.executive-metric').first().click();
  await expect(page.getByRole('dialog', { name: 'Revenue and cost ledger entries' })).toBeVisible();
  await page.getByRole('dialog').getByRole('button', { name: 'Close', exact: true }).last().click();
  const scenario = page.waitForResponse(r => r.url().includes('/api/bff/api/v1/executive?') && r.url().includes('delayDays=7') && r.status() === 200);
  await page.locator('#collection-delay').focus();
  await page.keyboard.press('Home');
  for (let i = 0; i < 7; i++) await page.keyboard.press('ArrowRight');
  expect((await (await scenario).json()).forecast.delayDays).toBe(7);
  await page.getByRole('button', { name: 'How much did we collect?', exact: true }).click();
  await expect(page.locator('.executive-answer')).toContainText('Cash collected');
  await page.locator('.executive-answer').getByRole('button', { name: /View source records/ }).click();
  await expect(page.getByRole('dialog', { name: 'Posted receipts' })).toBeVisible();
  await page.keyboard.press('Escape');
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Board pack PDF' }).click();
  const pack = await download;
  expect(pack.suggestedFilename()).toMatch(/Golden-Cement-Ghana-Board-Pack-/);
  const file = await pack.path();
  expect((await readFile(file!)).subarray(0, 4).toString()).toBe('%PDF');
  await page.getByRole('button', { name: 'Board view', exact: true }).click();
  await expect(page.locator('.workspace-header')).not.toBeVisible();
  await expect(page.locator('.desktop-sidebar')).not.toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('.workspace-header')).toBeVisible();
  for (const mode of ['light', 'dark']) {
    await page.getByRole('button', { name: `Use ${mode} mode` }).click();
    for (const width of [1440, 768, 390, 320]) {
      await page.setViewportSize({ width, height: 1000 });
      await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), { message: `${mode} ${width}` }).toBe(true);
      await page.evaluate(() => window.scrollTo(0, 0));
      if (width === 1440 || width === 390) await page.screenshot({ path: `/private/tmp/executive-${mode}-${width}.png`, fullPage: true });
    }
  }
  expect(errors).toEqual([]);
});

test('finance leadership can review exceptions and operational users cannot access the cockpit', async ({ browser }) => {
  test.setTimeout(120000);
  for (const user of ['manager', 'supervisor', 'officer', 'portal']) {
    const context = await browser.newContext();
    const page = await context.newPage();
    await signIn(page, user);
    if (user === 'manager' || user === 'supervisor') {
      await page.locator('#desktop-sidebar').getByRole('link', { name: 'Executive cockpit', exact: true }).click();
      await expect(page.locator('.executive-metric')).toHaveCount(4);
      const action = page.getByRole('button', { name: /Take ownership|Update review/ }).first();
      await action.click();
      const dialog = page.getByRole('dialog', { name: 'Own this exception' });
      await expect(dialog).toBeVisible();
      await dialog.getByRole('button', { name: 'Cancel' }).click();
      const response = await page.request.get(financePath('/api/bff/api/v1/executive'));
      expect(response.status()).toBe(200);
    } else {
      await expect(page.locator('#desktop-sidebar').getByRole('link', { name: 'Executive cockpit', exact: true })).toHaveCount(0);
      await page.goto(financePath('/executive'));
      await expect(page).not.toHaveURL(/\/executive$/);
      const response = await page.request.get(financePath('/api/bff/api/v1/executive'));
      expect(response.status()).toBe(403);
    }
    await context.close();
  }
});
