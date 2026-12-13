import type { Num } from "./stock";
export const BILLING = "/api/v1/portal/retailer-billing";
export type Terms = "PREPAID" | "DEPOSIT" | "COLLECTION" | "CREDIT";
export const TERMS: Record<Terms, { label: string; description: string }> = {
  PREPAID: { label: "Pay before collection", description: "Full confirmed payment before the bags leave the store." },
  DEPOSIT: { label: "Deposit first", description: "Pay the deposit to secure your order; clear the rest before handover." },
  COLLECTION: { label: "Pay on collection", description: "The distributor records your payment when you collect." },
  CREDIT: { label: "Approved credit", description: "Collect within your credit limit and pay by the invoice due date." },
};
export type Seller = { name: string; code: string; address: string | null; phone: string | null; email: string | null;
  bank_name: string | null; bank_account: string | null; bank_holder: string | null; momo_network: string | null; momo_number: string | null; momo_holder: string | null; payment_note: string | null };
export type Buyer = { name: string; email: string; account_no: string; active: boolean; created_at: string };
export type TradeAccount = { id: string; retailer_id: string; account_no: string; name: string; email: string; active: boolean; deleted_at: string | null;
  terms: Terms | null; credit_limit: Num; outstanding: Num; advance: Num };
export type RetailerInvoice = { id: string; account_id: string; retailer_id: string; account_no: string; order_id: string; order_no: string; retailer_name: string;
  invoice_no: string; invoice_date: string; due_date: string; total: Num; paid: Num; credited: Num; balance: Num; status: "ISSUED" | "VOID";
  payment_status: "UNPAID" | "PART_PAID" | "PAID" | "VOID"; terms: Terms; deposit_percent: Num; overdue: boolean };
export type RetailerPayment = { id: string; account_id: string; invoice_id: string | null; payment_no: string; receipt_no: string | null; amount: Num;
  method: "BANK" | "MOMO" | "CASH"; reference: string | null; paid_on: string; note: string | null; status: "REPORTED" | "CONFIRMED" | "REJECTED" | "REVERSED";
  reported_name: string; confirmed_name: string | null; confirmed_at: string | null; decision_note: string | null; created_at: string; account_no: string; retailer_name: string; files: number };
export type BillingRequest = { id: string; account_id: string; kind: "CREDIT_NOTE" | "REFUND" | "REVERSAL"; invoice_id: string | null; payment_id: string | null; amount: Num;
  reason: string; status: "PENDING" | "APPROVED" | "REJECTED" | "SETTLED"; requested_by: string; requested_name: string; decided_name: string | null; decision_note: string | null;
  document_no: string | null; created_at: string; account_no: string; retailer_name: string; settled_at: string | null; settlement_method: string | null; settlement_reference: string | null };
export type BillingSettings = { trading_name?: string; address?: string; phone?: string; email?: string; bank_name?: string; bank_account?: string; bank_holder?: string;
  momo_network?: string; momo_number?: string; momo_holder?: string; payment_note?: string; default_terms: Terms; deposit_percent: Num; credit_days: number };
export type BillingOverview = { owner: boolean; me: string; seller: Seller; buyer: Buyer | null; account: TradeAccount | null; accounts: TradeAccount[];
  invoices: RetailerInvoice[]; payments: RetailerPayment[]; requests: BillingRequest[]; settings: BillingSettings;
  totals: { outstanding: Num; advance: Num; pending: number; overdue: Num } };
export type InvoiceDetail = { owner: boolean; invoice: RetailerInvoice; seller: Seller; buyer: Buyer; instructions: Seller;
  lines: { description: string; quantity: Num; uom: string; unit_price: Num; amount: Num }[]; payments: RetailerPayment[] };
export type StatementLine = { at: string; reference: string; kind: string; debit: Num; credit: Num; balance: Num; status: string };
export const PAYMENT_STATUS = { REPORTED: { label: "Awaiting verification", tone: "warn" }, CONFIRMED: { label: "Confirmed", tone: "good" }, REJECTED: { label: "Not confirmed", tone: "bad" }, REVERSED: { label: "Reversed", tone: "neutral" } } as const;
export const INVOICE_STATUS = { UNPAID: { label: "Unpaid", tone: "warn" }, PART_PAID: { label: "Part paid", tone: "accent" }, PAID: { label: "Paid", tone: "good" }, VOID: { label: "Void", tone: "neutral" } } as const;
