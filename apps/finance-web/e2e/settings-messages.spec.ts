import { financePath } from "../src/lib/paths";
import { expect, test } from '@playwright/test';

test('messages open fully, preserve text and fit both themes on mobile', async ({ page }) => {
  await page.goto(financePath('/api/auth/login?returnTo=/settings?tab=outbox'));
  await page.locator('#username').fill('executive');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.locator('.workspace-header')).toBeVisible();
  const response = await page.request.get(financePath('/api/bff/api/v1/notifications/outbox?size=100'));
  expect(response.ok()).toBeTruthy();
  const { items } = await response.json();
  expect(items.length).toBeGreaterThan(0);
  const message = items[0];
  for (const theme of ['light', 'dark']) {
    await page.setViewportSize({ width: 1440, height: 1000 });
    await page.getByRole('button', { name: `Use ${theme} mode` }).click();
    await page.getByPlaceholder('Recipient or message').fill(message.recipient);
    const trigger = page.getByRole('button', { name: `Read message to ${message.recipient}`, exact: true }).first();
    await trigger.focus();
    await page.keyboard.press('Enter');
    const panel = page.getByRole('dialog', { name: 'Message details' });
    await expect(panel).toBeVisible();
    await expect(panel.getByTestId('message-body')).toHaveText(message.body);
    await expect(panel.getByText(message.recipient, { exact: true })).toBeVisible();
    for (const width of [1440, 390, 320]) {
      await page.setViewportSize({ width, height: 900 });
      await expect(panel.getByRole('button', { name: 'Close', exact: true })).toBeInViewport();
      expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth + 1 && el.lastElementChild!.scrollWidth <= el.lastElementChild!.clientWidth + 1)).toBeTruthy();
    }
    await page.keyboard.press('Escape');
    await expect(panel).not.toBeVisible();
    await expect(trigger).toBeFocused();
  }
});
