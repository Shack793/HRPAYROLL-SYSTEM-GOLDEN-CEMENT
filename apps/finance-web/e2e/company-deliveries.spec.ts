import { expect, test, type Page } from "@playwright/test";

async function login(page: Page, user: string, returnTo: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/auth/"));
}

const SITES = [
  { id: "00000000-0000-4000-8000-0000000000a1", name: "Kasoa depot", address: "Kasoa Old Market Road", digital_address: null, zone: "A", contact_phone: null },
  { id: "00000000-0000-4000-8000-0000000000b2", name: "Ho yard", address: "Ho Bankoe", digital_address: null, zone: "B", contact_phone: null },
];

test("a Golden Cement delivery is confirmed by the distributor, truck by truck", async ({ page }) => {
  await login(page, "portal", "/portal");
  const orders = await (await page.request.get("/api/bff/api/v1/portal/orders?status=ALL&size=10")).json();
  const detail = await (await page.request.get(`/api/bff/api/v1/portal/orders/${orders.items[0].id}`)).json();
  const line = detail.lines.find((l: { kind: string }) => l.kind === "PRODUCT") ?? detail.lines[0];
  const now = Date.now();
  const slip = (n: number, extra: Record<string, unknown>) => ({
    id: `00000000-0000-4000-8000-00000000000${n}`, slipNo: `LS-2026-90000${n}`, token: `tok${n}`, orderId: detail.order.id, orderNo: detail.order.orderNo,
    truckSeq: n, sku: line.sku, quantity: "800", uom: "BAG", tonnes: "40", status: "DISPATCHED", truckId: null, vehicleReg: `GC ${n}00${n}-26`, driverName: "Yaw",
    driverPhone: null, loadingPoint: 1, tareKg: "14000", grossKg: "54000", netKg: "40000", bagsLoaded: 800, weighbridgeTicket: null, holdReason: null,
    weighedInAt: new Date(now - 6 * 3_600_000).toISOString(), loadedAt: new Date(now - 5 * 3_600_000).toISOString(), dispatchedAt: new Date(now - 4 * 3_600_000).toISOString(),
    receivedAt: null, invoiceId: null, invoiceNo: null, scheduledDate: null, customerName: detail.order.customerName, loadIndex: n, collectOn: null, collectBy: null, expiredAt: null,
    companyTruck: true, driverDeliveredAt: null, driverReceivedBy: null, deliveryConfirmedAt: null, deliveryConfirmedBy: null, deliveryAutoConfirmed: false,
    siteId: SITES[n - 1].id, siteName: SITES[n - 1].name, siteAddress: SITES[n - 1].address, ...extra,
  });
  const mocked = {
    ...detail,
    order: { ...detail.order, status: "DISPATCHED", collection: "DELIVERY", siteId: SITES[0].id, siteName: SITES[0].name, siteAddress: SITES[0].address, trucks: 2 },
    lines: [line], invoices: [], notices: [], claims: [], amendment: null, loadDays: [], loadSites: [], deliveryAutoInvoiceHours: 48,
    slips: [
      slip(1, { driverDeliveredAt: new Date(now - 3_600_000).toISOString(), driverReceivedBy: "Ama Mensah" }),
      slip(2, {}),
    ],
    can: { ...detail.can, edit: false, submit: false, approve: false, cancel: false, assignTrucks: false, reschedule: false, payNotice: false, payFromWallet: false },
  };
  await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}`, (r) => r.fulfill({ json: mocked }));
  let confirmed = null as string | null;
  await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}/slips/*/confirm-delivery`, async (r) => {
    confirmed = r.request().url();
    await r.fulfill({ json: { ...mocked.slips[0], deliveryConfirmedAt: new Date().toISOString(), deliveryConfirmedBy: "Portal" } });
  });

  await page.goto(`/portal/orders/${detail.order.id}`);
  // Delivered by the driver: waiting for the distributor, with the time it invoices by itself.
  await expect(page.getByText(/Delivered by Golden Cement truck, received by Ama Mensah .* Confirm it to get the invoice; invoiced by itself/)).toBeVisible();
  // Still on the road: says it's invoiced once they confirm.
  await expect(page.getByText(/Golden Cement delivery on the way · invoiced once you confirm it arrived/)).toBeVisible();
  // Each truck shows its own site.
  await expect(page.getByText("To Kasoa depot")).toBeVisible();
  await expect(page.getByText("To Ho yard")).toBeVisible();

  const buttons = page.getByRole("button", { name: "Confirm delivery" });
  await expect(buttons).toHaveCount(2);
  await buttons.first().click();
  const dialog = page.getByRole("dialog", { name: "Confirm GC 1001-26's delivery" });
  await expect(dialog.getByText("Only once the cement has arrived. Its invoice is issued now.")).toBeVisible();
  await dialog.getByRole("button", { name: "Confirm delivery" }).click();
  await expect.poll(() => confirmed).toContain(`/slips/${mocked.slips[0].id}/confirm-delivery`);
});

test("trucks on one delivery order can go to different sites", async ({ page }) => {
  await page.route("**/api/bff/api/v1/portal/sites", (r) => r.request().method() === "GET" ? r.fulfill({ json: SITES }) : r.fallback());
  // Delivery means company vehicles: enough free trucks for both loads, whatever the local fleet is doing.
  await page.route("**/api/bff/api/v1/portal/company-vehicles", (r) => r.fulfill({ json: [
    { regNo: "GC 2001-26", kind: "FLATBED", capacityT: "50" }, { regNo: "GC 2002-26", kind: "FLATBED", capacityT: "50" },
  ] }));
  await login(page, "portal", "/portal/order");
  const bags = page.getByRole("textbox", { name: /^Bags/ });
  await expect(bags.first()).toBeVisible();
  if ((await bags.count()) > 1) { await bags.nth(0).fill("1000"); await bags.nth(1).fill("1000"); }
  else await bags.first().fill("2000");

  await page.getByRole("button", { name: /Use company vehicles/ }).click();
  await expect(page.getByRole("tab", { name: "Same site for all trucks" })).toHaveAttribute("aria-selected", "true");
  await page.getByRole("tab", { name: "A site for each truck" }).click();
  const first = page.getByRole("combobox", { name: "Delivery site for Truck 1" });
  const second = page.getByRole("combobox", { name: "Delivery site for Truck 2" });
  await expect(first).toBeVisible();
  await expect(second).toBeVisible();
  await expect(page.getByRole("combobox", { name: "Delivery site for Truck 3" })).toHaveCount(0);
  await second.selectOption(SITES[1].id);

  type Sent = { siteId: string | null; collection: string; loadSites?: { sku: string; loadIndex: number; siteId: string }[] };
  let sent = null as Sent | null;
  await page.route("**/api/bff/api/v1/portal/orders", async (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    sent = route.request().postDataJSON();
    await route.fulfill({ status: 422, contentType: "application/problem+json", json: { title: "Test", detail: "Not saved in this test." } });
  });
  await page.getByRole("button", { name: "Save as draft" }).click();
  await expect.poll(() => sent?.loadSites?.length).toBe(2);
  expect(sent!.collection).toBe("DELIVERY");
  expect(sent!.loadSites!.map((s) => s.siteId).sort()).toEqual([SITES[0].id, SITES[1].id].sort());
  expect(sent!.siteId).toBe(SITES[0].id);

  // Back to one site: no per-truck sites are sent.
  await page.getByRole("tab", { name: "Same site for all trucks" }).click();
  await expect(second).toHaveCount(0);
});
