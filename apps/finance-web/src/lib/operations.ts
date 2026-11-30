import type { Tone } from "@pms/ui";
import { toNumber } from "@pms/ui";

/** Plant operations: the shapes the API returns (decimals arrive as strings), their labels, and units. */

export const OPS = "/api/v1/operations";

export type Uom = "TONNE" | "BAG" | "PIECE";
export type Location = "RAW_MATERIALS" | "PRODUCTION" | "FINISHED_GOODS";
export type ItemKind = "RAW_MATERIAL" | "PACKAGING" | "FINISHED_GOOD";

/* ------------------------------------------------------------------ stock */

export type Item = {
  id: string; code: string; name: string; kind: ItemKind; uom: Uom; sku: string | null; kgPerUnit: string | null;
  reorderLevel: string | null; active: boolean; inWarehouse: string; inProduction: string; inStore: string; lastMovement: string | null;
};

export type Movement = {
  id: number; occurredAt: string; recordedAt: string; itemId: string; itemCode: string; itemName: string; uom: Uom; location: Location;
  kind: string; quantity: string; balanceAfter: string; sourceType: string; sourceRef: string | null; note: string | null; actorName: string;
};

export type Adjustment = {
  id: string; adjNo: string; itemId: string; itemCode: string; itemName: string; uom: Uom; location: Location; quantity: string; reason: string;
  note: string; status: string; requestedBy: string; requestedName: string; requestedAt: string; decidedName: string | null;
  decidedAt: string | null; decisionNote: string | null;
};

export type CountLine = { itemId: string; itemCode: string; itemName: string; uom: Uom; systemQty: string; countedQty: string; variance: string };

export type Count = {
  id: string; countNo: string; location: Location; status: string; note: string | null; countedBy: string; countedName: string; countedAt: string;
  decidedName: string | null; decidedAt: string | null; decisionNote: string | null; lines: CountLine[];
};

export type StockLine = { code: string; name: string; uom: Uom; quantity: string };

export type InventorySummary = {
  items: Item[]; belowReorder: string[]; unrecordedOutput: string[]; pendingAdjustments: number; pendingCounts: number;
  receivedToday: StockLine[]; dispatchedToday: StockLine[];
};

/* ------------------------------------------------------------------ weighbridge */

export type Ticket = {
  id: string; ticketNo: string; kind: "FLEET_PICKUP" | "SUPPLIER_DELIVERY"; status: string; vehicleReg: string; vehicleId: string | null;
  appointmentId: string | null; apptNo: string | null; itemId: string; itemCode: string; itemName: string; supplierId: string | null;
  supplierName: string | null; waybillNo: string | null; waybillKg: string | null; driverName: string | null; driverPhone: string | null;
  firstKg: string; firstAt: string; firstSource: string; firstBy: string; firstName: string;
  secondKg: string | null; secondAt: string | null; secondSource: string | null; secondBy: string | null; secondName: string | null;
  tareSource: string | null; grossKg: string | null; tareKg: string | null; netKg: string | null; receivedKg: string | null;
  waybillDiffKg: string | null; waybillDiffPct: string | null; waybillAlert: boolean; holdReason: string | null;
  approvedName: string | null; approvedAt: string | null; offloadBy: string | null; offloadName: string | null; offloadAt: string | null;
  offloadNote: string | null; flag: string | null; flagClosedName: string | null; flagClosedAt: string | null; flagNote: string | null;
  cancelledName: string | null; cancelledAt: string | null; cancelReason: string | null; version: number; createdAt: string; updatedAt: string;
};

export type Correction = {
  id: string; fromKg: string; toKg: string; reason: string; status: string; requestedBy: string; requestedName: string; requestedAt: string;
  decidedName: string | null; decidedAt: string | null; decisionNote: string | null;
};

export type PendingCorrection = {
  id: string; ticket_id: string; ticket_no: string; vehicle_reg: string; item_name: string; from_kg: string; to_kg: string; reason: string;
  requested_by: string; requested_name: string; requested_at: string;
};

export type TicketDetail = { ticket: Ticket; corrections: Correction[] };

export type CompanyTruck = {
  id: string; fleetNo: string; regNo: string; kind: string; capacityT: string; status: string; storedTareKg: string | null;
  storedTareAt: string | null; roadworthyUntil: string | null; insuranceUntil: string | null;
};

export type VehicleLookup = { reg: string; inProgress?: Ticket; companyTruck?: CompanyTruck };

export type WeighbridgeSummary = {
  held: number; awaiting_offload: number; open: number; openFlags: number; pendingCorrections: number;
  receivedToday: { code: string; name: string; trucks: number; kg: string }[]; waybillTolerancePct: string; tareToleranceKg: string;
};

export type Supplier = { id: string; code: string; name: string; category: string };

/* ------------------------------------------------------------------ fleet and appointments */

export type Vehicle = {
  id: string; fleetNo: string; regNo: string; kind: "TIPPER" | "FLATBED" | "TANKER"; makeModel: string | null; capacityT: string; status: string;
  roadworthyUntil: string | null; insuranceUntil: string | null; storedTareKg: string | null; storedTareAt: string | null; notes: string | null;
  version: number; updatedAt: string; onTrip: string | null; nextBooking: string | null;
};

export type Driver = {
  id: string; name: string; phone: string | null; licenceNo: string; licenceClass: string | null; licenceUntil: string; active: boolean;
  version: number; updatedAt: string; onTrip: string | null;
};

export type FleetSummary = {
  available: number; maintenance: number; onTrip: number; bookedToday: number; warningDays: number;
  expiring: { kind: "TRUCK" | "DRIVER"; id: string; label: string; document: string; expires: string }[];
};

export type Purpose = "RAW_MATERIAL_PICKUP" | "FINISHED_PRODUCT_DELIVERY" | "OTHER";

export type Appointment = {
  id: string; apptNo: string; purpose: Purpose; status: string; vehicleId: string; vehicleReg: string; fleetNo: string; vehicleKind: string;
  capacityT: string; driverId: string; driverName: string; driverPhone: string | null; departAt: string; returnBy: string;
  supplierId: string | null; supplierName: string | null; itemCode: string | null; expectedTonnes: string | null; pickupLocation: string | null;
  orderId: string | null; orderNo: string | null; customerName: string | null; destination: string | null; note: string | null;
  tripRef: string | null; departedAt: string | null; returnedAt: string | null; completedAt: string | null; cancelledAt: string | null;
  cancelReason: string | null; createdName: string; createdAt: string; version: number;
};

export type DeliverableOrder = {
  id: string; order_no: string; status: string; scheduled_date: string | null; tonnes: string; trucks: number; customer_name: string;
  site_name: string | null; site_address: string | null; bulk: boolean; booked: number;
};

export type AppointmentOptions = { orders: DeliverableOrder[]; suppliers: Supplier[]; materials: { code: string; name: string }[] };

/* ------------------------------------------------------------------ production */

export type BoqLine = { itemId: string; itemCode: string; itemName: string; itemKind: ItemKind; uom: Uom; qtyPerTonne: string; allowancePct: string };

export type Boq = {
  id: string; productSku: string; productName: string; version: number; status: string; note: string | null; createdBy: string;
  createdName: string; createdAt: string; submittedAt: string | null; decidedName: string | null; decidedAt: string | null;
  decisionNote: string | null; retiredAt: string | null; lines: BoqLine[];
};

export type Demand = {
  salesOrderId: string; orderNo: string; status: string; scheduledDate: string | null; customerName: string; sku: string; description: string;
  tonnes: string; planned: string; remaining: string;
};

export type ProductionOrder = {
  id: string; prodNo: string; productSku: string; productName: string; uom: Uom; kgPerUnit: string | null; itemId: string; boqId: string;
  boqVersion: number; plannedTonnes: string; plannedFor: string; status: string; outputQty: string; outputTonnes: string; note: string | null;
  lossNote: string | null; lossRequestedBy: string | null; lossDecidedName: string | null; lossDecidedAt: string | null;
  cancelReason: string | null; createdName: string; createdAt: string; completedAt: string | null; closedAt: string | null; version: number;
};

export type Material = {
  itemId: string; itemCode: string; itemName: string; uom: Uom; qtyPerTonne: string; allowancePct: string; required: string; issued: string;
  consumed: string; returned: string; lost: string; remaining: string;
};

export type ProductionDetail = {
  order: ProductionOrder; materials: Material[];
  demands: { sales_order_id: string; sales_order_no: string; customer_name: string; tonnes: string }[];
  transactions: { id: string; kind: string; occurred_at: string; quantity: string | null; tonnes: string | null; note: string | null; actor_name: string;
    lines: { item: string; name: string; uom: Uom; quantity: string }[] }[];
};

export type ProductionSummary = {
  closing: number; in_progress: number; planned: number; pendingBoqs: number; toPlanTonnes: string;
  madeToday: { product_sku: string; name: string; uom: Uom; quantity: string; tonnes: string }[];
};

/* ------------------------------------------------------------------ labels */

export const LOCATION: Record<Location, string> = {
  RAW_MATERIALS: "Raw-material store", PRODUCTION: "Production", FINISHED_GOODS: "Finished-goods store",
};

export const ITEM_KIND: Record<ItemKind, string> = { RAW_MATERIAL: "Raw material", PACKAGING: "Packaging", FINISHED_GOOD: "Finished good" };

export const TICKET_KIND: Record<Ticket["kind"], string> = { FLEET_PICKUP: "Company trip", SUPPLIER_DELIVERY: "Supplier delivery" };

export const PURPOSE: Record<Purpose, string> = {
  RAW_MATERIAL_PICKUP: "Raw-material pickup", FINISHED_PRODUCT_DELIVERY: "Delivery to a customer", OTHER: "Other trip",
};

export const TRUCK_KIND: Record<Vehicle["kind"], string> = { TIPPER: "Tipper", FLATBED: "Flatbed", TANKER: "Bulk tanker" };

export const MOVEMENT_KIND: Record<string, string> = {
  OPENING: "Opening stock", RECEIPT: "Received", CORRECTION: "Weighbridge correction", ISSUE: "Issued to production", RETURN: "Returned",
  CONSUMPTION: "Used in production", LOSS: "Production loss", OUTPUT: "Made", DISPATCH: "Dispatched", ADJUSTMENT: "Adjustment", COUNT: "Stock count",
};

export const REASON: Record<string, string> = {
  OPENING: "Opening stock", SPILLAGE: "Spillage", MOISTURE: "Moisture", DAMAGE: "Damage", FOUND: "Found", OTHER: "Other",
};

const STATUS: Record<string, [string, Tone]> = {
  // weighbridge tickets
  OPEN: ["On site", "accent"], HELD: ["Held for the supervisor", "bad"], AWAITING_OFFLOAD: ["Waiting for offload", "warn"],
  COMPLETED: ["Completed", "good"], CANCELLED: ["Cancelled", "neutral"],
  // appointments
  SCHEDULED: ["Booked", "accent"], DEPARTED: ["Out", "violet"], RETURNED: ["Back at the plant", "warn"],
  // production orders
  PLANNED: ["Planned", "neutral"], IN_PROGRESS: ["In production", "accent"], CLOSING: ["Loss to approve", "warn"], CLOSED: ["Closed", "good"],
  // bills of quantities
  DRAFT: ["Draft", "neutral"], SUBMITTED: ["Waiting for approval", "warn"], ACTIVE: ["In use", "good"], REJECTED: ["Declined", "bad"],
  RETIRED: ["Replaced", "neutral"],
  // adjustments, counts, corrections
  PENDING: ["Waiting for approval", "warn"], APPROVED: ["Approved", "good"],
  // trucks
  AVAILABLE: ["Available", "good"], MAINTENANCE: ["In maintenance", "warn"],
};

export function statusMeta(status: string, context?: "count" | "trip"): [string, Tone] {
  if (context === "count" && status === "SUBMITTED") return ["Waiting for approval", "warn"];
  if (context === "trip" && status === "OPEN") return ["Out collecting", "violet"];
  return STATUS[status] ?? [status.replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase()), "neutral"];
}

/* ------------------------------------------------------------------ units */

const int = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 0 });
const dec3 = new Intl.NumberFormat("en-GH", { minimumFractionDigits: 0, maximumFractionDigits: 3 });

/** A quantity in its unit: tonnes to three decimals, bags and pieces whole. */
export function qty(v: string | number | null | undefined, uom: Uom | string): string {
  if (v === null || v === undefined || v === "") return "—";
  const n = toNumber(v);
  if (uom === "TONNE") return `${dec3.format(n)} t`;
  return `${int.format(n)} ${uom === "BAG" ? "bags" : "pcs"}`;
}

export function signedQty(v: string | number, uom: Uom | string): string {
  const n = toNumber(v);
  return `${n > 0 ? "+" : n < 0 ? "−" : ""}${qty(Math.abs(n), uom)}`;
}

export function kg(v: string | number | null | undefined): string {
  if (v === null || v === undefined || v === "") return "—";
  return `${int.format(toNumber(v))} kg`;
}

export function tonnesOf(v: string | number | null | undefined): string {
  if (v === null || v === undefined || v === "") return "—";
  return `${dec3.format(toNumber(v))} t`;
}

export const UNIT: Record<Uom, string> = { TONNE: "t", BAG: "bags", PIECE: "pcs" };

/** Digits and one decimal point, for number fields. */
export function decimalInput(v: string, negative = false): string {
  const cleaned = v.replace(negative ? /[^0-9.-]/g : /[^0-9.]/g, "");
  const sign = negative && cleaned.startsWith("-") ? "-" : "";
  const [whole, ...rest] = cleaned.replace(/-/g, "").split(".");
  return sign + whole + (rest.length ? `.${rest.join("")}` : "");
}

/** A local date-time field value ("2026-11-30T07:00") as an ISO instant, read in the browser's zone. */
export function isoFromLocal(v: string): string | null {
  if (!v) return null;
  const d = new Date(v);
  return Number.isNaN(d.getTime()) ? null : d.toISOString();
}

/** An ISO instant as the value of a local date-time field. */
export function localFromIso(v: string | null | undefined): string {
  if (!v) return "";
  const d = new Date(v);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
