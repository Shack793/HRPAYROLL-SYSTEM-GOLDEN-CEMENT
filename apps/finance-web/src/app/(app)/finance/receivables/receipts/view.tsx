"use client";
import { Can } from "@/components/can";
import { DocumentHeading, DocumentJournals } from "@/components/document-detail";

import type { Receipt, ReceiptList } from "@pms/api-client";
import {
  Button, type ColumnDef, compactMoney, DataTable, date, dateTime, Dialog, EmptyState, Field, money, NativeSelect, PageHeader, PAYMENT_METHODS,
  paymentMethod, pctChange, Segmented, Sheet, Skeleton, StatCard, StatGrid, StatusBadge, Textarea, toNumber, number } from "@pms/ui";
import { Banknote, Wallet, FileText, Plus, Undo2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useRouter } from "next/navigation";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import { ReceiptCertificates, type ReceiptFile } from "@/components/receivables/receipt-certificates";
import * as React from "react";
import { ReceiptDialog } from "@/components/receipt-dialog";
import { DateRange, Facts, MiniTable, SearchBox, Section, today, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { parseAsFlag } from "@/lib/flags";
import { useCan } from "@/lib/me";

type Summary = {
  today_amount: string; today_count: number; month_amount: string; month_count: number; last_month_to_date: string;
  reversed_amount: string; reversed_count: number; unapplied_amount: string; unapplied_count: number;
  byMethod: { method: string; amount: string; receipts: number }[];
};
type Detail = {
  receipt: Receipt & { documentId: string | null };
  allocations: { id: string; invoice_id: string; invoice_no: string; invoice_date: string; order_ref: string | null; tonnes: string | null; amount: string; kind: string; reversed_at: string | null }[];
  journals: { id: string; entry_no: string; entry_date: string; memo: string; total: string }[];
  files?: ReceiptFile[];
};

export default function ReceiptsPage() {
  const can = useCan();
  const [creating, setCreating] = useQueryState("new", parseAsFlag);
  const [customer] = useQueryState("customer");
  const [invoice] = useQueryState("invoice");
  const [open, setOpen] = useQueryState("open");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [method, setMethod] = useQueryState("method", parseAsString.withDefault(""));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const list = useApi<ReceiptList>("/api/v1/receivables/receipts", { q, method, status, from, to, page, size }, { keepPrevious: true });
  const summary = useApi<Summary>("/api/v1/receivables/receipts/summary", undefined, { refetchInterval: 60_000 });
  const router = useRouter();
  const day = today();
  const monthStart = `${day.slice(0, 7)}-01`;
  const sm = summary.data;
  const view = (f: string, t: string, st = "") => {
    const same = from === f && to === t && status === st;
    setFrom(same ? null : f || null); setTo(same ? null : t || null); setStatus(same ? null : st || null); setMethod(null); setPage(0);
  };

  const columns = React.useMemo<ColumnDef<Receipt, unknown>[]>(() => [
    { accessorKey: "receiptNo", header: "Receipt", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.receiptNo}</span> },
    { accessorKey: "customerName", header: "Distributor", cell: ({ row: { original: r } }) => (
      <div className="min-w-0"><p className="truncate font-medium text-fg">{r.customerName}</p><p className="text-[11.5px] text-faint">{r.customerCode}</p></div>
    ) },
    { accessorKey: "method", header: "Method", cell: ({ row: { original: r } }) => (
      <div><p className="text-fg">{paymentMethod(r.method)}</p><p className="font-mono text-[11.5px] text-faint">{r.reference ?? "—"}</p></div>
    ) },
    { accessorKey: "receivedAt", header: "Received", cell: ({ row: { original: r } }) => <div><p className="text-muted">{dateTime(r.receivedAt)}</p><p className="text-[11.5px] text-faint">by {r.cashierName}</p></div> },
    { id: "applied", header: "Applied", cell: ({ row: { original: r } }) => {
      const left = toNumber(r.settledAmount) - toNumber(r.applied);
      return left > 0.004 ? <span className="text-[12.5px] text-violet">{money(left)} on account</span> : <span className="text-[12.5px] text-muted">In full</span>;
    } },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => <StatusBadge status={r.status} /> },
    { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <div className="text-right"><p className="font-semibold tabular">{money(r.amount)}</p>
        {toNumber(r.whtAmount) + toNumber(r.vatWithheldAmount) > 0 ? <p className="text-[11.5px] text-faint tabular">+ {money(toNumber(r.whtAmount) + toNumber(r.vatWithheldAmount))} withheld</p> : null}</div>
    ), sortingFn: (a, b) => toNumber(a.original.amount) - toNumber(b.original.amount) },
  ], []);

  return (
    <>
      <PageHeader title="Receipts"
        actions={can("RECEIPTS_RECORD") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />Record receipt</Button> : null} />
      <StatGrid className="mb-5">
        <StatCard label="Received today" value={sm ? toNumber(sm.today_amount) : null} money onClick={() => view(day, day)} active={from === day && to === day && !status}
          sub={sm ? `${number(sm.today_count)} receipt${sm.today_count === 1 ? "" : "s"} posted` : undefined} />
        <StatCard label="This month" value={sm ? toNumber(sm.month_amount) : null} money onClick={() => view(monthStart, "")} active={from === monthStart && !to && !status}
          delta={sm ? pctChange(sm.month_amount, sm.last_month_to_date) : null}
          sub={sm ? (sm.byMethod.length ? sm.byMethod.slice(0, 2).map((m) => `${paymentMethod(m.method)} ${compactMoney(m.amount, false)}`).join(" · ") : "Nothing yet this month") : undefined} />
        <StatCard label="Left on account" value={sm ? toNumber(sm.unapplied_amount) : null} money tone={sm && toNumber(sm.unapplied_amount) > 0 ? "violet" : undefined}
          href="/finance/receivables/allocation" onNavigate={(h) => router.push(h)}
          sub={sm ? (sm.unapplied_count ? `${number(sm.unapplied_count)} receipt${sm.unapplied_count === 1 ? "" : "s"} not fully applied` : "Every receipt is applied") : undefined} />
        <StatCard label="Reversed this month" value={sm ? toNumber(sm.reversed_amount) : null} money tone={sm?.reversed_count ? "bad" : undefined}
          onClick={() => view(monthStart, "", "REVERSED")} active={status === "REVERSED" && from === monthStart}
          sub={sm ? `${number(sm.reversed_count)} receipt${sm.reversed_count === 1 ? "" : "s"}` : undefined} />
      </StatGrid>
      <Toolbar>
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Receipt no., payment reference number or distributor" />
        <NativeSelect value={method} onChange={(e) => { setMethod(e.target.value || null); setPage(0); }} className="h-9 w-48" aria-label="Method">
          <option value="">Every method</option>
          {PAYMENT_METHODS.map((m) => <option key={m.value} value={m.value}>{m.label}</option>)}
        </NativeSelect>
        <Segmented value={status} onChange={(v) => { setStatus(v || null); setPage(0); }} options={[{ value: "", label: "All" }, { value: "POSTED", label: "Posted" }, { value: "REVERSED", label: "Reversed" }]} />
        <div className="ml-auto"><DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(0); }} /></div>
      </Toolbar>
      <DataTable columns={columns} data={list.data?.items} loading={list.isLoading} onRowClick={(r) => setOpen(r.id!)} getRowId={(r) => r.id!}
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage}
        rowClassName={(r) => (r.status === "REVERSED" ? "opacity-60" : undefined)}
        empty={<EmptyState icon={<Banknote />} title="No receipts match" />}
        footer={list.data ? <div className="flex justify-end gap-8 text-[13px]"><span className="text-muted">{number(list.data.total)} receipts</span><span>Received <span className="font-semibold tabular">{money(list.data.sumAmount)}</span></span></div> : null} />
      <Can any={["RECEIPTS_RECORD"]}><ReceiptDialog open={creating && can("RECEIPTS_RECORD")} onClose={() => setCreating(null)} customerId={customer} invoiceId={invoice} /></Can>
      <ReceiptSheet id={open} onClose={() => setOpen(null)} />
    </>
  );
}

function ReceiptSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const { data } = useApi<Detail>(id ? `/api/v1/receivables/receipts/${id}` : null);
  const [reversing, setReversing] = React.useState(false);
  const r = data?.receipt;
  const render = useAction(() => api(`/api/v1/receivables/receipts/${id}/render`, { method: "POST" }), { success: "Receipt PDF created", invalidate: ["/api/v1/receivables/receipts"] });
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" className="document-sheet"
      title={r ? <DocumentHeading kind="Receipt" reference={r.receiptNo ?? "Receipt"} status={r.status} /> : "Receipt"}
      subtitle={r ? <Link textOnly href={`/finance/customers/${r.customerId}`} className="hover:text-accent hover:underline">{r.customerCode} · {r.customerName}</Link> : null}
      actions={r ? <>
        {r.documentId ? <Button size="sm" onClick={() => window.open(`/api/bff/api/v1/documents/${r.documentId}/pdf`, "_blank", "noopener")}><FileText />PDF</Button>
          : can("RECEIPTS_RECORD") ? <Button size="sm" loading={render.isPending} onClick={() => render.mutate(undefined)}><FileText />Create PDF</Button> : null}
        {r.status === "POSTED" && (can("RECEIPTS_RECORD") || can("RECEIPTS_REVERSE")) ? <Button size="sm" variant="ghost" onClick={() => setReversing(true)}><Undo2 />Reverse</Button> : null}
      </> : null}>
      {!r || !data ? <Skeleton className="h-64" /> : (
        <div className="document-detail grid gap-5">
          <div className="document-summary">
            <div className="flex items-start justify-between gap-4">
              <div className="min-w-0"><p className="document-eyebrow">{r.status === "REVERSED" ? "Reversed amount" : "Payment settled"}</p><p className="document-total">{money(r.settledAmount)}</p></div>
              <span className="document-summary-icon" aria-hidden="true"><Banknote className="size-6" /></span>
            </div>
            <dl className="document-summary-stats">
              <div><dt>Received</dt><dd>{money(r.amount)}</dd></div>
              <div><dt>Applied</dt><dd>{money(r.applied)}</dd></div>
              <div><dt>Unapplied</dt><dd>{money(Math.max(0, toNumber(r.settledAmount) - toNumber(r.applied)))}</dd></div>
            </dl>
            {toNumber(r.whtAmount) > 0 || toNumber(r.vatWithheldAmount) > 0 ? <p className="mt-4 break-words text-[12px] leading-relaxed text-muted">
              {toNumber(r.whtAmount) > 0 ? (money(r.whtAmount) + " WHT · Certificate " + (r.whtCertificateNo ?? "—")) : ""}
              {toNumber(r.whtAmount) > 0 && toNumber(r.vatWithheldAmount) > 0 ? <br /> : null}
              {toNumber(r.vatWithheldAmount) > 0 ? (money(r.vatWithheldAmount) + " VAT withheld · Certificate " + (r.vatWithholdingCertificateNo ?? "—")) : ""}
            </p> : null}
          </div>
          {r.status === "REVERSED" ? <p className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">Reversed: {r.reversalReason}</p> : null}
          <Facts items={[
            ["Method", paymentMethod(r.method)], ["Payment reference number", <span key="r" className="font-mono text-[13px]">{r.reference ?? "—"}</span>],
            ["Received", dateTime(r.receivedAt)], ["Paid by", r.payerName ?? "—"], ["Recorded by", r.cashierName], ["Payment ID", <span key="p" className="font-mono text-[12px]">{r.paymentId ?? "—"}</span>],
          ]} />
          <Section title="Invoice allocations">
            {data.allocations.length ? <MiniTable rows={data.allocations} empty="Held on the account as credit." cols={[
              { h: "Invoice", c: (a) => <Link textOnly href={`/finance/billing/invoices?open=${a.invoice_id}`} className="font-mono text-[12.5px] text-accent hover:underline">{a.invoice_no}</Link> },
              { h: "Invoice date", c: (a) => <div><p className="text-muted">{date(a.invoice_date)}</p>{a.order_ref ? <p className="font-mono text-[11.5px] text-faint">{a.order_ref}</p> : null}</div> },
              { h: "Cement", right: true, c: (a) => toNumber(a.tonnes) > 0 ? `${toNumber(a.tonnes).toLocaleString("en-GH", { minimumFractionDigits: 2, maximumFractionDigits: 2 })} t` : <span className="text-faint">—</span> },
              { h: "", c: (a) => a.reversed_at ? <StatusBadge status="REVERSED" /> : null },
              { h: "Amount", right: true, c: (a) => money(a.amount) },
            ]} foot={["Applied", "", "", "", money(r.applied)]} /> : null}
            {r.status !== "REVERSED" && toNumber(r.settledAmount) - toNumber(r.applied) > 0.004 ? <div className="document-credit">
              <span className="document-credit-icon" aria-hidden="true"><Wallet className="size-5" /></span>
              <div className="min-w-0 flex-1"><p className="text-[13px] font-medium text-ink">Credit on account</p><p className="mt-1 font-semibold text-accent tabular">{money(toNumber(r.settledAmount) - toNumber(r.applied))}</p></div>
              <Link href="/finance/receivables/allocation" className="text-[12px] font-semibold text-accent hover:underline">Allocate credit →</Link>
            </div> : !data.allocations.length ? <p className="text-[13px] text-muted">No invoice allocations.</p> : null}
          </Section>
          <ReceiptCertificates receiptId={r.id!} status={r.status ?? ""} withheld={toNumber(r.whtAmount) + toNumber(r.vatWithheldAmount) > 0} files={data.files} />
          <Section title="Ledger">
            <DocumentJournals journals={data.journals} label="Receipt ledger entries" />
          </Section>
          {r.note ? <Section title="Note"><p className="text-[13.5px] text-fg">{r.note}</p></Section> : null}
        </div>
      )}
      {r ? <Can any={["RECEIPTS_RECORD", "RECEIPTS_REVERSE"]}><ReverseDialog open={reversing && (can("RECEIPTS_RECORD") || can("RECEIPTS_REVERSE"))} onClose={() => setReversing(false)} id={r.id!} no={r.receiptNo!} /></Can> : null}
    </Sheet>
  );
}

const REASONS = ["Cheque returned unpaid", "Payment recorded against the wrong distributor", "Duplicate of another receipt", "Mobile money transaction reversed by the network"];

function ReverseDialog({ open, onClose, id, no }: { open: boolean; onClose: () => void; id: string; no: string }) {
  const [reason, setReason] = React.useState("");
  const m = useAction(() => api(`/api/v1/receivables/receipts/${id}/reverse`, { body: { reason } }), {
    success: "Reversal sent for approval", invalidate: ["/api/v1/receivables", "/api/v1/approvals"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={`Reverse ${no}?`}
      description="Reopens paid invoices and reverses the ledger entry. Requires approval."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={reason.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Request reversal</Button></>}>
      <div className="grid gap-3">
        <div className="flex flex-wrap gap-1.5">
          {REASONS.map((x) => <button key={x} type="button" onClick={() => setReason(x)} className="rounded-full border border-border px-2.5 py-1 text-[12px] text-muted hover:border-border-strong hover:text-fg">{x}</button>)}
        </div>
        <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}
