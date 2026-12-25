export const DELIVERY_API = "/api/v1/procurement/delivery-appointments";
export type SupplierDelivery = {
  id: string; appointmentNo: string; orderId: string; poNo: string; orderLineId: string; supplierId: string; supplierName: string;
  itemId: string | null; itemCode: string | null; description: string; receiveMethod: string; unit: string;
  expectedQuantity: string; vehicleReg: string; driverName: string; driverPhone: string;
  arrivalFrom: string; arrivalTo: string; status: string; exceptionApproved: boolean; exceptionReason: string | null;
  exceptionApprovedByName?: string | null; exceptionApprovedAt?: string | null; cancellationReason?: string | null; refusalReason?: string | null; refusedAt?: string | null; currency: string; gatePassId: string | null; ticketId: string | null; receivedQuantity: string | null;
  gateCountedQuantity?: string | null; gateCountedAt?: string | null; gateCountedName?: string | null;
};
export const DELIVERY_STATUS: Record<string, string> = {
  SCHEDULED: "Scheduled", AWAITING_EXCEPTION: "Exception approval", ARRIVED: "On site", RECEIVED: "Receipt recorded",
  COMPLETED: "Visit completed", CANCELLED: "Cancelled", VOIDED: "Receipt voided", REFUSED: "Load refused",
};
/** Goods that aren't raw material are counted at the gate before the truck comes in: what was typed, against what was booked. */
export type GateCount = { needed: boolean; ok: boolean; value: number | null; short: number; over: boolean };
export function gateCount(a: Pick<SupplierDelivery, "receiveMethod" | "expectedQuantity">, typed: string): GateCount {
  if (a.receiveMethod !== "STORE") return { needed: false, ok: true, value: null, short: 0, over: false };
  const t = typed.trim().replace(/,/g, "");
  const n = /^\d+(\.\d{1,3})?$/.test(t) ? Number(t) : NaN;
  const booked = Number(a.expectedQuantity);
  if (!Number.isFinite(n) || n <= 0) return { needed: true, ok: false, value: null, short: 0, over: false };
  if (n > booked) return { needed: true, ok: false, value: n, short: 0, over: true };
  return { needed: true, ok: true, value: n, short: Math.round((booked - n) * 1000) / 1000, over: false };
}

export function arrivalAllowed(a: SupplierDelivery, now = Date.now()): boolean {
  return a.status === "SCHEDULED" && (a.exceptionApproved || (now >= Date.parse(a.arrivalFrom) - 30 * 60_000 && now <= Date.parse(a.arrivalTo) + 30 * 60_000));
}
