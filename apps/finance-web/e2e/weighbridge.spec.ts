import { expect, test, type Page } from "@playwright/test";

/**
 * The weighbridge, SmartPort-style: the operator's dashboard, Manual Entry (the truck number brings up its current slip; one
 * weighing at a time, approved as it is logged, with the duplicate warning) and the ticket sheet. The weighbridge API is answered here, so nothing is written to the plant.
 */

async function login(page: Page, user: string, path: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(path)}`, { waitUntil: "domcontentloaded" });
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
  await login(page, "weighbridge", "/operations/dashboard");
  await expect(page.getByRole("heading", { name: "Weighbridge", exact: true })).toBeVisible();
  await expect(page.getByText("Ghana time", { exact: false }).first()).toBeVisible();
  for (const card of ["Weighings today", "Cement out", "Material in", "Logged by hand today"]) await expect(page.getByText(card, { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: "Dashboard" }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: "Manual entry" }).first()).toBeVisible();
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

const waitingHere = { toWeighIn: [{ id: "66666666-6666-4666-8666-666666666666", passNo: "GP-2026-000302", purpose: "CEMENT_DISPATCH", vehicleReg: "GR 4521-22",
  slipId: "s", slipNo: "LS-2026-000777", orderNo: "SO-2026-000777", party: "Tema Depot Distributors", driverName: null, note: null, status: "ON_SITE",
  enteredAt: now, enteredName: "Gate", exitedAt: null, exitedName: null, exitRef: null, ticketNo: null, ticketStatus: null, slipStatus: "ISSUED", minutesOnSite: 4,
  mayExit: false, exitReason: "Not weighed yet", documentRequired: false, ticketId: null }], toWeighOut: [], recent: [], unrecorded: 0,
  scales: { entry: "Entry weighbridge", exit: "Exit weighbridge" } };

test("manual entry starts from the truck number: its current slip comes up, and only the empty weight opens at the entry bridge", async ({ page }) => {
  let posted: Record<string, unknown> | null = null;
  const theSlip = slip({ driverPhone: "+233 24 000 1111" });
  await page.route("**/api/bff/api/v1/operations/weighbridge/bridges", (r) => r.fulfill({ json: waitingHere }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets?*", (r) => r.fulfill({ json: [] }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/truck?*", (r) => r.fulfill({ json: {
    reg: "GR 4521-22", found: true, lastSeenAt: now, lastTare: "14200.0", lastDriver: "Someone Else", lastParty: "Tema Depot Distributors",
    recentTares: ["14200.0"], recentGrosses: ["43800.0"], duplicate: { ticketNo: "TSP-E2E-0", source: "SCALE", weighedAt: now, minutesAgo: 12, netKg: "29600.0" },
    cementSlip: theSlip, gate: { slip: theSlip, mayEnter: true, problems: [], cleared: true }, moreSlips: 1, bayConfirms: true,
    supersedes: [{ ticket_no: "WBM-2026-000040", slip_no: "LS-2026-000700", weighed_at: now }],
  } }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/manual", async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ status: 201, json: ticket({ id: "33333333-3333-4333-8333-333333333333", ticketNo: "WBM-2026-099999", source: "MANUAL", grossKg: null,
      tareKg: "14200.0", netKg: null, outcome: "WEIGHED_IN", tareBridge: "ENTRY", reviewStatus: "APPROVED", reviewedName: "Approved automatically", reviewedAt: now,
      operatorName: "Yaw Mensah" }) });
  });
  await login(page, "weighbridge", "/operations/manual-entry");

  // The truck number comes first, with the cursor in it; this screen is the entry bridge; nobody types a slip or says why.
  const truck = page.getByLabel("Truck number");
  await expect(truck).toBeFocused();
  await expect(page.getByText("This screen: entry bridge")).toBeVisible();
  for (const gone of ["Both weights", "Log both weights", "Why by hand", "Reason"]) await expect(page.getByText(gone, { exact: true })).toHaveCount(0);
  await expect(page.getByRole("combobox", { name: "Loading slip" })).toHaveCount(0);
  await expect(page.getByLabel("Empty weight (tare), kg")).toHaveCount(0);
  await expect(page.getByText("Waiting at this bridge")).toBeVisible();
  await page.getByRole("button", { name: /^GR 4521-22/ }).click();
  await expect(truck).toHaveValue("GR 4521-22");

  // The slip it is here for, read-only, with the next one waiting behind it and the unfinished ticket it will close.
  await expect(page.getByText("1 more after this one")).toBeVisible();
  for (const fact of ["LS-2026-000777", "Tema Depot Distributors", "SO-2026-000777", "600 bags", "30,000 kg", "Point 2"]) await expect(page.getByText(fact, { exact: false }).first()).toBeVisible();
  await expect(page.getByText(/Logging this closes WBM-2026-000040 \(slip LS-2026-000700/)).toBeVisible();
  await expect(page.getByLabel("Driver", { exact: true })).toHaveValue("Kofi Asante");
  await expect(page.getByLabel("Driver's phone")).toHaveValue("+233 24 000 1111");

  // Only the empty weight is typed here; the loaded weight and the net stay locked until it is logged.
  await expect(page.getByLabel("Empty weight (tare), kg")).toHaveValue("14,200");
  await expect(page.getByText("from history")).toBeVisible();
  await expect(page.getByLabel("Loaded weight (gross), kg")).toHaveCount(0);
  await expect(page.getByText("Unlocks once the empty weight is logged")).toBeVisible();
  await expect(page.getByText("Locked until both weights are in")).toBeVisible();
  const log = page.getByRole("button", { name: /Log empty weight/ });
  await expect(page.getByText(/was weighed by the scale 12 minutes ago/)).toBeVisible();
  await expect(log).toBeDisabled();
  await page.getByText("This is a different weighing: log it anyway").click();
  await log.click();
  await expect(page.getByText("WBM-2026-099999 logged").first()).toBeVisible();
  expect(posted).toMatchObject({ vehicleReg: "GR 4521-22", operation: "DISPATCH", bridge: "ENTRY", tareKg: "14200", grossKg: null, loadingSlipRef: "LS-2026-000777",
    driverName: "Kofi Asante", driverPhone: "+233 24 000 1111", duplicateAck: true });
  for (const key of ["reason", "supervisor", "photoBase64"]) expect(posted).not.toHaveProperty(key);
  expect(typeof (posted as unknown as { clientRef: string }).clientRef).toBe("string");
});

test("manual entry shows whether sales cleared the load, never the money, and won't log a truck that isn't cleared", async ({ page }) => {
  const notCleared = "Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.";
  let cleared = false;
  await page.route("**/api/bff/api/v1/operations/weighbridge/truck?*", (r) => r.fulfill({ json: { reg: "GR 4521-22", found: false, cementSlip: slip(), bayConfirms: true,
    gate: { slip: slip(), mayEnter: cleared, problems: cleared ? [] : [notCleared], cleared } } }));
  await login(page, "weighbridge", "/operations/manual-entry");
  await page.getByLabel("Truck number").fill("GR 4521-22");
  await expect(page.getByText("LS-2026-000777").first()).toBeVisible();
  await page.getByLabel("Empty weight (tare), kg").fill("15000");

  await expect(page.getByText(notCleared)).toBeVisible();
  await expect(page.getByText("Don't load", { exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "Payment" })).toHaveCount(0);
  await expect(page.getByText(/GH₵|Paid and verified|RCT-/)).toHaveCount(0);
  await expect(page.getByRole("button", { name: /Log empty weight/ })).toBeDisabled();

  // Sales clears it: the screen checks the truck again by itself and it may be logged.
  cleared = true;
  await expect(page.getByText("Cleared to load", { exact: true })).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("button", { name: /Log empty weight/ })).toBeEnabled();
});

test("a slip scanned into the truck number brings its truck up, and a used slip is refused", async ({ page }) => {
  const used = slip({ id: "55555555-5555-4555-8555-555555555555", slipNo: "LS-2026-000770", vehicleReg: "AS 3301-21", status: "DISPATCHED",
    netKg: "30010.0", bagsLoaded: "600", weighbridgeTicket: "WBM-2026-000912", dispatchedAt: now, invoiceNo: "INV-2026-000912" });
  await page.route("**/api/bff/api/v1/operations/weighbridge/slip?*", (r) => {
    const ref = new URL(r.request().url()).searchParams.get("ref");
    const s = ref === "LS-2026-000770" ? used : slip();
    r.fulfill({ json: { cementSlip: s, tickets: [], gate: { slip: s, mayEnter: s !== used, problems: [], cleared: true } } });
  });
  await page.route("**/api/bff/api/v1/operations/weighbridge/truck?*", (r) => r.fulfill({ json: { reg: "GR 4521-22", found: false, cementSlip: slip(),
    gate: { slip: slip(), mayEnter: true, problems: [], cleared: true }, bayConfirms: true } }));
  await login(page, "weighbridge", "/operations/manual-entry");

  const truck = page.getByLabel("Truck number");
  await truck.fill("LS-2026-000770");
  await expect(page.getByText(/Slip LS-2026-000770 was used on .* on WBM-2026-000912: not valid\./)).toBeVisible();
  await expect(truck).toHaveValue("");

  await truck.fill("ls-2026-000777");
  await expect(truck).toHaveValue("GR 4521-22");
  await expect(page.getByText("From the loading slip").first()).toBeVisible();
  await expect(page.getByText("Cleared to load", { exact: true })).toBeVisible();
});

test("the ticket sheet shows the journey, the tolerance gauge and moves through the list by keyboard", async ({ page }) => {
  const second = ticket({ id: "44444444-4444-4444-8444-444444444444", ticketNo: "TSP-E2E-2", vehicleReg: "CR 5522-19", grossKg: "44310.0", netKg: "29310.0",
    outcome: "SALES_HOLD", outcomeNote: "Net weight 29310 kg against 30000 kg on the slip", dispatchedAt: null, invoiceNo: null });
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets?*", (r) => r.fulfill({ json: [ticket(), second] }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets/1111*", (r) => r.fulfill({ json: { ticket: ticket(), history: [
    { id: 1, action: "create", actor_name: "Weighbridge software", message: "From the weighbridge software", before_json: null, after_json: null, at: now },
    { id: 2, action: "dispatch", actor_name: "Weighbridge software", message: "Dispatched on slip LS-2026-000001 and billed", before_json: null, after_json: null, at: now }] } }));
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets/4444*", (r) => r.fulfill({ json: { ticket: second, history: [] } }));
  await login(page, "weighbridge", "/operations/weighbridge");
  await page.getByText("TSP-E2E-1", { exact: true }).click();
  const sheet = page.getByRole("dialog");
  await expect(sheet.getByLabel("Where the truck is")).toContainText("Invoiced");
  await expect(sheet.getByText("+0.10%")).toBeVisible();
  await expect(sheet.getByText("within ±0.5%")).toBeVisible();
  // the history stays folded, saying what happened last, until it is opened
  const history = sheet.getByRole("button", { name: /^History/ });
  await expect(history).toHaveAttribute("aria-expanded", "false");
  await expect(history).toContainText("latest: Dispatched on slip LS-2026-000001 and billed");
  await history.click();
  await expect(sheet.locator(".fold-body").getByText("Dispatched on slip LS-2026-000001 and billed")).toBeVisible();
  await page.keyboard.press("ArrowRight");
  await expect(sheet.getByText("TSP-E2E-2", { exact: true })).toBeVisible();
  await expect(sheet.getByText("Held for sales")).toBeVisible();
  await expect(sheet.getByText("outside ±0.5%")).toBeVisible();
});

const PAGE_PNG = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jh0kAAAAASUVORK5CYII=", "base64");

test("a weighing carries its ticket as an attachment: final and issued once complete, provisional until then", async ({ page }) => {
  const done = ticket({ id: "77777777-7777-4777-8777-777777777777", ticketNo: "TSP-E2E-7", vehicleReg: "GW 7001-24" });
  const half = ticket({ id: "88888888-8888-4888-8888-888888888888", ticketNo: "TSP-E2E-8", vehicleReg: "GW 8001-24", grossKg: null, netKg: null,
    outcome: "WEIGHED_IN", dispatchedAt: null, invoiceNo: null });
  const pages: string[] = [];
  await page.route("**/api/bff/api/v1/operations/weighbridge/tickets?*", (r) => r.fulfill({ json: [done, half] }));
  for (const [t, document] of [
    [done, { standing: "FINAL", issuedAt: now, note: null, fileName: "Weighbridge ticket TSP-E2E-7.pdf" }],
    [half, { standing: "PROVISIONAL", issuedAt: null, note: "Waiting for the second weight", fileName: "Weighbridge ticket TSP-E2E-8.pdf" }],
  ] as const) {
    await page.route(`**/api/bff/api/v1/operations/weighbridge/tickets/${t.id}**`, (r) => {
      const u = new URL(r.request().url());
      if (u.pathname.endsWith("/ticket.png")) { pages.push(`${t.ticketNo}@${u.searchParams.get("dpi")}`); return r.fulfill({ contentType: "image/png", body: PAGE_PNG }); }
      if (u.pathname.endsWith("/ticket.pdf")) return r.fulfill({ contentType: "application/pdf", body: "%PDF-1.4\n%%EOF" });
      return r.fulfill({ json: { ticket: t, history: [], document } });
    });
  }
  await login(page, "weighbridge", "/operations/weighbridge");
  await page.getByText("TSP-E2E-7", { exact: true }).click();
  const sheet = page.getByRole("dialog");
  const attachment = sheet.getByLabel("Weighbridge ticket", { exact: true });
  await expect(attachment).toContainText("Weighbridge ticket TSP-E2E-7.pdf");
  await expect(attachment).toContainText("Final");
  await expect(attachment).toContainText("with its check code. Every copy is the same file.");
  await expect(attachment.getByRole("link", { name: "Download" })).toHaveAttribute("href", /\/tickets\/77777777-7777-4777-8777-777777777777\/ticket\.pdf\?download=true$/);
  await expect.poll(() => pages).toContain("TSP-E2E-7@60");

  // View: the page, large, with Open, Download and Print.
  await attachment.getByRole("button", { name: "View", exact: true }).click();
  const viewer = page.getByRole("dialog", { name: /Weighbridge ticket TSP-E2E-7/ });
  await expect(viewer.getByRole("img", { name: "Weighbridge ticket TSP-E2E-7" })).toBeVisible();
  await expect(viewer.getByRole("button", { name: "Open PDF" })).toBeVisible();
  await viewer.getByRole("button", { name: "Print" }).click();
  await expect.poll(() => pages).toContain("TSP-E2E-7@200");
  await page.keyboard.press("Escape");

  // Weighed in only: a provisional copy that says why.
  await page.keyboard.press("ArrowRight");
  await expect(sheet.getByText("TSP-E2E-8", { exact: true })).toBeVisible();
  await expect(attachment).toContainText("Provisional");
  await expect(attachment).toContainText("Waiting for the second weight. Final once the weighing is complete.");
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
  await login(page, "weighbridge", "/operations/weighbridge");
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
