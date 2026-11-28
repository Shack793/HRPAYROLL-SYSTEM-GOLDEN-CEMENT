"use client";

import type { PriceList, PriceListDetail, Product, TaxCode } from "@pms/api-client";
import {
  Badge, Button, Card, CardHeader, cn, date, dateTime, Dialog, Field, humanize, Input, money, NativeSelect, PageHeader, Segmented, Sheet,
  Skeleton, StatusBadge, Textarea, toNumber,
} from "@pms/ui";
import { Calculator, Plus, Tags } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { MiniTable, today, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type TaxPreview = { taxCode: string; net: string; lines: { component: string; rate: string; base: string; amount: string }[]; totalTax: string };
type Quote = { sku: string; uom: string; quantity: string; unitPrice: string; net: string; taxCode: string; priceListCode: string; description: string };
type Item = { id: string; sku: string; productName: string; uom: string; minQty: string; unitPrice: string; taxCode: string | null; validFrom: string; validTo: string | null };
type Change = { id: string; changeNo: string; effectiveFrom: string; items: string; reason: string; status: string; requestedName: string; createdAt: string };

export default function PricingPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("lists"));
  const [open, setOpen] = useQueryState("list");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const lists = useApi<PriceList[]>("/api/v1/pricing/price-lists");
  const products = useApi<Product[]>("/api/v1/pricing/products");
  const taxes = useApi<TaxCode[]>("/api/v1/pricing/tax-codes");

  return (
    <>
      <PageHeader title="Prices and tax" />
      <div className="mb-5 flex flex-wrap items-center gap-2.5">
        <Segmented value={tab} onChange={setTab} options={[{ value: "lists", label: "Price lists" }, { value: "products", label: "Products" }, { value: "tax", label: "Tax" }, { value: "quote", label: "Quote" }]} />
        {tab === "lists" || tab === "products" ? <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder={tab === "lists" ? "Price list, segment or distributor" : "Product, SKU or category"} /> : null}
      </div>
      {tab === "lists" ? (
        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {(lists.data ?? []).filter((l) => matchesQuery(q, l.name, l.code, l.segment, l.customerName)).map((l) => (
            <button key={l.id} type="button" onClick={() => setOpen(l.id!)} className="grid gap-2 rounded-xl border border-border bg-surface p-4 text-left shadow-card transition-[transform,border-color] hover:-translate-y-0.5 hover:border-border-strong">
              <div className="flex items-start justify-between gap-3">
                <div><p className="font-semibold text-ink">{l.name}</p><p className="font-mono text-[12px] text-faint">{l.code}</p></div>
                <StatusBadge status={l.status} />
              </div>
              <p className="text-[13px] text-muted">{l.customerName ? `Contract price for ${l.customerName}` : l.segment ? `Every ${humanize(l.segment).toLowerCase()}` : "Everyone"} · priority {l.priority}</p>
              <div className="flex gap-2 text-[12px]"><Badge tone="accent" dot={false}>{l.pricesInForce} prices in force</Badge>{l.pendingChanges ? <Badge tone="warn">{l.pendingChanges} change awaiting approval</Badge> : null}</div>
            </button>
          ))}
          {lists.isLoading ? [0, 1, 2].map((i) => <Skeleton key={i} className="h-32" />) : null}
        </div>
      ) : null}
      {tab === "products" ? (
        <Card className="p-4">
          <MiniTable rows={(products.data ?? []).filter((p) => matchesQuery(q, p.name, p.sku, p.category, p.taxCode))} cols={[
            { h: "Product", c: (p) => <div><p className="font-medium">{p.name}</p><p className="font-mono text-[11.5px] text-faint">{p.sku}</p></div> },
            { h: "Category", c: (p) => <span className="text-muted">{humanize(p.category)}</span> },
            { h: "Sold by", c: (p) => <span className="text-muted">{humanize(p.baseUom)}{toNumber(p.kgPerUnit) ? ` · ${toNumber(p.kgPerUnit)} kg` : ""}</span> },
            { h: "Tax", c: (p) => <Badge dot={false}>{p.taxCode}</Badge> },
            { h: "Revenue account", c: (p) => <span className="text-muted">{humanize(p.revenuePurpose)}</span> },
            { h: "Owned by", c: (p) => <span className="text-[12px] text-faint">{p.source === "PRODUCTS" ? "Products module" : humanize(p.source)}</span> },
            { h: "", c: (p) => <StatusBadge status={p.active ? "ACTIVE" : "CLOSED"} /> },
          ]} />
          <p className="mt-3 text-[12.5px] text-muted">The product list is kept by the products module and synchronised here. Prices belong to finance.</p>
        </Card>
      ) : null}
      {tab === "tax" ? <TaxTab codes={taxes.data} /> : null}
      {tab === "quote" ? <QuoteTab products={products.data ?? []} /> : null}
      <ListSheet id={open} onClose={() => setOpen(null)} products={products.data ?? []} canEdit={can("PRICING_EDIT")} />
    </>
  );
}

function ListSheet({ id, onClose, products, canEdit }: { id: string | null; onClose: () => void; products: Product[]; canEdit: boolean }) {
  const { data } = useApi<PriceListDetail>(id ? `/api/v1/pricing/price-lists/${id}` : null);
  const [changing, setChanging] = React.useState(false);
  const l = data?.list;
  const items = (data?.items ?? []) as unknown as Item[];
  const changes = (data?.changes ?? []) as unknown as Change[];
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} width="max-w-3xl" title={l?.name ?? "Price list"} subtitle={l ? `${l.code} · ${l.currency} · priority ${l.priority}` : null}
      actions={canEdit && l?.status === "ACTIVE" ? <Button size="sm" variant="primary" onClick={() => setChanging(true)}><Plus />Change prices</Button> : null}>
      {!data ? <Skeleton className="h-64" /> : (
        <div className="grid gap-6">
          <MiniTable rows={items} cols={[
            { h: "Product", c: (i) => <div><p className="font-medium">{i.productName}</p><p className="font-mono text-[11px] text-faint">{i.sku}</p></div> },
            { h: "Per", c: (i) => <span className="text-muted">{humanize(i.uom)}{toNumber(i.minQty) ? `, ${toNumber(i.minQty)}+` : ""}</span> },
            { h: "From", c: (i) => <span className="text-muted">{date(i.validFrom)}{i.validTo ? ` to ${date(i.validTo)}` : ""}</span> },
            { h: "Price, before tax", right: true, c: (i) => <span className="font-semibold">{money(i.unitPrice)}</span> },
          ]} />
          <div className="grid gap-2">
            <p className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Changes</p>
            {changes.length ? changes.map((c) => {
              const parsed = JSON.parse(c.items || "[]") as { sku: string; unitPrice: string; uom: string }[];
              return (
                <div key={c.id} className="rounded-xl border border-border bg-surface p-3.5 text-[13px]">
                  <div className="flex items-center justify-between gap-3"><span className="font-mono text-[12px]">{c.changeNo}</span><StatusBadge status={c.status} /></div>
                  <p className="mt-1 text-fg">From {date(c.effectiveFrom)}: {parsed.map((p) => `${p.sku} ${money(p.unitPrice)}/${p.uom.toLowerCase()}`).join(", ")}</p>
                  <p className="text-muted">{c.reason} · {c.requestedName}, {dateTime(c.createdAt)}</p>
                </div>
              );
            }) : <p className="text-[13px] text-muted">No changes requested.</p>}
          </div>
        </div>
      )}
      {id ? <ChangeDialog open={changing} onClose={() => setChanging(false)} listId={id} current={items} products={products} /> : null}
    </Sheet>
  );
}

function ChangeDialog({ open, onClose, listId, current, products }: { open: boolean; onClose: () => void; listId: string; current: Item[]; products: Product[] }) {
  const [effective, setEffective] = React.useState(today(1));
  const [reason, setReason] = React.useState("");
  const [rows, setRows] = React.useState<{ sku: string; uom: string; unitPrice: string; old?: string }[]>([]);
  React.useEffect(() => { if (open) setRows(current.filter((i) => !i.validTo).map((i) => ({ sku: i.sku, uom: i.uom, unitPrice: toNumber(i.unitPrice).toFixed(2), old: i.unitPrice }))); }, [open, current]);
  const changed = rows.filter((r) => toNumber(r.unitPrice) > 0 && toNumber(r.unitPrice) !== toNumber(r.old));
  const m = useAction(() => api(`/api/v1/pricing/price-lists/${listId}/changes`, { body: { effectiveFrom: effective, reason, items: changed.map((r) => ({ sku: r.sku, uom: r.uom, minQty: 0, unitPrice: r.unitPrice, taxCode: null })) } }), {
    success: "Price change sent for approval", invalidate: ["/api/v1/pricing", "/api/v1/approvals"], onSuccess: onClose,
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl" title="Change prices" 
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!changed.length || reason.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Send {changed.length} change{changed.length === 1 ? "" : "s"} for approval</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-[180px_1fr]">
          <Field label="Effective from"><Input type="date" value={effective} min={today()} onChange={(e) => setEffective(e.target.value)} /></Field>
          <Field label="Reason"><Input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Clinker import cost up 8% from December" /></Field>
        </div>
        <div className="rounded-xl border border-border">
          {rows.map((r, i) => {
            const p = products.find((x) => x.sku === r.sku);
            const diff = r.old ? ((toNumber(r.unitPrice) - toNumber(r.old)) / toNumber(r.old)) * 100 : 0;
            return (
              <div key={r.sku + r.uom} className="flex items-center gap-3 border-b border-border px-3 py-2 text-[13px] last:border-0">
                <span className="min-w-0 flex-1 truncate">{p?.name ?? r.sku} <span className="text-faint">per {r.uom.toLowerCase()}</span></span>
                <span className="w-28 text-right tabular text-muted">{money(r.old)}</span>
                <input value={r.unitPrice} inputMode="decimal" aria-label={`New price for ${r.sku}`} onChange={(e) => setRows((rs) => rs.map((x, j) => (j === i ? { ...x, unitPrice: e.target.value.replace(/[^0-9.]/g, "") } : x)))}
                  className="h-8 w-28 rounded-md border border-border bg-surface px-2 text-right tabular outline-none focus:border-accent" />
                <span className={cn("w-16 text-right text-[12px] tabular", diff > 0 ? "text-warn" : diff < 0 ? "text-good" : "text-faint")}>{diff ? `${diff > 0 ? "+" : ""}${diff.toFixed(1)}%` : "—"}</span>
              </div>
            );
          })}
        </div>
      </div>
    </Dialog>
  );
}

function TaxTab({ codes }: { codes?: TaxCode[] }) {
  const [code, setCode] = React.useState("STD");
  const [net, setNet] = React.useState("10000");
  const preview = useApi<TaxPreview>("/api/v1/pricing/tax-preview", { taxCode: code, net: toNumber(net).toFixed(2) });
  return (
    <div className="grid gap-4 xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <div className="grid gap-3">
        {(codes ?? []).map((t) => {
          const comps = (t.components ?? []) as unknown as { component: string; rate: string; compound: boolean }[];
          const effective = comps.reduce((s, c) => (c.compound ? s + toNumber(c.rate) * (1 + s / 100) : s + toNumber(c.rate)), 0);
          return (
            <div key={t.code} className={cn("grid gap-2 rounded-xl border bg-surface p-4 shadow-card", t.active ? "border-border" : "border-border opacity-60")}>
              <div className="flex items-start justify-between gap-3">
                <div><p className="font-semibold text-ink">{t.name} <span className="font-mono text-[12px] text-faint">{t.code}</span></p><p className="text-[12.5px] text-muted">{t.description}</p></div>
                <span className="text-[20px] font-semibold tabular text-ink">{effective.toFixed(effective % 1 ? 1 : 0)}%</span>
              </div>
              <div className="flex flex-wrap gap-1.5">{comps.map((c) => <Badge key={c.component} tone={c.compound ? "violet" : "neutral"} dot={false}>{c.component} {toNumber(c.rate)}%{c.compound ? " on top" : ""}</Badge>)}</div>
            </div>
          );
        })}
        <p className="text-[12.5px] text-muted">From 1 January 2026 (VAT Act 2025, Act 1151) VAT, NHIL and GETFund are all charged on the same base, 20% in total, and the COVID-19 levy no longer applies. Invoices dated earlier keep the rules of their date.</p>
      </div>
      <Card>
        <CardHeader title="Work it out" />
        <div className="grid gap-4 px-5 pb-5">
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Tax code"><NativeSelect value={code} onChange={(e) => setCode(e.target.value)}>{(codes ?? []).map((t) => <option key={t.code} value={t.code}>{t.name}</option>)}</NativeSelect></Field>
            <Field label="Amount before tax"><Input value={net} inputMode="decimal" onChange={(e) => setNet(e.target.value.replace(/[^0-9.]/g, ""))} className="text-right tabular" /></Field>
          </div>
          <div className="grid gap-1.5 rounded-xl bg-surface-2 p-4 text-[13.5px]">
            <div className="flex justify-between"><span className="text-muted">Net</span><span className="tabular">{money(net)}</span></div>
            {(preview.data?.lines ?? []).map((l) => <div key={l.component} className="flex justify-between text-muted"><span>{l.component} {toNumber(l.rate)}% on {money(l.base, { symbol: false })}</span><span className="tabular">{money(l.amount)}</span></div>)}
            <div className="mt-1 flex justify-between border-t border-border pt-2 text-[16px] font-semibold text-ink"><span>Total</span><span className="tabular">{money(toNumber(net) + toNumber(preview.data?.totalTax))}</span></div>
          </div>
        </div>
      </Card>
    </div>
  );
}

function QuoteTab({ products }: { products: Product[] }) {
  const [c, setC] = React.useState<PickedCustomer | null>(null);
  const [sku, setSku] = React.useState("CEM-II-42.5R-50KG");
  const [qty, setQty] = React.useState("600");
  const p = products.find((x) => x.sku === sku);
  const quote = useApi<Quote>(c && p ? "/api/v1/pricing/quote" : null, { customerId: c?.id, sku, uom: p?.baseUom, quantity: qty });
  const tax = useApi<TaxPreview>(quote.data ? "/api/v1/pricing/tax-preview" : null, { taxCode: quote.data?.taxCode, net: quote.data?.net });
  return (
    <Card className="max-w-2xl p-5">
      <div className="mb-4 flex items-center gap-2 text-[14px] font-semibold text-ink"><Calculator className="size-4 text-muted" />What would this distributor pay?</div>
      <div className="grid gap-4">
        <Field label="Distributor"><CustomerPicker value={c} onChange={setC} /></Field>
        <div className="grid gap-4 sm:grid-cols-[1fr_140px]">
          <Field label="Product"><NativeSelect value={sku} onChange={(e) => setSku(e.target.value)}>{products.filter((x) => x.active).map((x) => <option key={x.sku} value={x.sku}>{x.name}</option>)}</NativeSelect></Field>
          <Field label={`Quantity (${p?.baseUom?.toLowerCase() ?? ""})`}><Input value={qty} inputMode="decimal" onChange={(e) => setQty(e.target.value)} className="text-right tabular" /></Field>
        </div>
        {quote.error ? <p className="rounded-lg bg-bad-soft px-3 py-2 text-[13px] text-bad">{quote.error.message}</p> : null}
        {quote.data ? (
          <div className="grid gap-1.5 rounded-xl bg-surface-2 p-4 text-[13.5px] animate-in fade-in-0">
            <p className="mb-1 text-[12px] text-muted">From price list <span className="font-mono">{quote.data.priceListCode}</span> at {money(quote.data.unitPrice)} per {quote.data.uom.toLowerCase()}</p>
            <div className="flex justify-between"><span className="text-muted">Net</span><span className="tabular">{money(quote.data.net)}</span></div>
            {(tax.data?.lines ?? []).map((l) => <div key={l.component} className="flex justify-between text-muted"><span>{l.component}</span><span className="tabular">{money(l.amount)}</span></div>)}
            <div className="mt-1 flex justify-between border-t border-border pt-2 text-[17px] font-semibold text-ink"><span>Total</span><span className="tabular">{money(toNumber(quote.data.net) + toNumber(tax.data?.totalTax))}</span></div>
          </div>
        ) : <p className="text-[13px] text-muted"><Tags className="mr-1 inline size-4" />Choose a distributor to see their price.</p>}
      </div>
    </Card>
  );
}
