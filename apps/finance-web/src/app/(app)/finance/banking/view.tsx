"use client";

import { AmountHero, ContextNote } from "@/components/payables/presentation";
import { SearchBox } from "@/components/toolbar";
import {
  Badge, Button, cn, type ColumnDef, compactMoney, DataTable, date, dateTime, Dialog, EmptyState, Field, money, NativeSelect, PageHeader, relative,
  Segmented, StatusBadge, Textarea, toNumber, number } from "@pms/ui";
import { ArrowDownLeft, ArrowUpRight, Banknote, CircleCheck, FileUp, Landmark, Sparkles, X } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Account = { id: string; name: string; bank_name: string; account_number: string; currency: string; ledger_account: string; kind: string; active: boolean; open_lines: number; last_import: string | null; book_balance: string };
type Line = {
  id: string; import_id: string; line_date: string; description: string; reference: string | null; amount: string; direction: "IN" | "OUT";
  payment_ref?: string; suggested_supplier_name?: string;
  status: string; confidence: number; match_reason: string | null; suggested_customer_id: string | null; suggested_customer_name: string | null;
  suggested_invoice_id: string | null; suggested_invoice_no: string | null; receipt_id: string | null; receipt_no: string | null; decided_name: string | null;
};
type StatementImport = {
  id: string; account_name: string; file_name: string; lines_total: number; imported_name: string; imported_at: string; matched: number; suggested: number; unmatched: number;
  money_in: string; review_status: "PENDING" | "REVIEWED" | "RETURNED" | null; submitted_name: string | null; submitted_at: string | null;
  reviewed_name: string | null; reviewed_at: string | null; review_note: string | null;
};
type OpenItems = { invoices: { id: string; invoiceNo: string; balance: string; dueDate: string }[] };

export default function BankingPage() {
  const can = useCan();
  const [account, setAccount] = useQueryState("account", parseAsString.withDefault(""));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("SUGGESTED"));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [direction, setDirection] = useQueryState("dir", parseAsString.withDefault(""));
  const accounts = useApi<Account[]>("/api/v1/banking/accounts");
  const lines = useApi<Paged<Line>>(status === "STATEMENTS" ? null : "/api/v1/banking/lines", { bankAccountId: account, status, direction, q, page, size }, { keepPrevious: true });
  const counts = {
    SUGGESTED: useApi<Paged<Line>>("/api/v1/banking/lines", { bankAccountId: account, status: "SUGGESTED", size: 1 }).data?.total,
    UNMATCHED: useApi<Paged<Line>>("/api/v1/banking/lines", { bankAccountId: account, status: "UNMATCHED", size: 1 }).data?.total,
  };
  const [importing, setImporting] = React.useState(false);
  const [match, setMatch] = React.useState<Line | null>(null);
  const [ignore, setIgnore] = React.useState<Line | null>(null);

  const confirmAll = useAction(() => api<{ confirmed: number }>("/api/v1/banking/lines/confirm-suggested", { body: { minConfidence: 85 } }), {
    success: (r) => `${number(r.confirmed)} statement lines matched`, invalidate: ["/api/v1/banking", "/api/v1/receivables", "/api/v1/billing", "/api/v1/payables", "/api/v1/command-centre"],
  });
  const confirmOne = useAction((l: Line) => api(`/api/v1/banking/lines/${l.id}/confirm`, { body: { customerId: l.suggested_customer_id, invoiceId: l.suggested_invoice_id } }), {
    success: "Statement line matched", invalidate: ["/api/v1/banking", "/api/v1/receivables", "/api/v1/billing", "/api/v1/payables", "/api/v1/command-centre"],
  });

  const columns = React.useMemo<ColumnDef<Line, unknown>[]>(() => [
    { accessorKey: "line_date", header: "Date", cell: ({ row: { original: l } }) => <span className="whitespace-nowrap text-muted">{date(l.line_date)}</span> },
    { accessorKey: "description", header: "Statement line", cell: ({ row: { original: l } }) => (
      <div className="max-w-[340px]"><p className="truncate font-medium text-fg">{l.description}</p><p className="font-mono text-[11.5px] text-faint">{l.reference ?? "—"}</p></div>
    ) },
    { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: l } }) => (
      <span className={cn("inline-flex items-center gap-1 font-semibold tabular", l.direction === "IN" ? "text-good" : "text-fg")}>
        {l.direction === "IN" ? <ArrowDownLeft className="size-3.5" /> : <ArrowUpRight className="size-3.5" />}{money(l.amount)}
      </span>
    ) },
    { id: "match", header: "Match", cell: ({ row: { original: l } }) => {
      if (l.status === "MATCHED") return <span className="text-[12.5px] text-muted">{l.receipt_no ? <Link textOnly href={`/finance/receivables/receipts?open=${l.receipt_id}`} className="font-mono text-accent hover:underline">{l.receipt_no}</Link> : l.payment_ref ?? "Matched"} · {l.decided_name}</span>;
      if (l.status === "SUGGESTED") return (
        <div className="grid gap-1">
          <p className="text-[13px] text-fg">{l.direction === "OUT" ? l.suggested_supplier_name ?? "Supplier payment batch" : l.suggested_customer_name}{l.suggested_invoice_no ? <span className="font-mono text-[12px] text-muted"> · {l.suggested_invoice_no}</span> : null}</p>
          <div className="flex items-center gap-2">
            <div className="h-1 w-20 overflow-hidden rounded-full bg-surface-3"><div className="h-full rounded-full" style={{ width: `${l.confidence}%`, background: l.confidence >= 85 ? "var(--good)" : "var(--warn)" }} /></div>
            <span className="text-[11.5px] text-faint">{l.confidence}% · {l.match_reason}</span>
          </div>
        </div>
      );
      return <StatusBadge status={l.status} />;
    } },
    { id: "act", header: "", cell: ({ row: { original: l } }) => can("BANK_RECONCILE") && (l.status === "SUGGESTED" || l.status === "UNMATCHED") ? (
      <div className="flex justify-end gap-1">
        {l.status === "SUGGESTED" ? <Button size="sm" variant="soft" loading={confirmOne.isPending && confirmOne.variables?.id === l.id} onClick={() => confirmOne.mutate(l)}><CircleCheck />Confirm</Button> : null}
        <Button size="sm" variant="ghost" onClick={() => setMatch(l)}>Match…</Button>
        <Button size="icon-sm" variant="ghost" aria-label="Ignore line" onClick={() => setIgnore(l)}><X /></Button>
      </div>
    ) : null },
  ], [can, confirmOne]);

  return (
    <>
      <PageHeader title="Banking"
        actions={can("BANK_RECONCILE") ? <div className="flex gap-2">
          <Button onClick={() => setImporting(true)}><FileUp />Import statement</Button>
          <Button variant="primary" disabled={!counts.SUGGESTED} loading={confirmAll.isPending} onClick={() => confirmAll.mutate(undefined)}><Sparkles />Confirm strong matches</Button>
        </div> : null} />

      <div className="mb-6 flex gap-3 overflow-x-auto pb-1 scrollbar-thin">
        <AccountTile active={account === ""} onClick={() => { setAccount(null); setPage(0); }} name="All accounts" sub={`${(accounts.data ?? []).reduce((s, a) => s + a.open_lines, 0)} lines open`}
          value={compactMoney((accounts.data ?? []).filter((a) => a.currency === "GHS").reduce((s, a) => s + toNumber(a.book_balance), 0))} />
        {(accounts.data ?? []).map((a) => (
          <AccountTile key={a.id} active={account === a.id} onClick={() => { setAccount(a.id); setPage(0); }}
            name={a.name} sub={`${a.bank_name} · ${a.account_number}`} value={`${a.currency === "GHS" ? "GH₵" : a.currency} ${compactMoney(a.book_balance, false)}`}
            badge={a.open_lines ? `${a.open_lines} open` : undefined} foot={a.last_import ? `Imported ${relative(a.last_import)}` : "No statement yet"} />
        ))}
      </div>

      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => { setQ(v || null); setPage(0); }} placeholder="Reference, distributor, supplier or invoice" />
        {status !== "STATEMENTS" ? <Segmented value={direction} onChange={(v) => { setDirection(v || null); setPage(0); }} options={[{ value: "", label: "In and out" }, { value: "IN", label: "Money in" }, { value: "OUT", label: "Money out" }]} /> : null}
        <Segmented value={status} onChange={(v) => { setStatus(v); setPage(0); }} options={[
          { value: "SUGGESTED", label: "Suggested", count: counts.SUGGESTED }, { value: "UNMATCHED", label: "Unmatched", count: counts.UNMATCHED },
          { value: "MATCHED", label: "Matched" }, { value: "IGNORED", label: "Ignored" }, { value: "STATEMENTS", label: "Statements" },
        ]} />
      </div>
      {status === "STATEMENTS" ? <Statements account={account} q={q} /> : <>
      {direction !== "IN" ? <Unpresented account={account} /> : null}
      <DataTable columns={columns} data={lines.data?.items} loading={lines.isLoading} getRowId={(l) => l.id}
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={lines.data?.total} onPageChange={setPage}
        empty={<EmptyState icon={<Landmark />} title={({ SUGGESTED: "No suggestions waiting", UNMATCHED: "No unmatched lines", MATCHED: "No matched lines yet", IGNORED: "No lines ignored" } as Record<string, string>)[status] ?? "Nothing here"}
          description={status === "SUGGESTED" || status === "UNMATCHED" ? "Import the latest statement to match what came in and went out." : undefined} />} />
      </>}

      <ImportDialog open={importing} onClose={() => setImporting(false)} accounts={accounts.data ?? []} />
      <MatchDialog line={match?.direction === "IN" ? match : null} onClose={() => setMatch(null)} /><MatchOutDialog line={match?.direction === "OUT" ? match : null} onClose={() => setMatch(null)} />
      <IgnoreDialog line={ignore} onClose={() => setIgnore(null)} />
    </>
  );
}

/** Each imported statement: once every line is matched or set aside, it goes to the finance manager for review. */
function Statements({ account, q }: { account: string; q: string }) {
  const can = useCan();
  const imports = useApi<StatementImport[]>("/api/v1/banking/imports", { bankAccountId: account || undefined });
  const send = useAction((i: StatementImport) => api<{ requestNo: string }>(`/api/v1/banking/imports/${i.id}/review`, { body: {} }), {
    success: (r) => `Sent to the finance manager · ${r.requestNo}`, invalidate: ["/api/v1/banking", "/api/v1/approvals"],
  });
  const needle = q.trim().toLowerCase();
  const rows = (imports.data ?? []).filter((i) => !needle || `${i.file_name} ${i.account_name} ${i.imported_name}`.toLowerCase().includes(needle));
  const columns: ColumnDef<StatementImport, unknown>[] = [
    { accessorKey: "file_name", header: "Statement", cell: ({ row: { original: i } }) => (
      <div className="max-w-[320px]"><p className="truncate font-medium text-fg">{i.file_name}</p><p className="text-[11.5px] text-faint">{i.account_name} · {i.imported_name} · {dateTime(i.imported_at)}</p></div>
    ) },
    { id: "lines", header: "Lines", cell: ({ row: { original: i } }) => {
      const open = Number(i.suggested) + Number(i.unmatched);
      return <div><p className="tabular text-fg">{number(i.lines_total)} lines</p><p className={cn("text-[11.5px]", open ? "text-warn" : "text-faint")}>{open ? `${number(open)} still to match` : "All matched or set aside"}</p></div>;
    } },
    { accessorKey: "money_in", header: "Money in", meta: { align: "right" }, cell: ({ row: { original: i } }) => <span className="font-semibold tabular">{money(i.money_in)}</span> },
    { id: "review", header: "Review", cell: ({ row: { original: i } }) => i.review_status === "REVIEWED"
      ? <div><Badge tone="good">Reviewed</Badge><p className="mt-0.5 text-[11.5px] text-faint">{i.reviewed_name} · {relative(i.reviewed_at ?? "")}</p></div>
      : i.review_status === "PENDING" ? <div><Badge tone="warn">Waiting for review</Badge><p className="mt-0.5 text-[11.5px] text-faint">Sent by {i.submitted_name}</p></div>
      : i.review_status === "RETURNED" ? <div><Badge tone="bad">Returned</Badge><p className="mt-0.5 max-w-[240px] truncate text-[11.5px] text-faint" title={i.review_note ?? ""}>{i.reviewed_name}{i.review_note ? `: ${i.review_note}` : ""}</p></div>
      : <span className="text-[12.5px] text-muted">Not sent</span> },
    { id: "act", header: "", cell: ({ row: { original: i } }) => {
      const open = Number(i.suggested) + Number(i.unmatched);
      if (!can("BANK_RECONCILE") || i.review_status === "PENDING" || i.review_status === "REVIEWED") return null;
      return <div className="flex justify-end"><Button size="sm" variant="soft" disabled={open > 0} title={open ? "Match or set aside every line first" : undefined}
        loading={send.isPending && send.variables?.id === i.id} onClick={() => send.mutate(i)}>{i.review_status === "RETURNED" ? "Send again" : "Send for review"}</Button></div>;
    } },
  ];
  return <DataTable columns={columns} data={rows} loading={imports.isLoading} getRowId={(i) => i.id}
    empty={<EmptyState icon={<Landmark />} title="No statements imported yet" />} />;
}

function AccountTile({ name, sub, value, active, onClick, badge, foot }: { name: string; sub: string; value: string; active: boolean; onClick: () => void; badge?: string; foot?: string }) {
  return (
    <button type="button" onClick={onClick}
      className={cn("grid min-w-[230px] gap-1 rounded-xl border bg-surface p-3.5 text-left shadow-card transition-colors",
        active ? "border-accent ring-3 ring-accent/12" : "border-border hover:border-border-strong")}>
      <div className="flex items-center justify-between gap-2"><p className="truncate text-[13px] font-semibold text-ink">{name}</p>{badge ? <Badge tone="warn" dot={false}>{badge}</Badge> : null}</div>
      <p className="truncate text-[11.5px] text-faint">{sub}</p>
      <p className="text-[19px] font-semibold tabular text-ink">{value}</p>
      {foot ? <p className="text-[11.5px] text-faint">{foot}</p> : null}
    </button>
  );
}

function ImportDialog({ open, onClose, accounts }: { open: boolean; onClose: () => void; accounts: Account[] }) {
  const [account, setAccount] = React.useState("");
  const [file, setFile] = React.useState<File | null>(null);
  const [drag, setDrag] = React.useState(false);
  React.useEffect(() => { if (open && !account && accounts[0]) setAccount(accounts[0].id); }, [open, account, accounts]);
  const m = useAction(() => {
    const form = new FormData();
    form.append("file", file!);
    return api<{ lines: number; suggested: number; reconciled: number }>("/api/v1/banking/imports", { body: form, query: { bankAccountId: account } });
  }, {
    success: (r) => `Imported ${number(r.lines)} lines: ${number(r.suggested)} matches suggested, ${r.reconciled} already on record`, invalidate: ["/api/v1/banking"], onSuccess: () => { onClose(); setFile(null); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Import a statement"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!file || !account} loading={m.isPending} onClick={() => m.mutate(undefined)}>Import</Button></>}>
      <div className="grid gap-4">
        <Field label="Account"><NativeSelect value={account} onChange={(e) => setAccount(e.target.value)}>{accounts.map((a) => <option key={a.id} value={a.id}>{a.name} · {a.account_number}</option>)}</NativeSelect></Field>
        <label onDragOver={(e) => { e.preventDefault(); setDrag(true); }} onDragLeave={() => setDrag(false)}
          onDrop={(e) => { e.preventDefault(); setDrag(false); const f = e.dataTransfer.files[0]; if (f) setFile(f); }}
          className={cn("grid cursor-pointer place-items-center gap-2 rounded-xl border-2 border-dashed px-6 py-10 text-center transition-colors",
            drag ? "border-accent bg-accent-soft" : "border-border bg-surface-2 hover:border-border-strong")}>
          <FileUp className="size-6 text-muted" />
          {file ? <p className="text-[13.5px] font-medium text-fg">{file.name} <span className="text-muted">· {(file.size / 1024).toFixed(0)} KB</span></p>
            : <p className="text-[13.5px] text-muted"><span className="font-medium text-accent">Choose a file</span> or drop it here</p>}
          <input type="file" accept=".csv,text/csv" className="sr-only" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </label>
      </div>
    </Dialog>
  );
}

function MatchDialog({ line, onClose }: { line: Line | null; onClose: () => void }) {
  const [c, setC] = React.useState<PickedCustomer | null>(null);
  const [invoice, setInvoice] = React.useState("");
  const items = useApi<OpenItems>(c ? `/api/v1/receivables/customers/${c.id}/open-items` : null);
  React.useEffect(() => {
    if (line?.suggested_customer_id) setC({ id: line.suggested_customer_id, name: line.suggested_customer_name ?? "", code: "" });
    else setC(null);
    setInvoice(line?.suggested_invoice_id ?? "");
  }, [line]);
  const m = useAction(() => api(`/api/v1/banking/lines/${line?.id}/confirm`, { body: { customerId: c?.id, invoiceId: invoice || null } }), {
    success: "Statement line matched", invalidate: ["/api/v1/banking", "/api/v1/receivables", "/api/v1/billing"], onSuccess: onClose,
  });
  return (
    <Dialog open={!!line} onOpenChange={(o) => !o && onClose()} title={`Match ${money(line?.amount)}`} description={line ? `${line.description} · ${line.reference ?? "no reference"} · ${date(line.line_date)}` : undefined}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!c} loading={m.isPending} onClick={() => m.mutate(undefined)}>Record receipt</Button></>}>
      <div className="grid gap-4">
        <Field label="From distributor"><CustomerPicker value={c} onChange={(v) => { setC(v); setInvoice(""); }} /></Field>
        <Field label="Against invoice">
          <NativeSelect value={invoice} onChange={(e) => setInvoice(e.target.value)} disabled={!c}>
            <option value="">Oldest first</option>
            {(items.data?.invoices ?? []).map((i) => <option key={i.id} value={i.id}>{i.invoiceNo} · {money(i.balance)} · due {date(i.dueDate)}</option>)}
          </NativeSelect>
        </Field>
      </div>
    </Dialog>
  );
}

function IgnoreDialog({ line, onClose }: { line: Line | null; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  const m = useAction(() => api(`/api/v1/banking/lines/${line?.id}/ignore`, { body: { reason } }), {
    success: "Line set aside", invalidate: ["/api/v1/banking"], onSuccess: () => { onClose(); setReason(""); },
  });
  return (
    <Dialog open={!!line} onOpenChange={(o) => !o && onClose()} title="Set this line aside?" description="Leaves this line outside reconciliation with its reason on record."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={reason.trim().length < 3} loading={m.isPending} onClick={() => m.mutate(undefined)}>Ignore line</Button></>}>
      <div className="grid gap-3">
        <div className="flex flex-wrap gap-1.5">
          {["Bank charges", "Transfer between own accounts", "MoMo settlement batch"].map((x) => (
            <button key={x} type="button" onClick={() => setReason(x)} className="rounded-full border border-border px-2.5 py-1 text-[12px] text-muted hover:border-border-strong hover:text-fg">{x}</button>
          ))}
        </div>
        <Field label="Reason"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}


type OutgoingPayment = { kind: string; id: string; ref: string; billNo?: string; payoutRef?: string; supplierName: string; currency: string; amount: string; paidOn: string; paidAt?: string | null };
function MatchOutDialog({ line, onClose }: { line: Line | null; onClose: () => void }) {
  const [picked, setPicked] = React.useState<string[]>([]);
  React.useEffect(() => setPicked([]), [line?.id]);
  const candidates = useApi<OutgoingPayment[]>(line ? `/api/v1/banking/lines/${line.id}/outgoing-payments` : null);
  const key = (p: OutgoingPayment) => `${p.kind}:${p.id}`;
  const selected = (candidates.data ?? []).filter(p => picked.includes(key(p)));
  const total = selected.reduce((s,p) => s + toNumber(p.amount),0);
  const match = useAction(() => api(`/api/v1/banking/lines/${line?.id}/match-out`, { body: { payments: selected.map(p => ({kind:p.kind,id:p.id})) } }), {
    success: "Supplier payment matched to statement", invalidate: ["/api/v1/banking", "/api/v1/reports"], onSuccess: onClose,
  });
  return <Dialog className="ap-modal max-w-3xl" open={!!line} onOpenChange={o => !o && onClose()} title="Match a supplier payment" description="Choose the paid bills or advance that made up this bank debit." footer={<><span className="mr-auto text-[12px] text-muted">Selected {money(total, { symbol: false })} / {money(line?.amount, { symbol: false })}</span><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={match.isPending} disabled={!selected.length || Math.abs(total-toNumber(line?.amount)) > 0.004} onClick={() => match.mutate(undefined)}>Confirm match</Button></>}>
    <div className="grid gap-4"><ContextNote title="Match the record already posted" icon={Banknote}>This links the statement to existing payments. It does not send money or post a second ledger entry. Account, currency and total must agree.</ContextNote>
      {candidates.error ? <p role="alert" className="text-sm text-bad">{candidates.error.message}</p> : null}
      {candidates.isLoading ? <p className="text-sm text-muted">Finding payments…</p> : !candidates.data?.length ? <EmptyState title="No unmatched payments for this account" description="Payments must be in this currency, posted to this bank account and within 90 days before or 7 days after the statement date." /> : <div className="grid gap-2">{candidates.data.map(p => <label key={key(p)} className={cn("ap-file-card cursor-pointer", picked.includes(key(p)) && "border-accent bg-accent-soft")}><input type="checkbox" checked={picked.includes(key(p))} onChange={e => setPicked(a => e.target.checked ? [...a,key(p)] : a.filter(v => v !== key(p)))} className="size-4 accent-[var(--accent)]" /><span className="min-w-0 flex-1"><strong className="block text-[13px] font-medium text-ink">{p.supplierName}</strong><span className="text-[11.5px] text-muted">{p.ref}{p.billNo ? ` · ${p.billNo}` : " · Advance"} · {date(p.paidOn)} · {p.payoutRef}</span></span><span className="text-[13px] font-semibold tabular">{p.currency} {money(p.amount, {symbol:false})}</span></label>)}</div>}
    </div>
  </Dialog>;
}

type UnpresentedPayment = {
  kind: "PAYMENT" | "ADVANCE"; id: string; runId: string | null; ref: string; billNo: string | null; payoutRef: string | null; supplierName: string;
  currency: string; amount: string; paidOn: string; paidAt: string | null; daysOut: number; bankAccount: string; suggestedOn: string | null;
};

/** Supplier payments marked paid that no statement line clears yet: they match once a statement showing them is imported. */
function Unpresented({ account }: { account: string }) {
  const rows = useApi<UnpresentedPayment[]>("/api/v1/banking/unpresented", { bankAccountId: account });
  const list = rows.data ?? [];
  const [all, setAll] = React.useState(false);
  if (!list.length) return null;
  const shown = all ? list : list.slice(0, 5);
  const total = list.filter((r) => r.currency === "GHS").reduce((n, r) => n + toNumber(r.amount), 0);
  return (
    <section aria-label="Paid, not yet on a statement" className="mb-5 rounded-2xl border border-line bg-surface p-4 sm:p-5">
      <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
        <p className="flex items-center gap-2 text-[14px] font-semibold text-fg"><ArrowUpRight className="size-4 text-accent" />Paid, not yet on a statement
          <Badge tone="neutral">{list.length}</Badge></p>
        <p className="text-[12.5px] text-muted">{total ? `GH₵ ${money(total, { symbol: false })} · ` : ""}They match once a statement showing them is imported.</p>
      </div>
      <ul className="grid gap-1.5">
        {shown.map((r) => (
          <li key={`${r.kind}:${r.id}`} className="flex flex-wrap items-center gap-x-4 gap-y-1 rounded-xl bg-surface-2 px-3 py-2.5 text-[13px]">
            <span className="min-w-0 flex-1"><span className="font-medium text-fg">{r.supplierName}</span>
              <span className="block font-mono text-[11.5px] text-faint">{r.kind === "PAYMENT" && r.runId ? <Link textOnly href={`/finance/payables/runs?open=${r.runId}`} className="text-accent hover:underline">{r.ref}</Link> : r.ref}
                {r.billNo ? ` · ${r.billNo}` : r.kind === "ADVANCE" ? " · advance" : ""}{r.payoutRef ? ` · bank ref ${r.payoutRef}` : ""}</span></span>
            <span className="text-muted">Paid {r.paidAt ? dateTime(r.paidAt) : date(r.paidOn)}{r.daysOut > 0 ? ` · ${r.daysOut} day${r.daysOut === 1 ? "" : "s"} ago` : " · today"}</span>
            {r.suggestedOn ? <Badge tone="good">Suggested on the {date(r.suggestedOn)} line</Badge> : r.daysOut > 7 ? <Badge tone="warn">Not on the bank yet</Badge> : null}
            <span className="w-36 text-right font-semibold tabular text-fg">{r.currency === "GHS" ? "GH₵" : r.currency} {money(r.amount, { symbol: false })}</span>
          </li>
        ))}
      </ul>
      {list.length > 5 ? <Button size="sm" variant="ghost" className="mt-2" onClick={() => setAll(!all)}>{all ? "Show the latest 5" : `Show all ${list.length}`}</Button> : null}
    </section>
  );
}
