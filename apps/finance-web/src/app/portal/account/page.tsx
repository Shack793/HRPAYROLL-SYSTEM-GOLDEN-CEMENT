"use client";

import { Badge, Card, CardHeader, compactMoney, date, humanize, money, Sheet, Skeleton, StatCard, StatGrid, StatusBadge, toNumber, tonnes } from "@pms/ui";
import { Banknote, Download, FileText, Layers } from "lucide-react";
import * as React from "react";
import { parseAsStringLiteral, useQueryState } from "nuqs";
import { type AccountInvoice, AccountRecords, type AccountReceipt, type AccountStatement, type AccountSummary } from "@/components/account-view";
import { AccountHeader, ActivityList, type ActivityItem, Breakdown, MonthlyChart, monthName, SPLIT } from "@/components/account/parts";
import { MiniTable } from "@/components/toolbar";
import { DistributorExpenses } from "@/components/portal/expenses";
import { useApi } from "@/lib/api";
import { BilledWeight } from "@/components/sales/weights";

type PortalInvoice = {
  id: string; invoice_no: string; invoice_date: string; due_date: string; subtotal: string; tax_total: string; total: string; balance: string; status: string;
  document_id: string | null; evat_reference: string | null;
  lines: {
    description: string; quantity: string; uom: string; tonnes: string | null; unit_price: string; net_amount: string; tax_amount: string; line_total: string;
    source_ref: string; delivery_date: string; vehicle: string | null; weighbridge_ticket: string | null; net_kg: string | null; truck: boolean | null;
  }[];
  taxes: { component: string; rate: string; amount: string }[];
  payments: { receipt_no?: string; amount: string; received_at?: string; kind?: string }[];
};
type Overview = {
  ageing: { current: string; d1_30: string; d31_60: string; d61_plus: string; oldest_days: number };
  monthly: { month: string; billed: string; paid: string; tonnes: string }[];
  averageDaysToPay: string | null;
  timeline: { type: "INVOICE" | "RECEIPT" | "APPLIED"; at: string; ref: string; amount: string | null; detail: string | null; id: string; doc?: string | null }[];
};

const doc = (id: string) => `/api/bff/api/v1/portal/documents/${id}`;
const TABS = ["invoices", "payments", "statement", "expenses"] as const;
const today = () => new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Accra" }).format(new Date());
const daysLate = (due: string) => Math.round((Date.parse(today()) - Date.parse(due.slice(0, 10))) / 86_400_000);
const isOpen = (i: AccountInvoice) => toNumber(i.balance) > 0 && i.status !== "VOID";

/** Which invoices a card, an age or a month shows. */
const AGE: Record<string, { label: string; test: (i: AccountInvoice) => boolean }> = {
  open: { label: "to pay", test: isOpen },
  overdue: { label: "past due", test: (i) => isOpen(i) && daysLate(i.due_date) > 0 },
  current: { label: "not yet due", test: (i) => isOpen(i) && daysLate(i.due_date) <= 0 },
  d1_30: { label: "1–30 days past due", test: (i) => isOpen(i) && daysLate(i.due_date) >= 1 && daysLate(i.due_date) <= 30 },
  d31_60: { label: "31–60 days past due", test: (i) => isOpen(i) && daysLate(i.due_date) >= 31 && daysLate(i.due_date) <= 60 },
  d61_plus: { label: "over 60 days past due", test: (i) => isOpen(i) && daysLate(i.due_date) > 60 },
};

export default function PortalAccount() {
  const [tab, setTab] = useQueryState("tab", parseAsStringLiteral(TABS).withDefault("invoices"));
  const summary = useApi<AccountSummary>("/api/v1/portal/summary");
  const overview = useApi<Overview>("/api/v1/portal/overview");
  const invoices = useApi<AccountInvoice[]>("/api/v1/portal/invoices");
  const receipts = useApi<AccountReceipt[]>("/api/v1/portal/receipts");
  const statement = useApi<AccountStatement>("/api/v1/portal/statement");
  const [open, setOpen] = React.useState<string | null>(null);
  const [age, setAge] = React.useState<string | null>(null);
  const [month, setMonth] = React.useState<string | null>(null);
  const records = React.useRef<HTMLDivElement>(null);
  const show = (a: string | null, m: string | null) => {
    setAge(a); setMonth(m);
    if (a || m) { setTab("invoices"); requestAnimationFrame(() => records.current?.scrollIntoView({ behavior: "smooth", block: "nearest" })); }
  };

  if (!summary.data) return <div className="grid gap-4"><Skeleton className="h-16 w-1/2" /><Skeleton className="h-32" /><Skeleton className="h-72" /></div>;
  const s = summary.data;
  const b = s.balances;
  const o = overview.data;
  const account = s.customer.accountType === "ACCOUNT";
  const overdue = toNumber(b.overdue);
  const limit = toNumber(b.creditLimit);
  const ageing = o ? [
    { key: "current", label: "Not yet due", value: toNumber(o.ageing.current), color: "var(--accent)" },
    { key: "d1_30", label: "1–30 days past due", value: toNumber(o.ageing.d1_30), color: "var(--age-1)" },
    { key: "d31_60", label: "31–60 days past due", value: toNumber(o.ageing.d31_60), color: "var(--age-2)" },
    { key: "d61_plus", label: "Over 60 days past due", value: toNumber(o.ageing.d61_plus), color: "var(--age-3)" },
  ] : [];
  const filter = age || month ? {
    label: `Invoices${age ? ` ${AGE[age].label}` : ""}${month ? ` from ${monthName(month, true)}` : ""}`,
    test: (i: AccountInvoice) => (!age || AGE[age].test(i)) && (!month || i.invoice_date.slice(0, 7) === month),
  } : null;
  const activity: ActivityItem[] = (o?.timeline ?? []).map((t, i) => {
    if (t.type === "APPLIED") {
      const withdrawn = t.detail === "withdrawn";
      return {
        key: `${t.type}-${t.id}-${i}`, at: t.at, icon: <Layers />, tone: withdrawn ? "bad" : "good",
        title: <><span className="font-mono text-[12px]">{t.ref}</span> <span className="text-muted">{withdrawn ? "Credit applied, then withdrawn" : `Credit applied · ${t.detail ?? ""}`}</span></>,
        amount: t.amount ? money(t.amount) : null,
        onClick: t.doc ? () => window.open(doc(t.doc!), "_blank", "noopener") : undefined,
      };
    }
    const reversed = t.type === "RECEIPT" && t.detail === "reversed";
    return {
    key: `${t.type}-${t.id}-${i}`, at: t.at,
    icon: t.type === "RECEIPT" ? <Banknote /> : <FileText />, tone: reversed ? "bad" : t.type === "RECEIPT" ? "good" : "accent",
    title: <><span className="font-mono text-[12px]">{t.ref}</span> <span className="text-muted">{reversed ? "Payment reversed" : t.type === "RECEIPT" ? `Payment · ${t.detail ?? ""}` : humanize(t.detail)}</span></>,
    amount: t.amount ? money(t.amount) : null,
    onClick: t.type === "INVOICE" ? () => setOpen(t.id) : () => setTab("payments"),
  }; });

  return (
    <div className="grid gap-6">
      <AccountHeader code={`Distributor ${s.customer.code}`} title={s.customer.name}
        badges={<Badge tone={account ? "accent" : "violet"} dot={false}>{account ? `On credit · ${s.customer.termsDays} days` : humanize(s.customer.accountType)}</Badge>}
        subtitle="Your invoices, payments and statement with Golden Cement">
        <a href="/api/bff/api/v1/portal/statement.pdf" target="_blank" rel="noopener" className="inline-flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-3 text-[13px] font-medium hover:border-border-strong"><Download className="size-4" />Statement PDF</a>
      </AccountHeader>

      <StatGrid>
        {account ? (
          <StatCard label="You owe" value={toNumber(b.owed)} money onClick={toNumber(b.owed) > 0 ? () => show(age === (overdue > 0 ? "overdue" : "open") ? null : overdue > 0 ? "overdue" : "open", null) : undefined}
            active={age === "overdue" || age === "open"}
            sub={overdue > 0 ? <span className="text-bad">{money(b.overdue)} past due{o ? ` · oldest ${o.ageing.oldest_days} day${o.ageing.oldest_days === 1 ? "" : "s"}` : ""}</span>
              : `Nothing past due${b.next_due ? ` · next due ${date(b.next_due)}` : ""}`} />
        ) : (
          <StatCard label="Your prepaid balance" value={toNumber(b.credit)} money tone={toNumber(b.credit) > 0 ? "violet" : undefined} sub="Ready to load against" />
        )}
        {account ? (
          <StatCard label="Credit available" value={toNumber(b.available)} money tone={toNumber(b.available) < 0 ? "bad" : undefined}
            meter={limit > 0 && b.exposure !== undefined ? (toNumber(b.exposure) / limit) * 100 : null}
            sub={`Limit ${money(b.creditLimit, { decimals: false })} · ${s.customer.termsDays}-day terms`} />
        ) : (
          <StatCard label="Set aside for loading" value={toNumber(b.reserved)} money sub="Held for trucks being loaded" />
        )}
        {account ? (
          <StatCard label="Paid in advance" value={toNumber(b.credit)} money tone={toNumber(b.credit) > 0 ? "violet" : undefined}
            onClick={() => setTab("payments")} sub={toNumber(b.credit) > 0 ? "Applied to your next invoices" : "Nothing paid ahead"} />
        ) : (
          <StatCard label="Invoices to pay" value={b.open_invoices} onClick={b.open_invoices ? () => show(age === "open" ? null : "open", null) : undefined} active={age === "open"}
            sub={b.open_invoices ? `${money(b.owed)} outstanding` : "Nothing outstanding"} />
        )}
        <StatCard label="You pay in" value={o?.averageDaysToPay ? Math.round(toNumber(o.averageDaysToPay)) : null} suffix="days" sub="On average, from invoice to payment" />
      </StatGrid>

      <div className={SPLIT}>
        <Card>
          <CardHeader title="Twelve months" description="Billed and paid each month. Click a month to see its invoices." />
          {o ? (
            <MonthlyChart rows={o.monthly.map((m) => ({ month: m.month, billed: toNumber(m.billed), paid: toNumber(m.paid), tonnes: toNumber(m.tonnes) }))}
              series={[{ key: "billed", label: "Billed", color: "var(--chart-1)" }, { key: "paid", label: "Paid", color: "var(--chart-2)" }]}
              format={(v) => money(v)} axisFormat={(v) => compactMoney(v, false)} extra={[{ key: "tonnes", label: "Tonnes", format: (v) => tonnes(v) }]}
              onMonth={(m) => show(age, month === m ? null : m)} picked={month} />
          ) : <Skeleton className="mx-5 mb-5 h-[250px]" />}
        </Card>
        <Card>
          <CardHeader title="What you owe, by age" description="Click a row to see those invoices" />
          {!o ? <Skeleton className="mx-5 mb-5 h-40" /> : ageing.some((a) => a.value > 0) ? (
            <Breakdown parts={ageing} format={(v) => money(v)} onPick={(k) => show(k, month)} picked={age} />
          ) : <p className="px-5 pb-5 text-[13px] text-muted">Nothing owed. Thank you.</p>}
        </Card>
      </div>

      <div className={SPLIT}>
        <div ref={records} className="min-w-0 scroll-mt-20">
          <AccountRecords invoices={invoices.data ?? []} receipts={receipts.data ?? []} statement={statement.data} docBase={doc("")}
            statementPdf="/api/bff/api/v1/portal/statement.pdf" onInvoice={setOpen} tab={tab} onTabChange={(t) => setTab(t as (typeof TABS)[number])}
            extraTabs={[{ value: "expenses", label: "Expenses" }]} filter={filter} onClearFilter={() => show(null, null)}>
            {tab === "expenses" ? <DistributorExpenses /> : null}
          </AccountRecords>
        </div>
        <ActivityList items={activity} empty={o ? "No invoices or payments yet." : "Loading…"} />
      </div>
      <p className="text-center text-[12.5px] text-faint">Pay by bank transfer or mobile money and quote your invoice number, or your customer code {s.customer.code}. Payments show here once received.</p>
      <InvoiceDetail id={open} onClose={() => setOpen(null)} />
    </div>
  );
}

function InvoiceDetail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const { data: i } = useApi<PortalInvoice>(id ? `/api/v1/portal/invoices/${id}` : null);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? <span className="flex items-center gap-2.5">{i.invoice_no} <StatusBadge status={i.status} /></span> : "Invoice"}
      subtitle={i ? `Dated ${date(i.invoice_date)} · due ${date(i.due_date)}` : null}
      actions={i?.document_id ? <a href={doc(i.document_id)} target="_blank" rel="noopener" className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border bg-surface px-3 text-[13px] font-medium hover:border-border-strong"><FileText className="size-4" />PDF</a> : null}>
      {!i ? <Skeleton className="h-64" /> : (
        <div className="grid gap-5">
          <div className="rounded-xl border border-border bg-surface p-4 shadow-card">
            <p className="text-[12px] text-muted">{toNumber(i.balance) > 0 ? "To pay" : "Paid"}</p>
            <p className="text-[28px] font-semibold tabular text-ink">{money(toNumber(i.balance) > 0 ? i.balance : i.total)}</p>
            {i.evat_reference ? <p className="text-[12px] text-muted">GRA E-VAT {i.evat_reference}</p> : null}
          </div>
          <MiniTable rows={i.lines} cols={[
            { h: "Delivery", c: (l) => <div><p className="font-mono text-[12px]">{l.source_ref}</p><p className="text-[11.5px] text-faint">{date(l.delivery_date)}</p></div> },
            { h: "Product", c: (l) => <div><p>{l.description}</p><BilledWeight line={l} /></div> },
            { h: "Quantity", right: true, c: (l) => <span>{toNumber(l.quantity).toLocaleString("en-GH")} {l.uom.toLowerCase()}{l.tonnes ? <span className="block text-[11.5px] text-faint">{tonnes(l.tonnes, true)}</span> : null}</span> },
            { h: "Total", right: true, c: (l) => money(l.line_total) },
          ]} />
          <div className="ml-auto grid w-full max-w-xs gap-1.5 text-[13px]">
            <div className="flex justify-between"><span className="text-muted">Before tax</span><span className="tabular">{money(i.subtotal)}</span></div>
            {i.taxes.map((t) => <div key={t.component} className="flex justify-between text-muted"><span>{t.component} {toNumber(t.rate)}%</span><span className="tabular">{money(t.amount)}</span></div>)}
            <div className="flex justify-between border-t border-border pt-2 text-[15px] font-semibold text-ink"><span>Total</span><span className="tabular">{money(i.total)}</span></div>
          </div>
        </div>
      )}
    </Sheet>
  );
}
