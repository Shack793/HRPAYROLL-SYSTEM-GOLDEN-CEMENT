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

export type Operation = "DISPATCH" | "RECEIPT";
export type TicketSource = "SCALE" | "MANUAL";
export type Outcome = "RECORDED" | "UNMATCHED" | "NOT_CLEARED" | "WEIGHED_IN" | "SALES_HOLD" | "DISPATCHED" | "RELOADED" | "RECEIVED";
export type ReviewStatus = "PENDING" | "APPROVED" | "REJECTED";

/** One weighing: from the weighbridge software (its own number) or Manual Entry (WBM-…), SmartPort-style. */
export type Ticket = {
  id: string; ticketNo: string; source: TicketSource; operation: Operation; weighedAt: string; vehicleReg: string; vehicleId: string | null;
  grossKg: string | null; tareKg: string | null; netKg: string | null; status: "PENDING" | "EXITED" | "FLAGGED"; scaleName: string | null;
  slipId: string | null; slipNo: string | null; orderNo: string | null; customerName: string | null; product: string | null; expectedKg: string | null;
  supplierId: string | null; supplierName: string | null; itemId: string | null; material: string | null; waybillNo: string | null;
  waybillKg: string | null; appointmentId: string | null; apptNo: string | null; driverName: string | null; driverPhone: string | null;
  trailerNo: string | null; sealNos?: string | null; driverLicence?: string | null; outcome: Outcome; outcomeNote: string | null; dispatchedAt: string | null; invoiceNo: string | null;
  receivedKg: string | null; operatorId: string | null; operatorName: string | null; reason: string | null; supervisor: string | null;
  duplicateAck: boolean; hasPhoto: boolean; reviewStatus: ReviewStatus | null; reviewedName: string | null; reviewedAt: string | null;
  reviewNote: string | null; voidedAt: string | null; voidedName: string | null; voidReason: string | null; correctsTicketNo: string | null;
  correctedBy: string | null; waybillDiffKg: string | null; version: number; createdAt: string; updatedAt: string;
  /** Each weight on its own: which bridge took it, when, who, and whether the scale sent it or it was typed by hand. */
  tareBridge?: Bridge | null; tareAt?: string | null; tareBy?: string | null; tareSource?: TicketSource | null;
  grossBridge?: Bridge | null; grossAt?: string | null; grossBy?: string | null; grossSource?: TicketSource | null;
  /** The exit bridge's own number when its software numbered the second weighing apart. */
  secondTicketNo?: string | null;
  gatePassId?: string | null; gatePassNo?: string | null; gatePassStatus?: "ON_SITE" | "LEFT" | null;
  /** The truck's usual empty weight and, when this one is far from it, how far: noted, never blocking. */
  usualTareKg?: string | null; tareNote?: string | null;
  /** Weighed coming in with no gate record of the truck coming in. */
  gateNote?: string | null;
};

/** The two weighbridges: the entry bridge weighs trucks coming in, the exit bridge trucks going out. */
export type Bridge = "ENTRY" | "EXIT";
export const BRIDGE: Record<Bridge, string> = { ENTRY: "Entry bridge", EXIT: "Exit bridge" };

/** Which bridge takes the empty and the loaded weight for each kind of job: cement goes out loaded, material comes in loaded. */
export function bridgeFor(operation: Operation, weight: "tare" | "gross"): Bridge {
  return (operation === "DISPATCH") === (weight === "gross") ? "EXIT" : "ENTRY";
}

/** What each weight is called for each job, in the weighbridge's words. */
export function weightName(operation: Operation, weight: "tare" | "gross"): string {
  return weight === "tare" ? (operation === "DISPATCH" ? "Empty weight (tare)" : "Empty weight (tare), after offloading") : operation === "DISPATCH" ? "Loaded weight (gross)" : "Loaded weight (gross), on arrival";
}

export type TicketHistory = { id: number; action: string; actor_name: string | null; message: string | null; before_json: Record<string, unknown> | null;
  after_json: Record<string, unknown> | null; at: string };

export type TicketDetail = { ticket: Ticket; history: TicketHistory[]; corrects?: Ticket; correctedBy?: Ticket };

/** A truck's loading slip as the weighbridge, gate and loading bay see it. */
export type LoadingSlip = {
  id: string; slipNo: string; token: string; orderId: string; orderNo: string; orderStatus: string; collection: "PICKUP" | "DELIVERY";
  customerId: string; customerName: string; customerCode: string | null; truckSeq: number; sku: string; product: string; quantity: string;
  uom: "BAG" | "TONNE"; tonnes: string; status: string; vehicleReg: string | null; driverName: string | null; driverPhone: string | null;
  loadingPoint: number | null; scheduledDate: string | null; tareKg: string | null; grossKg: string | null; netKg: string | null;
  bagsLoaded: string | null; weighbridgeTicket: string | null; holdReason: string | null; weighedInAt: string | null; loadedAt: string | null;
  dispatchedAt: string | null; invoiceNo: string | null;
};

/**
 * May the truck on this slip come in (and be dispatched)? Sales answers. The plant sees no money: `cleared` says only whether
 * sales has cleared the load, and `problems` say in plain words what stands in the way.
 */
export type GateCheck = { slip: LoadingSlip; mayEnter: boolean; problems: string[]; cleared: boolean };

export type SlipLookup = { cementSlip: LoadingSlip; gate: GateCheck; tickets: Ticket[] };

/**
 * A loading slip found by search, at Manual Entry or the gate: a slip still to use says whether it may go ahead now; one already
 * gone shows when. The gate also gets the slip's latest pass, so a truck already in on it is shown inside, not offered again.
 */
export type SlipMatch = { slip: LoadingSlip; ready: boolean; cleared: boolean | null; problem: string | null; pass?: GatePass | null; late?: boolean };

/** A truck the weighbridge weighed in before the gate recorded it coming in. */
export type LateEntry = { ticketNo: string; weighedAt: string; bridge: Bridge | null; note: string | null };

export type CompanyTruck = {
  id: string; fleetNo: string; regNo: string; kind: string; capacityT: string; status: string; storedTareKg: string | null;
  storedTareAt: string | null; roadworthyUntil: string | null; insuranceUntil: string | null;
};

/** Manual Entry on typing a registration: the truck's history, a released slip naming it, a possible duplicate. */
export type TruckLookup = {
  reg: string; found?: boolean; lastSeenAt?: string; lastTicketNo?: string; lastTare?: string | null; lastGross?: string | null;
  lastDriver?: string | null; lastParty?: string | null; lastOperation?: Operation; recentTares?: string[]; recentGrosses?: string[];
  duplicate?: { ticketNo: string; source: TicketSource; weighedAt: string; minutesAgo: number; netKg: string | null };
  companyTruck?: CompanyTruck; pickup?: { apptNo: string; supplierName: string | null; itemCode: string | null; status: string };
  /** The slip it is here for now; how many more are booked after it; whether its loaded weight waits for the loading bay. */
  cementSlip?: LoadingSlip; gate?: GateCheck; moreSlips?: number; bayConfirms?: boolean;
  /** Its unfinished tickets on older slips: logging the empty weight on the slip it is here for closes them. */
  supersedes?: { ticket_no: string; slip_no: string; weighed_at: string }[];
  /** Its weighing still waiting for the other bridge; the next weight completes it. */
  openTicket?: Ticket;
  /** A cement truck's loaded weight once its empty weight is known: the empty weight plus its load. The exit bridge logs exactly this. */
  loadedGrossKg?: string;
  /** Its usual empty weight: a company truck's stored one, or the middle of its last few. */
  usualTare?: { kg: string; tolerance: string; basis: string };
};

type Figures = { tickets: number; manual: number; scale: number; dispatched_trucks: number; dispatched_kg: string; received_trucks: number; received_kg: string };

/** The live figures: today so far against the same time yesterday, hour by hour, and what is waiting. */
export type WeighbridgeSummary = {
  today: Figures; yesterday: Figures;
  hours: { hour: number; tickets: number; dispatched_kg: string; received_kg: string; manual: number }[];
  waiting: { review: number; sales_hold: number; unmatched: number; weighed_in: number; one_weight: number };
  dispatchedToday: { name: string; trucks: number; kg: string }[]; receivedToday: { name: string; trucks: number; kg: string }[];
  lastScaleTicketAt: string | null;
};

export type ManualStats = {
  total: number; all_tickets: number; pending: number; approved: number; rejected: number; voided: number; with_photo: number; net_kg: string;
  operators: number; share_pct: string; pending_all: number; reasons: { label: string; n: number }[]; operators_top: { label: string; n: number }[];
};

export type DuplicatePair = {
  manual_id: string; manual_ticket_no: string; manual_at: string; vehicle_reg: string; manual_gross: string | null; manual_net: string | null;
  operator_name: string | null; reason: string | null; review_status: ReviewStatus; other_id: string; other_ticket_no: string; other_at: string;
  other_gross: string | null; other_net: string | null; other_source: TicketSource; minutes_apart: number; confidence: "high" | "medium" | "low";
};

/** Who approved a manual entry that is approved as it is logged: no supervisor reviews it. */
export const AUTO_APPROVED = "Approved automatically";

export const OPERATION: Record<Operation, string> = { DISPATCH: "Cement out", RECEIPT: "Material in" };

export const OUTCOME: Record<Outcome, [string, Tone]> = {
  RECORDED: ["Recorded", "neutral"], UNMATCHED: ["To match", "warn"], NOT_CLEARED: ["Not cleared by sales", "bad"],
  WEIGHED_IN: ["Weighed in, loading", "accent"], SALES_HOLD: ["Held for the sales manager", "bad"], DISPATCHED: ["Dispatched", "good"],
  RELOADED: ["Sent back to reload", "neutral"], RECEIVED: ["Received", "good"],
};

export const REVIEW: Record<ReviewStatus, [string, Tone]> = {
  PENDING: ["Awaiting review", "warn"], APPROVED: ["Approved", "good"], REJECTED: ["Rejected", "bad"],
};

/* ------------------------------------------------------------------ the gate */

export type GatePurpose = "CEMENT_DISPATCH" | "SUPPLIER_DELIVERY" | "OTHER";

export type GatePass = {
  id: string; passNo: string; purpose: GatePurpose; vehicleReg: string; slipId: string | null; slipNo: string | null; orderNo: string | null;
  party: string | null; driverName: string | null; note: string | null; status: "ON_SITE" | "LEFT"; enteredAt: string; enteredName: string;
  exitedAt: string | null; exitedName: string | null; exitRef: string | null; ticketNo: string | null; ticketStatus: string | null;
  slipStatus: string | null; minutesOnSite: number; mayExit: boolean; exitReason: string; exitCode?: string | null; documentRequired: boolean;
  /** This visit's weighing at the two bridges. */
  ticketId?: string | null; tareKg?: string | null; grossKg?: string | null; netKg?: string | null; tareAt?: string | null; grossAt?: string | null;
  tareBridge?: Bridge | null; grossBridge?: Bridge | null; tareNote?: string | null; loadingPoint?: number | null; expectedKg?: string | null;
};

export type GateExitCheck = { mayExit: boolean; code: string | null; reason: string; documentRequired: boolean; invoiceNo: string | null; waybills: string[] };
export type GateSlipCheck = { slip: LoadingSlip; gate: GateCheck; pass?: GatePass; late?: LateEntry };
/**
 * Arrival clearance by vehicle number: the truck's pass if it is inside, else the slip it is here for (checked as a slip is), the
 * truck's other open slips for later trips, and its last trip out. No slip: nothing open for this truck.
 */
export type GateVehicleCheck = Partial<GateSlipCheck> & { vehicleReg: string; inside?: GatePass; lastTrip?: GatePass; others: LoadingSlip[] };

/** A truck weighed coming in that the gate has no record of, for the gate to record late. */
export type UnrecordedTruck = {
  id: string; ticket_no: string; vehicle_reg: string; operation: Operation; slip_no: string | null; order_no: string | null; party: string | null;
  weighed_at: string; bridge: Bridge | null; gate_note: string; slip_token: string | null;
};

/* ------------------------------------------------------------------ the two bridges */

export type BridgeStage = "LOADING" | "READY" | "OFFLOADING" | "OUT_TO_COLLECT" | "UNMATCHED" | string;

/** One weighing at either bridge in the last hours: the empty or the loaded weight of a ticket. */
export type BridgeWeighing = {
  id: string; ticket_no: string; second_ticket_no: string | null; vehicle_reg: string; operation: Operation; bridge: Bridge | null; kind: "TARE" | "GROSS";
  kg: string; at: string; source: TicketSource | null; weighed_by: string | null; net_kg: string | null; outcome: Outcome; party: string | null; note: string | null;
};

/** The entry and exit bridges side by side: who each is waiting for, and what each weighed. */
export type BridgesBoard = {
  toWeighIn: GatePass[];
  toWeighOut: { ticket: Ticket; slip: LoadingSlip | null; stage: BridgeStage; bridge: Bridge }[];
  recent: BridgeWeighing[]; unrecorded: number; scales: { entry: string; exit: string };
};

export const GATE_PURPOSE: Record<GatePurpose, string> = {
  CEMENT_DISPATCH: "Cement collection", SUPPLIER_DELIVERY: "Supplier delivery", OTHER: "Other visit",
};

/* ------------------------------------------------------------------ the loading bay */

/** A bay truck's ticket: its empty weight (first_kg), the loaded weight once the exit bridge logs it, and the loaded weight the bay noted. */
export type BayTicket = { slip_id: string; ticket_no: string; status: Outcome; source: TicketSource; first_kg: string | null; gross_kg: string | null;
  first_at: string; hold_reason: string | null; bay_gross_kg: string | null };

export type BayLane = { point: number | null; label: string; trucks: { slip: LoadingSlip; ticket: BayTicket | null }[] };

/** weightTolerance: the % a load may differ from its slip before the exit bridge holds the truck for sales. */
export type LoadingBoard = { date: string; lanes: BayLane[]; weighbridgeDispatch: boolean; weightTolerance?: string | number };

/* ------------------------------------------------------------------ the register */

export type RegisterTicket = {
  id: string; ticket_no: string; source: TicketSource; operation: Operation; outcome: Outcome; status: string; vehicle_reg: string; party: string | null;
  item_name: string | null; slip_no: string | null; order_no: string | null; waybill_no: string | null; weighed_at: string; gross_kg: string | null;
  tare_kg: string | null; net_kg: string | null; received_kg: string | null; dispatched_at: string | null; invoice_no: string | null;
  outcome_note: string | null; operator_name: string | null; reason: string | null; review_status: ReviewStatus | null; voided_at: string | null;
};

export type ReconciliationCheck = "OK" | "AWAITING_INVOICE" | "QUANTITY_DIFFERS" | "NOT_BILLED";

export type ReconciliationRow = {
  ticket_no: string; slip_no: string; order_no: string; customer_name: string; vehicle_reg: string; net_kg: string; uom: "BAG" | "TONNE";
  bags_loaded: string | null; billed_quantity: string | null; billing_status: string | null; invoice_no: string | null;
  loaded_quantity: string | null; check: ReconciliationCheck;
};

export type RegisterDay = {
  date: string; tickets: RegisterTicket[]; onSite: number; reconciliation: ReconciliationRow[]; bySource: { source: TicketSource; tickets: number }[];
  dispatched: { name: string; trucks: number; kg: string }[]; received: { name: string; trucks: number; kg: string }[];
  turnaround: { purpose: GatePurpose; trucks: number; avg_minutes: string; max_minutes: string }[];
  /** The last earlier day with a weighing. */
  lastDay: string | null;
};

export const RECONCILIATION: Record<ReconciliationCheck, [string, Tone]> = {
  OK: ["Invoiced", "good"], AWAITING_INVOICE: ["Billed, not invoiced yet", "warn"], QUANTITY_DIFFERS: ["Billed a different quantity", "bad"],
  NOT_BILLED: ["Not billed", "bad"],
};

export type Supplier = { id: string; code: string; name: string; category: string };

/* ------------------------------------------------------------------ fleet and appointments */

export type Vehicle = {
  id: string; fleetNo: string; regNo: string; kind: "TIPPER" | "FLATBED" | "TANKER"; makeModel: string | null; capacityT: string; status: string;
  roadworthyUntil: string | null; insuranceUntil: string | null; storedTareKg: string | null; storedTareAt: string | null; notes: string | null;
  version: number; updatedAt: string; onTrip: string | null; nextBooking: string | null;
  openBreakdownId: string | null; openBreakdown: string | null; serviceDue: string | null;
  fuelType: "DIESEL" | "PETROL"; tankLitres: string | null; odometerKm: number | null; odometerAt: string | null; betweenLoads: string | null;
};

export type Driver = {
  id: string; name: string; phone: string | null; licenceNo: string; licenceClass: string | null; licenceUntil: string; active: boolean;
  version: number; updatedAt: string; onTrip: string | null; staffNo: string | null; status: "ACTIVE" | "ON_LEAVE" | "SUSPENDED" | "LEFT";
  statusReason: string | null; statusUntil: string | null; userId: string | null; userName: string | null; nationalId: string | null;
  address: string | null; emergencyName: string | null; emergencyPhone: string | null; hiredOn: string | null; medicalUntil: string | null;
  defaultVehicleId: string | null; defaultVehicleReg: string | null; notes: string | null; nextBooking: string | null;
};

export type FleetSummary = {
  available: number; maintenance: number; onTrip: number; bookedToday: number; warningDays: number; brokenDown: number; betweenLoads: number;
  driversAway: number;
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
  replacesId: string | null; replacesNo: string | null; replacedAt: string | null; relievedBy: string | null;
  tripsPlanned: number; tripsDone: number; placeId: string | null; placeName: string | null; placeLat: number | null; placeLng: number | null;
  dischargeId: string | null; dischargeNo: string | null; finishedNote: string | null; deliveredAt: string | null; receivedBy: string | null;
  receiverPhone: string | null; deliveryNote: string | null; deliveredLat: number | null; deliveredLng: number | null; deliveryPhoto: boolean;
  routeId: string | null; routeStatus: "PROPOSED" | "APPROVED" | null; routeName: string | null; trackedAt: string | null;
  bulkId: string | null; bulkNo: string | null;
};

/** A truck or driver that could take over a booking or a trip out on the road; reason says why not when it can't. */
export type Candidate = { id: string; label: string; detail: string; kind: string | null; capacityT: string | null; fits: boolean; reason: string | null };

export type ReplacementOptions = {
  mode: "REPLACE" | "RELIEF" | "NONE"; departAt: string | null; returnBy: string | null; loadTonnes: string | null; kindNeeded: string | null;
  trucks: Candidate[]; drivers: Candidate[];
};

export type Breakdown = {
  id: string; breakdownNo: string; status: "OPEN" | "RESOLVED"; vehicleId: string; vehicleReg: string; fleetNo: string; vehicleKind: string;
  appointmentId: string | null; tripNo: string | null; tripPurpose: Purpose | null; tripStatus: string | null; tripOrderNo: string | null;
  tripCustomer: string | null; tripDestination: string | null; tripRef: string | null; reliefAppointmentId: string | null; reliefNo: string | null;
  reliefStatus: string | null; reliefReg: string | null; occurredAt: string; location: string; description: string; odometerKm: number | null;
  resolution: string | null; repairCost: string | null; returnedStatus: string | null; resolvedAt: string | null; resolvedName: string | null;
  reportedName: string; createdAt: string; version: number; bookings: number;
};

export type BreakdownDetail = { breakdown: Breakdown; bookings: Appointment[] };

export type ServiceKind = "SERVICE" | "REPAIR" | "TYRES" | "INSPECTION" | "OTHER";

export const SERVICE_KIND: Record<ServiceKind, string> = {
  SERVICE: "Service", REPAIR: "Repair", TYRES: "Tyres", INSPECTION: "Inspection", OTHER: "Other",
};

export type ServiceRecord = {
  id: string; vehicleId: string; kind: ServiceKind; doneOn: string; odometerKm: number | null; workshop: string | null; cost: string | null;
  description: string; nextDueOn: string | null; breakdownId: string | null; breakdownNo: string | null; recordedName: string; createdAt: string;
};

export type TruckHistory = { breakdowns: Breakdown[]; services: ServiceRecord[] };

export type DeliverableOrder = {
  id: string; order_no: string; status: string; scheduled_date: string | null; tonnes: string; trucks: number; customer_name: string;
  site_name: string | null; site_address: string | null; bulk: boolean; booked: number;
};

export type AppointmentOptions = {
  orders: DeliverableOrder[]; suppliers: Supplier[]; materials: { code: string; name: string }[];
  places: import("@/lib/fleet").Place[]; discharges: import("@/lib/fleet").OpenDischarge[];
};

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
  SALES_HOLD: ["Held for the sales manager", "bad"], RELOADED: ["Sent back to reload", "neutral"],
  COMPLETED: ["Completed", "good"], CANCELLED: ["Cancelled", "neutral"],
  // gate passes
  ON_SITE: ["On site", "accent"], LEFT: ["Left", "neutral"],
  // appointments
  SCHEDULED: ["Booked", "accent"], DEPARTED: ["Out", "violet"], RETURNED: ["Back at the plant", "warn"], REPLACED: ["Taken over", "neutral"],
  BETWEEN_TRIPS: ["Between loads", "accent"],
  // production orders
  PLANNED: ["Planned", "neutral"], IN_PROGRESS: ["In production", "accent"], CLOSING: ["Loss to approve", "warn"], CLOSED: ["Closed", "good"],
  // bills of quantities
  DRAFT: ["Draft", "neutral"], SUBMITTED: ["Waiting for approval", "warn"], ACTIVE: ["In use", "good"], REJECTED: ["Declined", "bad"],
  RETIRED: ["Replaced", "neutral"],
  // adjustments, counts, corrections
  PENDING: ["Waiting for approval", "warn"], APPROVED: ["Approved", "good"],
  // trucks
  AVAILABLE: ["Available", "good"], MAINTENANCE: ["In maintenance", "warn"], BROKEN_DOWN: ["Broken down", "bad"],
};

/** A breakdown: open until the truck is repaired or written off. */
const BREAKDOWN: Record<string, [string, Tone]> = { OPEN: ["Open", "bad"], RESOLVED: ["Resolved", "good"] };

/** Where a truck's loading slip is, from sales' side. */
const SLIP: Record<string, [string, Tone]> = {
  ISSUED: ["Expected", "neutral"], WEIGHED_IN: ["Weighed in, loading", "accent"], LOADED: ["Loaded, to weigh out", "violet"],
  HELD: ["Held for the sales manager", "bad"], DISPATCHED: ["Dispatched", "good"], CANCELLED: ["Cancelled", "neutral"],
};

export function statusMeta(status: string, context?: "count" | "trip" | "slip" | "breakdown"): [string, Tone] {
  if (context === "slip") return SLIP[status] ?? [status, "neutral"];
  if (context === "breakdown") return BREAKDOWN[status] ?? [status, "neutral"];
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

export type ScaleState = "CONNECTED" | "OFFLINE" | "SOURCE_UNAVAILABLE" | "ATTENTION" | "NEVER_CONNECTED" | "DISABLED";
/** A scale PC (entry or exit) as the plant sees it. */
export type ScalePc = {
  scaleId: string; bridge: "ENTRY" | "EXIT"; label: string; clientId: string; enabled: boolean; state: ScaleState;
  lastSeenAt: string | null; lastHeartbeatAt: string | null; sourceReachable: boolean | null; pending: number; parked: number; scanErrors: number;
  agent: string | null; lastTicketAt: string | null; ticketsToday: number;
};
export type GatewayConnection = {
  checkedAt: string; staleAfterSeconds: number; acceptedToday: number; scales: ScalePc[];
  gateways: { source: string; lastSeenAt: string; sourceReachable: boolean; pending: number; parked: number; scanErrors: number; state: "CONNECTED" | "OFFLINE" | "SOURCE_UNAVAILABLE" | "ATTENTION" }[];
  recent: { source: string | null; clientRef: string; ticketId: string; ticketNo: string; vehicleReg: string; weightKg: string; grossKg: string | null;
    tareKg: string | null; netKg: string | null; capturedAt: string; receivedAt: string; status: Outcome; kind: Operation }[];
};

/** Whether a weighed truck's waybill can be printed, whether it has been, and the seals and licence it carries. */
export type WaybillState = { ready: boolean; printed: boolean; printedAt: string | null; bulk: boolean; sealNos: string | null; driverLicence: string | null };
