// Procurement dashboard: what is to buy, what is late, the quotes open and how the budgets are used.
"use client";

import { Badge, Button, Card, date, Dialog, Field, Input, money, NativeSelect, PageHeader, Skeleton, toNumber } from "@pms/ui";
import { Download } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { MiniTable, Section, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { decimalInput } from "@/lib/operations";
import { DEPARTMENT, label, type Overview, PROC, REPORTS, quantityText, type QuoteRequest, type Settings, URGENCY } from "@/lib/procurement";
import { Block, invalidate } from "./parts";

export default function Dashboard() {
  const can = useCan();
  const q = useApi<Overview>(`${PROC}/overview`, undefined, { refetchInterval: 60_000 });
  const closing = useApi<QuoteRequest[]>(`${PROC}/quote-requests`, { status: "OPEN", limit: 20 }, { refetchInterval: 60_000 });
  const [settings, setSettings] = React.useState(false);
  const [report, setReport] = React.useState(false);
  const o = q.data;
  const below = o?.toOrder ?? [];
  const quotes = [...(closing.data ?? [])].sort((a, b) => a.closesOn.localeCompare(b.closesOn));
  const configure = can("PROCUREMENT_APPROVE") || can("LEDGER_ADMIN");
  return (
    <>
      <PageHeader eyebrow="Procurement" title="Procurement dashboard" description="What is waiting to be bought, what is late and how the budgets are used."
        actions={<div className="flex flex-wrap gap-2">
          <Button asChild variant="primary"><Link href="/procurement/requisitions?new=1">New requisition</Link></Button>
          <Button variant="ghost" onClick={() => setReport(true)}><Download />Reports</Button>
          {configure ? <Button variant="ghost" onClick={() => setSettings(true)}>Settings</Button> : null}
        </div>} />
      {!o ? <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">{Array.from({ length: 4 }, (_, i) => <Skeleton key={i} className="h-24" />)}</div> : (
        <div className="grid gap-6">
          <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
            <Tile label="To buy" value={o.tiles.toBuy} tone={o.tiles.toBuy ? "warn" : undefined} sub="approved requisitions" />
            <Tile label="Quotes open" value={o.tiles.quotesOpen} sub="waiting for suppliers" />
            <Tile label="Late deliveries" value={o.tiles.late} tone={o.tiles.late ? "bad" : undefined} />
            <Tile label="Spend this month" value={money(o.spentThisMonth.totalGhs)} sub={`${money(o.spentThisYear, { decimals: false })} so far in ${o.year}`} />
          </div>
          {o.late.length ? (
            <Section title="Late deliveries">
              <MiniTable rows={o.late} cols={[
                { h: "Order", c: (r) => <Link className="font-mono text-accent hover:underline" href={`/procurement/orders?open=${r.id}`}>{r.po_no}</Link> },
                { h: "Supplier", c: (r) => r.supplier_name },
                { h: "Was due", c: (r) => <Badge tone="bad">{date(r.deliver_by)}</Badge> },
                { h: "Value", right: true, c: (r) => money(r.total_ghs) },
              ]} />
            </Section>
          ) : null}
          {o.toBuy.length ? (
            <Section title="To buy">
              <MiniTable rows={o.toBuy} cols={[
                { h: "Number", c: (r) => <Link className="font-mono text-accent hover:underline" href={`/procurement/requisitions?tab=buy&open=${r.id}`}>{r.req_no}</Link> },
                { h: "What", c: (r) => <span className="block min-w-36">{r.title}<span className="block text-[11.5px] text-faint">{DEPARTMENT[r.department] ?? r.department}</span></span> },
                { h: "Needed by", c: (r) => <span className="whitespace-nowrap">{date(r.needed_by)}{r.urgency === "URGENT" ? <span className="block"><Badge tone={label(URGENCY, r.urgency)[1]}>{label(URGENCY, r.urgency)[0]}</Badge></span> : null}</span> },
                { h: "Estimate", right: true, c: (r) => money(r.estimated_total) },
              ]} />
            </Section>
          ) : null}
          {quotes.length ? (
            <Section title="Quotes closing">
              <MiniTable rows={quotes} cols={[
                { h: "Number", c: (r) => <Link className="font-mono text-accent hover:underline" href={`/procurement/quotes?open=${r.id}`}>{r.rfqNo}</Link> },
                { h: "What", c: (r) => r.title },
                { h: "Wanted by", c: (r) => <span className="whitespace-nowrap">{date(r.closesOn)}{r.closesOn < today() ? <span className="block"><Badge tone="bad">Past</Badge></span> : null}</span> },
                { h: "Quotes in", right: true, c: (r) => r.quotesIn },
              ]} />
            </Section>
          ) : null}
          {below.length ? (
            <Section title="Stock to order">
              <MiniTable rows={below} cols={[
                { h: "Item", c: (i) => <span>{i.name}<span className="block font-mono text-[11.5px] text-faint">{i.code}</span></span> },
                { h: "In stock", right: true, c: (i) => quantityText(i.onHand) },
                { h: "Reorder level", right: true, c: (i) => quantityText(i.reorderLevel) },
                { h: "", c: (i) => <Link className="text-accent hover:underline" aria-label={`Raise a requisition for ${i.name}`} href={`/procurement/requisitions?new=1&item=${i.id}&source=REORDER`}>Raise a requisition</Link> },
              ]} />
            </Section>
          ) : null}
          <Section title={`Budgets used, ${o.year}, before VAT`}>
            <Card className="grid gap-3 p-4">
              {o.budgets.length ? o.budgets.map((b) => (
                <div key={b.department}>
                  <div className="flex items-baseline justify-between gap-3 text-[13px]">
                    <span className="min-w-0 break-words text-ink">{b.departmentName}</span>
                    <span className="tabular text-muted">{b.usedPct}% of {money(b.budget, { decimals: false })}{toNumber(b.usedPct) > 100 ? " (over)" : ""}</span>
                  </div>
                  <div className="mt-1 h-2 overflow-hidden rounded-full bg-surface-3" role="img" aria-label={`${b.departmentName}: ${b.usedPct}% of the budget used`}>
                    <div className={toNumber(b.usedPct) > 100 ? "h-full rounded-full bg-bad" : toNumber(b.usedPct) >= 80 ? "h-full rounded-full bg-warn" : "h-full rounded-full bg-accent"} style={{ width: `${Math.min(100, toNumber(b.usedPct))}%` }} />
                  </div>
                </div>
              )) : <p className="text-[13px] text-muted">No department budgets are set for {o.year}.</p>}
            </Card>
          </Section>
        </div>
      )}
      {report ? <ReportDialog onClose={() => setReport(false)} /> : null}
      {settings ? <SettingsDialog onClose={() => setSettings(false)} /> : null}
    </>
  );
}

function ReportDialog({ onClose }: { onClose: () => void }) {
  const [kind, setKind] = React.useState("orders");
  const [from, setFrom] = React.useState(`${today().slice(0, 4)}-01-01`);
  const [to, setTo] = React.useState(today());
  const ok = !!from && !!to && from <= to;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Reports" description="A spreadsheet file for the period, up to two years."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} onClick={() => { download(`${PROC}/report.csv`, { kind, from, to }); onClose(); }}>Download</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Report" className="sm:col-span-2"><NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}>{Object.entries(REPORTS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
        <Field label="From"><Input type="date" value={from} max={to} onChange={(e) => setFrom(e.target.value)} /></Field>
        <Field label="To" error={ok ? undefined : "After the start date."}><Input type="date" value={to} min={from} onChange={(e) => setTo(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}

function SettingsDialog({ onClose }: { onClose: () => void }) {
  const can = useCan();
  const q = useApi<Settings>(`${PROC}/settings`);
  const s = q.data;
  const gm = can("PROCUREMENT_APPROVE");
  const [f, setF] = React.useState({ small: "", quotes: "", po: "", price: "" });
  const [b, setB] = React.useState({ department: "", amount: "" });
  const [a, setA] = React.useState({ category: "", code: "" });
  React.useEffect(() => {
    if (s) setF({ small: String(toNumber(s.smallPurchaseLimit)), quotes: String(s.quotesRequired), po: String(toNumber(s.poTolerancePct)), price: String(toNumber(s.priceTolerancePct)) });
  }, [s]);
  const limits = useAction(() => api(`${PROC}/settings`, { method: "PUT", body: { smallPurchaseLimit: Number(f.small), quotesRequired: Number(f.quotes), poTolerancePct: Number(f.po), priceTolerancePct: Number(f.price) } }),
    { success: "Limits saved", invalidate });
  const budget = useAction(() => api(`${PROC}/settings/budgets`, { method: "PUT", body: { department: b.department, year: s?.year, amount: Number(b.amount) } }),
    { success: "Budget saved", invalidate, onSuccess: () => setB({ department: "", amount: "" }) });
  const account = useAction(() => api(`${PROC}/settings/accounts/${a.category}`, { method: "PUT", body: { accountCode: a.code.trim() } }),
    { success: "Account saved", invalidate, onSuccess: () => setA({ category: "", code: "" }) });
  const limitsOk = f.small !== "" && Number(f.small) <= 10_000_000 && Number(f.quotes) >= 1 && Number(f.quotes) <= 10 && f.po !== "" && Number(f.po) <= 100 && f.price !== "" && Number(f.price) <= 20;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Purchasing settings" description="Limits and budgets are set by the general manager, ledger accounts by the ledger administrator." className="max-w-2xl"
      footer={<Button variant="ghost" onClick={onClose}>Close</Button>}>
      {!s ? <p className="text-[13px] text-muted">Loading…</p> : (
        <div className="grid gap-6">
          {gm ? (
            <Block title="Limits" className="mt-0">
              <div className="grid gap-3 sm:grid-cols-2">
                <Field label="Small-purchase limit (GHS)" hint="Below this, one supplier is enough."><Input inputMode="decimal" value={f.small} className="text-right tabular" onChange={(e) => setF({ ...f, small: decimalInput(e.target.value).slice(0, 11) })} /></Field>
                <Field label="Quotes required" hint="1 to 10, above the limit."><Input inputMode="numeric" value={f.quotes} className="text-right tabular" onChange={(e) => setF({ ...f, quotes: e.target.value.replace(/\D/g, "").slice(0, 2) })} /></Field>
                <Field label="Order margin over the estimate (%)" hint="More than this needs the GM again."><Input inputMode="decimal" value={f.po} className="text-right tabular" onChange={(e) => setF({ ...f, po: decimalInput(e.target.value).slice(0, 6) })} /></Field>
                <Field label="Invoice price margin (%)" hint="0 to 20."><Input inputMode="decimal" value={f.price} className="text-right tabular" onChange={(e) => setF({ ...f, price: decimalInput(e.target.value).slice(0, 5) })} /></Field>
              </div>
              <div><Button variant="primary" size="sm" disabled={!limitsOk} loading={limits.isPending} onClick={() => limits.mutate(undefined)}>Save limits</Button></div>
            </Block>
          ) : null}
          {gm ? (
            <Block title={`Budgets for ${s.year}, before VAT`} className="mt-0">
              <MiniTable rows={s.budgets} pageSize={12} cols={[
                { h: "Department", c: (r) => r.departmentName },
                { h: "Budget", right: true, c: (r) => toNumber(r.amount) > 0 ? money(r.amount, { decimals: false }) : "None set" },
                { h: "Committed", right: true, c: (r) => money(r.committed, { decimals: false }) },
              ]} />
              <div className="grid items-end gap-3 sm:grid-cols-[1fr_160px_auto]">
                <Field label="Department"><NativeSelect value={b.department} onChange={(e) => setB({ ...b, department: e.target.value })}><option value="">Choose…</option>
                  {s.budgets.map((r) => <option key={r.department} value={r.department}>{r.departmentName}</option>)}</NativeSelect></Field>
                <Field label="Budget (GHS, 0 for none)"><Input inputMode="decimal" value={b.amount} className="text-right tabular" onChange={(e) => setB({ ...b, amount: decimalInput(e.target.value).slice(0, 14) })} /></Field>
                <Button variant="primary" size="sm" disabled={!b.department || b.amount === ""} loading={budget.isPending} onClick={() => budget.mutate(undefined)}>Save budget</Button>
              </div>
            </Block>
          ) : null}
          {can("LEDGER_ADMIN") ? (
            <Block title="Ledger account of each kind of purchase" className="mt-0">
              <MiniTable rows={s.accounts} pageSize={12} cols={[
                { h: "Kind", c: (r) => r.categoryName },
                { h: "Account", c: (r) => r.accountCode ? <span><span className="font-mono">{r.accountCode}</span> {r.accountName}</span> : <span className="text-faint">Taken from the goods received note</span> },
              ]} />
              <div className="grid items-end gap-3 sm:grid-cols-[1fr_160px_auto]">
                <Field label="Kind"><NativeSelect value={a.category} onChange={(e) => setA({ ...a, category: e.target.value })}><option value="">Choose…</option>
                  {s.accounts.map((r) => <option key={r.category} value={r.category}>{r.categoryName}</option>)}</NativeSelect></Field>
                <Field label="Account code"><Input value={a.code} maxLength={8} onChange={(e) => setA({ ...a, code: e.target.value })} /></Field>
                <Button variant="primary" size="sm" disabled={!a.category} loading={account.isPending} onClick={() => account.mutate(undefined)}>Save account</Button>
              </div>
            </Block>
          ) : null}
        </div>
      )}
    </Dialog>
  );
}
