import { expect, test, type Page } from "@playwright/test";

/**
 * The loading bay: the day's trucks by loading point, found by their slip (typed or scanned), filtered by stage and point. A truck
 * with its empty weight opens, to be marked loaded with its bags; its loaded weight follows (empty weight plus the load, never
 * typed) and the exit bridge logs that. The plant API is answered here, so nothing is written.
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
    holdReason: null, weighedInAt: null, loadedAt: null, dispatchedAt: null, invoiceNo: null, ...over,
  };
}
const ticket = (slipId: string, no: string) => ({ slip_id: slipId, ticket_no: no, status: "WEIGHED_IN", source: "SCALE", first_kg: "15000.0", gross_kg: null,
  first_at: minutesAgo(12), hold_reason: null, bay_gross_kg: null as string | null });

test("the loading bay finds a truck by its slip, filters by stage and point, and packing opens it to mark it loaded", async ({ page }) => {
  const loading = slip({ slipNo: "LS-2026-000777", vehicleReg: "GR 4521-22", status: "WEIGHED_IN", weighedInAt: minutesAgo(12) });
  const loaded = slip({ vehicleReg: "GT 1100-25", status: "LOADED", customerName: "Ho Traders", loadedAt: minutesAgo(3), bagsLoaded: "600" });
  const coming = slip({ vehicleReg: "AS 3301-21", customerName: "Kumasi Cement Hub" });
  const gone = slip({ vehicleReg: "GW 5521-24", status: "DISPATCHED", netKg: "30010.0", dispatchedAt: minutesAgo(40) });
  const bulk = slip({ vehicleReg: "GN 7000-23", uom: "TONNE", quantity: "30", sku: "CEM-BULK", product: "Bulk cement 42.5R", loadingPoint: null, status: "WEIGHED_IN" });
  let posted: Record<string, unknown> | null = null;
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true, lanes: [
      { point: 1, label: "Loading point 1", trucks: [{ slip: loading, ticket: ticket(loading.id, "TSP-IN-1") }, { slip: loaded, ticket: null }, { slip: coming, ticket: null }, { slip: gone, ticket: null }] },
      { point: 2, label: "Loading point 2", trucks: [] },
      { point: null, label: "Bulk spouts", trucks: [{ slip: bulk, ticket: ticket(bulk.id, "TSP-IN-2") }] },
    ],
  } }));
  await page.route(`${OPS}/loading-bay/slips/*/loaded`, async (r) => {
    posted = r.request().postDataJSON();
    await r.fulfill({ json: { ...loading, status: "LOADED", bagsLoaded: "598", loadedAt: now } });
  });
  await login(page, "finishedgoods", "/operations/loading");

  await expect(page.getByRole("heading", { name: "Loading bay" })).toBeVisible();
  await expect(page.getByText("Loading point 1", { exact: true }).last()).toBeVisible();
  // Trucks already gone are folded away until opened.
  await expect(page.getByText("GW 5521-24")).toBeHidden();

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

  // The stage tabs and the stat cards narrow the board; the point filter keeps one lane.
  await page.getByRole("tab", { name: /^Loaded/ }).click();
  await expect(page.getByText("GT 1100-25")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  await expect(page.getByText(/to the exit bridge/).first()).toBeVisible();
  await page.getByRole("tab", { name: /^All/ }).click();
  await page.getByLabel("Loading point").selectOption({ label: "Bulk spouts" });
  await expect(page.getByText("GN 7000-23")).toBeVisible();
  await expect(page.getByText("GR 4521-22")).toHaveCount(0);
  await page.getByRole("button", { name: "Clear", exact: true }).click();
  await page.screenshot({ path: "test-results/loading-bay.png", animations: "disabled", fullPage: true });

  // Only a truck with its empty weight opens. Packing marks the bagged one loaded inside, two bags short; its weights follow.
  await expect(page.getByRole("button", { name: "Open AS 3301-21" })).toHaveCount(0);
  await expect(page.getByRole("listitem").filter({ hasText: "GR 4521-22" }).getByText("Mark loaded")).toBeVisible();
  await page.getByRole("button", { name: "Open GR 4521-22" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText("15,000 kg")).toBeVisible();
  await expect(dialog.getByLabel("Bags put on the truck")).toHaveValue("600");
  // The loaded weight is never typed: the empty weight plus the bags, 15,000 + 600 × 50 kg.
  await expect(dialog.getByRole("textbox", { name: /Gross/ })).toHaveCount(0);
  await expect(dialog.getByText("45,000 kg")).toBeVisible();
  await dialog.getByLabel("Bags put on the truck").fill("598");
  await expect(dialog.getByText("2 short of the slip: the customer is billed for 598.")).toBeVisible();
  await expect(dialog.getByText("44,900 kg")).toBeVisible();
  await expect(dialog.getByText("29,900 kg")).toBeVisible();
  await expect(dialog.getByText("598 bags × 50 kg")).toBeVisible();
  // Short past the 0.5% tolerance (10 of 600 is 1.7%): packing is told sales will hold the truck, and may still load it.
  await dialog.getByLabel("Bags put on the truck").fill("590");
  await expect(dialog.getByTestId("short-load-hold")).toHaveText("10 short of the slip, over the 0.5% limit: sales will hold this truck at the exit bridge.");
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toBeEnabled();
  await page.screenshot({ path: "test-results/loading-bay-short.png", animations: "disabled" });
  // 3 of 600 is exactly 0.5%: within it, no warning.
  await dialog.getByLabel("Bags put on the truck").fill("597");
  await expect(dialog.getByText("3 short of the slip: the customer is billed for 597.")).toBeVisible();
  await expect(dialog.getByTestId("short-load-hold")).toHaveCount(0);
  await dialog.getByLabel("Bags put on the truck").fill("700");
  await expect(dialog.getByRole("button", { name: "Mark as loaded" })).toBeDisabled();
  await dialog.getByLabel("Bags put on the truck").fill("598");
  await page.screenshot({ path: "test-results/loading-bay-sheet.png", animations: "disabled" });
  await dialog.getByRole("button", { name: "Mark as loaded" }).click();
  await expect.poll(() => posted).toEqual({ bags: "598" });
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

  // The weighbridge may mark a truck loaded too.
  await page.getByRole("button", { name: "Open GR 4521-22" }).click();
  await expect(page.getByRole("dialog").getByRole("button", { name: "Mark as loaded" })).toBeVisible();
  await page.getByRole("dialog").getByRole("button", { name: "Close" }).first().click();

  const card = page.getByRole("listitem").filter({ hasText: "GT 1100-25" });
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

test("the loading bay fits a phone: filters stack and the lanes run one under another", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const loading = slip({ vehicleReg: "GR 4521-22", status: "WEIGHED_IN" });
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: true,
    lanes: [{ point: 1, label: "Loading point 1", trucks: [{ slip: loading, ticket: ticket(loading.id, "TSP-IN-1") }] }, { point: null, label: "Bulk spouts", trucks: [] }],
  } }));
  await login(page, "finishedgoods", "/operations/loading");
  await expect(page.getByText("GR 4521-22")).toBeVisible();
  const width = await page.evaluate(() => document.documentElement.scrollWidth);
  expect(width).toBeLessThanOrEqual(390);
  const lane1 = await page.getByText("Loading point 1", { exact: true }).last().boundingBox();
  const lane2 = await page.getByText("Bulk spouts", { exact: true }).last().boundingBox();
  expect(lane2!.y).toBeGreaterThan(lane1!.y);
  await page.screenshot({ path: "test-results/loading-bay-phone.png", animations: "disabled", fullPage: true });
});
