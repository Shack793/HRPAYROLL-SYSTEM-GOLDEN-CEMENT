import { financePath } from "../src/lib/paths";
import { expect, test } from '@playwright/test';

test('receipt and invoice panels fit long references, both themes and narrow screens', async ({ page }) => {
  test.setTimeout(120000);
  const failures: string[] = [];
  page.on('pageerror', error => failures.push(error.message));
  await page.goto(financePath('/api/auth/login?returnTo=/billing/invoices'));
  await page.locator('#username').fill('officer');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.locator('.workspace-header')).toBeVisible();
  const ids = await page.evaluate(async () => {
    const invoices = await (await fetch('/api/bff/api/v1/billing/invoices?status=ISSUED&size=5')).json();
    const receipts = await (await fetch('/api/bff/api/v1/receivables/receipts?size=5')).json();
    return { invoice: invoices.items[0].id, receipt: receipts.items[0].id };
  });
  for (const mode of ['light', 'dark']) {
    await page.goto(financePath('/billing/invoices'));
    await page.getByRole('button', { name: `Use ${mode} mode` }).click();
    for (const [kind, path, id] of [['invoice', '/billing/invoices', ids.invoice], ['receipt', '/receivables/receipts', ids.receipt]]) {
      for (const width of [1440, 768, 390, 320]) {
        await page.setViewportSize({ width, height: 1000 });
        await page.goto(financePath(`${path}?open=${id}`));
        const panel = page.locator('.document-sheet');
        await expect(panel.locator('.document-summary')).toBeVisible();
        await expect(panel.getByRole('button', { name: 'Close', exact: true })).toBeInViewport();
        const fits = await panel.evaluate(el => ({
          panel: el.scrollWidth <= el.clientWidth + 1,
          body: el.lastElementChild!.scrollWidth <= el.lastElementChild!.clientWidth + 1,
          facts: Array.from(el.querySelectorAll('.document-detail > dl dd')).every(cell => cell.scrollWidth <= cell.clientWidth + 1),
        }));
        expect(fits, `${kind} ${mode} ${width}`).toEqual({ panel: true, body: true, facts: true });
        if (width === 1440 || width === 390) await panel.screenshot({ path: `/private/tmp/${kind}-detail-${mode}-${width}.png` });
        const ledger = panel.getByRole('list', { name: kind === 'invoice' ? 'Invoice ledger entries' : 'Receipt ledger entries' });
        await ledger.scrollIntoViewIfNeeded();
        await expect(ledger).toBeVisible();
        expect(await ledger.locator('li').count()).toBeGreaterThan(0);
        await page.keyboard.press('Escape');
        await expect(panel).toHaveCount(0);
      }
    }
  }
  expect(failures).toEqual([]);
});
