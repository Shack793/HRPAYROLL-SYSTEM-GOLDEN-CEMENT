import { expect, test, type Page } from "@playwright/test";

const GATE = "/api/bff/api/v1/operations/gate";

async function login(page: Page, user: string, path: string) {
  await page.goto(`/api/auth/login?retry=1&returnTo=${encodeURIComponent(path)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL(`**${path}**`);
}

const booking = {
  id: "5a5a5a5a-5a5a-4a5a-8a5a-5a5a5a5a5a5a", appointmentNo: "DA-2026-000901", orderId: "6b6b6b6b-6b6b-4b6b-8b6b-6b6b6b6b6b6b", poNo: "PO-2026-000901",
  orderLineId: "7c7c7c7c-7c7c-4c7c-8c7c-7c7c7c7c7c7c", supplierId: "8d8d8d8d-8d8d-4d8d-8d8d-8d8d8d8d8d8d", supplierName: "Tema Spares Ltd",
  itemId: null, itemCode: "SP-BEARING", description: "Mill bearing", receiveMethod: "STORE", unit: "PIECE", expectedQuantity: "6",
  vehicleReg: "GS 1010-24", driverName: "Yaw Driver", driverPhone: "0240000000",
  arrivalFrom: new Date(Date.now() - 10 * 60_000).toISOString(), arrivalTo: new Date(Date.now() + 2 * 3600_000).toISOString(),
  status: "SCHEDULED", exceptionApproved: false, exceptionReason: null, currency: "GHS", gatePassId: null, ticketId: null, receivedQuantity: null,
};

test("other goods are counted at the gate: nothing comes in uncounted or above the booking, and a short load is let in", async ({ page }) => {
  await page.route(`**${GATE}/on-site`, (r) => r.fulfill({ json: [] }));
  await page.route(`**${GATE}/passes?*`, (r) => r.fulfill({ json: [] }));
  await page.route(`**${GATE}/slips*`, (r) => r.fulfill({ json: [] }));
  await page.route(`**${GATE}/vehicle?*`, (r) => r.fulfill({ json: { vehicleReg: booking.vehicleReg, deliveryAppointment: booking, others: [] } }));
  type Sent = { countedQuantity?: number | null; deliveryAppointmentId?: string };
  let sent = null as Sent | null;
  await page.route(`**${GATE}/other`, (r) => {
    sent = r.request().postDataJSON();
    return r.fulfill({ status: 201, json: { id: "9e9e9e9e-9e9e-4e9e-8e9e-9e9e9e9e9e9e", passNo: "GP-GOODS-1", purpose: "SUPPLIER_DELIVERY", vehicleReg: booking.vehicleReg, party: booking.supplierName, status: "ON_SITE", enteredAt: new Date().toISOString() } });
  });
  await login(page, "weighbridge", "/operations/gate");
  await page.getByLabel("Arrival clearance", { exact: true }).fill("GS 1010-24");
  await page.keyboard.press("Enter");

  const count = page.getByLabel("Count what it brought");
  const letIn = page.getByRole("button", { name: "Confirm truck and let in" });
  await expect(count).toBeVisible();
  await expect(page.getByText("PIECE · 6 booked")).toBeVisible();
  await expect(letIn).toBeDisabled();

  await count.fill("7");
  await expect(page.getByText("More than booked. Let in only what was booked and send the rest back.")).toBeVisible();
  await expect(letIn).toBeDisabled();

  await count.fill("5");
  await expect(page.getByText("1 PIECE short. It comes in and the shortfall is recorded.")).toBeVisible();
  await letIn.click();
  await expect.poll(() => sent?.countedQuantity).toBe(5);
  expect(sent?.deliveryAppointmentId).toBe(booking.id);
});

test("a bill whose order still has a truck out says so, offers no approval, and stays out of a new payment run", async ({ page }) => {
  const why = "Waiting for trucks on PO-2026-000901: GS 1010-24 is still at the plant, not offloaded and confirmed yet. 1 of 2 trucks in.";
  const bill = {
    id: "1f1f1f1f-1f1f-4f1f-8f1f-1f1f1f1f1f1f", bill_no: "SB-2026-000901", supplier_invoice_no: "TS-INV-77", supplier_id: booking.supplierId, supplier_name: booking.supplierName,
    bill_date: "2026-12-24", due_date: "2027-01-23", currency: "GHS", fx_rate: "1", subtotal: "6000", tax_total: "0", total: "6000", wht_amount: "0", paid_total: "0", balance: "6000",
    status: "DRAFT", match_status: "MATCHED", match_notes: null, po_ref: booking.poNo, created_name: "Procurement", created_at: new Date().toISOString(), days_overdue: 0,
    waiting_for_trucks: why, waiting_since: new Date().toISOString(),
  };
  const posted = { ...bill, id: "2a2a2a2a-2a2a-4a2a-8a2a-2a2a2a2a2a2a", bill_no: "SB-2026-000902", status: "POSTED", waiting_for_trucks: null, waiting_since: null };
  const postedWaiting = { ...bill, id: "3b3b3b3b-3b3b-4b3b-8b3b-3b3b3b3b3b3b", bill_no: "SB-2026-000903", status: "POSTED" };
  const all = [bill, posted, postedWaiting];
  await page.route("**/api/bff/api/v1/payables/bills?*", (r) => r.fulfill({ json: all }));
  await page.route("**/api/bff/api/v1/payables/bills", (r) => r.fulfill({ json: all }));
  await page.route(`**/api/bff/api/v1/payables/bills/${bill.id}`, (r) => r.fulfill({ json: { ...bill, lines: [], taxes: [], payments: [] } }));
  await login(page, "officer", "/finance/payables/bills");

  await expect(page.getByText("Waiting for trucks").first()).toBeVisible();
  await page.getByText("SB-2026-000901", { exact: true }).click();
  await expect(page.getByText(why)).toBeVisible();
  await expect(page.getByText("It goes to the finance manager by itself once every truck is in.")).toBeVisible();
  await expect(page.getByRole("button", { name: /Submit/ })).toHaveCount(0);

  await page.goto("/finance/payables/runs");
  await page.getByRole("button", { name: /New payment run/ }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText("SB-2026-000902", { exact: true })).toBeVisible();
  await expect(dialog.getByText("1 bill waiting for trucks")).toBeVisible();
  await expect(dialog.getByRole("checkbox")).toHaveCount(1);
  await expect(dialog.getByRole("checkbox")).not.toHaveAccessibleName(/000903/);
});
