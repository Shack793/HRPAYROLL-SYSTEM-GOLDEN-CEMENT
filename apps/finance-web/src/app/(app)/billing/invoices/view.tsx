"use client";

import type { InvoiceList, InvoiceRow } from "@pms/api-client";
import {
  Badge, Button, type ColumnDef, compactMoney, DataTable, date, EmptyState, money, PageHeader, Segmented, StatCard, StatusBadge, toNumber,
} from "@pms/ui";
import { CircleAlert, FileText, Send, Truck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsBoolean, parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { InvoiceSheet } from "@/components/invoice-sheet";
import { DateRange, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Stats = { drafts: number; drafts_value: string; open: number; open_value: string; overdue: number; overdue_value: string; paid_this_month: number; evat_failed: number };

const STATUSES = [
  { value: "", label: "All" }, { value: "DRAFT", label: "Drafts" }, { value: "ISSUED", label: "Issued" },
  { value: "PART_PAID", label: "Part paid" }, { value: "PAID", label: "Paid" }, { value: "VOID", label: "Void" },
];

export default function InvoicesPage() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [overdue, setOverdue] = useQueryState("overdue", parseAsBoolean.withDefault(false));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const [open, setOpen] = useQueryState("open");
  const [selected, setSelected] = React.useState<Set<string>>(new Set());

  const stats = useApi<Stats>("/api/v1/billing/invoices/stats");
  const list = useApi<InvoiceList>("/api/v1/billing/invoices", { status, q, overdue: overdue || undefined, from, to, page, size }, { keepPrevious: true });

  const issueMany = useAction((ids: string[]) => api<{ issued: boolean; error?: string }[]>("/api/v1/billing/invoices/issue", { body: { invoiceIds: ids } }), {
    success: (r) => {
      const ok = r.filter((x) => x.issued).length;
      return ok === r.length ? `Issued ${ok} invoice${ok === 1 ? "" : "s"}` : `Issued ${ok} of ${r.length}; the rest still need attention`;
    },
    invalidate: ["/api/v1/billing", "/api/v1/command-centre"],
    onSuccess: () => setSelected(new Set()),
  });

  const columns = React.useMemo<ColumnDef<InvoiceRow, unknown>[]>(() => [
    { accessorKey: "invoiceNo", header: "Invoice", cell: ({ row: { original: r } }) => (
      <div><p className="font-mono text-[12.5px] font-medium text-ink">{r.invoiceNo ?? "Draft"}</p>
        {r.kind !== "INVOICE" ? <p className="text-[11px] text-faint">{r.kind === "DEBIT_NOTE" ? "Debit note" : "Pro-forma"}</p> : null}</div>
    ) },
    { accessorKey: "customerName", header: "Distributor", cell: ({ row: { original: r } }) => (
      <div className="min-w-0"><p className="truncate font-medium text-fg">{r.customerName}</p><p className="text-[11.5px] text-faint">{r.customerCode}</p></div>
    ) },
    { accessorKey: "invoiceDate", header: "Date", cell: ({ row: { original: r } }) => <span className="text-muted">{date(r.invoiceDate ?? r.billDate)}</span> },
    { accessorKey: "dueDate", header: "Due", cell: ({ row: { original: r } }) => (
      <span className={r.daysOverdue && r.daysOverdue > 0 && r.status !== "PAID" ? "font-medium text-bad" : "text-muted"}>
        {date(r.dueDate)}{r.daysOverdue && r.daysOverdue > 0 && toNumber(r.balance) > 0 ? <span className="ml-1 text-[11.5px]">· {r.daysOverdue}d</span> : null}
      </span>
    ) },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => (
      <div className="flex items-center gap-1.5"><StatusBadge status={r.status} />{r.evatStatus === "FAILED" ? <Badge tone="bad" dot={false}>E-VAT</Badge> : null}</div>
    ) },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="tabular">{money(r.total)}</span>, sortingFn: (a, b) => toNumber(a.original.total) - toNumber(b.original.total) },
    { accessorKey: "balance", header: "Balance", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <span className={toNumber(r.balance) > 0 ? "font-semibold tabular text-ink" : "tabular text-faint"}>{money(r.balance)}</span>
    ), sortingFn: (a, b) => toNumber(a.original.balance) - toNumber(b.original.balance) },
  ], []);

  const drafts = [...selected].filter((id) => list.data?.items?.find((i) => i.id === id)?.status === "DRAFT");
  const s = stats.data;

  return (
    <>
      <PageHeader title="Invoices"
        actions={can("BILLING_RUN") ? <Button asChild><Link href="/billing/runs?new=1"><Truck />Bill deliveries</Link></Button> : null} />

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Drafts to issue" icon={<FileText />} value={s?.drafts ?? 0} sub={s ? `${compactMoney(s.drafts_value)} waiting` : " "}
          href="/billing/invoices?status=DRAFT" onNavigate={() => { setStatus("DRAFT"); setPage(0); }} />
        <StatCard label="Open" icon={<FileText />} prefix="GH₵" value={toNumber(s?.open_value)} sub={s ? `${s.open} invoices with something owed` : " "}
          href="#" onNavigate={() => { setStatus(""); setOverdue(false); setPage(0); }} />
        <StatCard label="Overdue" icon={<CircleAlert />} prefix="GH₵" value={toNumber(s?.overdue_value)} sub={s ? `${s.overdue} invoices past their due date` : " "}
          href="#" onNavigate={() => { setOverdue(true); setStatus(""); setPage(0); }} />
        <StatCard label="Paid this month" icon={<FileText />} value={s?.paid_this_month ?? 0} sub={s?.evat_failed ? <span className="text-bad">{s.evat_failed} not signed by GRA E-VAT</span> : "Settled in full"} />
      </div>

      <Toolbar>
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Invoice no., distributor, order or delivery" />
        <Segmented value={status} onChange={(v) => { setStatus(v || null); setPage(0); }} options={STATUSES} />
        <button type="button" onClick={() => { setOverdue(!overdue || null); setPage(0); }}
          className={`h-9 rounded-lg border px-3 text-[13px] font-medium ${overdue ? "border-bad/40 bg-bad-soft text-bad" : "border-border bg-surface text-muted hover:text-fg"}`}>
          Overdue only
        </button>
        <div className="ml-auto"><DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(0); }} /></div>
      </Toolbar>

      {selected.size > 0 ? (
        <div className="mb-3 flex items-center gap-3 rounded-xl border border-accent/30 bg-accent-soft px-4 py-2.5 text-[13.5px] text-accent-ink animate-in fade-in-0 slide-in-from-top-1">
          <span className="font-semibold">{selected.size} selected</span>
          {drafts.length && can("INVOICE_ISSUE") ? (
            <Button size="sm" variant="primary" loading={issueMany.isPending} onClick={() => issueMany.mutate(drafts)}><Send />Issue {drafts.length} draft{drafts.length === 1 ? "" : "s"}</Button>
          ) : <span className="text-[12.5px]">Select drafts to issue them together.</span>}
          <button type="button" className="ml-auto text-[12.5px] font-medium hover:underline" onClick={() => setSelected(new Set())}>Clear</button>
        </div>
      ) : null}

      <DataTable columns={columns} data={list.data?.items} loading={list.isLoading} onRowClick={(r) => setOpen(r.id!)}
        selectable={can("INVOICE_ISSUE")} selected={selected} onSelectedChange={setSelected} getRowId={(r) => r.id!}
        rowClassName={(r) => (r.id === open ? "bg-accent-soft/50" : undefined)}
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage}
        empty={<EmptyState icon={<FileText />} title="No invoices match" description="Change the filters, or bill this week's deliveries." />}
        footer={list.data ? (
          <div className="flex justify-end gap-8 text-[13px]">
            <span className="text-muted">{list.data.total} invoices</span>
            <span>Total <span className="font-semibold tabular">{money(list.data.sumTotal)}</span></span>
            <span>Balance <span className="font-semibold tabular">{money(list.data.sumBalance)}</span></span>
          </div>
        ) : null} />

      <InvoiceSheet id={open} onClose={() => setOpen(null)} />
    </>
  );
}
