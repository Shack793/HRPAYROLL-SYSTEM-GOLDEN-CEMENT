import { expect, test, type Page } from '@playwright/test';

// The distributor's truck board: cards or a table, in pages, with the filters counting what each shows.
test.use({ viewport: { width: 1440, height: 1000 } });
test.beforeEach(({ page }) => { page.setDefaultTimeout(20000); });

async function login(page: Page) {
  await page.goto('/api/auth/login', { waitUntil: 'domcontentloaded' });
  await page.locator('#username').fill('portal');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await page.waitForURL((u) => u.origin === 'http://localhost:3000' && !u.pathname.startsWith('/api/auth/'), { waitUntil: 'domcontentloaded' });
}

const at = '2026-12-17T09:30:00Z';
const STATUSES = ['ISSUED', 'WEIGHED_IN', 'LOADED', 'HELD', 'DISPATCHED', 'DISPATCHED'] as const;
// 30 trucks: 20 at the plant (booked, loading, loaded, held) and 10 that have left, every fifth without a truck yet.
const trucks = Array.from({ length: 30 }, (_, i) => {
  const status = STATUSES[i % STATUSES.length];
  const n = String(i + 1).padStart(2, '0');
  const assigned = i % 5 !== 0;
  const gone = status === 'DISPATCHED';
  return {
    id: `77777777-7777-4777-8777-7777777777${n}`, slipNo: `LS-BOARD-${n}`, token: `t${n}`, orderId: '88888888-8888-4888-8888-888888888888', orderNo: `SO-BOARD-${n}`,
    truckSeq: i + 1, sku: 'CEM-BOARD', quantity: '600', uom: 'BAG', tonnes: '30', status, truckId: null,
    vehicleReg: assigned ? `GR ${1000 + i}-26` : null, driverName: assigned ? `Driver ${n}` : null, driverPhone: assigned ? '0244000000' : null,
    companyTruck: i === 1, loadingPoint: 1, tareKg: status === 'ISSUED' ? null : '15000', grossKg: ['LOADED', 'HELD', 'DISPATCHED'].includes(status) ? '45000' : null,
    netKg: gone ? '30000' : null, bagsLoaded: gone ? '600' : null, weighbridgeTicket: status === 'ISSUED' ? null : `WB-${n}`,
    holdReason: status === 'HELD' ? 'Seal number does not match' : null, weighedInAt: status === 'ISSUED' ? null : at,
    loadedAt: gone ? at : null, dispatchedAt: gone ? at : null, leftAt: gone ? at : null, receivedAt: null, invoiceId: null,
    invoiceNo: gone ? `INV-BOARD-${n}` : null, scheduledDate: '2026-12-19', customerName: 'Board test',
  };
});

test('the truck board pages its cards, switches to a table and keeps the choice', async ({ page }) => {
  test.setTimeout(120000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await login(page);
  await page.route('**/api/bff/api/v1/portal/tracking*', (r) => r.fulfill({ json: trucks }));
  await page.goto('/portal/tracking', { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => localStorage.removeItem('pms-truck-board-view'));
  await page.reload({ waitUntil: 'domcontentloaded' });

  // The filters count what each one shows.
  await expect(page.getByRole('tab', { name: 'All trucks 30' })).toBeVisible();
  await expect(page.getByRole('tab', { name: 'At the plant 20' })).toBeVisible();
  await expect(page.getByRole('tab', { name: 'Dispatched 10' })).toBeVisible();

  // Cards, 12 to a page; the last page keeps the cards their usual width.
  const cards = page.locator('article.portal-truck');
  await expect(cards).toHaveCount(12);
  await expect(cards.first().locator('.truck-front-plate')).toHaveCount(0);
  await expect(cards.nth(1).locator('.truck-front-plate')).toHaveText('GR 1001-26');
  await expect(cards.first().getByRole('img')).toHaveAttribute('src', /distributor-bagged-truck/);
  await expect(cards.nth(1).getByRole('img')).toHaveAttribute('src', /products%2Fbagged-cement-truck/);
  const milestones = cards.first().getByRole('button', { name: 'Weights & milestones' });
  await expect(milestones).toHaveAttribute('aria-expanded', 'false');
  await milestones.click();
  await expect(cards.first().getByRole('list', { name: 'Weights and times' })).toBeVisible();
  await milestones.click();
  await expect(milestones).toHaveAttribute('aria-expanded', 'false');
  await page.getByRole('button', { name: /At the plant.*Booked, weighing or loading/ }).click();
  await expect(page.getByRole('tab', { name: 'At the plant 20' })).toHaveAttribute('aria-selected', 'true');
  await page.getByRole('tab', { name: 'All trucks 30' }).click();
  const pages = page.getByRole('navigation', { name: 'Pages' });
  await expect(pages).toContainText('1–12 of 30');
  const width = (await cards.first().boundingBox())!.width;
  await pages.getByRole('button', { name: 'Last page' }).click();
  await expect(pages).toContainText('25–30 of 30');
  await expect(cards).toHaveCount(6);
  expect(Math.abs((await cards.first().boundingBox())!.width - width)).toBeLessThan(2);

  // A filter starts again at page 1; a search narrows it.
  await page.getByRole('tab', { name: /Dispatched/ }).click();
  await expect(cards).toHaveCount(10);
  await expect(pages).toContainText('1–10 of 10');
  await expect(pages.getByRole('button', { name: 'Next page' })).toHaveCount(0);
  await page.getByRole('tab', { name: /All trucks/ }).click();
  await page.getByPlaceholder('Registration, driver, order or slip').fill('SO-BOARD-07');
  await expect(cards).toHaveCount(1);
  await expect(page.getByRole('tab', { name: 'All trucks 1' })).toBeVisible();
  await page.getByRole('button', { name: 'Clear search' }).click();
  await expect(cards).toHaveCount(12);

  // The table: 15 rows a page, every truck's weights and latest step, sortable.
  await page.getByRole('tab', { name: /Table/ }).click();
  const rows = page.locator('table tbody tr');
  await expect(rows).toHaveCount(15);
  await expect(page.locator('table thead')).toContainText('Truck');
  await expect(page.locator('table thead')).toContainText('Weights and times');
  const held = rows.filter({ hasText: 'GR 1003-26' });
  await expect(held).toContainText('Held');
  await expect(held).toContainText('Seal number does not match');
  await expect(rows.filter({ hasText: 'GR 1004-26' })).toContainText('30,000 kg');
  await expect(rows.first()).toContainText('Not assigned');
  await page.getByRole('columnheader', { name: 'Order' }).click();
  await page.getByRole('columnheader', { name: 'Order' }).click();
  await expect(rows.first()).toContainText('SO-BOARD-30');
  await expect(pages).toContainText('1–15 of 30');

  // The choice is kept, and a row opens its truck on the order.
  await page.reload({ waitUntil: 'domcontentloaded' });
  await expect(rows).toHaveCount(15);
  await rows.filter({ hasText: 'GR 1001-26' }).getByText('Driver 02').click();
  await page.waitForURL(/\/portal\/orders\/88888888-8888-4888-8888-888888888888#slip-77777777-7777-4777-8777-777777777702/);

  // Narrow screens: nothing spills sideways in either view.
  await page.goto('/portal/tracking', { waitUntil: 'domcontentloaded' });
  await page.setViewportSize({ width: 390, height: 900 });
  for (const view of ['Table', 'Grid']) {
    await page.getByRole('tab', { name: new RegExp(view) }).click();
    await expect(view === 'Grid' ? cards.first() : rows.first()).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `${view} fits at 390`).toBe(true);
  }
  expect(errors).toEqual([]);
});

const PAGE_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=', 'base64');

test('a weighed truck carries its weighbridge ticket: view, download and print, as at the weighbridge', async ({ page }) => {
  test.setTimeout(120000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await login(page);
  const left = trucks[4]; // weighed in and out, on the road
  const pages: string[] = [];
  await page.route('**/api/bff/api/v1/portal/tracking*', (r) => r.fulfill({ json: trucks }));
  await page.route('**/api/bff/api/v1/portal/slips/*/weighing**', (r) => {
    const u = new URL(r.request().url());
    const slip = u.pathname.split('/slips/')[1].split('/')[0];
    if (u.pathname.endsWith('/ticket.png')) { pages.push(`${slip}@${u.searchParams.get('dpi')}`); return r.fulfill({ contentType: 'image/png', body: PAGE_PNG }); }
    if (slip !== left.id) return r.fulfill({ json: { ticket: null } });
    return r.fulfill({ json: { ticket: { id: '99999999-9999-4999-8999-999999999999', ticketNo: 'WBM-2026-000042', key: '2-DISPATCHED-FINAL',
      document: { standing: 'FINAL', issuedAt: at, note: null, fileName: 'Weighbridge ticket WBM-2026-000042.pdf' } } } });
  });
  await page.goto('/portal/tracking', { waitUntil: 'domcontentloaded' });
  await page.evaluate(() => localStorage.removeItem('pms-truck-board-view'));
  await page.reload({ waitUntil: 'domcontentloaded' });

  // Only weighed trucks offer a ticket.
  await expect(page.locator('article.portal-truck')).toHaveCount(12);
  await expect(page.getByRole('button', { name: 'Weighbridge ticket for LS-BOARD-01' })).toHaveCount(0);

  // The card opens the ticket in the viewer: the same page, Open PDF, Download and Print.
  await page.getByRole('button', { name: `Weighbridge ticket for ${left.vehicleReg}` }).click();
  const viewer = page.getByRole('dialog', { name: /Weighbridge ticket WBM-2026-000042/ });
  await expect(viewer.getByRole('img', { name: 'Weighbridge ticket WBM-2026-000042' })).toBeVisible();
  await expect(viewer).toContainText('Issued');
  await expect(viewer).toContainText('Recorded weights never change');
  await expect(viewer.getByRole('link', { name: 'Download' })).toHaveAttribute('href', `/api/bff/api/v1/portal/slips/${left.id}/weighing/ticket.pdf?download=true`);
  await expect(viewer.getByRole('button', { name: 'Open PDF' })).toBeVisible();
  await expect.poll(() => pages).toContain(`${left.id}@144`);
  await viewer.getByRole('button', { name: 'Print' }).click();
  await expect.poll(() => pages).toContain(`${left.id}@200`);
  await page.keyboard.press('Escape');
  await expect(viewer).toBeHidden();
  await expect(page).toHaveURL(/\/portal\/tracking$/);

  // In the table, the row's ticket button opens it too, without leaving the board.
  await page.getByRole('tab', { name: 'Table' }).click();
  await page.getByRole('button', { name: `Weighbridge ticket for ${left.vehicleReg}` }).click();
  await expect(viewer.getByRole('img', { name: 'Weighbridge ticket WBM-2026-000042' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page).toHaveURL(/\/portal\/tracking$/);
  await page.getByRole('tab', { name: 'Grid' }).click();
  expect(errors).toEqual([]);
});


test('a truck that broke down says so, and the distributor reports a breakdown on the road with the truck that took the load', async ({ page }) => {
  test.setTimeout(120000);
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  const road = { ...trucks[4], id: '77777777-7777-4777-8777-777777777791', slipNo: 'LS-ROAD-01', vehicleReg: 'GR 5005-26' };
  // At the plant: its truck broke down before loading, and the slip waits for another one.
  const back = { ...trucks[0], id: '77777777-7777-4777-8777-777777777792', slipNo: 'LS-BACK-01', vehicleReg: null, driverName: null,
    brokeDownReg: 'GR 6006-26', brokeDownAt: at, breakdownReason: 'Gearbox failed' };
  let sent: { note?: string; replacementReg?: string | null } | null = null;
  const board = () => [sent ? { ...road, roadBreakdownAt: at, roadBreakdownNote: sent.note, roadBreakdownReg: sent.replacementReg } : road, back];
  await login(page);
  await page.route('**/api/bff/api/v1/portal/tracking*', (r) => r.fulfill({ json: board() }));
  await page.route(`**/api/bff/api/v1/portal/slips/${road.id}/road-breakdown`, (r) => { sent = r.request().postDataJSON(); return r.fulfill({ json: board()[0] }); });
  await page.goto('/portal/tracking');
  await expect(page.getByText('GR 6006-26 broke down at the plant.')).toBeVisible();
  await expect(page.getByText('Name a replacement truck for this slip.', { exact: false })).toBeVisible();
  await page.getByRole('button', { name: 'Report a breakdown' }).click();
  const dialog = page.getByRole('dialog', { name: 'GR 5005-26 broke down' });
  const report = dialog.getByRole('button', { name: 'Report a breakdown' });
  await expect(report).toBeDisabled();
  await dialog.getByLabel('What happened').fill('Tyre burst at Ashaiman');
  await dialog.getByLabel('Truck that took the load (optional)').fill('gr 7777-22');
  await report.click();
  await expect.poll(() => sent).toEqual({ note: 'Tyre burst at Ashaiman', replacementReg: 'GR 7777-22' });
  await expect(dialog).not.toBeVisible();
  await expect(page.getByText('Broke down on the road, load moved to GR 7777-22.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Update breakdown' })).toBeVisible();
  expect(errors).toEqual([]);
});
