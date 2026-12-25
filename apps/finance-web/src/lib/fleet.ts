import { dateTime, time, type Tone } from "@pms/ui";
import type { Appointment, Driver, Purpose } from "@/lib/operations";

/** The fleet's map, routes, tracking, fuel and drivers, and Supply's bulk discharges: the shapes the API returns, and their labels. */

export const SUPPLY = "/api/v1/supply";
export const DRIVER = "/api/v1/driver";

/** [latitude, longitude] in degrees. */
export type LatLng = [number, number];

/* ------------------------------------------------------------------ places and routes */

export type PlaceKind = "PLANT" | "PORT" | "QUARRY" | "SUPPLIER" | "CUSTOMER" | "DEPOT" | "FUEL_STATION" | "OTHER";

export const PLACE_KIND: Record<PlaceKind, string> = {
  PLANT: "The plant", PORT: "Port", QUARRY: "Quarry", SUPPLIER: "Supplier", CUSTOMER: "Customer", DEPOT: "Depot", FUEL_STATION: "Fuel station",
  OTHER: "Other",
};

export type Place = { id: string; name: string; kind: PlaceKind; lat: number; lng: number; address: string | null; active: boolean; version: number; routes: number };

export type Route = {
  id: string; routeNo: string; name: string; originId: string; originName: string; destinationId: string; destinationName: string; via: LatLng[];
  path: LatLng[]; source: "ROAD" | "DRAWN"; distanceKm: number; durationMin: number; notes: string | null; status: "ACTIVE" | "RETIRED";
  createdName: string; createdAt: string; version: number; trips: number;
};

export type Plan = { label: string; path: LatLng[]; distanceKm: number; durationMin: number; source: "ROAD" | "DRAWN" };
export type Planned = { routes: Plan[]; roads: boolean; message: string | null };
export type Found = { name: string; detail: string; lat: number; lng: number };

export type TripRouteStatus = "PROPOSED" | "APPROVED" | "REJECTED" | "WITHDRAWN";

export type TripRoute = {
  id: string; appointmentId: string; routeId: string | null; routeNo: string | null; name: string; path: LatLng[]; distanceKm: number;
  durationMin: number; source: "LIBRARY" | "ROAD" | "DRAWN"; status: TripRouteStatus; proposedBy: string; proposedName: string; proposedAt: string;
  proposerNote: string | null; decidedName: string | null; decidedAt: string | null; decisionNote: string | null;
};

export type RouteOptions = {
  appointmentId: string; apptNo: string; status: string; plant: Place | null; destination: Place | null; suggested: Route[]; others: Route[];
  current: TripRoute | null; history: TripRoute[]; required: boolean; editable: boolean;
};

export type WaitingRoute = {
  route: TripRoute; apptNo: string; purpose: Purpose; tripStatus: string; departAt: string; vehicleReg: string; driverName: string;
  goingTo: string | null; placeName: string | null; tripsPlanned: number;
};

export const ROUTE_STATUS: Record<TripRouteStatus, [string, Tone]> = {
  PROPOSED: ["Waiting for approval", "warn"], APPROVED: ["Approved", "good"], REJECTED: ["Sent back", "bad"], WITHDRAWN: ["Replaced", "neutral"],
};

/* ------------------------------------------------------------------ tracking */

export type Signal = "LIVE" | "SILENT" | "NONE";

export type LiveTrip = {
  appointmentId: string; apptNo: string; purpose: Purpose; status: string; tripsPlanned: number; tripsDone: number; departAt: string; returnBy: string;
  departedAt: string | null; vehicleReg: string; fleetNo: string; vehicleKind: string; driverName: string; driverPhone: string | null;
  goingTo: string | null; placeName: string | null; placeLat: number | null; placeLng: number | null; tripRef: string | null; dischargeNo: string | null;
  lat: number | null; lng: number | null; accuracyM: number | null; speedKmh: number | null; heading: number | null; lastSeenAt: string | null;
  signal: Signal; offRouteM: number | null; offRouteSince: string | null; drivenKm: number | null; routeId: string | null; routeName: string | null;
  routeStatus: TripRouteStatus | null; routePath: LatLng[]; routeKm: number | null; routeMin: number | null; doneKm: number | null;
  leftKm: number | null; etaMin: number | null; etaAt: string | null; homeward: boolean; loadStatus: string | null; deliveredAt: string | null;
  alerts: string[];
};

export type Fix = { lat: number; lng: number; at: string; speedKmh: number | null; offRouteM: number | null };

export type TripEvent = { id: string; kind: string; at: string; lat: number | null; lng: number | null; detail: string | null; actorName: string | null };

export type TripDetail = { trip: LiveTrip; trail: Fix[]; events: TripEvent[] };

export const TRIP_EVENT: Record<string, string> = {
  ROUTE_PROPOSED: "Route chosen", ROUTE_APPROVED: "Route approved", ROUTE_REJECTED: "Route sent back", ROUTE_WITHDRAWN: "Route replaced",
  TRACKING_STARTED: "Location shared", OFF_ROUTE: "Off the route", BACK_ON_ROUTE: "Back on the route", LOADED: "Loaded",
  DELIVERED: "Delivered", ERRAND_DONE: "Errand done", TRIP_OUT: "Left the plant", TRIP_IN: "Back over the weighbridge", FINISHED: "Finished",
  LEFT_WITHOUT_ROUTE: "Left without an approved route", FUEL: "Fuel", BREAKDOWN: "Incident", NOTE: "Note", TRUCK_CHANGED: "Truck changed",
};

export function eventTone(kind: string): Tone {
  if (["OFF_ROUTE", "LEFT_WITHOUT_ROUTE", "BREAKDOWN", "ROUTE_REJECTED"].includes(kind)) return "bad";
  if (["ROUTE_APPROVED", "DELIVERED", "BACK_ON_ROUTE", "FINISHED", "TRIP_IN"].includes(kind)) return "good";
  if (["ROUTE_PROPOSED", "FUEL"].includes(kind)) return "warn";
  return "neutral";
}

/** The phone's answer after sending positions; on the road, how far is left and when the truck should arrive. */
export type Accepted = {
  accepted: number; ignored: number; lastSeenAt: string | null; offRouteM: number | null; offRoute: boolean; offRouteLimitM: number; hasRoute: boolean;
  leftKm: number | null; etaMin: number | null; etaAt: string | null; homeward: boolean;
};

/* ------------------------------------------------------------------ several loads */

export type TripLoad = {
  id: string; tripNo: number; status: "OUT" | "LOADED" | "IN" | "ABANDONED"; departedAt: string | null; loadedAt: string | null; waybillNo: string | null;
  waybillTonnes: string | null; returnedAt: string | null; ticketNo: string | null; netTonnes: string | null; note: string | null;
};

export const LOAD_STATUS: Record<TripLoad["status"], [string, Tone]> = {
  OUT: ["On the road", "violet"], LOADED: ["Loaded, coming back", "accent"], IN: ["In", "good"], ABANDONED: ["Taken over", "neutral"],
};

/* ------------------------------------------------------------------ fuel */

export type FuelStatus = "PENDING" | "APPROVED" | "REJECTED" | "ISSUED" | "CANCELLED";

export type Fuel = {
  id: string; requestNo: string; vehicleId: string; vehicleReg: string; fleetNo: string; tankLitres: string | null; driverId: string | null;
  driverName: string | null; appointmentId: string | null; apptNo: string | null; fuelType: "DIESEL" | "PETROL"; litres: string; odometerKm: number;
  reason: string; station: string | null; status: FuelStatus; requestedBy: string; requestedName: string; requestedAt: string;
  approvedLitres: string | null; decidedName: string | null; decidedAt: string | null; decisionNote: string | null; issuedLitres: string | null;
  pricePerLitre: string | null; amount: string | null; receiptNo: string | null; issuedOdometerKm: number | null; issuedName: string | null;
  issuedAt: string | null; issueNote: string | null; cancelledAt: string | null; cancelReason: string | null; version: number;
  /** A photo of the odometer came with the request (always, from a driver's phone). */
  odometerPhoto: boolean;
};

export const FUEL_STATUS: Record<FuelStatus, [string, Tone]> = {
  PENDING: ["Waiting for approval", "warn"], APPROVED: ["Approved, at the pump", "accent"], REJECTED: ["Not approved", "bad"],
  ISSUED: ["Issued", "good"], CANCELLED: ["Withdrawn", "neutral"],
};

export type Fill = {
  id: string; requestNo: string; issuedAt: string; litres: string; amount: string | null; pricePerLitre: string | null; station: string | null;
  receiptNo: string | null; odometerKm: number | null; kmSince: number | null; kmPerLitre: string | null; driverName: string | null;
  issuedName: string | null; low: boolean;
};

export type FuelSummary = {
  pending: number; approved: number; litres: string; amount: string; last_litres: string; last_amount: string;
  byTruck: { id: string; reg_no: string; fleet_no: string; litres: string; amount: string; fills: number }[];
};

/* ------------------------------------------------------------------ drivers */

export type DriverStatus = "ACTIVE" | "ON_LEAVE" | "SUSPENDED" | "LEFT";

export const DRIVER_STATUS: Record<DriverStatus, [string, Tone]> = {
  ACTIVE: ["Driving", "good"], ON_LEAVE: ["On leave", "warn"], SUSPENDED: ["Suspended", "bad"], LEFT: ["Left", "neutral"],
};

export type DriverEventKind = "INCIDENT" | "WARNING" | "TRAINING" | "COMMENDATION" | "LICENCE" | "MEDICAL" | "STATUS" | "NOTE";

export const DRIVER_EVENT: Record<DriverEventKind, [string, Tone]> = {
  INCIDENT: ["Incident", "bad"], WARNING: ["Warning", "warn"], TRAINING: ["Training", "accent"], COMMENDATION: ["Commendation", "good"],
  LICENCE: ["Licence", "neutral"], MEDICAL: ["Medical", "neutral"], STATUS: ["Status", "violet"], NOTE: ["Note", "neutral"],
};

export type DriverEvent = {
  id: string; kind: DriverEventKind; happenedOn: string; title: string; detail: string | null; appointmentId: string | null; apptNo: string | null;
  recordedName: string; createdAt: string;
};

export type DriverProfile = {
  driver: Driver; events: DriverEvent[]; trips: Appointment[]; fuel: Fuel[];
  breakdowns: { id: string; breakdown_no: string; occurred_at: string; location: string; description: string; status: string; vehicle_reg: string; appt_no: string }[];
  stats: { trips: number; deliveries: number; loads: number; tracked_km: string; off_route: number; incidents: number };
};

export type DriverSignIn = { id: string; username: string; name: string; email: string | null; driver: string | null };

/** The driver's own day, from their phone. */
export type DriverHome = { driver: Driver; trips: Appointment[]; fuel: Fuel[]; now: string };

export type DriverTrip = { trip: Appointment; loads: TripLoad[]; events: TripEvent[]; route: RouteOptions };

export type DriverTruck = { id: string; reg_no: string; fleet_no: string; fuel_type: string; tank_litres: string | null; odometer_km: number | null };

/* ------------------------------------------------------------------ supply */

export type DischargeStatus = "OPEN" | "ON_HOLD" | "AWAITING_SIGN_OFF" | "FINISHED" | "CANCELLED";

/** A discharge in progress (trucks going), on hold (none going), waiting for the supervisor's sign-off, completed or cancelled. */
export const DISCHARGE_STATUS: Record<DischargeStatus, [string, Tone]> = {
  OPEN: ["In progress", "accent"], ON_HOLD: ["On hold", "warn"], AWAITING_SIGN_OFF: ["Waiting for sign-off", "warn"], FINISHED: ["Completed", "good"],
  CANCELLED: ["Cancelled", "neutral"],
};

export type Discharge = {
  id: string; dischargeNo: string; itemId: string; itemCode: string; itemName: string; supplierId: string; supplierName: string; source: string;
  reference: string | null; expectedTonnes: string; tolerancePct: string; startsOn: string; dueBy: string | null; status: DischargeStatus;
  note: string | null; createdName: string; createdAt: string; finishedBy: string | null; finishedName: string | null; finishedAt: string | null;
  finishNote: string | null; finalTonnes: string | null; finalLoads: number | null; varianceTonnes: string | null; variancePct: string | null;
  withinTolerance: boolean | null; signedName: string | null; signedAt: string | null; signNote: string | null; cancelledName: string | null;
  cancelledAt: string | null; cancelReason: string | null; version: number; receivedTonnes: string; loads: number; lastLoadAt: string | null;
  todayTonnes: string; todayLoads: number; trucks: number; bookings: number; remainingTonnes: string; progressPct: string;
  averageLoadTonnes: string | null; nowVarianceTonnes: string; nowVariancePct: string; nowWithin: boolean; comparison: string;
  vesselName: string | null; voyageNo: string | null; billOfLading: string | null; portBerth: string | null; vesselArrivedOn: string | null;
  holdReason: string | null; heldName: string | null; heldAt: string | null;
};

export type DischargeLoad = {
  ticketId: string; ticketNo: string; weighedAt: string; vehicleReg: string; companyTruck: boolean; driverName: string | null; itemId: string;
  material: string | null; supplierName: string | null; waybillNo: string | null; waybillKg: string | null; grossKg: string | null; tareKg: string | null;
  netKg: string | null; source: string; voidedAt: string | null; apptNo: string | null; how: "BOOKING" | "SUPPLIER" | "CORRECTION" | "MANUAL" | null;
  assignedName: string | null; assignedAt: string | null;
};

export const LOAD_HOW: Record<string, string> = {
  BOOKING: "Company truck booked for it", SUPPLIER: "Supplier and material", CORRECTION: "Corrects one of its loads", MANUAL: "Matched by hand",
};

export type DischargeDetail = {
  discharge: Discharge; loads: DischargeLoad[]; days: { day: string; loads: number; tonnes: string }[];
  bookings: { id: string; apptNo: string; status: string; vehicleReg: string; driverName: string; tripsPlanned: number; tripsDone: number;
    expectedTonnes: string | null; departAt: string; returnBy: string }[];
};

export type DischargeChoice = { id: string; dischargeNo: string; supplierId: string; supplierName: string; source: string; reference: string | null; startsOn: string };

export type Unmatched = { load: DischargeLoad; discharges: DischargeChoice[] };

export type SupplySummary = { open: number; onHold: number; awaitingSignOff: number; unmatched: number; loadsToday: number; tonnesToday: string };

/** An open discharge, as the truck booking offers it. */
export type OpenDischarge = {
  id: string; dischargeNo: string; supplierId: string; supplierName: string; itemCode: string; itemName: string; source: string;
  expectedTonnes: string; receivedTonnes: string; status: DischargeStatus;
};

/* ------------------------------------------------------------------ bulk bookings */

export type BulkStatus = "IN_PROGRESS" | "ON_HOLD" | "COMPLETED" | "CANCELLED";

export const BULK_STATUS: Record<BulkStatus, [string, Tone]> = {
  IN_PROGRESS: ["In progress", "accent"], ON_HOLD: ["On hold", "warn"], COMPLETED: ["Completed", "good"], CANCELLED: ["Cancelled", "neutral"],
};

/**
 * Several trucks booked at once for one bulk job: a vessel's discharge (raw material) or a large order (cement).
 * {@code tonnes}: the collective weight its own trucks brought over the weighbridge; {@code dischargeTonnes}: everything
 * received for its discharge, every truck's; {@code expectedTonnes}: the discharge's or the order's.
 */
export type BulkBooking = {
  id: string; bulkNo: string; purpose: Purpose; dischargeId: string | null; dischargeNo: string | null; dischargeStatus: DischargeStatus | null;
  vesselName: string | null; voyageNo: string | null; billOfLading: string | null; portBerth: string | null; vesselArrivedOn: string | null;
  source: string | null; orderId: string | null; orderNo: string | null; customerName: string | null; supplierId: string | null;
  supplierName: string | null; itemCode: string | null; itemName: string | null; trucks: number; loadsPerTruck: number; departAt: string;
  returnBy: string; note: string | null; createdName: string; createdAt: string; bookings: number; active: number; completed: number;
  cancelled: number; loadsPlanned: number; loadsDone: number; tonnes: string; weighings: number; lastWeighedAt: string | null;
  expectedTonnes: string | null; dischargeTonnes: string | null; status: BulkStatus;
};

export type Weighing = {
  id: string; ticketNo: string; operation: "RECEIPT" | "DISPATCH"; weighedAt: string; vehicleReg: string; driverName: string | null;
  material: string | null; tonnes: string; apptNo: string | null;
};

export type BulkDetail = { bulk: BulkBooking; bookings: Appointment[]; weighings: Weighing[] };

export const BULK_KIND: Record<Purpose, string> = { RAW_MATERIAL_PICKUP: "Raw material", FINISHED_PRODUCT_DELIVERY: "Finished product", RAW_MATERIAL_DUMPING: "Dumping", OTHER: "Other" };

/** What a bulk booking's trucks are on: the vessel (or wherever its discharge comes from), or the order and its customer. */
export function bulkJob(b: BulkBooking): string {
  return b.purpose === "RAW_MATERIAL_PICKUP" ? b.vesselName ?? b.source ?? b.dischargeNo ?? "" : `${b.orderNo ?? ""} · ${b.customerName ?? ""}`;
}

/* ------------------------------------------------------------------ formats */

const one = new Intl.NumberFormat("en-GH", { maximumFractionDigits: 1 });

export function km(v: number | null | undefined): string {
  return v === null || v === undefined ? "—" : `${one.format(v)} km`;
}

/** Minutes as "1 h 25 min" or "40 min". */
export function minutes(v: number | null | undefined): string {
  if (v === null || v === undefined) return "—";
  const h = Math.floor(v / 60);
  const m = Math.round(v % 60);
  return h ? `${h} h${m ? ` ${m} min` : ""}` : `${m} min`;
}

/** When a truck leaving at {@code leaveAt} (or now, if that has passed) arrives after {@code mins} minutes on the road. */
export function arrival(leaveAt: string | null | undefined, mins: number | null | undefined, now = Date.now()): string | null {
  if (mins === null || mins === undefined) return null;
  const from = Math.max(now, leaveAt ? new Date(leaveAt).getTime() : now);
  return new Date(from + mins * 60_000).toISOString();
}

/** A time of day ("14:35"), with the date when it isn't today. */
export function clock(iso: string | null | undefined, now = Date.now()): string {
  if (!iso) return "—";
  const day = (v: number | string) => new Date(v).toLocaleDateString("en-GB", { timeZone: "Africa/Accra" });
  return day(iso) === day(now) ? time(iso) : dateTime(iso);
}

/** How long ago, for "last seen": "just now", "4 min ago", "2 h ago". */
export function ago(iso: string | null | undefined, now = Date.now()): string {
  if (!iso) return "never";
  const s = Math.max(0, Math.round((now - new Date(iso).getTime()) / 1000));
  if (s < 45) return "just now";
  const m = Math.round(s / 60);
  if (m < 60) return `${m} min ago`;
  const h = Math.round(m / 60);
  return h < 48 ? `${h} h ago` : `${Math.round(h / 24)} days ago`;
}

/** Great-circle distance in metres. */
export function metres(a: LatLng, b: LatLng): number {
  const r = 6_371_008.8;
  const p1 = (a[0] * Math.PI) / 180;
  const p2 = (b[0] * Math.PI) / 180;
  const dp = p2 - p1;
  const dl = ((b[1] - a[1]) * Math.PI) / 180;
  const h = Math.sin(dp / 2) ** 2 + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) ** 2;
  return 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Kilometres along a line. */
export function lengthKm(path: LatLng[]): number {
  let m = 0;
  for (let i = 1; i < path.length; i++) m += metres(path[i - 1], path[i]);
  return m / 1000;
}

/** The points that keep Google Maps on a trip's route, chosen by the API where the route leaves the fastest road. */
export type GoogleWay = { tripRouteId: string; back: boolean; points: LatLng[]; fitted: boolean };

/**
 * A trip's route opened in Google Maps: a plain link, with no key and no charge. A link can't carry a whole route, only a
 * few points to pass on the way (three when it opens in a phone's browser), and Google takes its own fastest road between
 * them. So {@code points} are the ones the API chose where the route leaves the fastest road (see {@link GoogleWay});
 * until they come, points spread evenly along the route stand in.
 * - {@code navigate}: from wherever the phone is, straight into turn-by-turn navigation (the driver). Otherwise directions
 *   from {@code from}, or from the start of the route (the office).
 * - {@code from}: where the truck is now; only the points still ahead of it count.
 * - {@code back}: the way back to the plant, the route the other way round.
 */
export function googleMapsUrl(path: LatLng[], opts: {
  navigate?: boolean; from?: LatLng | null; back?: boolean; points?: LatLng[] | null; stops?: number;
} = {}): string | null {
  if (path.length < 2) return null;
  const line = opts.back ? [...path].reverse() : path;
  const nearest = (p: LatLng) => {
    let at = 0;
    let best = Infinity;
    line.forEach((q, i) => { const d = metres(p, q); if (d < best) { best = d; at = i; } });
    return at;
  };
  const start = opts.from ? Math.min(nearest(opts.from), line.length - 2) : 0;
  let via: LatLng[] = [];
  if (opts.points) {
    via = opts.points.filter((p) => nearest(p) > start && (!opts.from || metres(opts.from, p) > 300)).slice(0, 9);
  } else {
    // Spread along what is left of the way; only worth it on a longer way.
    const rest = line.slice(start);
    const along = [0];
    for (let i = 1; i < rest.length; i++) along.push(along[i - 1] + metres(rest[i - 1], rest[i]));
    const total = along[along.length - 1];
    const stops = Math.max(0, Math.min(9, opts.stops ?? 3));
    if (total > 3000) {
      for (let k = 1; k <= stops; k++) {
        const i = along.findIndex((m) => m >= (total * k) / (stops + 1));
        if (i > 0 && i < rest.length - 1) via.push(rest[i]);
      }
    }
  }
  const at = (p: LatLng) => `${p[0].toFixed(6)},${p[1].toFixed(6)}`;
  const q = new URLSearchParams({ api: "1" });
  if (!opts.navigate) q.set("origin", at(opts.from ?? line[0]));
  q.set("destination", at(line[line.length - 1]));
  if (via.length) q.set("waypoints", via.map(at).join("|"));
  q.set("travelmode", "driving");
  if (opts.navigate) q.set("dir_action", "navigate");
  return `https://www.google.com/maps/dir/?${q.toString()}`;
}

/**
 * A photo from the phone's camera made small enough to send (longest side 1600 px, JPEG): the cement's paperwork stays
 * readable and the upload stays well under the limit.
 */
export async function shrinkPhoto(file: File, longest = 1600, quality = 0.8): Promise<string> {
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise<HTMLImageElement>((resolve, reject) => {
      const i = new Image();
      i.onload = () => resolve(i);
      i.onerror = () => reject(new Error("That file isn't a picture."));
      i.src = url;
    });
    const scale = Math.min(1, longest / Math.max(img.naturalWidth, img.naturalHeight));
    const canvas = document.createElement("canvas");
    canvas.width = Math.round(img.naturalWidth * scale);
    canvas.height = Math.round(img.naturalHeight * scale);
    canvas.getContext("2d")!.drawImage(img, 0, 0, canvas.width, canvas.height);
    return canvas.toDataURL("image/jpeg", quality);
  } finally {
    URL.revokeObjectURL(url);
  }
}
