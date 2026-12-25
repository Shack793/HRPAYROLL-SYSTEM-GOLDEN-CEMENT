import { expect, test, type Page } from "@playwright/test";

async function login(page: Page, user: string, returnTo: string) {
  await page.goto(`/api/auth/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL((u) => u.origin === "http://localhost:3000" && !u.pathname.startsWith("/api/auth/"));
}

test("each truck on an order can have its own day, numbered across the order", async ({ page }) => {
  await login(page, "portal", "/portal/order");
  const bags = page.getByRole("textbox", { name: /^Bags/ });
  await expect(bags.first()).toBeVisible();
  // One truck of each product: still Truck 1 and Truck 2, not two Truck 1s.
  if ((await bags.count()) > 1) { await bags.nth(0).fill("1000"); await bags.nth(1).fill("1000"); }
  else await bags.first().fill("2000");

  await expect(page.getByRole("tab", { name: "Same day for all trucks" })).toHaveAttribute("aria-selected", "true");
  await page.getByRole("tab", { name: "A day for each truck" }).click();
  const second = page.getByRole("combobox", { name: "Collection day for Truck 2" });
  await expect(page.getByRole("combobox", { name: "Collection day for Truck 1" })).toBeVisible();
  await expect(second).toBeVisible();
  await expect(page.getByRole("combobox", { name: "Collection day for Truck 3" })).toHaveCount(0);

  // Too far apart: said, and nothing can be sent.
  const first = await page.getByRole("combobox", { name: "Collection day for Truck 1" }).inputValue();
  const options = await second.locator("option").evaluateAll((os) => os.map((o) => (o as HTMLOptionElement).value));
  const far = options.find((d) => (Date.parse(d) - Date.parse(first)) / 86_400_000 > 7)!;
  await second.selectOption(far);
  await expect(page.getByRole("alert").filter({ hasText: "The trucks on one order come within 7 days of the first truck." })).toBeVisible();
  await expect(page.getByRole("button", { name: "Save as draft" })).toBeDisabled();

  const later = options.find((d) => { const n = (Date.parse(d) - Date.parse(first)) / 86_400_000; return n >= 2 && n <= 7; })!;
  await second.selectOption(later);
  await expect(page.getByText(/^Trucks come .* – .*\. Up to 7 days apart\.$/)).toBeVisible();

  type Sent = { requestedDate: string; loadDays?: { sku: string; loadIndex: number; day: string }[] };
  let sent = null as Sent | null;
  await page.route("**/api/bff/api/v1/portal/orders", async (route) => {
    if (route.request().method() !== "POST") return route.fallback();
    sent = route.request().postDataJSON();
    await route.fulfill({ status: 422, contentType: "application/problem+json", json: { title: "Test", detail: "Not saved in this test." } });
  });
  await page.getByRole("button", { name: "Save as draft" }).click();
  await expect.poll(() => sent?.loadDays?.length).toBe(2);
  expect(sent!.loadDays!.map((d) => d.day).sort()).toEqual([first, later]);
  expect(sent!.requestedDate).toBe(first);
});

test("a paid order: the distributor changes trucks and days, not the order", async ({ page }) => {
  await login(page, "portal", "/portal");
  const orders = await (await page.request.get("/api/bff/api/v1/portal/orders?status=ALL&size=10")).json();
  const detail = await (await page.request.get(`/api/bff/api/v1/portal/orders/${orders.items[0].id}`)).json();
  const line = detail.lines.find((l: { kind: string }) => l.kind === "PRODUCT") ?? detail.lines[0];
  const day = (n: number) => new Date(Date.now() + n * 86_400_000).toLocaleDateString("en-CA", { timeZone: "Africa/Accra" });
  const slip = (n: number, reg: string | null) => ({
    id: `00000000-0000-4000-8000-00000000000${n}`, slipNo: `LS-2026-90000${n}`, token: `tok${n}`, orderId: detail.order.id, orderNo: detail.order.orderNo,
    truckSeq: n, sku: line.sku, quantity: "900", uom: "BAG", tonnes: "45", status: "ISSUED", truckId: null, vehicleReg: reg, driverName: reg ? "Kofi" : null,
    driverPhone: null, loadingPoint: null, tareKg: null, grossKg: null, netKg: null, bagsLoaded: null, weighbridgeTicket: null, holdReason: null,
    weighedInAt: null, loadedAt: null, dispatchedAt: null, receivedAt: null, invoiceId: null, invoiceNo: null, scheduledDate: day(n), customerName: detail.order.customerName,
    loadIndex: n, collectOn: day(n), collectBy: new Date(Date.now() + (n + 2) * 86_400_000).toISOString(), expiredAt: null,
  });
  const mocked = {
    ...detail,
    order: { ...detail.order, status: "CONFIRMED", fullyPaidAt: new Date().toISOString(), scheduledDate: day(1), requestedDate: day(1), trucks: 2 },
    lines: [line], slips: [slip(1, "GR 1111-26"), slip(2, "GR 2222-26")], invoices: [], notices: [], claims: [], amendment: null,
    loadDays: [{ sku: line.sku, loadIndex: 1, day: day(1) }, { sku: line.sku, loadIndex: 2, day: day(2) }], truckDaySpread: 7,
    can: { ...detail.can, edit: false, submit: false, approve: false, cancel: false, assignTrucks: true, reschedule: false, payNotice: false, payFromWallet: false },
  };
  await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}`, (r) => r.fulfill({ json: mocked }));
  type Sent = { slipId: string; collectOn: string | null; vehicleReg?: string }[];
  let sent = null as Sent | null;
  await page.route(`**/api/bff/api/v1/portal/orders/${detail.order.id}/trucks`, async (r) => { sent = r.request().postDataJSON(); await r.fulfill({ json: mocked.order }); });

  await page.goto(`/portal/orders/${detail.order.id}`);
  await expect(page.getByRole("button", { name: "Change trucks and days" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Change", exact: true })).toHaveCount(0);
  await page.getByRole("button", { name: "Change trucks and days" }).click();
  const dialog = page.getByRole("dialog", { name: "Trucks, drivers and days" });
  await expect(dialog.getByText(/^Truck 2 · 900 bags/)).toBeVisible();
  await dialog.getByRole("combobox", { name: "Collection day for Truck 2" }).selectOption(day(4));
  await dialog.getByRole("button", { name: "Save" }).click();
  await expect.poll(() => sent?.length).toBe(1);
  expect(sent![0]).toMatchObject({ slipId: mocked.slips[1].id, collectOn: day(4) });
  // Only the day changed: the truck isn't sent again, so the driver isn't texted twice.
  expect(sent![0].vehicleReg).toBeUndefined();
});
