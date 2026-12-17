import { expect, type Page, test } from "@playwright/test";

// The booking's panel, laid out like the gate's vehicle sheet. The bookings are served here, so the test doesn't depend on
// what the local database holds.
const ROOT = "/api/bff/api/v1/operations/appointments";
const now = Date.now();
const at = (m: number) => new Date(now + m * 60_000).toISOString();
const base = {
  vehicleId: "v1", fleetNo: "GC-07", vehicleKind: "TIPPER", capacityT: "30", driverId: "d1", driverPhone: "024 412 8871",
  supplierId: null, supplierName: null, itemCode: null, expectedTonnes: null, pickupLocation: null, orderId: null, orderNo: null, customerName: null,
  destination: null, note: null, tripRef: null, departedAt: null, returnedAt: null, completedAt: null, cancelledAt: null, cancelReason: null,
  createdName: "Kofi Ansah", createdAt: at(-600), version: 1, replacesId: null, replacesNo: null, replacedAt: null, relievedBy: null,
  tripsPlanned: 1, tripsDone: 0, placeId: null, placeName: null, placeLat: null, placeLng: null, dischargeId: null, dischargeNo: null,
  finishedNote: null, deliveredAt: null, receivedBy: null, receiverPhone: null, deliveryNote: null, deliveredLat: null, deliveredLng: null,
  deliveryPhoto: false, routeId: null, routeStatus: null, routeName: null, trackedAt: null, bulkId: null, bulkNo: null,
};
const pickup = {
  ...base, id: "a1a1a1a1-a1a1-41a1-81a1-a1a1a1a1a1a1", apptNo: "APT-TEST-000101", purpose: "RAW_MATERIAL_PICKUP", status: "BETWEEN_TRIPS",
  vehicleReg: "GT 4410-24", driverName: "Kwabena Darko", supplierName: "Clinker Imports FZE", itemCode: "CLINKER", expectedTonnes: "28",
  placeName: "Tema Port, clinker berth", departAt: at(-240), returnBy: at(240), departedAt: at(-230), tripsPlanned: 3, tripsDone: 1,
};
const errand = {
  ...base, id: "b2b2b2b2-b2b2-42b2-82b2-b2b2b2b2b2b2", apptNo: "APT-TEST-000102", purpose: "OTHER", status: "SCHEDULED",
  vehicleReg: "GR 2215-23", driverName: "Samuel Tetteh", destination: "Accra head office", departAt: at(120), returnBy: at(360),
};
const loads = [
  { id: "l1", tripNo: 1, status: "IN", departedAt: at(-230), loadedAt: at(-170), waybillNo: "WB-88", waybillTonnes: "28", returnedAt: at(-90), ticketNo: "ENTRY-1001", netTonnes: "27.85", note: null },
];
const events = [{ id: "e1", kind: "TRIP_IN", at: at(-90), lat: null, lng: null, detail: "Load 1 in", actorName: null }];

async function serve(page: Page) {
  await page.route(`**${ROOT}?*`, (r) => r.fulfill({ json: [pickup, errand] }));
  await page.route(`**${ROOT}/${pickup.id}`, (r) => r.fulfill({ json: pickup }));
  await page.route(`**${ROOT}/${errand.id}`, (r) => r.fulfill({ json: errand }));
  await page.route(`**${ROOT}/${pickup.id}/loads`, (r) => r.fulfill({ json: loads }));
  await page.route(`**${ROOT}/${pickup.id}/timeline`, (r) => r.fulfill({ json: events }));
  await page.route(`**${ROOT}/${errand.id}/timeline`, (r) => r.fulfill({ json: [] }));
  await page.route(`**${ROOT}/*/route`, (r) => r.fulfill({ json: { appointmentId: "", apptNo: "", status: "SCHEDULED", plant: null, destination: null, suggested: [], others: [], current: null, history: [], required: false, editable: false } }));
}

async function login(page: Page, user: string, open: string) {
  const to = `/operations/appointments?open=${open}`;
  await page.goto(`/api/auth/login?retry=1&returnTo=${encodeURIComponent(to)}`);
  await page.locator("#username").fill(user);
  await page.locator("#password").fill(process.env.E2E_PASSWORD ?? "Cement@2026!");
  await page.locator("#kc-login").click();
  await page.waitForURL("**/operations/appointments**");
}

test("the weighbridge opens a booking laid out like the gate, and steps through the list with the arrow keys", async ({ page }) => {
  await serve(page);
  await login(page, "weighbridge", pickup.id);
  const sheet = page.getByRole("dialog");
  await expect(sheet.getByRole("heading", { name: "Clinker Imports FZE" })).toBeVisible();
  await expect(sheet.getByRole("heading", { name: "Clinker Imports FZE" })).toBeVisible();
  await expect(sheet.getByRole("img", { name: /^1\/3 loads received/ })).toBeVisible();
  await expect(sheet.getByLabel("What comes next", { exact: true })).toContainText("Next: load 2 of 3");
  await expect(sheet.getByLabel("Loads", { exact: true })).toContainText("27.85");
  await expect(sheet.getByLabel("Loads", { exact: true })).toContainText("ENTRY-1001");
  // The weighbridge sees the booking but doesn't run it: no desk actions, no menu.
  await expect(sheet.getByRole("button", { name: "More actions" })).toHaveCount(0);
  await expect(sheet.getByRole("button", { name: /Out for load/ })).toHaveCount(0);
  await page.keyboard.press("ArrowRight");
  await expect(sheet.getByRole("heading", { name: "Accra head office" })).toBeVisible();
  await expect(sheet.getByLabel("What comes next", { exact: true })).toContainText("Scheduled departure");
  await page.keyboard.press("ArrowLeft");
  await expect(sheet.getByRole("heading", { name: "Clinker Imports FZE" })).toBeVisible();
});

test("the appointments office gets the next step on the card and the rest in the menu", async ({ page }) => {
  await serve(page);
  await login(page, "appointments", errand.id);
  const sheet = page.getByRole("dialog");
  await expect(sheet.getByLabel("What comes next", { exact: true }).getByRole("button", { name: "Truck has left" })).toBeVisible();
  await sheet.getByRole("button", { name: "More actions" }).click();
  await expect(page.getByRole("menuitem", { name: "Change" })).toBeVisible();
  await expect(page.getByRole("menuitem", { name: "Replace truck" })).toBeVisible();
  await expect(page.getByRole("menuitem", { name: "Cancel booking" })).toBeVisible();
});
