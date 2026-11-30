import { financePath } from "../src/lib/paths";
import { expect, test } from '@playwright/test';

test.use({ timezoneId: 'America/New_York' });

test('command centre clock ticks, remembers time format and fits both themes', async ({ page }) => {
  await page.goto(financePath('/api/auth/login?returnTo=/'));
  await page.locator('#username').fill('manager');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  const clock = page.locator('.command-clock');
  await expect(clock).toBeVisible();
  const timer = clock.getByRole('timer');
  await expect(timer).not.toHaveAttribute('aria-label', 'Loading Ghana time');
  await expect(clock.locator('.clock-zone')).toHaveText(/^Accra · GMT(?:\+0)?$/);
  const expected = await clock.locator('time').evaluate(el => new Intl.DateTimeFormat('en-GB', { timeZone: 'Africa/Accra', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(el.getAttribute('datetime')!)));
  await expect(clock.locator('time')).toHaveText(expected);
  const before = await timer.getAttribute('aria-label');
  await expect.poll(() => timer.getAttribute('aria-label')).not.toBe(before);
  await clock.getByRole('button', { name: 'Switch to 12-hour time' }).click();
  await expect(clock.locator('.clock-period')).toHaveText(/am|pm/i);
  await page.reload();
  await expect(clock.getByRole('button', { name: 'Switch to 24-hour time' })).toBeVisible();
  for (const mode of ['light', 'dark']) {
    await page.getByRole('button', { name: `Use ${mode} mode` }).click();
    for (const width of [1440, 768, 390, 320]) {
      await page.setViewportSize({ width, height: 900 });
      await expect(clock).toBeInViewport();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      const fits = await clock.evaluate(el => el.scrollWidth <= el.clientWidth + 1);
      expect(fits, `${mode} ${width}: clock contents fit`).toBe(true);
      if (width === 1440 || width === 390) await page.screenshot({ path: `/private/tmp/command-clock-${mode}-${width}.png` });
    }
  }
});
