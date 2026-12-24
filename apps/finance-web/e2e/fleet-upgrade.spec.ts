import { test, expect } from '@playwright/test';

test('saved fleet filters, contacts, edit forms and removal work on desktop and mobile', async ({ page }) => {
  await page.goto('/api/auth/login');
  await page.locator('#username').fill('portal');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await page.waitForURL(u => u.origin === 'http://localhost:3000' && !u.pathname.startsWith('/api/auth/'));
  let list = [
    { id: 'one', reg_no: 'GR 1000-26', kind: 'FLATBED', capacity_t: '50', driver_name: 'Test Driver', driver_phone: '0244000000', last_trip: null },
    { id: 'two', reg_no: 'GR 2000-26', kind: 'TANKER', capacity_t: '40', driver_name: null, driver_phone: null, last_trip: null },
  ];
  await page.route('**/api/bff/api/v1/portal/trucks', r => r.fulfill({ json: list }));
  await page.route('**/api/bff/api/v1/portal/sites', r => r.fulfill({ json: [{ id: 'site', name: 'Main store', address: 'Accra', digital_address: 'GA-123-4567', contact_phone: '0244000001', zone: 'A' }] }));
  await page.route('**/api/bff/api/v1/portal/trucks/two', r => { list = list.filter(t => t.id !== 'two'); return r.fulfill({ status: 204 }); });
  await page.goto('/portal/trucks');
  const cards = page.locator('.fleet-card');
  await expect(cards).toHaveCount(2);
  await expect(cards.first().locator('.truck-front-plate')).toHaveText('GR 1000-26');
  await expect(cards.nth(1).locator('.truck-front-plate')).toHaveText('GR 2000-26');
  await expect(cards.first().getByRole('link')).toHaveAttribute('href', 'tel:0244000000');
  await page.getByRole('tab', { name: 'Bulk tankers', exact: true }).click();
  await expect(cards).toHaveCount(1);
  await expect(cards.first().getByRole('img')).toHaveAttribute('src', /distributor-bulk-tanker/);
  await cards.first().getByRole('button', { name: 'Edit truck' }).click();
  await expect(page.getByRole('dialog').getByLabel('Registration')).toHaveValue('GR 2000-26');
  await page.getByRole('dialog').getByRole('button', { name: 'Back' }).click();
  await cards.first().getByRole('button', { name: 'Remove' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Keep it' }).click();
  await expect(cards).toHaveCount(1);
  await cards.first().getByRole('button', { name: 'Remove' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Remove', exact: true }).click();
  await expect(page.getByText('No trucks match your filters')).toBeVisible();
  await page.getByRole('button', { name: 'Clear filters' }).click();
  await expect(cards).toHaveCount(1);
  await page.getByPlaceholder('Find a registration, driver, site or address').fill('missing');
  await expect(page.getByText('No trucks match your filters')).toBeVisible();
  await page.getByRole('button', { name: 'Clear filters' }).click();
  await page.getByRole('tab', { name: /Delivery sites/ }).click();
  await expect(cards.first()).toContainText('GA-123-4567');
  await expect(cards.first().getByRole('link')).toHaveAttribute('href', 'tel:0244000001');
  await page.setViewportSize({ width: 390, height: 900 });
  for (const name of [/Trucks 1/, /Delivery sites/]) {
    await page.getByRole('tab', { name }).click();
    await expect(cards.first()).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
  }
});
