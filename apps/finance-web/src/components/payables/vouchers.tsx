"use client";
import { RecordWindow } from "@/components/reports/record-window";
import { Badge, cn, date, money, Skeleton } from "@pms/ui";
import { Download, Eye, FileText, Layers } from "lucide-react";
import * as React from "react";

/** A payment voucher as the payables endpoints list it: where it is in its life, and what it pays. */
export type VoucherRow = {
  id: string; voucher_no: string; status: string; status_label: string; status_tone: string; authority: boolean;
  run_id?: string | null; advance_id?: string | null; supplier_id: string; supplier: string; supplier_code?: string | null;
  source_no: string; pay_on?: string | null; currency: string; gross: string; wht: string; net: string; paid_net: string;
  bills: number; paid_items: number; bank_items: number; matched_items: number; paid_at?: string | null; reference?: string | null;
  created_at: string; printed_at?: string | null;
};

type BadgeTone = "neutral" | "accent" | "good" | "warn" | "bad" | "violet";
export const voucherTone = (t?: string | null): BadgeTone => (t === "info" ? "accent" : (["neutral", "good", "warn", "bad", "violet", "accent"].includes(t ?? "") ? t : "neutral") as BadgeTone);

/** The voucher's PDF, and its filing pack for a run (voucher, the supplier's invoices, POs and GRNs). */
export function voucherPdf(v: Pick<VoucherRow, "run_id" | "advance_id" | "supplier_id">, opts: { pack?: boolean; download?: boolean } = {}) {
  const q = [opts.pack ? "pack=true" : "", opts.download ? "download=true" : ""].filter(Boolean).join("&");
  const path = v.advance_id ? `/api/bff/api/v1/payables/advances/${v.advance_id}/voucher.pdf` : `/api/bff/api/v1/payables/runs/${v.run_id}/vouchers/${v.supplier_id}.pdf`;
  return q ? `${path}?${q}` : path;
}

export function VoucherStatus({ v, className }: { v: Pick<VoucherRow, "status_label" | "status_tone">; className?: string }) {
  return <span className={className}><Badge tone={voucherTone(v.status_tone)}>{v.status_label}</Badge></span>;
}

const chip = "inline-flex h-8 items-center gap-1.5 rounded-lg border border-border bg-surface px-2.5 text-[12.5px] font-semibold text-fg transition-colors hover:border-accent hover:text-accent-ink focus-visible:outline-2 focus-visible:outline-accent";

/** Voucher and pack buttons, for a table row or a card. */
export function VoucherButtons({ v, pack = true, onDetails, compact }: { v: VoucherRow; pack?: boolean; onDetails?: (ref: string) => void; compact?: boolean }) {
  return (
    <span className={compact ? "flex flex-nowrap items-center gap-1.5" : "flex flex-wrap items-center gap-1.5"}>
      {onDetails ? <button type="button" className={chip} onClick={() => onDetails(`voucher:${v.id}`)} title="Its approvals, payments and bank match"><Eye className="size-3.5" />{compact ? null : "Details"}</button> : null}
      <a className={chip} href={voucherPdf(v)} target="_blank" rel="noreferrer" title={`Open ${v.voucher_no}`}><FileText className="size-3.5" />Voucher</a>
      {pack && !v.advance_id ? <a className={chip} href={voucherPdf(v, { pack: true, download: true })} title="The voucher with the supplier's invoices, purchase orders and goods received notes"><Layers className="size-3.5" />{compact ? null : "Pack"}</a> : null}
    </span>
  );
}

/** One line per voucher: its number and status, what it pays, and its buttons. */
export function VoucherList({ rows, loading, empty, onDetails }: { rows: VoucherRow[]; loading?: boolean; empty?: string; onDetails?: (ref: string) => void }) {
  if (loading) return <Skeleton className="h-20" />;
  if (!rows.length) return <p className="text-[13px] text-muted">{empty ?? "No voucher yet."}</p>;
  return (
    <ul className="grid gap-2">
      {rows.map((v) => {
        const paid = Number(v.paid_net) > 0;
        return (
          <li key={v.id} className={cn("flex flex-wrap items-center gap-3 rounded-xl border border-border bg-surface px-3.5 py-2.5",
            !v.authority && v.status !== "REJECTED" && v.status !== "CANCELLED" && "border-dashed")}>
            <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-accent-soft text-accent-ink"><FileText className="size-4" /></span>
            <span className="min-w-0 flex-1">
              <span className="flex flex-wrap items-center gap-2">
                <span className="font-mono text-[13px] font-semibold text-fg">{v.voucher_no}</span>
                <VoucherStatus v={v} />
              </span>
              <span className="mt-0.5 block truncate text-[12.5px] text-muted">
                {v.supplier} · {v.advance_id ? "advance" : `${v.bills} bill${v.bills === 1 ? "" : "s"}`} · {v.currency} {money(v.net, { symbol: false })}
                {paid && v.status === "PARTIALLY_PAID" ? ` · ${money(v.paid_net, { symbol: false })} paid` : ""}
                {v.reference ? <> · <span className="font-mono">{v.reference}</span></> : null}
                {v.paid_at ? ` · ${date(v.paid_at)}` : ""}
              </span>
            </span>
            <VoucherButtons v={v} onDetails={onDetails} />
          </li>
        );
      })}
    </ul>
  );
}

/** The report window for a voucher, opened from any payables page: approvals, payments, bank match and the PDF. */
export function useVoucherWindow(sequence: string[] = [], state?: [string | null, (v: string | null) => void]) {
  const own = React.useState<string | null>(null);
  const [open, setOpen] = state ?? own;
  const element = <RecordWindow value={open} period={{}} sequence={sequence} onOpen={(ref) => setOpen(ref)} onClose={() => setOpen(null)} />;
  return { open: setOpen, element };
}

export function DownloadAllVouchers({ runId }: { runId: string }) {
  return (
    <a className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-accent hover:underline" href={`/api/bff/api/v1/payables/runs/${runId}/vouchers.pdf?download=true`}>
      <Download className="size-4" />Download all vouchers
    </a>
  );
}
