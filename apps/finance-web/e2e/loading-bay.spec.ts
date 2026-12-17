import { expect, test, type Page } from "@playwright/test";

/**
 * The loading bay: the day's trucks by loading point, found by their slip (typed or scanned), filtered by stage and point. The
 * bay marks each truck loaded by hand: with the weighbridge dispatching, after its empty weigh-in (its loaded weight follows,
 * never typed); without it, once the gate has let it in, and the gate bills it as it leaves. Until then the count can be
 * corrected or the loading undone. The plant API is answered here, so nothing is written.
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

test("with the weighbridge, the bay finds a truck by its slip, filters it, and marks it loaded after its empty weigh-in", async ({ page }) => {
  const loading = slip({ slipNo: "LS-2026-000777", vehicleReg: "GR 4521-22", status: "WEIGHED_IN", weighedInAt: minutesAgo(12) });
  const loaded = slip({ vehicleReg: "GT 1100-25", status: "LOADED", customerName: "Ho Traders", loadedAt: minutesAgo(3), bagsLoaded: "600" });
  const coming = slip({ vehicleReg: "AS 3301-21", customerName: "Kumasi Cement Hub" });
  const gone = slip({ vehicleReg: "GW 5521-24", status: "DISPATCHED", netKg: "30010.0", dispatchedAt: minutesAgo(40) });
  const bulk = slip({ vehicleReg: "GN 7000-23", uom: "TONNE", quantity: "30", sku: "CEM-BULK", product: "Bulk cement 42.5R", loadingPoint: null, status: "WEIGHED_IN" });
  let posted: Record<string, unknown> | null = null;
  let undone = 0;
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true, lanes: [
      { point: 1, label: "Loading point 1", trucks: [{ slip: loading, ticket: ticket(loading.id, "TSP-IN-1"), loadable: true, onBaySince: loading.weighedInAt },
        { slip: loaded, ticket: null }, { slip: coming, ticket: null }, { slip: gone, ticket: null }] },
      { point: 2, label: "Loading point 2", trucks: [] },
      { point: null, label: "Bulk spouts", trucks: [{ slip: bulk, ticket: ticket(bulk.id, "TSP-IN-2"), loadable: true }] },
    ],
  } }));
  await page.route(`${OPS}/loading-bay/slips/*/loaded`, async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ json: { ...loading, status: "LOADED", bagsLoaded: "598", loadedAt: now } });
  });
  await page.route(`${OPS}/loading-bay/slips/*/undo`, async (r) => { undone += 1; await r.fulfill({ json: loading }); });
  await login(page, "finishedgoods", "/operations/loading");

  await expect(page.getByRole("heading", { name: "Loading bay" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Loading point 1" })).toBeVisible();
  // A point with no trucks folds into one line; trucks already gone are folded away until opened.
  await expect(page.getByRole("heading", { name: "Loading point 2" })).toHaveCount(0);
  await expect(page.getByText("Loading point 2", { exact: false }).last()).toBeVisible();
  await expect(page.getByText("GW 5521-24")).toBeHidden();
  await expect(page.getByTestId("bay-mode")).toHaveCount(0);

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

  // A truck still to weigh in opens, but can't be loaded; one weighed in empty has its button on the card.
  const comingCard = page.getByTestId("bay-truck").filter({ hasText: "AS 3301-21" });
  await expect(comingCard.getByText("To weigh in")).toBeVisible();
  await expect(comingCard.getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  const card = page.getByTestId("bay-truck").filter({ hasText: "GR 4521-22" });
  await expect(card.getByText(/on the bay 1[12] min/)).toBeVisible();
  await card.getByRole("button", { name: "Mark as loaded" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText("15,000 kg")).toBeVisible();
  const bags = dialog.getByRole("textbox", { name: "Bags put on the truck" });
  await expect(bags).toHaveValue("600");
  await expect(dialog.getByText("Full load.")).toBeVisible();
  // The loaded weight is never typed: the empty weight plus the bags, 15,000 + 600 × 50 kg.
  await expect(dialog.getByRole("textbox", { name: /Gross/ })).toHaveCount(0);
  await expect(dialog.getByText("45,000 kg")).toBeVisible();
  await dialog.getByRole("button", { name: "One bag fewer" }).click();
  await dialog.getByRole("button", { name: "One bag fewer" }).click();
  await expect(bags).toHaveValue("598");
  await expect(dialog.getByTestId("short-load")).toHaveText("2 short: billed for 598.");
  await expect(dialog.getByText("44,900 kg")).toBeVisible();
  await expect(dialog.getByText("29,900 kg")).toBeVisible();
  await expect(dialog.getByText("598 bags × 50 kg")).toBeVisible();
  // Short past the 0.5% tolerance (10 of 600 is 1.7%): the bay is told sales will hold the truck, and may still load it.
  await bags.fill("590");
  await expect(dialog.getByTestId("short-load-hold")).toHaveText("10 short of the slip, over the 0.5% limit: sales will hold this truck at the exit bridge.");
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toBeEnabled();
  await page.screenshot({ path: "test-results/loading-bay-short.png", animations: "disabled" });
  // 3 of 600 is exactly 0.5%: within it, no warning.
  await bags.fill("597");
  await expect(dialog.getByTestId("short-load")).toHaveText("3 short: billed for 597.");
  await expect(dialog.getByTestId("short-load-hold")).toHaveCount(0);
  await bags.fill("700");
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toBeDisabled();
  await dialog.getByRole("button", { name: /Full load · 600/ }).click();
  await expect(bags).toHaveValue("600");
  await bags.fill("598");
  await page.screenshot({ path: "test-results/loading-bay-sheet.png", animations: "disabled" });
  await dialog.getByRole("button", { name: "Mark as loaded" }).click();
  await expect.poll(() => posted).toEqual({ bags: "598" });
  // Marked by mistake: undone from the message straight away.
  const note = page.locator("[data-sonner-toast]").filter({ hasText: "GR 4521-22: loaded, 598 bags" });
  await note.getByRole("button", { name: "Undo" }).click();
  await expect.poll(() => undone).toBe(1);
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

  // The weighbridge may mark a truck loaded too (an older plant API that sends no "loadable": weighed in empty is enough).
  await page.getByRole("button", { name: "Open GR 4521-22" }).click();
  await expect(page.getByRole("dialog").getByRole("button", { name: "Mark as loaded" })).toBeVisible();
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

test("without the weighbridge, the bay loads trucks the gate let in, corrects a count, and sees new arrivals at once", async ({ page }) => {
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

  await expect(page.getByTestId("bay-mode")).toHaveText("No weighbridge: load trucks the gate let in. The gate bills them as they leave.");
  const counts = page.getByRole("group", { name: "Trucks by stage" });
  await expect(counts.getByRole("button", { name: /On the bay\s*2/ })).toBeVisible();
  await expect(counts.getByRole("button", { name: /Loaded · to the gate\s*1/ })).toBeVisible();
  await expect(counts.getByRole("button", { name: /To come\s*1/ })).toBeVisible();

  // In 41 minutes: past the half hour, its time turns amber. Not cleared by sales: no button, and why.
  const card = (reg: string) => page.getByTestId("bay-truck").filter({ hasText: reg });
  await expect(card("GE 2210-24").locator(".bay-where")).toHaveClass(/is-warn/);
  await expect(card("GE 2210-24").getByText(/on the bay 4[01] min/)).toBeVisible();
  await expect(card("GE 3310-24").getByText(/payment isn't confirmed/)).toBeVisible();
  await expect(card("GE 3310-24").getByRole("button", { name: "Mark as loaded" })).toHaveCount(0);
  await expect(card("GE 4410-24").getByText("Not in yet")).toBeVisible();
  await expect(card("GE 5510-24").getByText(/by Esi · to the gate/)).toBeVisible();
  await page.screenshot({ path: "test-results/loading-bay-no-weighbridge.png", animations: "disabled", fullPage: true });

  // Loaded with one press: no weights without the weighbridge, the steps are the gate's.
  await card("GE 2210-24").getByRole("button", { name: "Mark as loaded" }).click();
  let dialog = page.getByRole("dialog");
  await expect(dialog.getByText("In at the gate")).toBeVisible();
  await expect(dialog.getByText("Entry bridge")).toHaveCount(0);
  await dialog.getByRole("button", { name: "Mark as loaded" }).click();
  await expect.poll(() => posts.length).toBe(1);
  expect(posts[0].url).toMatch(new RegExp(`/slips/${ready.id}/loaded$`));
  expect(posts[0].body).toEqual({ bags: "600" });

  // A count corrected before the truck leaves; or the loading undone.
  await card("GE 5510-24").getByRole("button", { name: "Change count" }).click();
  dialog = page.getByRole("dialog");
  await expect(dialog.getByText("Loaded by Esi Mensah")).toBeVisible();
  await expect(dialog.getByText(/Next: the gate lets it out and bills 590 bags\./)).toBeVisible();
  await expect(dialog.getByRole("button", { name: "Save count" })).toBeDisabled();
  await dialog.getByRole("button", { name: "One bag more" }).click();
  await dialog.getByRole("button", { name: "Save count" }).click();
  await expect.poll(() => posts.length).toBe(2);
  expect(posts[1].body).toEqual({ bags: "591" });
  await card("GE 5510-24").getByRole("button", { name: "Change count" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Undo loading" }).click();
  await expect.poll(() => posts.length).toBe(3);
  expect(posts[2].url).toMatch(new RegExp(`/slips/${done.id}/undo$`));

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
  await page.getByTestId("bay-truck").filter({ hasText: "GN 7000-23" }).getByRole("button", { name: "Mark as loaded" }).click();
  await page.waitForTimeout(400);
  const sheet = await page.getByRole("dialog").boundingBox();
  expect(Math.round(sheet!.x)).toBe(0);
  expect(Math.round(sheet!.y + sheet!.height)).toBeGreaterThanOrEqual(843);
  expect(Math.round(sheet!.width)).toBeGreaterThanOrEqual(389);
  await page.screenshot({ path: "test-results/loading-bay-phone-sheet.png", animations: "disabled" });
});
