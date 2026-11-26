import { expect, test } from '@playwright/test';

test('authentication outage page offers a retry and returns to the requested workspace', async ({ page }) => {
  await page.goto('/signed-out?error=auth-unavailable&returnTo=%2Fexecutive');
  await expect(page.getByRole('heading', { name: 'Sign-in is temporarily unavailable' })).toBeVisible();
  const retry = page.getByRole('link', { name: 'Try signing in again' });
  await expect(retry).toHaveAttribute('href', '/api/auth/login?returnTo=%2Fexecutive');
  await retry.click();
  await expect(page.locator('#username')).toBeVisible();
  await page.locator('#username').fill('executive');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page).toHaveURL(/\/executive$/);
  await expect(page.locator('.executive-metric')).toHaveCount(4);
});
