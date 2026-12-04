import { financePath } from "../src/lib/paths";
import { expect, test } from '@playwright/test';

test('Mark as Paid records only the selected invoice and keeps the detail panel open', async ({ page }) => {
  await page.goto(financePath('/api/auth/login?returnTo=/billing/invoices'));
  await page.locator('#username').fill('officer');
  await page.locator('#password').fill(process.env.E2E_PASSWORD ?? 'Cement@2026!');
  await page.locator('#kc-login').click();
  await expect(page.locator('.workspace-header')).toBeVisible();
  const detail = await page.evaluate(async () => {
    const list = await (await fetch('/api/bff/api/v1/billing/invoices?status=ISSUED&size=5')).json();
    return (await fetch(`/api/bff/api/v1/billing/invoices/${list.items[0].id}`)).json();
  });
  const inv = detail.invoice;
  const balance = Number(inv.balance).toFixed(2);
  let posted: Record<string, unknown> | undefined;
  let posts = 0;
  // Exercise the payment UI without posting demo money. Actual ledger settlement
  // and duplicate protection are covered by the database integration tests.
  await page.route(`**/api/bff/api/v1/billing/invoices/${inv.id}`, async route => {
    if (!posted) return route.fallback();
    await route.fulfill({ json: { ...detail, invoice: { ...inv, status: 'PAID', balance: '0.00', paidTotal: inv.total } } });
  });
  await page.route('**/api/bff/api/v1/receivables/receipts', async route => {
    if (route.request().method() !== 'POST') return route.fallback();
    posts++;
    posted = route.request().postDataJSON();
    await route.fulfill({ json: { receiptId: 'test-receipt', receiptNo: 'RCT-UI-PAYMENT', settled: balance, applied: balance, unapplied: '0.00', duplicate: false } });
  });
  await page.goto(financePath(`/billing/invoices?open=${inv.id}`));
  const panel = page.locator('.document-sheet');
  const action = panel.getByRole('button', { name: 'Mark as Paid', exact: true });
  await action.click();
  const payment = page.getByRole('dialog', { name: 'Mark invoice as paid', exact: true });
  await expect(payment.locator('#rc-amount')).toHaveValue(balance);
  await expect(payment.getByText(inv.invoiceNo, { exact: true })).toBeVisible();
  const submit = payment.getByRole('button', { name: 'Mark as Paid', exact: true });
  await expect(submit).toBeDisabled();
  await payment.getByPlaceholder('Bank transaction or FT reference').fill('UI-PAYMENT-CHECK');
  await expect(submit).toBeEnabled();
  await payment.locator('#rc-amount').fill('1.00');
  await expect(submit).toBeDisabled();
  await payment.locator('#rc-amount').fill(balance);
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await payment.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
  await submit.click();
  const done = page.getByRole('dialog', { name: 'Invoice paid', exact: true });
  await expect(done).toBeVisible();
  expect(posts).toBe(1);
  expect(posted).toMatchObject({ customerId: inv.customerId, method: 'BANK_TRANSFER', amount: balance, reference: 'UI-PAYMENT-CHECK', allocations: [{ invoiceId: inv.id, amount: balance }] });
  await done.getByRole('button', { name: 'Done', exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`/billing/invoices\\?open=${inv.id}`));
  await expect(panel).toBeVisible();
  await expect(panel.getByText('Paid', { exact: true }).first()).toBeVisible();
  await expect(action).toHaveCount(0);
});
