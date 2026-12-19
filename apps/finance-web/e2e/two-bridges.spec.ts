import { expect, test, type Page } from "@playwright/test";

/**
 * The entry and exit weighbridges: the two lanes on the Weighbridge page, Manual Entry logging one bridge's weighing onto the
 * truck's ticket from the other, and the gate recording a truck the weighbridge weighed in before the gate saw it. The plant
 * API is answered here, so nothing is written to the plant.
 */

const OPS = "**/api/bff/api/v1/operations";
const now = new Date().toISOString();
const minutesAgo = (m: number) => new Date(Date.now() - m * 60_000).toISOString();

async function login(page: Page, user: string, path: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`, { waitUntil: "domcontentloaded" });
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/auth/"), { waitUntil: "domcontentloaded" });
  await page.waitForLoadState("networkidle"); // typed before React takes over the inputs, text is lost
}

function slip(over: Record<string, unknown> = {}) {
  return {
    id: "44444444-4444-4444-8444-444444444444", slipNo: "LS-2026-000777", token: "t", orderId: "o", orderNo: "SO-2026-000777", orderStatus: "LOADING",
    collection: "PICKUP", customerId: "c", customerName: "Tema Depot Distributors", customerCode: "TDD", truckSeq: 1, sku: "CEM-42", product: "Cement CEM II 42.5R, 50 kg",
    quantity: "600", uom: "BAG", tonnes: "30", status: "WEIGHED_IN", vehicleReg: "GR 4521-22", driverName: "Kofi Asante", driverPhone: null, loadingPoint: 2,
    scheduledDate: now.slice(0, 10), tareKg: "15000.0", grossKg: null, netKg: null, bagsLoaded: null, weighbridgeTicket: "TSP-IN-1", holdReason: null,
    weighedInAt: now, loadedAt: null, dispatchedAt: null, invoiceNo: null, ...over,
  };
}

/** A truck weighed empty at the entry bridge, waiting for its loaded weight at the exit bridge. */
function weighedIn(over: Record<string, unknown> = {}) {
  return {
    id: "55555555-5555-4555-8555-555555555555", ticketNo: "TSP-IN-1", source: "SCALE", operation: "DISPATCH", weighedAt: minutesAgo(20), vehicleReg: "GR 4521-22",
    vehicleId: null, grossKg: null, tareKg: "15000.0", netKg: null, status: "PENDING", scaleName: "Entry weighbridge", slipId: "44444444-4444-4444-8444-444444444444",
    slipNo: "LS-2026-000777", orderNo: "SO-2026-000777", customerName: "Tema Depot Distributors", product: "Cement CEM II 42.5R, 50 kg", expectedKg: "30000.0",
    supplierId: null, supplierName: null, itemId: null, material: null, waybillNo: null, waybillKg: null, appointmentId: null, apptNo: null, driverName: "Kofi Asante",
    driverPhone: null, trailerNo: null, outcome: "WEIGHED_IN", outcomeNote: null, dispatchedAt: null, invoiceNo: null, receivedKg: null, operatorId: null,
    operatorName: "Kwame Boateng", reason: null, supervisor: null, duplicateAck: false, hasPhoto: false, reviewStatus: null, reviewedName: null, reviewedAt: null,
    reviewNote: null, voidedAt: null, voidedName: null, voidReason: null, correctsTicketNo: null, correctedBy: null, waybillDiffKg: null, version: 1,
    createdAt: minutesAgo(20), updatedAt: minutesAgo(20), tareBridge: "ENTRY", tareAt: minutesAgo(20), tareBy: "Kwame Boateng", tareSource: "SCALE",
    grossBridge: null, grossAt: null, grossBy: null, grossSource: null, secondTicketNo: null, gatePassId: "p", gatePassNo: "GP-2026-000301", gatePassStatus: "ON_SITE",
    usualTareKg: "14950.0", tareNote: null, gateNote: null, ...over,
  };
}

test("the weighbridge shows the entry and exit bridges side by side, and either alone at its own screen", async ({ page }) => {
  await page.route(`${OPS}/weighbridge/bridges`, (r) => r.fulfill({ json: {
    toWeighIn: [{ id: "66666666-6666-4666-8666-666666666666", passNo: "GP-2026-000302", purpose: "CEMENT_DISPATCH", vehicleReg: "GR 7788-26", slipId: "s2",
      slipNo: "LS-2026-000778", orderNo: "SO-2026-000778", party: "Ho Traders", driverName: null, note: null, status: "ON_SITE", enteredAt: minutesAgo(4),
      enteredName: "Gate", exitedAt: null, exitedName: null, exitRef: null, ticketNo: null, ticketStatus: null, slipStatus: "ISSUED", minutesOnSite: 4,
      mayExit: false, exitReason: "Not weighed yet", documentRequired: false, ticketId: null }],
    toWeighOut: [{ ticket: weighedIn(), slip: slip({ status: "LOADED" }), stage: "READY", bridge: "EXIT" }],
    recent: [
      { id: "77777777-7777-4777-8777-777777777777", ticket_no: "TSP-OUT-9", second_ticket_no: "EXT-0091", vehicle_reg: "GT 1100-25", operation: "DISPATCH", bridge: "EXIT",
        kind: "GROSS", kg: "45000.0", at: minutesAgo(6), source: "SCALE", weighed_by: "Abena Owusu", net_kg: "30000.0", outcome: "DISPATCHED", party: "Tema Depot Distributors", note: null },
      { id: "55555555-5555-4555-8555-555555555555", ticket_no: "TSP-IN-1", second_ticket_no: null, vehicle_reg: "GR 4521-22", operation: "DISPATCH", bridge: "ENTRY",
        kind: "TARE", kg: "15000.0", at: minutesAgo(20), source: "SCALE", weighed_by: "Kwame Boateng", net_kg: null, outcome: "WEIGHED_IN", party: "Tema Depot Distributors", note: null },
    ],
    unrecorded: 1, scales: { entry: "Entry weighbridge", exit: "Exit weighbridge" },
  } }));
  await page.route(`${OPS}/weighbridge/truck?*`, (r) => r.fulfill({ json: { reg: "GR 4521-22", found: true, lastSeenAt: minutesAgo(20), openTicket: weighedIn(),
    cementSlip: slip({ status: "LOADED" }), gate: { slip: slip({ status: "LOADED" }), mayEnter: true, problems: [], cleared: true }, bayConfirms: true } }));
  await login(page, "weighbridge", "/operations/weighbridge");

  const board = page.getByRole("region", { name: "Entry and exit bridges" });
  await expect(board).toBeVisible();
  const entry = board.getByRole("region", { name: "Entry bridge" });
  const exit = board.getByRole("region", { name: "Exit bridge" });
  await expect(entry).toContainText("GR 7788-26");
  await expect(entry).toContainText("Ho Traders");
  await expect(entry).toContainText("empty 15,000 kg");
  await expect(exit).toContainText("GR 4521-22");
  await expect(exit).toContainText("Loaded: weigh it out");
  await expect(exit).toContainText("empty 15,000 kg");
  await expect(exit).toContainText("EXT-0091");
  await expect(exit).toContainText("net 30,000 kg");
  await expect(board).toContainText("1 truck weighed in with no gate record");
  await page.screenshot({ path: "test-results/two-bridges-board.png", animations: "disabled" });

  // The exit bridge's own screen: only its lane, kept in the address so the screen opens on it.
  await board.getByRole("tab", { name: /^Exit bridge/ }).click();
  await expect(page).toHaveURL(/bridge=EXIT/);
  await expect(board.getByRole("region", { name: "Entry bridge" })).toHaveCount(0);
  await expect(exit).toBeVisible();

  // With the exit scale down, its weighing is logged by hand onto the same ticket.
  await exit.getByRole("link", { name: "By hand" }).first().click();
  await page.waitForURL(/\/operations\/manual-entry/);
  await expect(page.getByLabel("Truck number")).toHaveValue("GR 4521-22");
  await expect(page.getByText("This screen: exit bridge")).toBeVisible();
  await expect(page.getByLabel("Loaded weight (gross), kg")).toBeVisible();
  await expect(page.getByText("this weighing completes it")).toBeVisible();
});

test("manual entry logs the exit bridge's loaded weight onto the ticket the entry bridge started, once the loading bay has loaded it", async ({ page }) => {
  let posted: Record<string, unknown> | null = null;
  let status = "WEIGHED_IN";
  await page.route(`${OPS}/weighbridge/truck?*`, (r) => r.fulfill({ json: {
    reg: "GR 4521-22", found: true, lastSeenAt: minutesAgo(20), lastTare: "15000.0", recentTares: ["15000.0"], recentGrosses: ["45100.0"],
    duplicate: { ticketNo: "TSP-IN-1", source: "SCALE", weighedAt: minutesAgo(20), minutesAgo: 20, netKg: null }, bayConfirms: true,
    cementSlip: slip({ status }), gate: { slip: slip({ status }), mayEnter: true, problems: [], cleared: true }, openTicket: weighedIn(),
    usualTare: { kg: "14950.0", tolerance: "500", basis: "its last 5 empty weights" }, loadedGrossKg: "45000.0",
  } }));
  await page.route(`${OPS}/weighbridge/manual`, async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ status: 201, json: weighedIn({ grossKg: "45000.0", netKg: "30000.0", outcome: "DISPATCHED", status: "EXITED", grossBridge: "EXIT", grossAt: now,
      grossBy: "Yaw Mensah", grossSource: "MANUAL", reviewStatus: "APPROVED", reviewedName: "Approved automatically", reviewedAt: now, operatorName: "Yaw Mensah" }) });
  });
  await login(page, "weighbridge", "/operations/manual-entry");
  await page.getByLabel("Truck number").fill("GR 4521-22");

  // This screen is the entry bridge, and the truck is already weighed empty: it is sent to the exit bridge.
  await expect(page.getByText(/Already weighed empty at .* on TSP-IN-1\./)).toBeVisible();
  await expect(page.getByRole("button", { name: /Log empty weight/ })).toBeDisabled();
  await page.getByRole("button", { name: "Use this screen as the exit bridge" }).click();
  await expect(page.getByText("This screen: exit bridge")).toBeVisible();

  // The empty weight comes from the ticket; the loaded weight waits for the loading bay, and opens by itself once it is loaded.
  await expect(page.getByText("LS-2026-000777").first()).toBeVisible();
  await expect(page.getByLabel("Empty weight (tare) from the entry bridge")).toContainText("15,000");
  await expect(page.getByText(/Waiting for the loading bay to mark GR 4521-22 loaded/)).toBeVisible();
  await expect(page.getByLabel("Loaded weight (gross), kg")).toHaveCount(0);
  await expect(page.getByRole("button", { name: /Log loaded weight/ })).toBeDisabled();
  status = "LOADED";
  // Loaded: its loaded weight is the empty weight plus the load, filled in and locked. The operator only logs it.
  await expect(page.getByLabel(/^Loaded weight \(gross\), kg: 45,000 kg, from the loading bay/)).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("textbox", { name: /Loaded weight/ })).toHaveCount(0);
  await expect(page.getByText("this weighing completes it")).toBeVisible();
  await expect(page.getByText(/was weighed by the scale 20 minutes ago/)).toHaveCount(0);
  await expect(page.getByLabel("Tare, empty (kg)")).toHaveCount(0);
  await expect(page.getByText("30,000 kg").first()).toBeVisible();
  await page.screenshot({ path: "test-results/two-bridges-manual-exit.png", animations: "disabled", fullPage: true });
  await page.getByRole("button", { name: /Log loaded weight/ }).click();
  await expect(page.getByText("TSP-IN-1 logged").first()).toBeVisible();
  expect(posted).toMatchObject({ vehicleReg: "GR 4521-22", operation: "DISPATCH", bridge: "EXIT", grossKg: "45000", tareKg: null, loadingSlipRef: "LS-2026-000777" });
  expect(posted).not.toHaveProperty("reason");
  expect(posted).not.toHaveProperty("supervisor");
});

test("opened for a truck at the exit bridge, manual entry shows its loaded weight locked, ready to log", async ({ page }) => {
  let posted: Record<string, unknown> | null = null;
  await page.route(`${OPS}/weighbridge/truck?*`, (r) => r.fulfill({ json: {
    reg: "GR 4521-22", found: true, lastSeenAt: minutesAgo(20), lastTare: "15000.0", recentTares: ["15000.0"], recentGrosses: [], bayConfirms: true,
    cementSlip: slip({ status: "LOADED" }), gate: { slip: slip({ status: "LOADED" }), mayEnter: true, problems: [], cleared: true }, openTicket: weighedIn(),
    loadedGrossKg: "45000.0",
  } }));
  await page.route(`${OPS}/weighbridge/manual`, async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ status: 201, json: weighedIn({ grossKg: "45000.0", netKg: "30000.0", outcome: "DISPATCHED", status: "EXITED", grossBridge: "EXIT", grossAt: now,
      grossBy: "Yaw Mensah", grossSource: "MANUAL", reviewStatus: "APPROVED", reviewedName: "Approved automatically", reviewedAt: now, operatorName: "Yaw Mensah" }) });
  });
  // Opened for the truck at the exit bridge: the truck and the bridge come with the link.
  await login(page, "weighbridge", "/operations/manual-entry?reg=GR%204521-22&bridge=EXIT");
  await expect(page.getByLabel("Truck number")).toHaveValue("GR 4521-22");
  await expect(page.getByLabel(/^Loaded weight \(gross\), kg: 45,000 kg, from the loading bay/)).toBeVisible();
  await expect(page.getByRole("textbox", { name: /Loaded weight/ })).toHaveCount(0);
  await expect(page.getByText("30,000 kg").first()).toBeVisible();
  await page.getByRole("button", { name: /Log loaded weight/ }).click();
  await expect(page.getByText("TSP-IN-1 logged").first()).toBeVisible();
  expect(posted).toMatchObject({ vehicleReg: "GR 4521-22", operation: "DISPATCH", bridge: "EXIT", grossKg: "45000", tareKg: null });
});

test("the gate records a truck the weighbridge weighed in before the gate saw it, and shows each visit's weights", async ({ page }) => {
  const ROOT = `${OPS}/gate`;
  const late = slip({ id: "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb", slipNo: "LS-2026-000107", orderNo: "SO-2026-000107", vehicleReg: "GW 5521-24", customerName: "Tema Distributor" });
  const inside = {
    id: "88888888-8888-4888-8888-888888888888", passNo: "GP-2026-000301", purpose: "CEMENT_DISPATCH", vehicleReg: "GR 4521-22", slipId: "44444444-4444-4444-8444-444444444444",
    slipNo: "LS-2026-000777", orderNo: "SO-2026-000777", party: "Tema Depot Distributors", driverName: "Kofi Asante", note: null, status: "ON_SITE", enteredAt: minutesAgo(30),
    enteredName: "Gate", exitedAt: null, exitedName: null, exitRef: null, ticketNo: "TSP-IN-1", ticketStatus: "WEIGHED_IN", slipStatus: "WEIGHED_IN", minutesOnSite: 30,
    mayExit: false, exitReason: "Loading", documentRequired: false, ticketId: "55555555-5555-4555-8555-555555555555", tareKg: "15000.0", grossKg: null, netKg: null,
    tareAt: minutesAgo(20), grossAt: null, tareBridge: "ENTRY", grossBridge: null, loadingPoint: 2, expectedKg: "30000.0",
    tareNote: "Empty weight 1,550 kg heavier than usual (13,450 kg, its last 5 empty weights): check nothing extra is on board.",
  };
  let posted = "";
  await page.route(`${ROOT}/on-site`, (r) => r.fulfill({ json: [inside] }));
  await page.route(`${ROOT}/passes?*`, (r) => r.fulfill({ json: [inside] }));
  await page.route(`${ROOT}/slips*`, (r) => r.fulfill({ json: [] }));
  await page.route(`${ROOT}/unrecorded`, (r) => r.fulfill({ json: posted ? [] : [{
    id: "99999999-9999-4999-8999-999999999999", ticket_no: "TSP-LATE-1", vehicle_reg: "GW 5521-24", operation: "DISPATCH", slip_no: "LS-2026-000107",
    order_no: "SO-2026-000107", party: "Tema Distributor", weighed_at: minutesAgo(12), bridge: "ENTRY",
    gate_note: "No gate entry: the gate has not recorded GW 5521-24 coming in.", slip_token: "tok",
  }] }));
  await page.route(`${ROOT}/vehicle?*`, (r) => r.fulfill({ json: {
    vehicleReg: "GW 5521-24", slip: late, gate: { slip: late, mayEnter: true, cleared: true, problems: [] }, others: [],
    late: { ticketNo: "TSP-LATE-1", weighedAt: minutesAgo(12), bridge: "ENTRY", note: "No gate entry: the gate has not recorded GW 5521-24 coming in." },
  } }));
  await page.route(`${ROOT}/cement`, (r) => { posted = r.request().postDataJSON().ref; return r.fulfill({ status: 201, json: { ...inside, id: "x", passNo: "GP-2026-000303",
    vehicleReg: "GW 5521-24", slipNo: "LS-2026-000107", note: "Recorded late: weighed in before the gate recorded it." } }); });
  await login(page, "weighbridge", "/operations/gate");

  // The board shows each visit's weight so far, and a tare far from the truck's usual one.
  const row = page.getByRole("row").filter({ hasText: "GR 4521-22" });
  await expect(row).toContainText("empty 15,000 kg");
  await expect(row).toContainText("Tare off");
  await row.click();
  const weights = page.getByRole("region", { name: "Weighbridge" });
  await expect(weights).toContainText("Entry bridge · empty");
  await expect(weights).toContainText("15,000 kg");
  await expect(weights).toContainText("Exit bridge · loaded");
  await expect(weights).toContainText("Waiting");
  await expect(weights).toContainText("1,550 kg heavier than usual");
  await expect(page.getByRole("region", { name: "What comes next" })).toContainText("Loading point 2");
  await page.keyboard.press("Escape");

  // Weighed in with no gate record: the guard checks the truck and records its entry late, on its slip.
  const missing = page.getByRole("region", { name: "Weighed in with no gate record" });
  await expect(missing).toContainText("GW 5521-24");
  await expect(missing).toContainText("at the entry bridge");
  await missing.getByRole("button", { name: "Record entry" }).click();
  await expect(page.getByLabel("Arrival clearance", { exact: true })).toHaveValue("GW 5521-24");
  const verdict = page.locator('div[aria-live="polite"]');
  await expect(verdict).toContainText("Record GW 5521-24 coming in");
  await expect(verdict).toContainText("at the entry bridge on TSP-LATE-1, before the gate recorded it");
  await page.screenshot({ path: "test-results/two-bridges-gate-late.png", animations: "disabled" });
  await verdict.getByRole("button", { name: "Record entry" }).click();
  await expect.poll(() => posted).toBe("LS-2026-000107");
  await expect(missing).toHaveCount(0);
});
