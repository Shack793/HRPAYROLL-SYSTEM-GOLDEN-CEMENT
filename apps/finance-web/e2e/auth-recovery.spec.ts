import { financePath } from "../src/lib/paths";
import { expect, test } from '@playwright/test';

test('manual sign-out returns to the main module selector', async ({ request }) => {
  const response = await request.get(financePath('/api/auth/logout'), { maxRedirects: 0 });

  expect(response.status()).toBe(307);
  expect(response.headers()['location']).toBe(process.env.MODULE_CHOOSER_URL ?? 'http://localhost:8000/');
});

test('Finance API outage explains how to recover and offers a retry', async ({ page }) => {
  await page.goto(financePath('/unavailable?reason=api&returnTo=%2F'));
  await expect(page.getByRole('heading', { name: 'Golden Cement SmartProSys is temporarily unavailable' })).toBeVisible();
  await expect(page.getByText('The system is not responding. Please try again shortly.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Try again' })).toHaveAttribute('href', financePath('/'));
});

test('authentication outage page offers a retry and returns to the requested workspace', async ({ page }) => {
  await page.goto(financePath('/unavailable?reason=auth&returnTo=%2Fexecutive'));
  await expect(page.getByRole('heading', { name: 'Sign-in is temporarily unavailable' })).toBeVisible();
  const retry = page.getByRole('link', { name: 'Try signing in again' });
  await expect(retry).toHaveAttribute('href', financePath('/api/auth/login?returnTo=%2Fexecutive'));
  await retry.click();
  await expect(page.locator('#username')).toBeVisible();
  await page.locator('#username').fill('executive');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page).toHaveURL(/\/executive$/);
  await expect(page.locator('.executive-metric')).toHaveCount(4);
});
