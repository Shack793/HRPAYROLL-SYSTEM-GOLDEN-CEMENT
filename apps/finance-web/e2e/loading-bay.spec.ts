import { expect, test, type Page } from "@playwright/test";

/**
 * The loading bay: the day's trucks by loading point, found by their slip (typed or scanned), filtered by stage and point. The
 * bay only watches: the warehouse marks each truck loaded, in Warehouse → Loading, and warehouse staff go straight there from
 * a ready truck. With the weighbridge, a truck's loaded weight follows from its empty weight and the bags, never typed. The
 * plant API is answered here, so nothing is written.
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

let n = 0;
function slip(over: Record<string, unknown> = {}) {
  n += 1;
  return {
    id: `44444444-4444-4444-8444-${String(n).padStart(12, "0")}`, slipNo: `LS-2026-000${700 + n}`, token: `tok${n}abcdefghijklmnop`, orderId: "o", orderNo: `SO-2026-000${700 + n}`,
    orderStatus: "LOADING", collection: "PICKUP", customerId: "c", customerName: "Tema Depot Distributors", customerCode: "TDD", truckSeq: 1, sku: "CEM-42",
    product: "Cement CEM II 42.5R, 50 kg", quantity: "600", uom: "BAG", tonnes: "30", status: "ISSUED", vehicleReg: `GR ${4500 + n}-22`, driverName: "Kofi Asante",
    driverPhone: null, loadingPoint: 1, scheduledDate: now.slice(0, 10), tareKg: null, grossKg: null, netKg: null, bagsLoaded: null, weighbridgeTicket: null,
    holdReason: null, weighedInAt: null, loadedAt: null, dispatchedAt: null, invoiceNo: null, loadedBy: null, ...over,
  };
}
const ticket = (slipId: string, no: string) => ({ slip_id: slipId, ticket_no: no, status: "WEIGHED_IN", source: "SCALE", first_kg: "15000.0", gross_kg: null,
  first_at: minutesAgo(12), hold_reason: null, bay_gross_kg: null as string | null });
const inside = (at: string, no = "GP-2026-000101") => ({ pass_no: no, status: "ON_SITE", entered_at: at, exited_at: null });

test("with the weighbridge, the bay finds a truck by its slip, filters it, and sends the warehouse to load it after its empty weigh-in", async ({ page }) => {
  const loading = slip({ slipNo: "LS-2026-000777", vehicleReg: "GR 4521-22", status: "WEIGHED_IN", weighedInAt: minutesAgo(12) });
  const loaded = slip({ vehicleReg: "GT 1100-25", status: "LOADED", customerName: "Ho Traders", loadedAt: minutesAgo(3), bagsLoaded: "600" });
  const coming = slip({ vehicleReg: "AS 3301-21", customerName: "Kumasi Cement Hub" });
  const gone = slip({ vehicleReg: "GW 5521-24", status: "DISPATCHED", netKg: "30010.0", dispatchedAt: minutesAgo(40) });
  const bulk = slip({ vehicleReg: "GN 7000-23", uom: "TONNE", quantity: "30", sku: "CEM-BULK", product: "Bulk cement 42.5R", loadingPoint: null, status: "WEIGHED_IN" });
  let posts = 0;
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true, lanes: [
      { point: 1, label: "Loading point 1", trucks: [{ slip: loading, ticket: ticket(loading.id, "TSP-IN-1"), loadable: true, onBaySince: loading.weighedInAt },
        { slip: loaded, ticket: null }, { slip: coming, ticket: null }, { slip: gone, ticket: null }] },
      { point: 2, label: "Loading point 2", trucks: [] },
      { point: null, label: "Bulk spouts", trucks: [{ slip: bulk, ticket: ticket(bulk.id, "TSP-IN-2"), loadable: true }] },
    ],
  } }));
  await page.route(`${OPS}/loading-bay/slips/**`, async (r) => { posts += 1; await r.fulfill({ status: 403, json: {} }); });
  await login(page, "finishedgoods", "/operations/loading");

  await expect(page.getByRole("heading", { name: "Loading bay" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Loading point 1" })).toBeVisible();
  // A point with no trucks folds into one line; trucks already gone are folded away until opened.
  await expect(page.getByRole("heading", { name: "Loading point 2" })).toHaveCount(0);
  await expect(page.getByText("Loading point 2", { exact: false }).last()).toBeVisible();
  await expect(page.getByText("GW 5521-24")).toBeHidden();
  await expect(page.getByTestId("bay-mode")).toHaveText(/^View only: the warehouse marks trucks loaded\.\s*Warehouse$/);

  // A slip typed in full picks out its truck; one scanned (its QR link) does too.
  const search = page.getByPlaceholder("Slip, truck, customer or order");
  await search.fill("LS-2026-000777");
  await expect(page.getByText("GR 4521-22")).toBeVisible();
  await expect(page.getByText("GT 1100-25")).toHaveCount(0);
  await expect(page.getByText("GN 7000-23")).toHaveCount(0);
  await expect(page).toHaveURL(/q=LS-2026-000777/);
  await search.fill(`https://plant.example/verify/${bulk.token}`);
  await expect(page.getByText("GN 7000-23")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  await search.fill("nothing like it");
  await expect(page.getByText('No truck matches "nothing like it"')).toBeVisible();
  await page.getByRole("button", { name: "Clear filters" }).click();

  // The counts narrow the board, each with its number; the point filter keeps one lane.
  const counts = page.getByRole("group", { name: "Trucks by stage" });
  await expect(counts.getByRole("button", { name: /On the bay\s*2/ })).toBeVisible();
  await counts.getByRole("button", { name: /^Loaded · to weigh out/ }).click();
  await expect(page.getByText("GT 1100-25")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  await expect(page.getByText(/to the exit bridge/).first()).toBeVisible();
  await counts.getByRole("button", { name: /^All/ }).click();
  await page.getByLabel("Loading point", { exact: true }).selectOption({ label: "Bulk spouts" });
  await expect(page.getByText("GN 7000-23")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  await page.getByRole("button", { name: "Clear", exact: true }).click();
  await page.screenshot({ path: "test-results/loading-bay.png", animations: "disabled", fullPage: true });

  // A truck still to weigh in has nothing to do yet; one weighed in empty is ready, and the warehouse loads it.
  const comingCard = page.getByTestId("bay-truck").filter({ hasText: "AS 3301-21" });
  await expect(comingCard.getByText("To weigh in")).toBeVisible();
  await expect(comingCard.getByRole("link", { name: /in the warehouse/ })).toHaveCount(0);
  const card = page.getByTestId("bay-truck").filter({ hasText: "GR 4521-22" });
  await expect(card.getByText(/on the bay 1[12] min/)).toBeVisible();
  await expect(card.getByTestId("bay-ready")).toHaveText("Ready to load");
  await expect(card.getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  await expect(card.getByRole("link", { name: "GR 4521-22 in the warehouse" })).toHaveAttribute("href", `/operations/warehouse?tab=loading&slip=${loading.id}`);

  // Opened, it shows the truck whole, its loaded weight following from the bags (15,000 + 600 × 50 kg), and nothing to press.
  await page.getByRole("button", { name: "Open GR 4521-22" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText("15,000 kg")).toBeVisible();
  await expect(dialog.getByText("45,000 kg")).toBeVisible();
  await expect(dialog.getByText("600 bags × 50 kg")).toBeVisible();
  await expect(dialog.getByTestId("bay-ready-note")).toHaveText("Ready to load. The warehouse marks it loaded.");
  await expect(dialog.getByRole("textbox", { name: "Bags put on the truck" })).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  await expect(dialog.getByRole("link", { name: "Load in the warehouse" })).toHaveAttribute("href", `/operations/warehouse?tab=loading&slip=${loading.id}`);
  await page.screenshot({ path: "test-results/loading-bay-sheet.png", animations: "disabled" });
  await dialog.getByRole("button", { name: "Close" }).first().click();
  expect(posts).toBe(0);
});

test("the weighbridge operator opens a loaded truck, sees its loaded weight, and goes on to weigh it out", async ({ page }) => {
  const onBay = slip({ vehicleReg: "GR 4521-22", status: "WEIGHED_IN", weighedInAt: minutesAgo(12) });
  const loaded = slip({ vehicleReg: "GT 1100-25", status: "LOADED", weighedInAt: minutesAgo(30), loadedAt: minutesAgo(3), bagsLoaded: "600" });
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true, lanes: [
      { point: 1, label: "Loading point 1", trucks: [{ slip: onBay, ticket: ticket(onBay.id, "WBM-1") }, { slip: loaded, ticket: { ...ticket(loaded.id, "WBM-2"), bay_gross_kg: "45000.0" } }] },
      { point: null, label: "Bulk spouts", trucks: [] },
    ],
  } }));
  await login(page, "weighbridge", "/operations/loading");

  // The weighbridge only watches the bay: ready (an older plant API that sends no "loadable": weighed in empty is enough), but
  // nothing to press, and no way to the warehouse's loading.
  await expect(page.getByTestId("bay-mode")).toHaveText("View only: the warehouse marks trucks loaded.");
  await page.getByRole("button", { name: "Open GR 4521-22" }).click();
  await expect(page.getByRole("dialog").getByTestId("bay-ready-note")).toBeVisible();
  await expect(page.getByRole("dialog").getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  await expect(page.getByRole("dialog").getByRole("link", { name: /in the warehouse/ })).toHaveCount(0);
  await page.getByRole("dialog").getByRole("button", { name: "Close" }).first().click();

  const card = page.getByTestId("bay-truck").filter({ hasText: "GT 1100-25" });
  await expect(card.getByText("45,000 kg")).toBeVisible();
  await expect(card.getByText("30,000 kg")).toBeVisible();
  await page.getByRole("button", { name: "Open GT 1100-25" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText("Empty + load")).toBeVisible();
  await expect(dialog.getByText("30,000 kg")).toBeVisible();
  await expect(dialog.getByText("Next: the exit bridge weighs it out at 45,000 kg.")).toBeVisible();
  // Weighing out is the exit bridge's: the bay has no way to do it.
  await expect(dialog.getByRole("link", { name: /weigh out/i })).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: /weigh out/i })).toHaveCount(0);
});

test("without the weighbridge, the bay shows the trucks the gate let in, sends the warehouse to load them, and sees new arrivals at once", async ({ page }) => {
  const ready = slip({ vehicleReg: "GE 2210-24", customerName: "Accra Builders" });
  const stuck = slip({ vehicleReg: "GE 3310-24", customerName: "Volta Supplies" });
  const outside = slip({ vehicleReg: "GE 4410-24", customerName: "Cape Coast Depot" });
  const done = slip({ vehicleReg: "GE 5510-24", status: "LOADED", bagsLoaded: "590", loadedAt: minutesAgo(5), loadedBy: "Esi Mensah" });
  const late = slip({ vehicleReg: "GE 6610-24", slipNo: "LS-2026-000999", customerName: "Late Arrival Ltd" });
  const posts: { url: string; body: unknown }[] = [];
  let arrived = false;
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: false, lanes: [
      { point: 1, label: "Loading point 1", trucks: [
        { slip: ready, ticket: null, pass: inside(minutesAgo(41)), loadable: true, blocked: null, onBaySince: minutesAgo(41) },
        { slip: stuck, ticket: null, pass: inside(minutesAgo(8), "GP-2026-000102"), loadable: false,
          blocked: "Sales hasn't cleared this load: the payment isn't confirmed yet. Send the driver to the sales office.", onBaySince: minutesAgo(8) },
        { slip: outside, ticket: null, pass: null, loadable: false, blocked: "Not in yet: the gate lets it in first.", onBaySince: null },
        { slip: done, ticket: null, pass: inside(minutesAgo(30), "GP-2026-000103"), loadable: false, blocked: null, onBaySince: minutesAgo(30) },
        ...(arrived ? [{ slip: late, ticket: null, pass: inside(now, "GP-2026-000104"), loadable: true, blocked: null, onBaySince: now }] : []),
      ] },
      { point: null, label: "Bulk spouts", trucks: [] },
    ],
  } }));
  await page.route(`${OPS}/loading-bay/slips/**`, async (r) => {
    posts.push({ url: r.request().url(), body: r.request().postDataJSON() });
    await r.fulfill({ json: { ...ready, status: "LOADED", bagsLoaded: "600", loadedAt: now } });
  });
  await login(page, "finishedgoods", "/operations/loading");

  await expect(page.getByTestId("bay-mode")).toHaveText(/^View only: the warehouse marks trucks loaded\. The gate bills them as they leave\.\s*Warehouse$/);
  const counts = page.getByRole("group", { name: "Trucks by stage" });
  await expect(counts.getByRole("button", { name: /On the bay\s*2/ })).toBeVisible();
  await expect(counts.getByRole("button", { name: /Loaded · to the gate\s*1/ })).toBeVisible();
  await expect(counts.getByRole("button", { name: /To come\s*1/ })).toBeVisible();

  // In 41 minutes: past the half hour, its time turns amber. Not cleared by sales: no button, and why.
  const card = (reg: string) => page.getByTestId("bay-truck").filter({ hasText: reg });
  await expect(card("GE 2210-24").locator(".bay-where")).toHaveClass(/is-warn/);
  await expect(card("GE 2210-24").getByText(/on the bay 4[01] min/)).toBeVisible();
  await expect(card("GE 3310-24").getByText(/payment isn't confirmed/)).toBeVisible();
  await expect(card("GE 3310-24").getByRole("link", { name: /in the warehouse/ })).toHaveCount(0);
  await expect(card("GE 4410-24").getByText("Not in yet")).toBeVisible();
  await expect(card("GE 5510-24").getByText(/by Esi · to the gate/)).toBeVisible();
  await page.screenshot({ path: "test-results/loading-bay-no-weighbridge.png", animations: "disabled", fullPage: true });

  // Ready: the warehouse loads it. No weights without the weighbridge, the steps are the gate's, and nothing to press here.
  await expect(card("GE 2210-24").getByTestId("bay-ready")).toBeVisible();
  await expect(card("GE 2210-24").getByRole("link", { name: "GE 2210-24 in the warehouse" })).toHaveAttribute("href", `/operations/warehouse?tab=loading&slip=${ready.id}`);
  await page.getByRole("button", { name: "Open GE 2210-24" }).click();
  let dialog = page.getByRole("dialog");
  await expect(dialog.getByText("In at the gate")).toBeVisible();
  await expect(dialog.getByText("Entry bridge")).toHaveCount(0);
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  await dialog.getByRole("button", { name: "Close" }).first().click();

  // Loaded: who loaded it and what the gate will bill; a correction or an undo is the warehouse's.
  await page.getByRole("button", { name: "Open GE 5510-24" }).click();
  dialog = page.getByRole("dialog");
  await expect(dialog.getByText("Loaded by Esi Mensah")).toBeVisible();
  await expect(dialog.getByText(/Next: the gate lets it out and bills 590 bags\./)).toBeVisible();
  await expect(dialog.getByText("10 short of the slip")).toBeVisible();
  await expect(dialog.getByRole("button", { name: /Save count|Undo loading/ })).toHaveCount(0);
  await expect(dialog.getByRole("link", { name: "Open in the warehouse" })).toHaveAttribute("href", `/operations/warehouse?tab=loading&slip=${done.id}`);
  await dialog.getByRole("button", { name: "Close" }).first().click();
  expect(posts).toEqual([]);

  // A truck the gate lets in shows at once, glowing; its slip scanned into the search opens it.
  arrived = true;
  await page.getByRole("button", { name: "Refresh operations" }).click();
  await expect(card("GE 6610-24")).toHaveClass(/bay-card-new/);
  const search = page.getByPlaceholder("Slip, truck, customer or order");
  await search.fill("LS-2026-000999");
  await search.press("Enter");
  await expect(page.getByRole("dialog").getByText("Late Arrival Ltd")).toBeVisible();
});

test("the loading bay fits a phone: one loading point at a time, and the truck's sheet rises from the bottom", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const loading = slip({ vehicleReg: "GR 4521-22", status: "WEIGHED_IN" });
  const bulk = slip({ vehicleReg: "GN 7000-23", uom: "TONNE", quantity: "30", sku: "CEM-BULK", product: "Bulk cement 42.5R", loadingPoint: null, status: "WEIGHED_IN" });
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true,
    lanes: [{ point: 1, label: "Loading point 1", trucks: [{ slip: loading, ticket: ticket(loading.id, "TSP-IN-1"), loadable: true }] },
      { point: 2, label: "Loading point 2", trucks: [] },
      { point: null, label: "Bulk spouts", trucks: [{ slip: bulk, ticket: ticket(bulk.id, "TSP-IN-2"), loadable: true }] }],
  } }));
  await login(page, "weighbridge", "/operations/loading");
  await expect(page.getByText("GR 4521-22")).toBeVisible();
  // The stations fold into one menu, so the trucks come first.
  await expect(page.locator(".ops-nav")).toBeHidden();
  await expect(page.getByRole("combobox", { name: "Plant workflow" })).toBeVisible();
  // One loading point at a time; the picker moves between them.
  await expect(page.getByText("GN 7000-23")).toHaveCount(0);
  await page.getByRole("tab", { name: /Bulk/ }).click();
  await expect(page.getByText("GN 7000-23")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  const width = await page.evaluate(() => document.documentElement.scrollWidth);
  expect(width).toBeLessThanOrEqual(390);
  await page.screenshot({ path: "test-results/loading-bay-phone.png", animations: "disabled", fullPage: true });
  await page.getByRole("button", { name: "Open GN 7000-23" }).click();
  await page.waitForTimeout(400);
  const sheet = await page.getByRole("dialog").boundingBox();
  expect(Math.round(sheet!.x)).toBe(0);
  expect(Math.round(sheet!.y + sheet!.height)).toBeGreaterThanOrEqual(843);
  expect(Math.round(sheet!.width)).toBeGreaterThanOrEqual(389);
  await page.screenshot({ path: "test-results/loading-bay-phone-sheet.png", animations: "disabled" });
});
