"use client";
import { Can } from "@/components/can";

import type { Account, AccountActivity, FxRate } from "@pms/api-client";
import {
  Badge, Button, cn, type ColumnDef, DataTable, date, Dialog, Field, humanize, Input, money, NativeSelect, PageHeader, Segmented,
  Sheet, Skeleton, Sparkline, Textarea, toNumber,
} from "@pms/ui";
import { Pencil, Plus } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, MiniTable, monthStart, SearchBox, today, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

const TYPES = ["ASSET", "LIABILITY", "EQUITY", "REVENUE", "EXPENSE"];

export default function AccountsPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("accounts"));
  const [type, setType] = useQueryState("type", parseAsString.withDefault(""));
  const [q, setQ] = React.useState("");
  const [open, setOpen] = useQueryState("open");
  const [form, setForm] = React.useState<null | { account?: Account }>(null);
  const [rate, setRate] = React.useState(false);
  const accounts = useApi<Account[]>("/api/v1/ledger/accounts", { balances: true });
  const fx = useApi<FxRate[]>(tab === "fx" ? "/api/v1/ledger/fx-rates" : null);
  const rows = (accounts.data ?? []).filter((a) => (!type || a.type === type) && (!q || `${a.code} ${a.name} ${a.pmsCode ?? ""}`.toLowerCase().includes(q.toLowerCase())));

  const columns = React.useMemo<ColumnDef<Account, unknown>[]>(() => [
    { accessorKey: "code", header: "Code", cell: ({ row: { original: a } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{a.code}</span> },
    { accessorKey: "name", header: "Account", cell: ({ row: { original: a } }) => (
      <div><p className={cn("font-medium", a.isActive ? "text-fg" : "text-faint line-through")}>{a.name}</p>{a.description ? <p className="max-w-[420px] truncate text-[11.5px] text-faint">{a.description}</p> : null}</div>
    ) },
    { accessorKey: "type", header: "Type", cell: ({ row: { original: a } }) => <span className="text-muted">{humanize(a.type)}</span> },
    { id: "flags", header: "", cell: ({ row: { original: a } }) => <div className="flex gap-1">{a.isControl ? <Badge tone="violet" dot={false}>Control</Badge> : null}{a.purpose ? <Badge dot={false}>{humanize(a.purpose)}</Badge> : null}</div> },
    { accessorKey: "pmsCode", header: "PMS code", cell: ({ row: { original: a } }) => <span className="font-mono text-[12px] text-faint">{a.pmsCode ?? "—"}</span> },
    { accessorKey: "balance", header: "Balance", meta: { align: "right" }, cell: ({ row: { original: a } }) => (
      <span className={cn("font-semibold tabular", toNumber(a.balance) === 0 && "text-faint")}>{money(a.balance)} <span className="text-[11px] font-normal text-faint">{a.normalSide === "DEBIT" ? "Dr" : "Cr"}</span></span>
    ), sortingFn: (x, y) => toNumber(x.original.balance) - toNumber(y.original.balance) },
  ], []);

  return (
    <>
      <PageHeader title="Chart of accounts"
        actions={can("LEDGER_ADMIN") ? (tab === "fx" ? <Button variant="primary" onClick={() => setRate(true)}><Plus />Exchange rate</Button> : <Button variant="primary" onClick={() => setForm({})}><Plus />New account</Button>) : null} />
      <Toolbar>
        <Segmented value={tab} onChange={setTab} options={[{ value: "accounts", label: "Accounts" }, { value: "fx", label: "Exchange rates" }]} />
        {tab === "accounts" ? <>
          <SearchBox value={q} onChange={setQ} placeholder="Code, name or PMS code" />
          <Segmented value={type} onChange={(v) => setType(v || null)} options={[{ value: "", label: "All" }, ...TYPES.map((t) => ({ value: t, label: humanize(t) }))]} />
        </> : null}
      </Toolbar>
      {tab === "accounts" ? (
        <DataTable columns={columns} data={rows} loading={accounts.isLoading} onRowClick={(a) => setOpen(a.code!)} getRowId={(a) => a.code!} dense />
      ) : <FxRates rates={fx.data} loading={fx.isLoading} />}
      <ActivitySheet code={open} onClose={() => setOpen(null)} onEdit={(a) => setForm({ account: a })} account={(accounts.data ?? []).find((a) => a.code === open)} />
      <Can any={["LEDGER_ADMIN"]}><AccountForm open={!!form} account={form?.account} onClose={() => setForm(null)} parents={accounts.data ?? []} /></Can>
      <Can any={["LEDGER_ADMIN","PAYABLES_EDIT"]}><RateDialog open={rate} onClose={() => setRate(false)} /></Can>
    </>
  );
}

function ActivitySheet({ code, onClose, onEdit, account }: { code: string | null; onClose: () => void; onEdit: (a: Account) => void; account?: Account }) {
  const can = useCan();
  const [from, setFrom] = React.useState(monthStart());
  const [to, setTo] = React.useState(today());
  const { data } = useApi<AccountActivity>(code ? `/api/v1/ledger/accounts/${code}/activity` : null, { from, to });
  const lines = data?.lines ?? [];
  return (
    <Sheet open={!!code} onOpenChange={(o) => !o && onClose()} width="max-w-4xl" title={data ? `${data.code} ${data.name}` : code ?? ""}
      subtitle={account ? `${humanize(account.type)} · normally ${account.normalSide?.toLowerCase()} · PMS code ${account.pmsCode ?? "—"}` : null}
      actions={account && can("LEDGER_ADMIN") ? <Button size="sm" onClick={() => onEdit(account)}><Pencil />Edit</Button> : null}>
      <div className="grid gap-5">
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f); setTo(t); }} />
        {!data ? <Skeleton className="h-64" /> : (
          <>
            <div className="grid gap-3 sm:grid-cols-3">
              {[["Opening", data.opening], ["Movement", toNumber(data.closing) - toNumber(data.opening)], ["Closing", data.closing]].map(([k, v]) => (
                <div key={String(k)} className="rounded-xl border border-border bg-surface p-3.5"><p className="text-[12px] text-muted">{k}</p><p className="text-[18px] font-semibold tabular text-ink">{money(v)}</p></div>
              ))}
            </div>
            {lines.length > 2 ? <div className="rounded-xl border border-border bg-surface p-4"><Sparkline data={lines.map((l) => toNumber(l.balance))} labels={lines.map((l) => `${date(l.entryDate)} ${l.entryNo}`)} format={(v) => money(v)} height={64} /></div> : null}
            <MiniTable rows={[...lines].reverse()} empty="No postings in this range." cols={[
              { h: "Date", c: (l) => <span className="text-muted">{date(l.entryDate)}</span> },
              { h: "Entry", c: (l) => <Link textOnly href={`/finance/ledger/journals?open=${l.entryId}`} className="font-mono text-[12px] text-accent hover:underline">{l.entryNo}</Link> },
              { h: "Detail", c: (l) => <div className="max-w-[300px]"><p className="truncate">{l.memo}</p><p className="truncate text-[11.5px] text-faint">{l.customerName ?? l.supplierName ?? humanize(l.sourceType)}</p></div> },
              { h: "Debit", right: true, c: (l) => toNumber(l.debit) ? money(l.debit, { symbol: false }) : "" },
              { h: "Credit", right: true, c: (l) => toNumber(l.credit) ? money(l.credit, { symbol: false }) : "" },
              { h: "Balance", right: true, c: (l) => <span className="font-medium">{money(l.balance, { symbol: false })}</span> },
            ]} />
          </>
        )}
      </div>
    </Sheet>
  );
}

function AccountForm({ open, onClose, account, parents }: { open: boolean; onClose: () => void; account?: Account; parents: Account[] }) {
  const blank = { code: "", name: "", type: "EXPENSE", normalSide: "DEBIT", purpose: "", pmsCode: "", parentCode: "", control: false, active: true, description: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (!open) return;
    setF(account ? { code: account.code!, name: account.name!, type: account.type!, normalSide: account.normalSide!, purpose: account.purpose ?? "", pmsCode: account.pmsCode ?? "", parentCode: account.parentCode ?? "", control: !!account.isControl, active: !!account.isActive, description: account.description ?? "" } : blank);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, account]);
  const body = { ...f, purpose: f.purpose || null, pmsCode: f.pmsCode || null, parentCode: f.parentCode || null, description: f.description || null };
  const m = useAction(() => account ? api(`/api/v1/ledger/accounts/${account.code}`, { method: "PATCH", body }) : api("/api/v1/ledger/accounts", { body }), {
    success: account ? "Account saved" : "Account added", invalidate: ["/api/v1/ledger/accounts"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={account ? `Edit ${account.code}` : "New account"}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!f.code || f.name.length < 2} loading={m.isPending} onClick={() => m.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Code"><Input value={f.code} disabled={!!account} onChange={(e) => setF({ ...f, code: e.target.value })} className="font-mono" autoFocus /></Field>
        <Field label="PMS code"><Input value={f.pmsCode} onChange={(e) => setF({ ...f, pmsCode: e.target.value })} className="font-mono" /></Field>
        <Field label="Name" className="sm:col-span-2"><Input value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
        <Field label="Type"><NativeSelect value={f.type} disabled={!!account} onChange={(e) => setF({ ...f, type: e.target.value, normalSide: ["ASSET", "EXPENSE"].includes(e.target.value) ? "DEBIT" : "CREDIT" })}>{TYPES.map((t) => <option key={t} value={t}>{humanize(t)}</option>)}</NativeSelect></Field>
        <Field label="Parent"><NativeSelect value={f.parentCode} onChange={(e) => setF({ ...f, parentCode: e.target.value })}><option value="">None</option>{parents.filter((p) => p.type === f.type && p.code !== f.code).map((p) => <option key={p.code} value={p.code}>{p.code} {p.name}</option>)}</NativeSelect></Field>
        <Field label="Description" className="sm:col-span-2"><Textarea rows={2} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></Field>
        <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} className="size-4 accent-[var(--accent)]" />Active</label>
      </div>
    </Dialog>
  );
}

function FxRates({ rates, loading }: { rates?: FxRate[]; loading: boolean }) {
  const byCurrency = new Map<string, FxRate[]>();
  for (const r of rates ?? []) byCurrency.set(r.currency!, [...(byCurrency.get(r.currency!) ?? []), r]);
  if (loading) return <Skeleton className="h-48" />;
  return (
    <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
      {[...byCurrency.entries()].map(([cur, list]) => {
        const sorted = [...list].sort((a, b) => (a.rateDate ?? "").localeCompare(b.rateDate ?? ""));
        const latest = sorted[sorted.length - 1];
        const prev = sorted[sorted.length - 2];
        const change = prev ? ((toNumber(latest.rate) - toNumber(prev.rate)) / toNumber(prev.rate)) * 100 : 0;
        return (
          <div key={cur} className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
            <div className="flex items-center justify-between"><p className="text-[13px] font-medium text-muted">GH₵ per {cur}</p><Badge tone={change > 0 ? "warn" : "good"} dot={false}>{change >= 0 ? "▲" : "▼"} {Math.abs(change).toFixed(2)}%</Badge></div>
            <p className="text-[26px] font-semibold tabular text-ink">{toNumber(latest.rate).toFixed(4)}</p>
            <Sparkline data={sorted.slice(-30).map((r) => toNumber(r.rate))} labels={sorted.slice(-30).map((r) => date(r.rateDate))} format={(v) => v.toFixed(4)} />
            <p className="text-[12px] text-faint">{date(latest.rateDate)} · {latest.source} · {latest.createdName}</p>
          </div>
        );
      })}
    </div>
  );
}

function RateDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [f, setF] = React.useState({ currency: "USD", rateDate: today(), rate: "", source: "Bank of Ghana reference rate" });
  const m = useAction(() => api("/api/v1/ledger/fx-rates", { body: f }), { success: "Rate saved", invalidate: ["/api/v1/ledger/fx-rates"], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record an exchange rate"
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={toNumber(f.rate) <= 0} loading={m.isPending} onClick={() => m.mutate(undefined)}>Save rate</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Currency"><NativeSelect value={f.currency} onChange={(e) => setF({ ...f, currency: e.target.value })}><option>USD</option><option>EUR</option><option>GBP</option><option>CNY</option></NativeSelect></Field>
        <Field label="Date"><Input type="date" value={f.rateDate} onChange={(e) => setF({ ...f, rateDate: e.target.value })} /></Field>
        <Field label={`GH₵ per ${f.currency}`}><Input autoFocus value={f.rate} inputMode="decimal" onChange={(e) => setF({ ...f, rate: e.target.value })} className="text-right tabular" placeholder="11.6018" /></Field>
        <Field label="Source"><Input value={f.source} onChange={(e) => setF({ ...f, source: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

