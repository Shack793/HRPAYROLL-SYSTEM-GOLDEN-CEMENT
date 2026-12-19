import { expect, test, type Page } from "@playwright/test";

/**
 * Loading at the warehouse (Warehouse → Loading): the finished goods officer confirms the bags put on each cement truck,
 * with or without the weighbridge, by the loading bay's own rule. Without the weighbridge a truck loads once the gate has
 * let it in and nothing holds it, and the gate bills it as it leaves; until then the count can be corrected or the
 * loading undone. The plant API is answered here, so nothing is written.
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
  await page.waitForLoadState("networkidle");
}

let n = 0;
function slip(over: Record<string, unknown> = {}) {
  n += 1;
  return {
    id: `55555555-5555-4555-8555-${String(n).padStart(12, "0")}`, slipNo: `LS-2026-000${800 + n}`, token: `tok${n}abcdefghijklmnop`, orderId: "o", orderNo: `SO-2026-000${800 + n}`,
    orderStatus: "LOADING", collection: "PICKUP", customerId: "c", customerName: "Tema Depot Distributors", customerCode: "TDD", truckSeq: 1, sku: "CEM-42",
    product: "Cement CEM II 42.5R, 50 kg", quantity: "600", uom: "BAG", tonnes: "30", status: "ISSUED", vehicleReg: `GR ${4600 + n}-22`, driverName: "Kofi Asante",
    driverPhone: null, loadingPoint: 1, scheduledDate: now.slice(0, 10), tareKg: null, grossKg: null, netKg: null, bagsLoaded: null, weighbridgeTicket: null,
    holdReason: null, weighedInAt: null, loadedAt: null, dispatchedAt: null, invoiceNo: null, loadedBy: null, ...over,
  };
}
type Slip = ReturnType<typeof slip>;
const load = (s: Slip) => ({ slip: s, distribution: null, weighing: null, appointmentId: null, apptNo: null, slipPrinted: false });
const inside = (at: string, no: string) => ({ pass_no: no, status: "ON_SITE", entered_at: at, exited_at: null });

async function boards(page: Page, weighbridge: boolean, cement: Slip[], bay: Record<string, unknown>[]) {
  await page.route(`${OPS}/inventory/loading?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: weighbridge, cement: cement.map(load), products: [], raw: null,
  } }));
  await page.route(`${OPS}/loading-bay?*`, (r) => r.fulfill({ json: {
    date: now.slice(0, 10), weighbridgeDispatch: weighbridge, lanes: [{ point: 1, label: "Loading point 1", trucks: bay }],
  } }));
}

test("without the weighbridge, the warehouse confirms the bags on trucks the gate let in, and can correct or undo a load", async ({ page }) => {
  const outside = slip({ vehicleReg: "GE 4410-24", customerName: "Cape Coast Depot" });
  const ready = slip({ vehicleReg: "GE 2210-24", customerName: "Accra Builders" });
  const stuck = slip({ vehicleReg: "GE 3310-24", customerName: "Volta Supplies" });
  const done = slip({ vehicleReg: "GE 5510-24", status: "LOADED", bagsLoaded: "590", loadedAt: minutesAgo(5), loadedBy: "Esi Mensah" });
  // The server lists them by slip status; the warehouse puts those the gate let in first.
  await boards(page, false, [outside, ready, stuck, done], [
    { slip: outside, ticket: null, pass: null, loadable: false, blocked: "Not in yet: the gate lets it in first.", onBaySince: null },
    { slip: ready, ticket: null, pass: inside(minutesAgo(20), "GP-2026-000201"), loadable: true, blocked: null, onBaySince: minutesAgo(20) },
    { slip: stuck, ticket: null, pass: inside(minutesAgo(8), "GP-2026-000202"), loadable: false,
      blocked: "Sales hasn't cleared this load: the payment isn't confirmed yet.", onBaySince: minutesAgo(8) },
    { slip: done, ticket: null, pass: inside(minutesAgo(30), "GP-2026-000203"), loadable: false, blocked: null, onBaySince: minutesAgo(30) },
  ]);
  const posts: { url: string; body: Record<string, unknown> }[] = [];
  await page.route(`${OPS}/loading-bay/slips/**`, async (r) => {
    const body = r.request().postDataJSON() as Record<string, unknown>;
    posts.push({ url: r.request().url(), body });
    const target = r.request().url().includes(ready.id) ? ready : done;
    await r.fulfill({ json: r.request().url().endsWith("/undo") ? { ...done, status: "ISSUED", bagsLoaded: null, loadedAt: null, loadedBy: null }
      : { ...target, status: "LOADED", bagsLoaded: body.bags, loadedAt: now, loadedBy: "Esi Mensah" } });
  });
  await login(page, "finishedgoods", "/operations/warehouse?tab=loading");

  const section = page.getByRole("region", { name: "Cement loading" });
  await expect(section.getByTestId("warehouse-mode")).toHaveText("No weighbridge: confirm the bags on trucks the gate let in. The gate bills them as they leave.");
  await expect(section.getByText("In at the gate, loading")).toBeVisible();
  await expect(section.getByText("Waiting for the gate")).toBeVisible();
  const row = (reg: string) => section.getByRole("row").filter({ hasText: reg });
  // In at the gate first; the truck outside comes last of the open ones.
  const regs = await section.getByRole("row").allInnerTexts();
  expect(regs.findIndex((t) => t.includes("GE 2210-24"))).toBeLessThan(regs.findIndex((t) => t.includes("GE 4410-24")));
  await expect(row("GE 2210-24").getByText("On the bay")).toBeVisible();
  await expect(row("GE 5510-24").getByText("Loaded, to the gate")).toBeVisible();
  await expect(row("GE 4410-24").getByText("Expected")).toBeVisible();
  await expect(row("GE 4410-24").getByText("Not in yet: the gate lets it in first.")).toBeVisible();
  await expect(row("GE 4410-24").getByRole("button", { name: "Loaded" })).toHaveCount(0);
  await expect(row("GE 3310-24").getByText(/payment isn't confirmed/)).toBeVisible();
  await expect(row("GE 3310-24").getByRole("button", { name: "Loaded" })).toHaveCount(0);
  await page.screenshot({ path: "test-results/warehouse-loading.png", animations: "disabled", fullPage: true });

  // Two bags short: the customer is billed for what went on.
  await row("GE 2210-24").getByRole("button", { name: "Loaded" }).click();
  const confirm = page.getByRole("dialog", { name: "Loaded: GE 2210-24" });
  await confirm.getByRole("textbox").fill("598");
  await expect(confirm.getByText("2 short of the slip: the customer is billed for 598.")).toBeVisible();
  await confirm.getByRole("button", { name: "Confirm loading" }).click();
  await expect.poll(() => posts.length).toBe(1);
  expect(posts[0].url).toContain(`/loading-bay/slips/${ready.id}/loaded`);
  expect(posts[0].body).toEqual({ bags: "598" });

  // A loaded truck: who loaded it, then a corrected count, then the load taken back.
  await row("GE 5510-24").click();
  const sheet = page.getByRole("dialog").filter({ hasText: done.slipNo });
  await expect(sheet.getByText(/590 bags · Esi Mensah · \d{2}:\d{2}/)).toBeVisible();
  await expect(sheet.getByText("GP-2026-000203 · in")).toBeVisible();
  await expect(sheet.getByText(/No weighbridge: the gate bills the slip's weight as the truck leaves/)).toBeVisible();
  await sheet.getByRole("button", { name: "Change count" }).click();
  const recount = page.getByRole("dialog", { name: "Change count: GE 5510-24" });
  await expect(recount.getByRole("button", { name: "Save count" })).toBeDisabled();
  await recount.getByRole("textbox").fill("591");
  await recount.getByRole("button", { name: "Save count" }).click();
  await expect.poll(() => posts.length).toBe(2);
  expect(posts[1].body).toEqual({ bags: "591" });

  await sheet.getByRole("button", { name: "Undo loading" }).click();
  const undo = page.getByRole("dialog", { name: "Undo loading: GE 5510-24" });
  await undo.getByRole("button", { name: "Undo loading" }).click();
  await expect.poll(() => posts.length).toBe(3);
  expect(posts[2].url).toContain(`/loading-bay/slips/${done.id}/undo`);
});

test("with the weighbridge, the warehouse confirms a truck once it is weighed in empty", async ({ page }) => {
  const weighed = slip({ vehicleReg: "GT 7710-25", status: "WEIGHED_IN", weighedInAt: minutesAgo(10) });
  const coming = slip({ vehicleReg: "GT 8810-25" });
  await boards(page, true, [weighed, coming], [
    { slip: weighed, ticket: null, loadable: true, onBaySince: weighed.weighedInAt },
    { slip: coming, ticket: null, loadable: false },
  ]);
  await login(page, "finishedgoods", "/operations/warehouse?tab=loading");
  const section = page.getByRole("region", { name: "Cement loading" });
  await expect(section.getByText("Weighed empty, loading")).toBeVisible();
  await expect(section.getByTestId("warehouse-mode")).toHaveCount(0);
  await expect(section.getByRole("row").filter({ hasText: "GT 7710-25" }).getByRole("button", { name: "Loaded" })).toBeVisible();
  await expect(section.getByRole("row").filter({ hasText: "GT 8810-25" }).getByRole("button", { name: "Loaded" })).toHaveCount(0);
});
