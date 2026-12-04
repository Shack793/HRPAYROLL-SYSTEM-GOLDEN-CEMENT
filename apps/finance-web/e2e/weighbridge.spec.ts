import { financePath } from "../src/lib/paths";
import { expect, test, type Page } from "@playwright/test";

/**
 * The weighbridge, SmartPort-style: the operator's dashboard, Manual Entry (logged by hand, with its reason and the
 * duplicate warning) and the ticket sheet. The weighbridge API is answered here, so nothing is written to the plant.
 */

async function login(page: Page, user: string, path: string) {
  await page.goto(financePath(`/api/auth/login?returnTo=${encodeURIComponent(path)}`), { waitUntil: "domcontentloaded" });
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/auth/"), { waitUntil: "domcontentloaded" });
  await page.waitForLoadState("networkidle"); // typed before React takes over the inputs, text is lost
}

const now = new Date().toISOString();
function ticket(over: Record<string, unknown> = {}) {
  return {
    id: "11111111-1111-4111-8111-111111111111", ticketNo: "TSP-E2E-1", source: "SCALE", operation: "DISPATCH", weighedAt: now, vehicleReg: "GR 4521-22",
    vehicleId: null, grossKg: "45030.0", tareKg: "15000.0", netKg: "30030.0", status: "EXITED", scaleName: "Tsopoli weighbridge", slipId: "s", slipNo: "LS-2026-000001",
    orderNo: "SO-2026-000001", customerName: "Tema Depot Distributors", product: "Cement CEM II 42.5R, 50 kg", expectedKg: "30000.0", supplierId: null,
    supplierName: null, itemId: null, material: null, waybillNo: null, waybillKg: null, appointmentId: null, apptNo: null, driverName: "Kofi Asante",
    driverPhone: "+233 24 000 1111", trailerNo: null, outcome: "DISPATCHED", outcomeNote: null, dispatchedAt: now, invoiceNo: "INV-2026-000001",
    receivedKg: null, operatorId: null, operatorName: null, reason: null, supervisor: null, duplicateAck: false, hasPhoto: false, reviewStatus: null,
    reviewedName: null, reviewedAt: null, reviewNote: null, voidedAt: null, voidedName: null, voidReason: null, correctsTicketNo: null, correctedBy: null,
    waybillDiffKg: null, version: 1, createdAt: now, updatedAt: now, ...over,
  };
}

test("the operator's dashboard leads with the Command-centre hero and live cards", async ({ page }) => {
  await login(page, "weighbridge", "/plant/dashboard");
  await expect(page.getByRole("heading", { name: "Weighbridge", exact: true })).toBeVisible();
  await expect(page.getByText("Ghana time", { exact: false }).first()).toBeVisible();
  for (const card of ["Tickets today", "Cement out", "Material in", "Awaiting review"]) await expect(page.getByText(card, { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: "Dashboard" }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: "Manual entry" }).first()).toBeVisible();
});

test("manual entry warns of a possible duplicate and logs the ticket once acknowledged", async ({ page }) => {
  let posted: Record<string, unknown> | null = null;
  await page.route("**/api/bff/api/v1/operations/weighbridge/truck?*", (r) => r.fulfill({ json: {
    reg: "GN 7731-21", found: true, lastSeenAt: now, lastTare: "14200.0", lastParty: "Clinker Imports", recentTares: ["14200.0"], recentGrosses: ["43800.0"],
    duplicate: { ticketNo: "TSP-E2E-0", source: "SCALE", weighedAt: now, minutesAgo: 12, netKg: "29600.0" },
  } }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/suppliers", (r) => r.fulfill({ json: [{ id: "22222222-2222-4222-8222-222222222222", code: "CIF", name: "Clinker Imports", category: "RAW_MATERIAL" }] }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/manual", async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ status: 201, json: ticket({ id: "33333333-3333-4333-8333-333333333333", ticketNo: "WBM-2026-099999", source: "MANUAL", operation: "RECEIPT",
      vehicleReg: "GN 7731-21", grossKg: "43800.0", tareKg: "14200.0", netKg: "29600.0", outcome: "RECEIVED", supplierName: "Clinker Imports", reviewStatus: "PENDING",
      reason: "Weighbridge software offline", operatorName: "Yaw Mensah" }) });
  });
  await login(page, "weighbridge", "/plant/manual-entry");
  await page.getByLabel("Vehicle registration").fill("GN 7731-21");
  await page.getByText("Bringing material in").click();
  await expect(page.getByLabel("Tare, empty (kg)")).toHaveValue("14200");
  await expect(page.getByText("from history")).toBeVisible();
  await page.getByLabel("Gross, loaded (kg)").fill("43800");
  await expect(page.getByText("29,600 kg").first()).toBeVisible();
  await page.getByLabel("Supplier", { exact: true }).selectOption({ label: "Clinker Imports" });
  await page.getByLabel("Material", { exact: true }).selectOption({ index: 1 });
  await page.getByLabel("Reason", { exact: true }).selectOption("Weighbridge software offline");
  const log = page.getByRole("button", { name: /Log ticket/ });
  await expect(page.getByText(/was weighed by the scale 12 minutes ago/)).toBeVisible();
  await expect(log).toBeDisabled();
  await page.getByText("This is a different weighing: log it anyway").click();
  await log.click();
  await expect(page.getByText("WBM-2026-099999 logged").first()).toBeVisible();
  expect(posted).toMatchObject({ vehicleReg: "GN 7731-21", operation: "RECEIPT", grossKg: "43800", tareKg: "14200", reason: "Weighbridge software offline", duplicateAck: true });
  expect(typeof (posted as unknown as { clientRef: string }).clientRef).toBe("string");
});

function slip(over: Record<string, unknown> = {}) {
  return {
    id: "44444444-4444-4444-8444-444444444444", slipNo: "LS-2026-000777", token: "t", orderId: "o", orderNo: "SO-2026-000777", orderStatus: "LOADING",
    collection: "PICKUP", customerId: "c", customerName: "Tema Depot Distributors", customerCode: "TDD", truckSeq: 1, sku: "CEM-42", product: "Cement CEM II 42.5R, 50 kg",
    quantity: "600", uom: "BAG", tonnes: "30", status: "ISSUED", vehicleReg: "GR 4521-22", driverName: "Kofi Asante", driverPhone: null, loadingPoint: 2,
    scheduledDate: now.slice(0, 10), tareKg: null, grossKg: null, netKg: null, bagsLoaded: null, weighbridgeTicket: null, holdReason: null, weighedInAt: null,
    loadedAt: null, dispatchedAt: null, invoiceNo: null, ...over,
  };
}

test("manual entry shows the slip's payment and won't log a truck that isn't paid", async ({ page }) => {
  const short = "Cleared payment is GH₵ 34,720.00 short of the GH₵ 54,720.00 still to load. The cashier must verify the payment before this truck is loaded.";
  let paid = false;
  await page.route("**/api/bff/api/v1/operations/weighbridge/truck?*", (r) => r.fulfill({ json: { reg: "GR 4521-22", found: false, cementSlip: slip() } }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/slip?*", (r) => r.fulfill({ json: { cementSlip: slip(), tickets: [], gate: {
    slip: slip(), mayEnter: paid, problems: paid ? [] : [short],
    payment: { method: "MOMO", status: paid ? "PAID" : "NOT_PAID", cleared: paid, orderTotal: "54720.00", truckValue: "54720.00", needed: "54720.00",
      available: paid ? "54720.00" : "20000.00", shortfall: paid ? "0" : "34720.00", verified: paid ? "54720.00" : "20000.00", awaiting: paid ? "0" : "34720.00",
      awaitingCount: paid ? 0 : 1, creditLimit: null, creditAvailable: null, message: paid ? null : short,
      receipts: [{ receiptNo: "RCT-2026-000912", amount: "20000.00", method: "MOMO", paidOn: now.slice(0, 10) }] },
  } } }));
  await login(page, "weighbridge", "/plant/manual-entry");
  await page.getByLabel("Vehicle registration").fill("GR 4521-22");
  await expect(page.getByLabel("Loading slip", { exact: true })).toHaveValue("LS-2026-000777");
  await page.getByLabel("Gross, loaded (kg)").fill("45030");
  await page.getByLabel("Tare, empty (kg)").fill("15000");
  await page.getByLabel("Reason", { exact: true }).selectOption("Weighbridge software offline");

  const card = page.getByRole("region", { name: "Payment" });
  await expect(card.getByText("Not paid", { exact: true })).toBeVisible();
  await expect(card.getByText("GH₵ 34,720.00").first()).toBeVisible();
  await expect(card.getByText("RCT-2026-000912")).toBeVisible();
  await expect(card.getByRole("alert")).toContainText("Don't load this truck");
  await expect(page.getByText("Not paid: don't load")).toBeVisible();
  await expect(page.getByRole("button", { name: /Log ticket/ })).toBeDisabled();

  // The cashier verifies the rest: the screen checks the slip again by itself and the truck may be logged.
  paid = true;
  await expect(card.getByText("Paid", { exact: true })).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("button", { name: /Log ticket/ })).toBeEnabled();
});

test("manual entry finds the loading slip as the operator types, whether the truck is still to load or already gone", async ({ page }) => {
  const toLoad = { slip: slip(), ready: true, payment: "PAID", problem: null };
  const gone = { slip: slip({ id: "55555555-5555-4555-8555-555555555555", slipNo: "LS-2026-000770", vehicleReg: "AS 3301-21", status: "DISPATCHED",
    netKg: "30010.0", bagsLoaded: "600", weighbridgeTicket: "TSP-0912", dispatchedAt: now, invoiceNo: "INV-2026-000912" }), ready: false, payment: null, problem: null };
  const asked: string[] = [];
  await page.route("**/api/bff/api/v1/operations/weighbridge/slips*", (r) => {
    const q = new URL(r.request().url()).searchParams.get("q") ?? "";
    asked.push(q);
    r.fulfill({ json: q ? [toLoad, gone] : [toLoad] });
  });
  await page.route("**/api/bff/api/v1/operations/weighbridge/slip?*", (r) => r.fulfill({ json: { cementSlip: slip(), tickets: [], gate: { slip: slip(), mayEnter: true, problems: [],
    payment: { method: "MOMO", status: "PAID", cleared: true, orderTotal: "54720.00", truckValue: "54720.00", needed: "54720.00", available: "54720.00", shortfall: "0",
      verified: "54720.00", awaiting: "0", awaitingCount: 0, creditLimit: null, creditAvailable: null, message: null, receipts: [] } } } }));
  await login(page, "weighbridge", "/plant/manual-entry");

  const field = page.getByRole("combobox", { name: "Loading slip" });
  await field.click();
  const list = page.getByRole("listbox", { name: "Loading slips" });
  await expect(list.getByRole("group", { name: "Released for loading" })).toContainText("LS-2026-000777");

  await field.fill("00077");
  await expect.poll(() => asked.at(-1)).toBe("00077");
  await expect(list.getByRole("group", { name: "To load" })).toContainText("Ready to load");
  const left = list.getByRole("group", { name: "Already dispatched" });
  await expect(left).toContainText("LS-2026-000770");
  await expect(left).toContainText("TSP-0912");
  await expect(left).toContainText("INV-2026-000912");

  await field.press("Enter");
  await expect(list).toBeHidden();
  await expect(field).toHaveValue("LS-2026-000777");
  await expect(page.getByLabel("Vehicle registration")).toHaveValue("GR 4521-22");
  await expect(page.getByRole("region", { name: "Payment" }).getByText("Paid", { exact: true })).toBeVisible();
});

test("the ticket sheet shows the journey, the tolerance gauge and moves through the list by keyboard", async ({ page }) => {
  const second = ticket({ id: "44444444-4444-4444-8444-444444444444", ticketNo: "TSP-E2E-2", vehicleReg: "CR 5522-19", grossKg: "44310.0", netKg: "29310.0",
    outcome: "SALES_HOLD", outcomeNote: "Net weight 29310 kg against 30000 kg on the slip", dispatchedAt: null, invoiceNo: null });
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets?*", (r) => r.fulfill({ json: [ticket(), second] }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets/1111*", (r) => r.fulfill({ json: { ticket: ticket(), history: [
    { id: 1, action: "create", actor_name: "Weighbridge software", message: "From the weighbridge software", before_json: null, after_json: null, at: now },
    { id: 2, action: "dispatch", actor_name: "Weighbridge software", message: "Dispatched on slip LS-2026-000001 and billed", before_json: null, after_json: null, at: now }] } }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets/4444*", (r) => r.fulfill({ json: { ticket: second, history: [] } }));
  await login(page, "weighbridge", "/plant/weighbridge");
  await page.getByText("TSP-E2E-1", { exact: true }).click();
  const sheet = page.getByRole("dialog");
  await expect(sheet.getByLabel("Where the truck is")).toContainText("Invoiced");
  await expect(sheet.getByText("+0.10%")).toBeVisible();
  await expect(sheet.getByText("within ±0.5%")).toBeVisible();
  await expect(sheet.getByText("Dispatched on slip LS-2026-000001 and billed")).toBeVisible();
  await page.keyboard.press("ArrowRight");
  await expect(sheet.getByText("TSP-E2E-2")).toBeVisible();
  await expect(sheet.getByText("Held for sales")).toBeVisible();
  await expect(sheet.getByText("outside ±0.5%")).toBeVisible();
});

test("the waybill takes the seals and driver's licence, then prints four copies that never change", async ({ page }) => {
  const tanker = ticket({ id: "66666666-6666-4666-8666-666666666666", ticketNo: "TSP-E2E-6", vehicleReg: "GT 3039-20", product: "Cement CEM II 42.5R, bulk" });
  let state = { ready: true, printed: false, printedAt: null as string | null, bulk: true, sealNos: null as string | null, driverLicence: null as string | null };
  const saved: unknown[] = [];
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets?*", (r) => r.fulfill({ json: [tanker] }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets/6666**", (r) => {
    const u = new URL(r.request().url());
    if (u.pathname.endsWith("/waybill.pdf")) return r.fulfill({ contentType: "application/pdf", body: "%PDF-1.4\n%%EOF" });
    if (u.pathname.endsWith("/waybill")) {
      if (r.request().method() === "PUT") {
        const body = r.request().postDataJSON();
        saved.push(body);
        state = { ...state, ...body };
      }
      return r.fulfill({ json: state });
    }
    return r.fulfill({ json: { ticket: tanker, history: [] } });
  });
  await login(page, "weighbridge", "/plant/weighbridge");
  await page.getByText("TSP-E2E-6", { exact: true }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Waybill" }).click();
  const dialog = page.getByRole("dialog", { name: "Waybill for GT 3039-20" });
  await expect(dialog).toContainText("Four copies: customer, driver, gate and office.");
  await dialog.getByLabel("Seal numbers").fill("gc-7781 gc-7782");
  await dialog.getByLabel("Driver's licence").fill("G 0123 4567");
  const pdf = page.context().waitForEvent("request", (r) => r.url().includes("/weighbridge/tickets/66666666-6666-4666-8666-666666666666/waybill.pdf"));
  await dialog.getByRole("button", { name: "Print waybill" }).click();
  expect((await pdf).frame().page()).not.toBe(page);
  expect(saved).toEqual([{ sealNos: "gc-7781 gc-7782", driverLicence: "G 0123 4567" }]);

  // Printed: the details are shown, not edited, and printing again gives the same document.
  state = { ...state, printed: true, printedAt: now, sealNos: "GC-7781, GC-7782" };
  await page.getByRole("dialog").getByRole("button", { name: "Waybill" }).click();
  await expect(dialog.getByText("GC-7781, GC-7782")).toBeVisible();
  await expect(dialog.getByLabel("Seal numbers")).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: "Print again" })).toBeVisible();
});
