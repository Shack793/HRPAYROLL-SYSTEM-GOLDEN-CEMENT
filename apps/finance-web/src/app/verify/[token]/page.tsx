import { CircleCheck, CircleX, ShieldCheck } from "lucide-react";
import { Wordmark } from "@/components/brand";
import type { Metadata } from "next";
import { headers } from "next/headers";
import { clientIp } from "@/server/client-ip";
import { env } from "@/server/env";

export const metadata: Metadata = { title: "Check a document" };
export const dynamic = "force-dynamic";

type Verified = { valid: boolean; docType: string; docNo: string; docDate: string; partyName: string; amount: string | null; currency: string; status: string; issuedBy: string; sha256: string };

const TYPE: Record<string, string> = { LOADING_SLIP: "Loading slip", WAYBILL: "Weighbridge waybill", WEIGHBRIDGE_TICKET: "Weighbridge ticket", SALES_ORDER: "Sales order", RETAILER_INVOICE: "Retailer sales invoice", RETAILER_RECEIPT: "Distributor payment receipt", RETAILER_CARD: "Official retailer trade card", RETAILER_CREDIT_NOTE: "Retailer credit note", RETAILER_REFUND: "Refund payment record", RETAILER_REVERSAL: "Payment reversal", INVOICE: "Tax invoice", RECEIPT: "Official receipt", CREDIT_NOTE: "Credit note", STATEMENT: "Statement of account", DEBIT_NOTE: "Debit note", PROFORMA: "Pro-forma invoice", REMITTANCE: "Payment advice", PURCHASE_ORDER: "Purchase order" };
const ORDER_STATUS: Record<string, string> = { AWAITING_APPROVAL: "Waiting for approval: not yet issued", APPROVED: "Approved, not yet issued", ISSUED: "Issued: valid", PART_RECEIVED: "Issued: part delivered", RECEIVED: "Issued: fully delivered", CLOSED: "Closed: no further deliveries expected", REJECTED: "Rejected: do not rely on this document", CANCELLED: "Cancelled: do not deliver against it" };
const STATUS: Record<string, string> = { CANCELLED: "Cancelled: not valid for loading", HELD: "Held: sales must resolve this before release", LOADED: "Loaded: awaiting weigh-out", WEIGHED_IN: "Weighed in: at the loading bay", DISPATCHED: "Dispatched at weigh-out", RECEIVED: "Received into the store", RECORDED: "Recorded", RELOADED: "Sent back to reload", REJECTED: "Rejected: do not rely on this document", ACTIVE: "Active retailer", SUSPENDED: "Retailer relationship is inactive", CONFIRMED: "Payment confirmed", SETTLED: "Refund paid", ISSUED: "Issued, not yet paid", PART_PAID: "Part paid", PAID: "Paid in full", VOID: "Cancelled (void)", CREDITED: "Credited", POSTED: "Valid", REVERSED: "Reversed: no longer valid", APPROVED: "Valid", APPLIED: "Valid", UNDONE: "Withdrawn: no longer valid", ON_RECORD: "On record" };

/** What anyone gets on scanning the QR code on an invoice, receipt or credit note: proof it is genuine and its current state. */
export default async function VerifyPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  let doc: Verified | null = null;
  if (/^[A-Za-z0-9_-]{16,128}$/.test(token)) {
    const res = await fetch(`${env.apiUrl}/api/v1/public/verify/${encodeURIComponent(token)}`, {
      cache: "no-store", headers: { "x-forwarded-for": clientIp(await headers()) },
    }).catch(() => null);
    if (res?.ok) doc = (await res.json()) as Verified;
  }
  const usedSlip = doc?.docType === "LOADING_SLIP" && doc.status === "DISPATCHED";
  const bad = doc && (["VOID", "REVERSED", "UNDONE", "SUSPENDED", "CANCELLED", "HELD", "REJECTED"].includes(doc.status) || usedSlip);
  const amount = doc?.amount ? new Intl.NumberFormat("en-GH", { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(doc.amount)) : null;

  return (
    <main className="grid min-h-dvh place-items-center bg-bg px-4 py-10">
      <div className="w-full max-w-md">
        <Wordmark className="mx-auto mb-5 w-[150px] text-ink" />
        <div className="mb-6 flex items-center justify-center gap-2 text-[13px] font-medium text-muted"><ShieldCheck className="size-4" />Document check</div>
        <div className="overflow-hidden rounded-2xl border border-border bg-surface shadow-pop">
          {doc ? (
            <>
              <div className={`flex items-center gap-3 px-6 py-5 ${bad ? "bg-warn-soft text-warn" : "bg-good-soft text-good"}`}>
                {bad ? <CircleX className="size-7" /> : <CircleCheck className="size-7" />}
                <div>
                  <p className="text-[16px] font-semibold">{usedSlip ? "Loading slip already used" : doc.status === "HELD" ? "Held: not cleared for release" : bad ? "Genuine, but no longer valid" : "Genuine document"}</p>
                  <p className="text-[13px] opacity-90">Issued by {doc.issuedBy}</p>
                </div>
              </div>
              <dl className="grid gap-4 px-6 py-5 text-[14px]">
                <Row k="Document" v={`${TYPE[doc.docType] ?? doc.docType} ${doc.docNo}`} mono />
                <Row k="Issued to" v={doc.partyName} />
                <Row k="Date" v={new Date(`${doc.docDate}T12:00:00Z`).toLocaleDateString("en-GB", { day: "numeric", month: "long", year: "numeric" })} />
                {amount ? <Row k="Amount" v={`${doc.currency === "GHS" ? "GH₵" : doc.currency} ${amount}`} strong /> : null}
                <Row k="Status now" v={(doc.docType === "PURCHASE_ORDER" ? ORDER_STATUS : STATUS)[doc.status] ?? doc.status} />
                {doc.docType === "LOADING_SLIP" ? <p className="text-xs text-muted">The gate checks current clearance before admitting a truck. A genuine printed slip alone does not grant entry.</p> : null}
              </dl>
              <div className="border-t border-border bg-surface-2 px-6 py-4">
                <p className="text-[11.5px] text-muted">Fingerprint of the original PDF (SHA-256). If your copy was altered, its fingerprint will differ.</p>
                <p className="mt-1 break-all font-mono text-[11px] text-faint">{doc.sha256}</p>
              </div>
            </>
          ) : (
            <div className="grid justify-items-center gap-3 px-6 py-10 text-center">
              <span className="grid size-12 place-items-center rounded-full bg-bad-soft text-bad"><CircleX className="size-6" /></span>
              <p className="text-[17px] font-semibold text-ink">Not recognised</p>
              <p className="max-w-xs text-[13.5px] text-muted">This code does not match any document we issued. Do not rely on the document; contact our accounts office.</p>
            </div>
          )}
        </div>
        <p className="mt-5 text-center text-[12px] text-faint"><a href="/privacy" className="hover:text-accent hover:underline">How we use personal data</a></p>
      </div>
    </main>
  );
}

function Row({ k, v, mono, strong }: { k: string; v: string; mono?: boolean; strong?: boolean }) {
  return (
    <div className="flex items-baseline justify-between gap-4">
      <dt className="text-muted">{k}</dt>
      <dd className={`text-right ${mono ? "font-mono text-[13px]" : ""} ${strong ? "text-[18px] font-semibold text-ink tabular" : "font-medium text-fg"}`}>{v}</dd>
    </div>
  );
}
