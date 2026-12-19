// Procurement types, plain status words with their tones, and small helpers shared by the purchasing screens.
import type { Tone } from "@pms/ui";

export const PROC = "/api/v1/procurement";

export const MOST_FILES = 10;

type Label = [string, Tone];

export type RequisitionStatus = "SUBMITTED" | "RETURNED" | "APPROVED" | "ORDERED" | "DONE" | "REJECTED" | "CANCELLED";
export type OrderStatus = "AWAITING_APPROVAL" | "APPROVED" | "ISSUED" | "PART_RECEIVED" | "RECEIVED" | "CLOSED" | "REJECTED" | "CANCELLED";
export type QuoteRequestStatus = "OPEN" | "AWARDED" | "CANCELLED";
export type QuoteStatus = "REQUESTED" | "RECEIVED" | "DECLINED";
export type SourceType = "STOCK_PLAN" | "REORDER" | "BREAKDOWN" | "OTHER";
export type ReceiveMethod = "WEIGHBRIDGE" | "STORE" | "SERVICE";

export type FileView = {
  id: string; subjectType: string; subjectId: string; kind: string | null; fileName: string; contentType: string; sizeBytes: number;
  expiresOn: string | null; expiring: boolean; uploadedName: string | null; uploadedAt: string;
};

export type OrderRef = { id: string; poNo: string; status: OrderStatus; statusWords: string };

export type RequisitionLine = {
  id: string; lineNo: number; description: string; quantity: number; unit: string; estUnitPrice: number; estimatedAmount: number; itemId: string | null; itemCode: string | null;
};

export type Budget = {
  department: string; departmentName: string; year: number; budget: number; committed: number; thisRequest: number; remaining: number; overBudget: boolean;
};

export type Requisition = {
  id: string; reqNo: string; department: string; departmentName: string; category: string; categoryName: string; title: string; reason: string; neededBy: string;
  urgency: "NORMAL" | "URGENT"; sourceType: SourceType | null; sourceRef: string | null; estimatedTotal: number; status: RequisitionStatus; requesterId: string;
  requesterName: string; createdAt: string; decidedName: string | null; decidedAt: string | null; decisionNote: string | null; cancelReason: string | null; mine: boolean;
  lines: RequisitionLine[] | null; budget: Budget | null; quoteRequestId: string | null; orders: OrderRef[] | null;
};

export type RequisitionInput = {
  title: string; department: string; category: string; reason: string; neededBy: string; urgency: string; sourceType: string; sourceRef?: string;
  lines: { description: string; quantity: number; unit: string; estUnitPrice: number; itemId?: string }[];
};

export type SupplierScore = { receipts: number; enough: boolean; onTimePct: number | null; qualityPct: number | null; pricePct: number | null; score: number | null; band: "GOOD" | "FAIR" | "POOR" | null };

export type Quote = {
  id: string; supplierId: string; supplierName: string; status: QuoteStatus; currency: string | null; total: number | null;
  totalGhs: number | null; lowest: boolean; deliveryDays: number | null; paymentTerms: string | null; validUntil: string | null; note: string | null;
  prices: { requisitionLineId: string; unitPrice: number }[] | null; score: SupplierScore | null;
};

export type QuoteRequest = {
  id: string; rfqNo: string; requisitionId: string; reqNo: string; title: string; status: QuoteRequestStatus; closesOn: string; note: string | null;
  createdAt: string; createdName: string | null; awardedSupplierId: string | null; awardReason: string | null; quotesIn: number;
  reasonNeededToAward: boolean; quotes: Quote[] | null; lines: RequisitionLine[] | null;
};

export type OrderLine = {
  id: string; lineNo: number; requisitionLineId: string | null; description: string; quantity: number; unit: string; unitPrice: number; net: number; itemId: string | null;
  itemCode: string | null; receiveMethod: ReceiveMethod; received: number; rejected: number; accepted: number; remaining: number;
};

export type ReceiptLine = {
  id: string; orderLineId: string; description: string; received: number; rejected: number; accepted: number; rejectReason: string | null; labRejected: boolean;
  invoiceId: string | null;
};

export type Receipt = {
  id: string; grnNo: string; kind: ReceiveMethod; ticketNo: string | null; deliveryNote: string | null; receivedOn: string; note: string | null; voided: boolean;
  voidReason: string | null; createdName: string | null; createdAt: string; lines: ReceiptLine[];
};

export type Invoice = {
  id: string; orderId: string; poNo: string; supplierName: string; invoiceNo: string; invoiceDate: string; printedTotal: number; netTotal: number; vatTotal: number;
  currency: string; billId: string | null; billNo: string | null; billStatus: string | null; billStatusWords: string | null; billTotal: number | null; billPaid: number | null;
  billDueDate: string | null; matchNote: string | null; createdName: string | null; createdAt: string;
};

export type Order = {
  id: string; poNo: string; requisitionId: string; reqNo: string; title: string; department: string; category: string; requesterId: string; supplierId: string;
  supplierName: string; status: OrderStatus; late: boolean; currency: string; fxRate: number; subtotal: number; vatRate: number; vatAmount: number; total: number;
  totalGhs: number; estimateGhs: number; deliverySite: string; deliverBy: string; incoterm: string | null; paymentTermsDays: number; advancePct: number;
  terms: string | null; directReason: string | null; awardReason: string | null; createdName: string | null; createdAt: string; decidedName: string | null;
  decidedAt: string | null; decisionNote: string | null; issuedAt: string | null; cancelReason: string | null; closeReason: string | null;
  pdfReady: boolean; lines: OrderLine[] | null; receipts: Receipt[] | null; invoices: Invoice[] | null;
};

export type Ticket = { ticketId: string; ticketNo: string; supplierId: string; supplierName: string; material: string; tonnes: number; receivedOn: string };

export type ReceivingView = { stores: Order[]; services: Order[]; weighbridge: Order[]; tickets: Ticket[] };

export type ToInvoiceLine = { receiptLineId: string; orderLineId: string; grnNo: string; receivedOn: string; ticketNo: string | null; description: string; accepted: number; unitPrice: number };
export type ToInvoice = { orderId: string; poNo: string; supplierId: string; supplierName: string; currency: string; vatRate: number; lines: ToInvoiceLine[] };
export type InvoiceList = { toRecord: ToInvoice[]; recorded: Invoice[] };

export type Supplier = {
  id: string; code: string; name: string; category: string; tin: string | null; phone: string | null; email: string | null; address: string | null; status: string;
  vatRegistered: boolean; termsDays: number; contactPerson: string | null; notes: string | null; openOrders: number; expiringDocuments: number; score: SupplierScore | null;
  documents: FileView[] | null; recentOrders: OrderRef[] | null;
};

export type SupplierInput = { name: string; category: string; tin?: string; phone?: string; email?: string; address?: string };

export type Summary = {
  toApprove: number; toBuy: number; quotesOpen: number; toIssue: number; late: number; toReceive: number; toConfirm: number; toInvoice: number; mineReturned: number;
};

export type StockOption = { id: string; code: string; name: string; uom: string; kind: "RAW_MATERIAL" | "PACKAGING" | "SPARE" };

export const ITEM_CATEGORY: Record<string, StockOption["kind"]> = { RAW_MATERIALS: "RAW_MATERIAL", PACKAGING: "PACKAGING", SPARES: "SPARE" };

export type Named = { code: string; name: string };
export type Options = {
  departments: Named[]; categories: (Named & { supplierCategory: string; receive: ReceiveMethod[] })[]; units: string[]; currencies: string[]; incoterms: string[];
  urgencies: string[]; sourceTypes: string[]; supplierCategories: string[]; documentKinds: string[]; defaultSite: string; vatRatePct: number;
  smallPurchaseLimit: number; quotesRequired: number; items: StockOption[];
};

export type Settings = {
  smallPurchaseLimit: number; quotesRequired: number; poTolerancePct: number; priceTolerancePct: number; vatRatePct: number; year: number;
  budgets: { department: string; departmentName: string; year: number; amount: number; committed: number }[];
  accounts: { category: string; categoryName: string; supplierCategory: string; accountCode: string | null; accountName: string | null }[];
};

export type Overview = {
  tiles: Summary; year: number; spentThisYear: number;
  toOrder: { id: string; code: string; name: string; kind: string; uom: string; onHand: number; reorderLevel: number }[];
  spentThisMonth: { month: string; totalGhs: number; orders: number; byDepartment: { key: string; totalGhs: number; orders: number }[] };
  late: { id: string; po_no: string; supplier_name: string; deliver_by: string; total_ghs: number }[];
  toBuy: { id: string; req_no: string; title: string; department: string; urgency: string; needed_by: string; estimated_total: number }[];
  budgets: { department: string; departmentName: string; budget: number; committed: number; usedPct: number }[];
};

export const DEPARTMENT: Record<string, string> = {
  PRODUCTION: "Production", MAINTENANCE: "Maintenance", QUALITY: "Laboratory and quality", WAREHOUSE: "Stores and warehouse", WEIGHBRIDGE: "Weighbridge and gate",
  FLEET: "Fleet and transport", HSE: "Health and safety", SALES: "Sales and dispatch", FINANCE: "Finance", ADMIN: "Admin and HR", CORPORATE: "Corporate affairs",
  MANAGEMENT: "Management",
};

export const CATEGORY: Record<string, string> = {
  RAW_MATERIALS: "Raw materials and additives", PACKAGING: "Packaging", FUEL: "Fuel and lubricants", SPARES: "Spare and wear parts",
  CONSUMABLES: "PPE, tools and consumables", SERVICES: "Services and contractors", LOGISTICS: "Freight and logistics", CAPEX: "Equipment and projects",
};

export const SUPPLIER_CATEGORY: Record<string, string> = {
  RAW_MATERIAL: "Raw materials", ENERGY: "Fuel and energy", PACKAGING: "Packaging", SERVICES: "Services", LOGISTICS: "Logistics", SPARES: "Spare parts", OTHER: "Other",
};

export const REQUISITION_STATUS: Record<RequisitionStatus, Label> = {
  SUBMITTED: ["Waiting for the GM", "warn"], RETURNED: ["Returned for changes", "bad"], APPROVED: ["Approved: to buy", "accent"], ORDERED: ["Ordered", "accent"],
  DONE: ["Delivered", "good"], REJECTED: ["Rejected", "bad"], CANCELLED: ["Cancelled", "neutral"],
};

export const ORDER_STATUS: Record<OrderStatus, Label> = {
  AWAITING_APPROVAL: ["Waiting for the GM", "warn"], APPROVED: ["Approved: to issue", "accent"], ISSUED: ["Issued", "accent"],
  PART_RECEIVED: ["Part delivered", "warn"], RECEIVED: ["Delivered", "good"], CLOSED: ["Closed", "neutral"], REJECTED: ["Rejected", "bad"], CANCELLED: ["Cancelled", "neutral"],
};

export const QUOTE_REQUEST_STATUS: Record<QuoteRequestStatus, Label> = {
  OPEN: ["Waiting for quotes", "warn"], AWARDED: ["Awarded", "good"], CANCELLED: ["Cancelled", "neutral"],
};

export const QUOTE_STATUS: Record<QuoteStatus, Label> = { REQUESTED: ["Asked", "neutral"], RECEIVED: ["Quote in", "good"], DECLINED: ["Declined", "neutral"] };

export const BILL_STATUS: Record<string, Label> = {
  DRAFT: ["Draft", "neutral"], PENDING_APPROVAL: ["Pending approval", "warn"], POSTED: ["Posted", "accent"], PART_PAID: ["Part paid", "warn"], PAID: ["Paid", "good"],
  REJECTED: ["Rejected", "bad"], VOID: ["Void", "bad"],
};

export const SCORE_BAND: Record<string, Label> = { GOOD: ["Good", "good"], FAIR: ["Fair", "warn"], POOR: ["Poor", "bad"] };

export const URGENCY: Record<string, Label> = { NORMAL: ["Normal", "neutral"], URGENT: ["Urgent", "bad"] };

export const SOURCE_TYPE: Record<SourceType, string> = { STOCK_PLAN: "Stock planning", REORDER: "Store reorder level", BREAKDOWN: "Breakdown", OTHER: "Other" };

export const RECEIVE_METHOD: Record<ReceiveMethod, string> = { WEIGHBRIDGE: "Weighbridge", STORE: "Store count", SERVICE: "Confirmed by the requester" };

export const DOCUMENT_KIND: Record<string, string> = {
  REGISTRATION: "Registration", TIN: "Tax certificate (TIN)", VAT: "VAT certificate", CONTRACT: "Contract", INSURANCE: "Insurance", OTHER: "Other",
};

export const UNIT: Record<string, string> = {
  TONNE: "tonnes", BAG: "bags", PIECE: "pieces", SET: "sets", LITRE: "litres", KG: "kg", METRE: "metres", BOX: "boxes", DRUM: "drums", LOT: "lots", JOB: "jobs",
};

export const NOTE_MAX = 500;
export const NOTE_MIN = 3;

export function label<T extends string>(map: Record<T, Label>, key: string | null | undefined): Label {
  return (key ? map[key as T] : undefined) ?? [key ?? "—", "neutral"];
}

export function words(map: Record<string, string>, key: string | null | undefined): string {
  return (key ? map[key] : undefined) ?? key ?? "—";
}

export function amountIn(v: number | null | undefined, currency: string | null | undefined, format: (n: number, o: { symbol: boolean }) => string): string {
  if (v === null || v === undefined) return "—";
  return !currency || currency === "GHS" ? format(v, { symbol: true }) : `${currency} ${format(v, { symbol: false })}`;
}

export function lineTotal(quantity: number, price: number): number {
  return Math.round(quantity * price * 100) / 100;
}

export function requisitionTotal(lines: { quantity: string; price: string }[]): number {
  return Math.round(lines.reduce((sum, l) => sum + (Number(l.quantity) || 0) * (Number(l.price) || 0), 0) * 100) / 100;
}

export function openOrder(status: string): boolean {
  return ["AWAITING_APPROVAL", "APPROVED", "ISSUED", "PART_RECEIVED"].includes(status);
}

export function liveOrders(orders: OrderRef[] | null | undefined): OrderRef[] {
  return (orders ?? []).filter((o) => o.status !== "REJECTED" && o.status !== "CANCELLED");
}

export function decimalBad(v: string, places: number, max = 1_000_000_000): boolean {
  if (!/^(\d+\.?\d*|\.\d+)$/.test(v)) return true;
  const n = Number(v);
  return !(n > 0 && n <= max) || (v.split(".")[1] ?? "").replace(/0+$/, "").length > places;
}

export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000);
}

export function expiryWords(expiresOn: string | null, today: string): [string, Tone] | null {
  if (!expiresOn) return null;
  const left = daysBetween(today, expiresOn);
  if (left < 0) return ["Expired", "bad"];
  return left <= 30 ? [left === 0 ? "Expires today" : `Expires in ${left} day${left === 1 ? "" : "s"}`, "warn"] : null;
}

export function awardNeedsReason(request: Pick<QuoteRequest, "reasonNeededToAward">, quote: Pick<Quote, "lowest">): boolean {
  return request.reasonNeededToAward || !quote.lowest;
}

export function awardReasonWhy(request: Pick<QuoteRequest, "reasonNeededToAward">, quote: Pick<Quote, "lowest">): string | null {
  if (!quote.lowest && request.reasonNeededToAward) return "This is not the lowest quote, and fewer quotes came in than are required.";
  if (!quote.lowest) return "This is not the lowest quote.";
  return request.reasonNeededToAward ? "Fewer quotes came in than are required." : null;
}

export type ReceiptDraft = { orderLineId: string; received: string; rejected: string; reason: string; remaining: number; description: string };

export function receiptProblem(lines: ReceiptDraft[], service: boolean): string | undefined {
  if (!lines.some((l) => Number(l.received) > 0)) return service ? "Enter the quantity done on at least one line." : "Enter a quantity received on at least one line.";
  for (const l of lines) {
    const received = Number(l.received) || 0;
    const rejected = Number(l.rejected) || 0;
    if (l.received && (!/^(\d+\.?\d*|\.\d+)$/.test(l.received) || (l.received.split(".")[1] ?? "").length > 3)) return `"${l.description}": the quantity has up to 3 decimals.`;
    if (rejected > received) return `"${l.description}": rejected is more than received.`;
    if (received - rejected > l.remaining + 1e-9) return `"${l.description}": more than the ${l.remaining} still expected.`;
    if (rejected > 0 && !l.reason.trim()) return `"${l.description}": say why some were rejected.`;
  }
  return undefined;
}

export type MatchLine = { orderLineId: string; description: string; accepted: number; poPrice: number };

export type Match = { net: number; vat: number; total: number; problems: string[] };

export function matchInvoice(lines: MatchLine[], prices: Record<string, string>, vatRate: number, printed: number, tolerancePct: number): Match {
  let net = 0;
  const problems: string[] = [];
  const seen = new Set<string>();
  for (const l of lines) {
    const price = prices[l.orderLineId] === undefined || prices[l.orderLineId] === "" ? l.poPrice : Number(prices[l.orderLineId]);
    net += l.accepted * price;
    if (!seen.has(l.orderLineId)) {
      seen.add(l.orderLineId);
      if (!(price > 0)) problems.push(`Enter the invoice price of "${l.description}".`);
      else if (price > l.poPrice * (1 + tolerancePct / 100) + 1e-9) problems.push(`The price of "${l.description}" is ${price.toFixed(2)} but the order says ${l.poPrice.toFixed(2)}.`);
    }
  }
  const vat = Math.round(net * vatRate) / 100;
  const total = Math.round((net + vat) * 100) / 100;
  if (printed > 0 && Math.abs(total - printed) > total * (tolerancePct / 100) + 0.005) problems.push(`The printed total ${printed.toFixed(2)} differs from ${total.toFixed(2)} (net plus VAT).`);
  return { net: Math.round(net * 100) / 100, vat, total, problems };
}
