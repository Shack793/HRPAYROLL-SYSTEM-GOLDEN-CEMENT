import { expect, test } from '@playwright/test';
import { financePath } from '../src/lib/paths';

test('distributor home loads its order summary without server errors', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.goto(financePath('/api/auth/login?returnTo=/portal'));
  await page.locator('#username').fill('portal');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  const homeResponse = page.waitForResponse(response => response.url().includes('/api/bff/api/v1/portal/home'));
  await page.locator('#kc-login').click();
  const response = await homeResponse;
  expect(response.status()).toBe(200);
  const home = await response.json();
  expect(home).toHaveProperty('position.customerId');
  for (const key of ['needsYou', 'upcoming', 'recent', 'monthly']) expect(Array.isArray(home[key])).toBe(true);
  await expect(page.getByRole('heading', { level: 1 })).toContainText(/morning|afternoon|evening/i);
  const refresh = await page.request.get(financePath('/api/bff/api/v1/portal/home'));
  expect(refresh.status()).toBe(200);
  expect(errors).toEqual([]);
});
