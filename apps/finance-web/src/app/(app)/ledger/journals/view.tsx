"use client";
import { Can } from "@/components/can";

import type { Account, EntryDetail, EntrySummary, ManualJournal } from "@pms/api-client";
import {
  Badge, Button, cn, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, humanize, Input, money, PageHeader, Segmented, Sheet,
  Skeleton, StatusBadge, toNumber,
} from "@pms/ui";
import { BookOpen, Plus, Scale, Trash2 } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, MiniTable, SearchBox, today, Toolbar, matchesQuery } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

const SOURCES = ["invoice", "receipt", "credit_note", "write_off", "bill", "supplier_payment", "manual_journal", "cost_of_sales", "fx_revaluation", "credit_application", "refund"];
const SOURCE_LINK: Record<string, (id: string) => string> = {
  invoice: (id) => `/billing/invoices?open=${id}`, receipt: (id) => `/receivables/receipts?open=${id}`, bill: (id) => `/payables/bills?open=${id}`,
};

export default function JournalsPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("entries"));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [source, setSource] = useQueryState("source", parseAsString.withDefault(""));
  const [accountCode, setAccountCode] = useQueryState("account", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const [open, setOpen] = useQueryState("open");
  const [manualStatus, setManualStatus] = useQueryState("mstatus", parseAsString.withDefault(""));
  const [creating, setCreating] = React.useState(false);
  const entries = useApi<Paged<EntrySummary>>(tab === "entries" ? "/api/v1/ledger/entries" : null, { q, sourceType: source, account: accountCode, from, to, page, size }, { keepPrevious: true });
  const manual = useApi<ManualJournal[]>(tab === "manual" ? "/api/v1/ledger/manual-journals" : null);

  const columns = React.useMemo<ColumnDef<EntrySummary, unknown>[]>(() => [
    { accessorKey: "entryNo", header: "Entry", cell: ({ row: { original: e } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{e.entryNo}</span> },
    { accessorKey: "entryDate", header: "Date", cell: ({ row: { original: e } }) => <div><p className="text-fg">{date(e.entryDate)}</p><p className="text-[11.5px] text-faint">{e.period}</p></div> },
    { accessorKey: "sourceType", header: "Source", cell: ({ row: { original: e } }) => (
      <div><Badge tone="neutral" dot={false}>{humanize(e.sourceType)}</Badge>{e.sourceNo ? <p className="mt-0.5 font-mono text-[11.5px] text-faint">{e.sourceNo}</p> : null}</div>
    ) },
    { accessorKey: "memo", header: "Memo", cell: ({ row: { original: e } }) => <p className="max-w-[420px] truncate text-muted" title={e.memo ?? ""}>{e.memo}</p> },
    { accessorKey: "createdName", header: "By", cell: ({ row: { original: e } }) => <span className="text-muted">{e.createdName}</span> },
    { id: "rev", header: "", cell: ({ row: { original: e } }) => e.reversed ? <Badge tone="bad">Reversed</Badge> : e.reversalOf ? <Badge tone="violet">Reversal</Badge> : null },
    { accessorKey: "total", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="font-semibold tabular">{money(e.total)}</span> },
  ], []);

  return (
    <>
      <PageHeader title="Journals"
        actions={can("MANUAL_JOURNAL") ? <Button variant="primary" onClick={() => setCreating(true)}><Plus />Manual journal</Button> : null} />
      <Toolbar>
        <Segmented value={tab} onChange={setTab} options={[{ value: "entries", label: "Ledger entries" }, { value: "manual", label: "Manual journals" }]} />
        {tab === "entries" ? <>
          <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Entry, document no. or memo" />
          <select value={source} onChange={(e) => { setSource(e.target.value || null); setPage(0); }} aria-label="Source" className="h-9 rounded-lg border border-border bg-surface px-3 text-[13px]">
            <option value="">Every source</option>{SOURCES.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
          </select>
          {accountCode ? <button type="button" onClick={() => setAccountCode(null)} className="h-9 rounded-lg border border-accent/40 bg-accent-soft px-3 text-[13px] font-medium text-accent-ink">Account {accountCode} ✕</button> : null}
          <div className="ml-auto"><DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(0); }} /></div>
        </> : <>
          <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Journal number, memo or who prepared it" />
          <Segmented value={manualStatus} onChange={(v) => setManualStatus(v || null)} options={[{ value: "", label: "All" }, { value: "PENDING_APPROVAL", label: "Awaiting approval" }, { value: "POSTED", label: "Posted" }, { value: "REJECTED", label: "Rejected" }]} />
        </>}
      </Toolbar>
      {tab === "entries" ? (
        <DataTable columns={columns} data={entries.data?.items} loading={entries.isLoading} onRowClick={(e) => setOpen(e.id!)} getRowId={(e) => e.id!}
          page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={entries.data?.total} onPageChange={setPage} empty={<EmptyState icon={<BookOpen />} title="No entries match" />} />
      ) : (
        <DataTable data={(manual.data ?? []).filter((m) => (!manualStatus || m.status === manualStatus) && matchesQuery(q, m.journalNo, m.memo, m.requestedName, m.postedEntryNo))} loading={manual.isLoading} getRowId={(m) => m.id!} columns={[
          { accessorKey: "journalNo", header: "Journal", cell: ({ row: { original: m } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{m.journalNo}</span> },
          { accessorKey: "entryDate", header: "Date", cell: ({ row: { original: m } }) => date(m.entryDate) },
          { accessorKey: "memo", header: "Memo", cell: ({ row: { original: m } }) => <span className="text-muted">{m.memo}</span> },
          { accessorKey: "requestedName", header: "Prepared by", cell: ({ row: { original: m } }) => <div><p>{m.requestedName}</p><p className="text-[11.5px] text-faint">{dateTime(m.createdAt)}</p></div> },
          { accessorKey: "status", header: "Status", cell: ({ row: { original: m } }) => <div className="flex items-center gap-1.5"><StatusBadge status={m.status} />{m.postedEntryNo ? <span className="font-mono text-[11.5px] text-muted">{m.postedEntryNo}</span> : null}</div> },
          { accessorKey: "total", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: m } }) => <span className="font-semibold tabular">{money(m.total)}</span> },
        ] as ColumnDef<ManualJournal, unknown>[]} empty={<EmptyState icon={<BookOpen />} title="No manual journals" description="Accruals, reclassifications and opening balances go here, with approval." />} />
      )}
      <EntrySheet id={open} onClose={() => setOpen(null)} />
      <Can any={["MANUAL_JOURNAL"]}><ManualJournalDialog open={creating} onClose={() => setCreating(false)} onDone={() => setTab("manual")} /></Can>
    </>
  );
}

function EntrySheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const { data } = useApi<EntryDetail>(id ? `/api/v1/ledger/entries/${id}` : null);
  const e = data?.entry;
  const lines = data?.lines ?? [];
  const dr = lines.reduce((s, l) => s + toNumber(l.debit), 0);
  const cr = lines.reduce((s, l) => s + toNumber(l.credit), 0);
  const link = e?.sourceType && e.sourceId ? SOURCE_LINK[e.sourceType]?.(e.sourceId) : undefined;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={e?.entryNo ?? "Entry"}
      subtitle={e ? <span>{date(e.entryDate)} · {humanize(e.sourceType)} {link ? <Link textOnly href={link} className="font-mono text-accent hover:underline">{e.sourceNo}</Link> : <span className="font-mono">{e.sourceNo}</span>} · {e.createdName}</span> : null}>
      {!e ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          <p className="text-[14px] text-fg">{e.memo}</p>
          {e.reversed ? <p className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">This entry has been reversed.</p> : null}
          <MiniTable rows={lines} cols={[
            { h: "Account", c: (l) => <Link textOnly href={`/ledger/accounts?open=${l.accountCode}`} className="hover:text-accent"><span className="font-mono text-[12px]">{l.accountCode}</span> {l.accountName}</Link> },
            { h: "Detail", c: (l) => <span className="text-muted">{l.customerName ?? l.supplierName ?? l.sku ?? l.memo ?? ""}{l.txnCurrency && l.txnCurrency !== "GHS" ? ` · ${l.txnCurrency} ${money(l.txnAmount, { symbol: false })} @ ${toNumber(l.fxRate).toFixed(4)}` : ""}</span> },
            { h: "Debit", right: true, c: (l) => toNumber(l.debit) ? money(l.debit, { symbol: false }) : "" },
            { h: "Credit", right: true, c: (l) => toNumber(l.credit) ? money(l.credit, { symbol: false }) : "" },
          ]} foot={["Total", "", money(dr, { symbol: false }), money(cr, { symbol: false })]} />
          <p className="inline-flex items-center gap-1.5 text-[12.5px] text-good"><Scale className="size-4" />Balanced, checked by the database when it was posted</p>
        </div>
      )}
    </Sheet>
  );
}

type MLine = { accountCode: string; debit: string; credit: string; memo: string };

function ManualJournalDialog({ open, onClose, onDone }: { open: boolean; onClose: () => void; onDone: () => void }) {
  const [entryDate, setEntryDate] = React.useState(today());
  const [memo, setMemo] = React.useState("");
  const [lines, setLines] = React.useState<MLine[]>([{ accountCode: "", debit: "", credit: "", memo: "" }, { accountCode: "", debit: "", credit: "", memo: "" }]);
  const accounts = useApi<Account[]>(open ? "/api/v1/ledger/accounts" : null);
  const postable = (accounts.data ?? []).filter((a) => a.isActive && !a.isControl);
  const dr = lines.reduce((s, l) => s + toNumber(l.debit), 0);
  const cr = lines.reduce((s, l) => s + toNumber(l.credit), 0);
  const balanced = dr > 0 && Math.abs(dr - cr) < 0.005;
  const set = (i: number, k: keyof MLine, v: string) => setLines((ls) => ls.map((l, j) => (j === i ? { ...l, [k]: v, ...(k === "debit" && v ? { credit: "" } : k === "credit" && v ? { debit: "" } : {}) } : l)));
  const m = useAction(() => api("/api/v1/ledger/manual-journals", {
    body: { entryDate, memo, lines: lines.filter((l) => l.accountCode && (toNumber(l.debit) || toNumber(l.credit))).map((l) => ({ accountCode: l.accountCode, debit: l.debit || null, credit: l.credit || null, memo: l.memo || null })) },
  }), { success: "Journal sent for approval", invalidate: ["/api/v1/ledger", "/api/v1/approvals"], onSuccess: () => { onClose(); onDone(); setMemo(""); setLines([{ accountCode: "", debit: "", credit: "", memo: "" }, { accountCode: "", debit: "", credit: "", memo: "" }]); } });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-3xl" title="Manual journal"
      footer={<>
        <span className={cn("mr-auto self-center text-[13px]", balanced ? "text-good" : "text-muted")}>Debits {money(dr)} · credits {money(cr)}{!balanced && dr + cr > 0 ? ` · out by ${money(Math.abs(dr - cr))}` : balanced ? " · balanced" : ""}</span>
        <Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!balanced || memo.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Send for approval</Button>
      </>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-[160px_1fr]">
          <Field label="Date"><Input type="date" value={entryDate} onChange={(e) => setEntryDate(e.target.value)} /></Field>
          <Field label="Memo"><Input autoFocus value={memo} onChange={(e) => setMemo(e.target.value)} placeholder="e.g. Accrue plant insurance for November" /></Field>
        </div>
        <div className="overflow-x-auto rounded-xl border border-border">
          <table className="w-full min-w-[620px] text-[13px]">
            <thead><tr className="bg-surface-2 text-left text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint"><th className="px-2 py-2">Account</th><th className="px-2 py-2">Line memo</th><th className="px-2 py-2 text-right">Debit</th><th className="px-2 py-2 text-right">Credit</th><th /></tr></thead>
            <tbody>
              {lines.map((l, i) => (
                <tr key={i} className="border-t border-border">
                  <td className="p-1.5"><select value={l.accountCode} onChange={(e) => set(i, "accountCode", e.target.value)} className="h-8 w-56 rounded-md border border-border bg-surface px-2 text-[12.5px]">
                    <option value="">Choose account…</option>{postable.map((a) => <option key={a.code} value={a.code}>{a.code} {a.name}</option>)}
                  </select></td>
                  <td className="p-1.5"><Input value={l.memo} onChange={(e) => set(i, "memo", e.target.value)} className="h-8" /></td>
                  <td className="p-1.5"><Input value={l.debit} inputMode="decimal" onChange={(e) => set(i, "debit", e.target.value.replace(/[^0-9.]/g, ""))} className="h-8 w-32 text-right tabular" /></td>
                  <td className="p-1.5"><Input value={l.credit} inputMode="decimal" onChange={(e) => set(i, "credit", e.target.value.replace(/[^0-9.]/g, ""))} className="h-8 w-32 text-right tabular" /></td>
                  <td className="p-1.5"><button type="button" aria-label="Remove line" disabled={lines.length <= 2} onClick={() => setLines((ls) => ls.filter((_, j) => j !== i))} className="rounded p-1 text-faint hover:text-bad disabled:opacity-30"><Trash2 className="size-3.5" /></button></td>
                </tr>
              ))}
            </tbody>
          </table>
          <button type="button" onClick={() => setLines((ls) => [...ls, { accountCode: "", debit: "", credit: "", memo: "" }])} className="flex w-full items-center gap-1.5 border-t border-border px-3 py-2 text-[12.5px] font-medium text-accent hover:bg-surface-2"><Plus className="size-3.5" />Add line</button>
        </div>
      </div>
    </Dialog>
  );
}
