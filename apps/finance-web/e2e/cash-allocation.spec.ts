import { expect, test, type Page } from "@playwright/test";

// The cash allocation desk against fixed answers from the API: the worklist, a split, apply and undo from the toast.
const row = {
  id: "cust-1", code: "CUS-T1", name: "Tema Test Distributors", accountType: "ACCOUNT", region: null, credit: "1500.00", held: "500.00", available: "1000.00",
  openBalance: "1800.00", overdue: "600.00", oldestOverdueDays: 50, openInvoices: 2, applies: "1000.00", closes: 1, overdueCleared: "600.00", creditDays: 9,
  releases: [{ id: "o1", orderNo: "SO-TEST-1", total: "200.00" }], releasesValue: "200.00", competing: [], autoApply: false, score: 5000,
  reasons: [{ kind: "release", tone: "good", text: "Releases SO-TEST-1 held for payment", amount: "200.00" }, { kind: "overdue", tone: "bad", text: "Clears overdue", amount: "600.00" }],
  lines: [{ invoiceId: "i1", invoiceNo: "INV-T-1", amount: "600.00", closes: true }, { invoiceId: "i2", invoiceNo: "INV-T-2", amount: "400.00", closes: false }], skippedClaims: 0,
};
const queue = {
  rows: [row],
  summary: { waiting: "1000.00", held: "500.00", owed: "1800.00", overdue: "600.00", distributors: 1, oldestCreditDays: 9, releasableOrders: 1, releasableValue: "200.00",
    appliedCount: 0, appliedAmount: "0.00", autoCount: 0, undoneCount: 0, undoneAmount: "0.00", invoicesSettled: 0 },
};
const workbench = {
  customer: { id: "cust-1", code: "CUS-T1", name: "Tema Test Distributors", accountType: "ACCOUNT", status: "ACTIVE", termsDays: 30, whtAgent: false, vatWithholdingAgent: false, hasEmail: true, hasPhone: true },
  credit: "1500.00", held: "500.00", available: "1000.00",
  sources: [
    { receiptId: "r1", receiptNo: "RCT-T-1", receivedAt: "2026-11-26T10:00:00Z", method: "BANK_TRANSFER", reference: "FT-1", amount: "600.00", ageDays: 9 },
    { receiptId: "r2", receiptNo: "RCT-T-2", receivedAt: "2026-12-01T10:00:00Z", method: "MTN_MOMO", reference: "MM-2", amount: "900.00", ageDays: 4 },
  ],
  invoices: [
    { id: "i1", invoiceNo: "INV-T-1", invoiceDate: "2026-10-01", dueDate: "2026-10-16", total: "600.00", settled: "0", balance: "600.00", status: "ISSUED", daysOverdue: 50, orders: ["SO-OLD"], claimNo: null, referencedBy: [] },
    { id: "i2", invoiceNo: "INV-T-2", invoiceDate: "2026-11-20", dueDate: "2026-12-20", total: "1200.00", settled: "0", balance: "1200.00", status: "ISSUED", daysOverdue: 0, orders: [], claimNo: null, referencedBy: [] },
  ],
  openTotal: "1800.00",
  position: { limit: "2000.00", exposure: "1900.00", available: "100.00", overdue: "600.00", oldestOverdueDays: 50, onHold: true, holdReasons: [], active: true, maxOverdueDays: 45 },
  heldOrders: [{ id: "o1", orderNo: "SO-TEST-1", total: "200.00", prepayment: false }],
  autoApply: false, tolerance: "5.00", whtRate: "3.00", vatWithholdingRate: "7.00", recent: [],
};

async function setup(page: Page, posted: unknown[], undone: string[]) {
  await page.route("**/api/bff/api/v1/allocation/queue*", (r) => r.fulfill({ json: queue }));
  await page.route("**/api/bff/api/v1/allocation/unclaimed*", (r) => r.fulfill({ json: {
    bankLines: 1, bankAmount: "2500.00", bankOldest: "2026-11-20", notices: 0, noticesAmount: "0", noticesOldest: null, noticeRows: [],
    lines: [{ id: "bl1", line_date: "2026-11-20", description: "TRF TEMA TEST DISTRIBUTORS", reference: "FT-99", amount: "2500.00", status: "SUGGESTED", confidence: 85,
      match_reason: "Customer name in the narration", suggested_customer_id: "cust-1", suggested_customer_name: "Tema Test Distributors", suggested_customer_code: "CUS-T1" }],
  } }));
  await page.route("**/api/bff/api/v1/allocation/customers/cust-1", (r) => r.fulfill({ json: workbench }));
  await page.route("**/api/bff/api/v1/allocation/customers/cust-1/apply", (r) => {
    posted.push(r.request().postDataJSON());
    return r.fulfill({ json: { batchId: "b1", batchNo: "RA-2026-000777", applied: "1000.00", invoices: 2, creditLeft: "500.00", heldOrders: [] } });
  });
  await page.route("**/api/bff/api/v1/allocation/batches/b1/undo", (r) => { undone.push(r.request().postDataJSON().reason); return r.fulfill({ json: { status: "UNDONE", batchNo: "RA-2026-000777" } }); });
  await page.goto("/api/auth/login?returnTo=%2Ffinance%2Freceivables%2Fallocation%3Fcustomer%3Dcust-1");
  await page.locator("#username").fill("cashier"); await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!"); await page.locator("#kc-login").click();
  await page.waitForURL("**/receivables/allocation**");
}

test("the desk says what each split does, never touches held money, applies and undoes", async ({ page }) => {
  const posted: unknown[] = [];
  const undone: string[] = [];
  await setup(page, posted, undone);
  await expect(page.getByRole("heading", { name: "Cash allocation" })).toBeVisible();
  // one plain line per distributor instead of badges
  await expect(page.getByText(/Frees SO-TEST-1 · Pays 1 invoice in full/).first()).toBeVisible();
  // only the free 1,000 is offered: the 500 held for loading stays out
  const apply = page.getByRole("button", { name: /^Apply GH₵ 1,000\.00/ });
  await expect(apply).toBeVisible();
  await expect(page.getByText("Frees SO-TEST-1", { exact: true })).toBeVisible();

  await page.getByRole("button", { name: /Overdue first/ }).click();
  await apply.click();
  await expect.poll(() => posted.length).toBe(1);
  expect(posted[0]).toEqual({ strategy: "OVERDUE", lines: [{ invoiceId: "i1", amount: "600.00", sourceReceiptId: null }, { invoiceId: "i2", amount: "400.00", sourceReceiptId: null }] });
  await expect(page.getByText("GH₵ 1,000.00 applied")).toBeVisible();
  await expect(page.getByText("RA-2026-000777")).toBeVisible();
  await page.getByRole("button", { name: "Undo", exact: true }).click();
  await expect.poll(() => undone.length).toBe(1);
  await expect(page.locator("[data-sonner-toast]").filter({ hasText: "undone" })).toBeVisible();
});

test("one click on a worklist row applies the suggested split", async ({ page }) => {
  const posted: unknown[] = [];
  await setup(page, posted, []);
  await page.getByRole("button", { name: /^Apply the suggested GH₵ 1,000\.00 for Tema Test Distributors/ }).click();
  await expect.poll(() => posted.length).toBe(1);
  expect(posted[0]).toEqual({ strategy: "OLDEST", lines: [{ invoiceId: "i1", amount: "600.00", sourceReceiptId: null }, { invoiceId: "i2", amount: "400.00", sourceReceiptId: null }] });
  await expect(page.locator("[data-sonner-toast]").filter({ hasText: "RA-2026-000777" })).toBeVisible();
});

test("unmatched money shows who it looks like", async ({ page }) => {
  await setup(page, [], []);
  await page.getByRole("tab", { name: /Unmatched money/ }).click();
  await expect(page.getByText("TRF TEMA TEST DISTRIBUTORS")).toBeVisible();
  await expect(page.getByText("Customer name in the narration")).toBeVisible();
});

test("keyboard: space pays the focused invoice in full and the list stays inside a phone screen", async ({ page }) => {
  await setup(page, [], []);
  await page.getByRole("button", { name: "Clear", exact: true }).click();
  await page.getByLabel(/Open invoices\./).focus();
  await page.keyboard.press(" ");
  await expect(page.getByRole("button", { name: /^Apply GH₵ 600\.00/ })).toBeVisible();
  await page.keyboard.press("ArrowDown");
  await page.keyboard.press(" ");
  await expect(page.getByRole("button", { name: /^Apply GH₵ 1,000\.00/ })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});
