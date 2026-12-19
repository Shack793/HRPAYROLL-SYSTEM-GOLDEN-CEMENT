import { expect, test, type Page } from '@playwright/test';

async function login(page: Page, user: string, path: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`, { waitUntil: 'domcontentloaded' });
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await page.waitForURL(u => u.origin === 'http://localhost:3000' && !u.pathname.startsWith('/finance/api/auth/'), { waitUntil: 'domcontentloaded' });
}

test('the weighbridge operator runs the gate: search and inspect a held truck without being offered an exit', async ({ page }) => {
  const pass = {
    id: '77777777-7777-4777-8777-777777777777', passNo: 'GP-BROWSER-1', purpose: 'SUPPLIER_DELIVERY',
    vehicleReg: 'GR 2244-24', party: 'Test Limestone', driverName: 'Kofi', status: 'ON_SITE',
    enteredAt: new Date().toISOString(), enteredName: 'Gate team', minutesOnSite: 220,
    ticketNo: 'TSP-BROWSER-1', ticketStatus: 'ONE_WEIGHT', slipStatus: null, mayExit: false, exitReason: 'Weighed once: weigh again first', documentRequired: false,
  };
  await page.route('**/api/bff/api/v1/operations/gate/on-site', r => r.fulfill({ json: [pass] }));
  await page.route('**/api/bff/api/v1/operations/gate/passes?*', r => r.fulfill({ json: [pass] }));
  await login(page, 'weighbridge', '/operations/gate');
  await expect(page.getByRole('heading', { name: 'Gate', exact: true })).toBeVisible();
  // One sign-in for the gate and the bridge: the weighbridge is right there in the plant workflow.
  await expect(page.getByRole('navigation', { name: 'Plant workflow' }).getByRole('link', { name: /Weighbridge/ })).toHaveCount(1);
  await expect(page.getByText('GR 2244-24', { exact: true })).toBeVisible();
  const search = page.getByRole('textbox', { name: 'Search gate vehicles' });
  await search.fill('no matching truck');
  await expect(page.getByText('No vehicles match this view')).toBeVisible();
  await search.fill('2244');
  await expect(page.getByText('GR 2244-24', { exact: true })).toBeVisible();
  // Weighed once, so it has to weigh again: nothing offers to let it out.
  await expect(page.getByRole('button', { name: /record exit|Let out/ })).toHaveCount(0);
});

test('automatic intake reflects a new gateway reading and both themes fit a phone', async ({ page }) => {
  let received = false;
  await page.route('**/api/bff/api/v1/operations/weighbridge/connection', r => r.fulfill({ json: {
    checkedAt: new Date().toISOString(), staleAfterSeconds: 120, acceptedToday: received ? 1 : 0,
    gateways: received ? [{ source: 'test-scale', lastSeenAt: new Date().toISOString(), sourceReachable: true, pending: 0, parked: 0, scanErrors: 0, state: 'CONNECTED' }] : [],
    recent: received ? [{ source: 'test-scale', clientRef: 'TSP-BROWSER-1', ticketId: '77777777-7777-4777-8777-777777777777', ticketNo: 'TSP-BROWSER-1', vehicleReg: 'GR 2244-24', weightKg: '15000', grossKg: null, tareKg: '15000', netKg: null, capturedAt: new Date().toISOString(), receivedAt: new Date().toISOString(), status: 'WEIGHED_IN', kind: 'DISPATCH' }] : [],
  } }));
  await login(page, 'weighbridge', '/operations/dashboard');
  await expect(page.getByText('Awaiting gateway connection', { exact: true })).toBeVisible();
  received = true;
  await expect(page.getByText('Receiving automatically', { exact: true })).toBeVisible({ timeout: 12_000 });
  await expect(page.getByRole('button', { name: 'Open TSP-BROWSER-1 for GR 2244-24' })).toBeVisible();
  await page.getByRole('button', { name: 'Connection guide' }).click();
  const guide = page.getByRole('dialog');
  await expect(guide.getByText('/api/v1/integration/scales/entry/tickets', { exact: true })).toBeVisible();
  await guide.getByRole('button', { name: 'Done', exact: true }).click();
  for (const theme of ['Use light mode', 'Use dark mode']) {
    await page.getByRole('button', { name: theme, exact: true }).click();
    await page.setViewportSize({ width: 390, height: 844 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.setViewportSize({ width: 1440, height: 900 });
  }
});
