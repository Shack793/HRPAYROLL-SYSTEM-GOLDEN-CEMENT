"use client";
import { Can } from "@/components/can";

import {
  Badge, Button, cn, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, money, PageHeader, Sheet, Skeleton, StatusBadge,
  toNumber, Segmented, number } from "@pms/ui";
import { CircleCheck, ClipboardCheck, Plus, Send } from "lucide-react";
import { useQueryState, parseAsString } from "nuqs";
import * as React from "react";
import { MiniTable, today, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Run = { id: string; run_no: string; run_date: string; status: string; total: string; wht_total: string; net_total: string; approved_name: string | null; approved_at: string | null; created_name: string; created_at: string; items: number | Item[]; paid_items?: number };
type Item = { id: string; bill_id: string; supplier_name: string; bill_no: string; supplier_invoice_no: string; due_date: string; currency: string; amount: string; wht_amount: string; net_amount: string; status: string; payout_ref: string | null; paid_at: string | null };
type Bill = { id: string; bill_no: string; supplier_name: string; due_date: string; currency: string; balance: string; fx_rate: string; days_overdue: number; status: string };

export default function PaymentRunsPage() {
  const can = useCan();
  const [open, setOpen] = useQueryState("open");
  const [creating, setCreating] = React.useState(false);
  const runs = useApi<Run[]>("/api/v1/payables/runs");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const rows = (runs.data ?? []).filter((r) => (!status || r.status === status) && matchesQuery(q, r.run_no, r.created_name, r.approved_name, r.run_date));

  const columns = React.useMemo<ColumnDef<Run, unknown>[]>(() => [
    { accessorKey: "run_no", header: "Run", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.run_no}</span> },
    { accessorKey: "run_date", header: "Pay on", cell: ({ row: { original: r } }) => <span className="text-muted">{date(r.run_date)}</span> },
    { id: "items", header: "Bills", cell: ({ row: { original: r } }) => <span className="tabular">{r.paid_items ?? 0} of {typeof r.items === "number" ? r.items : r.items.length} paid</span> },
    { accessorKey: "created_name", header: "Prepared by", cell: ({ row: { original: r } }) => <div><p>{r.created_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.created_at)}</p></div> },
    { accessorKey: "approved_name", header: "Approved by", cell: ({ row: { original: r } }) => r.approved_name ? <div><p>{r.approved_name}</p><p className="text-[11.5px] text-faint">{dateTime(r.approved_at)}</p></div> : <span className="text-faint">—</span> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => <StatusBadge status={r.status} /> },
    { accessorKey: "net_total", header: "Net to pay", meta: { align: "right" }, cell: ({ row: { original: r } }) => <div className="text-right"><p className="font-semibold tabular">{money(r.net_total)}</p><p className="text-[11.5px] text-faint tabular">WHT {money(r.wht_total)}</p></div> },
  ], []);

  return (
    <>
      <PageHeader title="Payment runs"
        actions={can("PAYMENT_RUN") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />New payment run</Button> : null} />
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Run number or who prepared it" />
        <Segmented value={status} onChange={(v) => setStatus(v || null)} options={[
          { value: "", label: "All" }, { value: "DRAFT", label: "Drafts" }, { value: "PENDING_APPROVAL", label: "Awaiting approval" },
          { value: "APPROVED", label: "To pay" }, { value: "COMPLETED", label: "Completed" },
        ]} />
      </Toolbar>
      <DataTable columns={columns} data={rows} loading={runs.isLoading} onRowClick={(r) => setOpen(r.id)} getRowId={(r) => r.id}
        empty={<EmptyState icon={<ClipboardCheck />} title="No payment runs yet" />} />
      <RunSheet id={open} onClose={() => setOpen(null)} />
      <Can any={["PAYMENT_RUN"]}><NewRun open={creating} onClose={() => setCreating(false)} onCreated={setOpen} /></Can>
    </>
  );
}

function NewRun({ open, onClose, onCreated }: { open: boolean; onClose: () => void; onCreated: (id: string) => void }) {
  const [runDate, setRunDate] = React.useState(today(1));
  const [dueBy, setDueBy] = React.useState(today(14));
  const [picked, setPicked] = React.useState<Set<string>>(new Set());
  const bills = useApi<Bill[]>(open ? "/api/v1/payables/bills" : null);
  const payable = (bills.data ?? []).filter((b) => (b.status === "POSTED" || b.status === "PART_PAID") && toNumber(b.balance) > 0);
  React.useEffect(() => { if (open) setPicked(new Set(payable.filter((b) => b.due_date.slice(0, 10) <= dueBy).map((b) => b.id))); /* eslint-disable-next-line react-hooks/exhaustive-deps */ }, [open, dueBy, bills.data]);
  const base = payable.filter((b) => picked.has(b.id)).reduce((s, b) => s + toNumber(b.balance) * toNumber(b.fx_rate || 1), 0);
  const m = useAction(() => api<{ id: string }>("/api/v1/payables/runs", { body: { runDate, dueBy, billIds: [...picked] } }), {
    success: "Payment run prepared", invalidate: ["/api/v1/payables"], onSuccess: (r) => { onClose(); onCreated(r.id); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-3xl" title="New payment run"
      footer={<><span className="mr-auto self-center text-[13px] text-muted">{number(picked.size)} bills · about <span className="font-semibold text-fg tabular">{money(base)}</span> before WHT</span>
        <Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!picked.size} loading={m.isPending} onClick={() => m.mutate(undefined)}>Prepare run</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Pay on"><Input type="date" value={runDate} min={today()} onChange={(e) => setRunDate(e.target.value)} /></Field>
          <Field label="Include bills due by"><Input type="date" value={dueBy} onChange={(e) => setDueBy(e.target.value)} /></Field>
        </div>
        <div className="max-h-[360px] overflow-y-auto rounded-xl border border-border scrollbar-thin">
          {payable.map((b) => (
            <label key={b.id} className={cn("flex items-center gap-3 border-b border-border px-3 py-2.5 text-[13px] last:border-0", picked.has(b.id) && "bg-accent-soft/35")}>
              <input type="checkbox" checked={picked.has(b.id)} onChange={(e) => setPicked((s) => { const n = new Set(s); if (e.target.checked) n.add(b.id); else n.delete(b.id); return n; })} className="size-4 accent-[var(--accent)]" />
              <span className="w-32 font-mono text-[12px]">{b.bill_no}</span>
              <span className="min-w-0 flex-1 truncate">{b.supplier_name}</span>
              <span className={b.days_overdue > 0 ? "text-bad" : "text-muted"}>due {date(b.due_date)}</span>
              <span className="w-40 text-right font-medium tabular">{b.currency} {money(b.balance, { symbol: false })}</span>
            </label>
          ))}
          {!payable.length ? <p className="py-8 text-center text-[13px] text-muted">No approved bills are waiting to be paid.</p> : null}
        </div>
      </div>
    </Dialog>
  );
}

function RunSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const { data: r } = useApi<Run>(id ? `/api/v1/payables/runs/${id}` : null);
  const [paying, setPaying] = React.useState<Item | null>(null);
  const submit = useAction(() => api(`/api/v1/payables/runs/${id}/submit`, { method: "POST" }), { success: "Sent for approval", invalidate: ["/api/v1/payables", "/api/v1/approvals"] });
  const items = Array.isArray(r?.items) ? r.items : [];
  const payable = r && (r.status === "APPROVED" || r.status === "PROCESSING");
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl"
      title={r ? <span className="flex items-center gap-2.5">{r.run_no} <StatusBadge status={r.status} /></span> : "Payment run"}
      subtitle={r ? `Pay on ${date(r.run_date)} · prepared by ${r.created_name}` : null}
      actions={r?.status === "DRAFT" && can("PAYMENT_RUN") ? <Button size="sm" variant="primary" loading={submit.isPending} onClick={() => submit.mutate(undefined)}><Send />Submit for approval</Button> : null}>
      {!r ? <Skeleton className="h-64" /> : (
        <div className="grid gap-6">
          <div className="grid gap-3 sm:grid-cols-3">
            {[["Bills", money(r.total)], ["Withholding tax", money(r.wht_total)], ["Net to pay", money(r.net_total)]].map(([k, v], i) => (
              <div key={k} className="rounded-xl border border-border bg-surface p-3.5"><p className="text-[12px] text-muted">{k}</p><p className={cn("font-semibold tabular text-ink", i === 2 ? "text-[20px]" : "text-[17px]")}>{v}</p></div>
            ))}
          </div>
          {payable ? <p className="rounded-lg bg-accent-soft px-3 py-2 text-[13px] text-accent-ink">Approved by {r.approved_name}. Pay each supplier, then confirm it here with the reference: that posts the payment and the WHT liability.</p> : null}
          <MiniTable rows={items} cols={[
            { h: "Supplier", c: (i) => <div><p className="font-medium">{i.supplier_name}</p><p className="font-mono text-[11.5px] text-faint">{i.bill_no} · {i.supplier_invoice_no}</p></div> },
            { h: "Due", c: (i) => <span className="text-muted">{date(i.due_date)}</span> },
            { h: "WHT", right: true, c: (i) => money(i.wht_amount, { symbol: false }) },
            { h: "Net", right: true, c: (i) => <span className="font-medium">{i.currency} {money(i.net_amount, { symbol: false })}</span> },
            { h: "", c: (i) => i.status === "PAID" ? <span className="inline-flex items-center gap-1 text-[12.5px] text-good"><CircleCheck className="size-4" /><span className="font-mono">{i.payout_ref}</span></span>
              : payable && can("PAYMENT_RUN") ? <Button size="sm" variant="soft" onClick={() => setPaying(i)}>Mark paid</Button> : <Badge tone="neutral">{i.status === "PENDING" ? "To pay" : i.status}</Badge> },
          ]} />
        </div>
      )}
      <Can any={["PAYMENT_RUN"]}><PayDialog item={paying} onClose={() => setPaying(null)} /></Can>
    </Sheet>
  );
}

function PayDialog({ item, onClose }: { item: Item | null; onClose: () => void }) {
  const [ref, setRef] = React.useState("");
  const m = useAction(() => api(`/api/v1/payables/runs/items/${item?.id}/mark-paid`, { body: { reference: ref } }), {
    success: "Payment posted", invalidate: ["/api/v1/payables", "/api/v1/ledger"], onSuccess: () => { onClose(); setRef(""); },
  });
  return (
    <Dialog open={!!item} onOpenChange={(o) => !o && onClose()} title={`Paid ${item?.currency ?? ""} ${money(item?.net_amount, { symbol: false })} to ${item?.supplier_name ?? ""}?`}
      description={item?.currency !== "GHS" ? "Uses today’s exchange rate; differences post as exchange gains or losses." : "Bank or mobile money reference required."}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!ref.trim()} loading={m.isPending} onClick={() => m.mutate(undefined)}>Confirm payment</Button></>}>
      <Field label="Payment reference number"><Input autoFocus value={ref} onChange={(e) => setRef(e.target.value)} className="font-mono" /></Field>
    </Dialog>
  );
}
