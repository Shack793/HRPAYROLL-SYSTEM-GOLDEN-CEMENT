"use client";
import { PayablesHeader } from "@/components/payables/presentation";
import { useVoucherWindow, VoucherButtons, VoucherStatus, type VoucherRow } from "@/components/payables/vouchers";
import { SearchBox } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { type ColumnDef, DataTable, date, EmptyState, Input, money, Segmented, StatCard, toNumber } from "@pms/ui";
import { ReceiptText } from "lucide-react";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";

type Page = { rows: VoucherRow[]; total: number; page: number; size: number; counts: { status: string; n: number; net: string }[] };

const STAGES = [
  { value: "", label: "All" },
  { value: "PENDING_APPROVAL", label: "Pending approval", with: ["DRAFT", "PENDING_APPROVAL"] },
  { value: "APPROVED", label: "Approved to pay", with: ["APPROVED", "PARTIALLY_PAID"] },
  { value: "PAID", label: "Paid" },
  { value: "RECONCILED", label: "Reconciled" },
  { value: "REJECTED", label: "Stopped", with: ["REJECTED", "CANCELLED"] },
] as const;

/**
 * Every payment voucher: prepared with its payment run or advance, approved (the authority to pay), paid with the bank
 * reference, and matched to the bank statement. Newest first. Each opens with its approvals, payments and PDF.
 */
export default function PaymentVouchersPage() {
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [stage, setStage] = useQueryState("status", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = React.useState(25);
  const [open, setOpen] = useQueryState("open");
  const exact = STAGES.find((s) => s.value === stage);
  const statuses = exact && "with" in exact ? exact.with.join(",") : stage || undefined;
  const list = useApi<Page>("/api/v1/payables/vouchers", { q: q || undefined, status: statuses, from: from || undefined, to: to || undefined, page, size });
  const counts = React.useMemo(() => new Map((list.data?.counts ?? []).map((c) => [c.status, c])), [list.data?.counts]);
  const count = (...s: string[]) => s.reduce((n, k) => n + Number(counts.get(k)?.n ?? 0), 0);
  const net = (...s: string[]) => s.reduce((n, k) => n + toNumber(counts.get(k)?.net ?? 0), 0);
  const shown = list.data?.rows ?? [];
  const win = useVoucherWindow(shown.map((r) => `voucher:${r.id}`), [open, (v) => void setOpen(v)]);

  const columns = React.useMemo<ColumnDef<VoucherRow, unknown>[]>(() => [
    { accessorKey: "voucher_no", header: "Voucher", cell: ({ row: { original: v } }) => <div><p className="whitespace-nowrap font-mono text-[12.5px] font-semibold text-ink">{v.voucher_no}</p><p className="text-[11.5px] text-faint">{date(v.created_at)}</p></div> },
    { accessorKey: "supplier", header: "Supplier", cell: ({ row: { original: v } }) => <div className="min-w-[160px]"><p className="font-medium">{v.supplier}</p><p className="font-mono text-[11.5px] text-faint">{v.supplier_code}</p></div> },
    { accessorKey: "source_no", header: "Pays", cell: ({ row: { original: v } }) => <div><p className="whitespace-nowrap font-mono text-[12px]">{v.source_no}</p><p className="text-[11.5px] text-faint">{v.advance_id ? "Advance" : `${v.bills} bill${v.bills === 1 ? "" : "s"}`}{v.pay_on ? ` · pay on ${date(v.pay_on)}` : ""}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: v } }) => <div><VoucherStatus v={v} />{v.bank_items > 0 && v.status === "PAID" ? <p className="mt-1 text-[11.5px] text-faint">{v.matched_items} of {v.bank_items} on a statement</p> : null}</div> },
    { accessorKey: "reference", header: "Bank reference", cell: ({ row: { original: v } }) => {
      if (!v.reference) return <span className="text-faint">—</span>;
      // A run paid in several transfers carries each bank reference; show the first and count the rest.
      const refs = v.reference.split(",").map((r) => r.trim()).filter(Boolean);
      return <div className="max-w-[160px]" title={refs.join("\n")}><p className="truncate font-mono text-[12px]">{refs[0]}{refs.length > 1 ? <span className="ml-1.5 font-sans text-[11.5px] text-faint">+{refs.length - 1} more</span> : null}</p><p className="text-[11.5px] text-faint">{date(v.paid_at)}</p></div>;
    } },
    { accessorKey: "net", header: "Net to pay", meta: { align: "right" }, cell: ({ row: { original: v } }) => <div className="text-right"><p className="whitespace-nowrap font-semibold tabular">{v.currency} {money(v.net, { symbol: false })}</p>{toNumber(v.wht) > 0 ? <p className="text-[11.5px] text-faint tabular">WHT {money(v.wht, { symbol: false })}</p> : null}</div> },
    { id: "files", header: "", cell: ({ row: { original: v } }) => <span onClick={(e) => e.stopPropagation()}><VoucherButtons v={v} compact pack={false} /></span> },
  ], []);

  return (
    <div className="ap-workspace">
      <PayablesHeader title="Payment vouchers" icon={ReceiptText} />
      <div className="ap-metrics ap-metrics-4">
        <StatCard label="Pending approval" value={list.isLoading ? null : count("DRAFT", "PENDING_APPROVAL")} tone="warn" sub={`${money(net("DRAFT", "PENDING_APPROVAL"))} · not an authority to pay`} onClick={() => { setStage("PENDING_APPROVAL"); setPage(0); }} active={stage === "PENDING_APPROVAL"} />
        <StatCard label="Approved to pay" value={list.isLoading ? null : count("APPROVED", "PARTIALLY_PAID")} sub={money(net("APPROVED", "PARTIALLY_PAID"))} onClick={() => { setStage("APPROVED"); setPage(0); }} active={stage === "APPROVED"} />
        <StatCard label="Paid, not on a statement" value={list.isLoading ? null : count("PAID")} tone={count("PAID") ? "violet" : undefined} sub={money(net("PAID"))} onClick={() => { setStage("PAID"); setPage(0); }} active={stage === "PAID"} />
        <StatCard label="Reconciled" value={list.isLoading ? null : count("RECONCILED")} tone="good" sub={money(net("RECONCILED"))} onClick={() => { setStage("RECONCILED"); setPage(0); }} active={stage === "RECONCILED"} />
      </div>
      <div className="ap-toolbar flex flex-wrap items-center gap-3">
        <Segmented value={stage} onChange={(v) => { setStage(v || null); setPage(0); }}
          options={STAGES.map((s) => ({ value: s.value, label: s.label, count: "with" in s ? count(...s.with) : s.value ? count(s.value) : undefined }))} />
        <div className="ml-auto flex flex-wrap items-center gap-2">
          <Input type="date" aria-label="From" value={from} onChange={(e) => { setFrom(e.target.value || null); setPage(0); }} className="w-38" />
          <Input type="date" aria-label="To" value={to} onChange={(e) => { setTo(e.target.value || null); setPage(0); }} className="w-38" />
          <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Voucher, supplier, run or bank reference" />
        </div>
      </div>
      <div className="ap-panel ap-table">
        <DataTable columns={columns} data={shown} loading={list.isLoading} onRowClick={(v) => setOpen(`voucher:${v.id}`)}
          page={page} pageSize={size} total={list.data?.total ?? 0} onPageChange={setPage} onPageSizeChange={(n) => { setSize(n); setPage(0); }}
          empty={<EmptyState icon={<ReceiptText />} title={q || stage || from || to ? "No voucher matches" : "No payment vouchers yet"} />} />
      </div>
      {win.element}
    </div>
  );
}
