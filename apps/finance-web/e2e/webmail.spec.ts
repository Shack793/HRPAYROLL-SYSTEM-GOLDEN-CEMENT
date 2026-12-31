import { expect, test } from '@playwright/test';

test('staff webmail keeps drafts and attachments and fits desktop and mobile', async ({ page }) => {
  const subject = `Webmail draft ${Date.now()}`;
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.goto('/api/auth/login?returnTo=/webmail');
  await page.locator('#username').fill('manager');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.getByRole('heading', { name: 'My MailBox', exact: true })).toBeVisible();
  await expect(page.locator('#desktop-sidebar').getByRole('link', { name: 'My MailBox' })).toBeVisible();
  // The button can render before the page is ready to respond, so retry until the window opens.
  await expect(async () => {
    await page.getByRole('button', { name: 'New message', exact: true }).first().click();
    await expect(page.getByRole('dialog')).toBeVisible({ timeout: 2000 });
  }).toPass();
  const composer = page.getByRole('dialog');
  await composer.getByLabel('To', { exact: true }).fill('recipient@example.org');
  await composer.getByLabel('Subject', { exact: true }).fill(subject);
  await composer.getByLabel('Message body').fill('A saved dispatch note for Ghana.');
  await composer.getByLabel('Attach files', { exact: true }).setInputFiles({ name: 'dispatch.txt', mimeType: 'text/plain', buffer: Buffer.from('Golden Cement Ghana dispatch') });
  await expect(composer.getByText('dispatch.txt', { exact: true })).toBeVisible();
  await composer.getByRole('button', { name: 'Save draft', exact: true }).click();
  await expect(composer.getByText('Draft saved', { exact: true })).toBeVisible();
  await composer.getByRole('button', { name: 'Close composer' }).click();
  await page.getByRole('tab', { name: /^Drafts/ }).click();
  await page.getByRole('textbox', { name: 'Search this folder' }).fill(subject);
  await page.locator('.mailbox-row').filter({ hasText: subject }).getByRole('button').first().click();
  await expect(page.getByRole('heading', { name: subject, exact: true, level: 2 })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Message reader' }).getByText('A saved dispatch note for Ghana.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: /dispatch.txt/ })).toBeVisible();
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(page.getByRole('heading', { name: subject, level: 2 })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: `/tmp/golden-cement-webmail-${width}.png` });
  }
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.getByRole('button', { name: 'Move to trash', exact: true }).click();
  await page.getByRole('tab', { name: /^Trash/ }).click();
  await page.locator('.mailbox-row').filter({ hasText: subject }).getByRole('button').first().click();
  page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: 'Delete permanently' }).click();
  await expect(page.locator('.mailbox-row').filter({ hasText: subject })).toHaveCount(0);
  expect(errors).toEqual([]);
});


test('an employee with only HR access can open their built-in mailbox', async ({ page }) => {
  await page.goto('/api/auth/login?returnTo=/webmail');
  await page.locator('#username').fill('employee');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.getByRole('heading', { name: 'My MailBox', exact: true })).toBeVisible();
  await expect(page.locator('#desktop-sidebar').getByRole('link', { name: 'My MailBox' })).toBeVisible();
  await expect(page.getByText(/employee\.[a-f0-9]+@golden-cement.invalid/)).toBeVisible();
  await page.getByRole('button', { name: 'Settings', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Email signature' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Provision a staff mailbox' })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('button', { name: 'Use dark mode' }).click();
  await page.screenshot({ path: '/tmp/golden-cement-webmail-employee-dark.png' });
});
