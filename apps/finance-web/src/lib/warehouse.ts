import type { Tone } from "@pms/ui";
import type { LoadingSlip } from "@/lib/operations";

/* ------------------------------------------------------------------ loading, as the warehouse sees it */

/** Where a truck's cement goes: the order, the distributor and its contacts, pickup or delivery, and the site. */
export type Distribution = {
  orderId: string; orderNo: string; orderStatus: string; collection: "PICKUP" | "DELIVERY"; channel: string; requestedDate: string | null;
  scheduledDate: string | null; pickupDeadline: string | null; orderTonnes: string; orderTrucks: number; orderNotes: string | null;
  customerCode: string | null; customerName: string; segment: string | null; phone: string | null; email: string | null; region: string | null;
  address: string | null; siteName: string | null; siteAddress: string | null; digitalAddress: string | null; zone: string | null;
  sitePhone: string | null;
};

export type SlipWeighing = {
  ticketNo: string; outcome: string | null; outcomeNote: string | null; tareKg: string | null; grossKg: string | null; netKg: string | null;
  tareAt: string | null; grossAt: string | null;
};

/** A cement truck on its loading slip; {@code slipPrinted}: the driver's copy has been printed (the one its QR code checks). */
export type CementLoad = {
  slip: LoadingSlip; distribution: Distribution | null; weighing: SlipWeighing | null; appointmentId: string | null; apptNo: string | null;
  slipPrinted: boolean;
};

/** A product the day's trucks take, against the finished goods store; {@code isShort} when the store holds less than is still to load. */
export type ProductLoad = {
  sku: string; product: string; uom: "BAG" | "TONNE"; toLoad: string; toLoadTonnes: string; loaded: string; loadedTonnes: string;
  inStore: string | null; isShort: boolean;
};

export type RawLoadStatus = "GOING_TO_LOAD" | "ON_THE_WAY" | "AT_THE_PLANT" | "RECEIVED";

/** A truck loaded for the raw materials store; its loading slip is the supplier's waybill. */
export type RawLoad = {
  kind: "COMPANY_TRUCK" | "SUPPLIER_TRUCK"; status: RawLoadStatus; appointmentId: string | null; apptNo: string | null; tripNo: number;
  tripsPlanned: number; bulkId: string | null; bulkNo: string | null; passNo: string | null; vehicleReg: string; driverName: string | null;
  driverPhone: string | null; supplierName: string | null; material: string | null; dischargeId: string | null; dischargeNo: string | null;
  vesselName: string | null; billOfLading: string | null; loadingPlace: string | null; departedAt: string | null; loadedAt: string | null;
  waybillNo: string | null; waybillTonnes: string | null; arrivedAt: string | null; ticketNo: string | null; grossTonnes: string | null;
  tareTonnes: string | null; receivedTonnes: string | null; weighedAt: string | null; leftAt: string | null; note: string | null;
};

/** The day's loading: each list is null when it isn't the officer's store. */
export type WarehouseLoadingBoard = {
  date: string; weighbridgeDispatch: boolean; cement: CementLoad[] | null; products: ProductLoad[] | null; raw: RawLoad[] | null;
};

export const RAW_LOAD_STATUS: Record<RawLoadStatus, [string, Tone]> = {
  GOING_TO_LOAD: ["Going for a load", "neutral"], ON_THE_WAY: ["Loaded, on the way", "accent"], AT_THE_PLANT: ["At the plant", "warn"],
  RECEIVED: ["Received", "good"],
};

export const COLLECTION: Record<Distribution["collection"], string> = { PICKUP: "Collected at the plant", DELIVERY: "Delivered to site" };

/** The site as one line: name, address, GhanaPost address and zone, whichever are known. */
export function siteLine(d: Distribution | null): string | null {
  if (!d) return null;
  const parts = [d.siteName, d.siteAddress, d.digitalAddress, d.zone ? `zone ${d.zone}` : null].filter(Boolean);
  return parts.length ? parts.join(" · ") : null;
}
