"use client";

import {
  Button, Card, CardHeader, compactMoney, money, number, paymentMethod, pctChange, relative, Ring, SegmentedBar, Skeleton,
  StatCard as BaseStatCard, toNumber, tonnes,
} from "@pms/ui";
import {
  ArrowRight, Banknote, Ban, Check, ClipboardCheck, FileText, Inbox, Landmark, PackageCheck, Plus, Receipt, RotateCcw, ShieldCheck, Truck, TriangleExclamationPoint, Wallet,
} from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { DailyChart } from "@/components/daily-chart";
import { CommandClock } from "@/components/command-clock";
import { useApi } from "@/lib/api";
import { type Activity, useLive } from "@/lib/live";
import { canAccessPage } from "@/lib/access";
import { useCan, useMe } from "@/lib/me";

type Snapshot = {
  asAt: string;
  billed: { count: number; amount: string; yesterday: string; mtd: string; prev_mtd: string };
  collected: { count: number; amount: string; yesterday: string; mtd: string; prev_mtd: string; byMethod: { method: string; count: number; amount: string }[] };
  collectionRate: string | null;
  dispatched: { tonnes: string; bags: string; bulk_tonnes: string; deliveries: number; yesterday: string; mtd: string };
  receivables: { total: string; current: string; d1_30: string; d31_60: string; d61_90: string; d90_plus: string; overdue: string; lastWeek: string; overdue_customers: number };
  series: { labels: string[]; billed: string[]; collected: string[]; tonnes: string[] };
  daily: { day: string; billed: string; collected: string; tonnes: string }[];
  attention: Record<string, number | string>;
  topDebtors: { id: string; code: string; name: string; balance: string; overdue: string | null; credit_limit: string }[];
  activity: { type: string; at: string; ref: string | null; party: string; amount: string | null; id: string; detail: string | null }[];
};

const nums = (a?: string[]) => (a ?? []).map(Number);

export default function CommandCentre() {
  const router = useRouter();
  const can = useCan();
  const me = useMe();
  const { data, isLoading } = useApi<Snapshot>("/api/v1/command-centre", undefined, { refetchInterval: 120_000 });
  const today = new Date().toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "Africa/Accra" });

  return (
    <div className="grid gap-6">
      <div className="overview-hero flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="mb-1 text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{today}</p>
          <h1 className="text-[28px] font-semibold leading-tight">Command centre</h1>
        </div>
        <div className="ml-auto flex flex-wrap items-center justify-end gap-4 max-sm:w-full max-sm:justify-start">
          <div className="flex flex-wrap gap-2">
          {can("EXECUTIVE_VIEW") ? <Link href="/executive" className="inline-flex h-9 items-center gap-2 rounded-lg border border-border bg-surface px-3 text-[13px] font-semibold text-accent hover:bg-accent-soft">Executive cockpit<ArrowRight className="size-4" /></Link> : null}
          {can("RECEIPTS_RECORD") ? <Button onClick={() => router.push("/receivables/receipts?new=1")}><Receipt />Record receipt</Button> : null}
          {can("BILLING_RUN") ? <Button variant="primary" onClick={() => router.push("/billing/runs?new=1")}><Plus />Billing run</Button> : null}
          </div>
          <CommandClock />
        </div>
      </div>

      {["/billing/unbilled", "/billing/invoices", "/receivables/receipts", "/banking"].some(href => canAccessPage(me, href)) ? <div className="workflow-strip" aria-label="Operations shortcuts">
        {[{ href: "/billing/unbilled", label: "Deliveries", step: "01 · Dispatch", icon: <Truck /> }, { href: "/billing/invoices", label: "Invoices", step: "02 · Bill", icon: <FileText /> }, { href: "/receivables/receipts", label: "Receipts", step: "03 · Collect", icon: <Receipt /> }, { href: "/banking", label: "Reconciliation", step: "04 · Match", icon: <Landmark /> }].filter((item) => canAccessPage(me, item.href)).map((item) => <Link textOnly key={item.href} href={item.href} className="workflow-step">{item.icon}<span><small>{item.step}</small><strong>{item.label}</strong></span><ArrowRight className="ml-auto opacity-40" /></Link>)}
      </div> : null}

      {isLoading || !data ? <SkeletonGrid /> : <Figures data={data} onNavigate={(h) => router.push(h)} />}

      {data ? (
        <div className="grid gap-4 xl:grid-cols-[minmax(0,1.65fr)_minmax(0,1fr)]">
          <Card>
            <CardHeader title="Last 30 days" />
            <div className="px-5 pb-5"><DailyChart data={data.daily} /></div>
          </Card>
          <MonthToDate data={data} />
        </div>
      ) : null}

      {data ? (
        <div className="grid gap-4 lg:grid-cols-2 2xl:grid-cols-3">
          <Attention data={data} />
          <TopDebtors data={data} />
          <ActivityFeed initial={data.activity} />
        </div>
      ) : null}
    </div>
  );
}

function Figures({ data, onNavigate }: { data: Snapshot; onNavigate: (href: string) => void }) {
  const r = data.receivables;
  const ageing = [
    { label: "Current", value: toNumber(r.current), color: "var(--accent)" },
    { label: "1–30d", value: toNumber(r.d1_30), color: "var(--age-1)" },
    { label: "31–60d", value: toNumber(r.d31_60), color: "var(--age-2)" },
    { label: "60d+", value: toNumber(r.d61_90) + toNumber(r.d90_plus), color: "var(--age-3)" },
  ];
  const methods = data.collected.byMethod.slice(0, 3).map((m) => `${paymentMethod(m.method)} ${compactMoney(m.amount, false)}`).join(" · ");
  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      <StatCard label="Billed today" icon={<FileText />} prefix="GH₵" value={toNumber(data.billed.amount)}
        delta={pctChange(data.billed.amount, data.billed.yesterday)} deltaLabel="vs this time yesterday"
        sub={`${data.billed.count} invoice${data.billed.count === 1 ? "" : "s"} issued`}
        trend={nums(data.series.billed)} trendLabels={data.series.labels} trendFormat={(v) => money(v)}
        href="/billing/invoices" onNavigate={onNavigate} />
      <StatCard label="Collected today" icon={<Banknote />} prefix="GH₵" value={toNumber(data.collected.amount)}
        delta={pctChange(data.collected.amount, data.collected.yesterday)} deltaLabel="vs this time yesterday"
        sub={data.collected.count ? `${data.collected.count} receipts · ${methods}` : "No receipts yet today"}
        trend={nums(data.series.collected)} trendLabels={data.series.labels} trendFormat={(v) => money(v)}
        href="/receivables/receipts" onNavigate={onNavigate} />
      <StatCard label="Owed by distributors" icon={<Wallet />} prefix="GH₵" value={toNumber(r.total)}
        delta={pctChange(r.total, r.lastWeek)} deltaLabel="vs a week ago" upIsGood={false}
        sub={<span><span className="font-medium text-bad">{compactMoney(r.overdue)}</span> overdue · {r.overdue_customers} customers</span>}
        href="/reports/aged-receivables" onNavigate={onNavigate}
        footer={
          <div className="mt-1 grid gap-2">
            <SegmentedBar parts={ageing} />
            <div className="grid grid-cols-2 gap-x-3 gap-y-0.5 text-[11.5px] text-muted">
              {ageing.map((a) => (
                <span key={a.label} className="flex items-center gap-1.5">
                  <span className="size-2 rounded-[2px]" style={{ background: a.color }} />
                  {a.label}
                  <span className="ml-auto font-medium text-fg tabular">{compactMoney(a.value, false)}</span>
                </span>
              ))}
            </div>
          </div>
        } />
      <StatCard label="Dispatched today" icon={<Truck />} value={toNumber(data.dispatched.tonnes)} decimals={1} suffix="t"
        delta={pctChange(data.dispatched.tonnes, data.dispatched.yesterday)} deltaLabel="vs this time yesterday"
        sub={`${number(data.dispatched.bags)} bags · ${tonnes(data.dispatched.bulk_tonnes)} bulk · ${data.dispatched.deliveries} trucks`}
        trend={nums(data.series.tonnes)} trendLabels={data.series.labels} trendFormat={(v) => tonnes(v)}
        href="/billing/unbilled" onNavigate={onNavigate} />
    </div>
  );
}

function MonthToDate({ data }: { data: Snapshot }) {
  const rate = data.collectionRate == null ? null : toNumber(data.collectionRate);
  const billedChange = pctChange(data.billed.mtd, data.billed.prev_mtd);
  const collectedChange = pctChange(data.collected.mtd, data.collected.prev_mtd);
  const month = new Date().toLocaleDateString("en-GB", { month: "long", timeZone: "Africa/Accra" });
  return (
    <Card>
      <CardHeader title={`${month} so far`} description="Compared with the same days last month" />
      <div className="grid gap-5 px-5 pb-5">
        <div className="flex items-center gap-5 rounded-xl bg-surface-2 p-4">
          <Ring value={rate ?? 0} size={92} stroke={9} tone={rate !== null && rate >= 85 ? "good" : rate !== null && rate >= 65 ? "accent" : "warn"}>
            <div className="text-center leading-tight">
              <p className="text-[19px] font-semibold text-ink tabular">{rate === null ? "—" : `${rate.toFixed(0)}%`}</p>
            </div>
          </Ring>
          <div>
            <p className="text-[15px] font-semibold text-ink">Collection rate</p>
            <p className="mt-0.5 max-w-[30ch] text-[13px] text-muted">Cash and certificates received this month, against what was billed.</p>
          </div>
        </div>
        <MtdRow label="Billed" value={data.billed.mtd} change={billedChange} />
        <MtdRow label="Collected" value={data.collected.mtd} change={collectedChange} />
        <MtdRow label="Dispatched" value={data.dispatched.mtd} change={null} tonnage />
      </div>
    </Card>
  );
}

function MtdRow({ label, value, change, tonnage }: { label: string; value: string; change: number | null; tonnage?: boolean }) {
  return (
    <div className="flex items-baseline justify-between gap-3 border-b border-border pb-3 last:border-0 last:pb-0">
      <span className="text-[13.5px] text-muted">{label}</span>
      <span className="flex items-baseline gap-2">
        <span className="text-[17px] font-semibold text-ink tabular">{tonnage ? tonnes(value) : compactMoney(value)}</span>
        {change !== null ? (
          <span className={change >= 0 ? "text-[12px] font-semibold text-good" : "text-[12px] font-semibold text-bad"}>
            {change >= 0 ? "▲" : "▼"} {Math.abs(change).toFixed(1)}%
          </span>
        ) : null}
      </span>
    </div>
  );
}

function Attention({ data }: { data: Snapshot }) {
  const me = useMe();
  const a = data.attention;
  const items = [
    { n: Number(a.approvals), label: Number(a.approvals) === 1 ? "approval waiting" : "approvals waiting", href: "/approvals", icon: <Inbox />, tone: "accent" },
    { n: Number(a.unbilled), label: `deliveries not invoiced · ${compactMoney(a.unbilled_value)}`, href: "/billing/unbilled", icon: <Truck />, tone: "warn" },
    { n: Number(a.price_errors), label: Number(a.price_errors) === 1 ? "delivery with no price" : "deliveries with no price", href: "/billing/unbilled?problems=1", icon: <TriangleExclamationPoint />, tone: "bad" },
    { n: Number(a.drafts), label: Number(a.drafts) === 1 ? "draft invoice to issue" : "draft invoices to issue", href: "/billing/invoices?status=DRAFT", icon: <FileText />, tone: "accent" },
    { n: Number(a.holds), label: Number(a.holds) === 1 ? "distributor on credit hold" : "distributors on credit hold", href: "/credit", icon: <ShieldCheck />, tone: "warn" },
    { n: Number(a.loads_held_today), label: Number(a.loads_held_today) === 1 ? "load held at dispatch today" : "loads held at dispatch today", href: "/credit", icon: <Ban />, tone: "bad" },
    { n: Number(a.bank_lines), label: Number(a.bank_lines) === 1 ? "bank line to match" : "bank lines to match", href: "/banking", icon: <Landmark />, tone: "accent" },
    { n: Number(a.evat_failed), label: "invoices not signed by GRA E-VAT", href: "/billing/invoices", icon: <TriangleExclamationPoint />, tone: "bad" },
    { n: Number(a.low_wallets), label: Number(a.low_wallets) === 1 ? "prepaid wallet running low" : "prepaid wallets running low", href: "/wallets", icon: <Wallet />, tone: "warn" },
  ].filter((i) => i.n > 0 && canAccessPage(me, i.href));
  if (!["/approvals", "/billing/unbilled", "/billing/invoices", "/credit", "/banking", "/wallets"].some(href => canAccessPage(me, href))) return null;
  const tones: Record<string, string> = { accent: "bg-accent-soft text-accent-ink", warn: "bg-warn-soft text-warn", bad: "bg-bad-soft text-bad" };
  return (
    <Card>
      <CardHeader title="Needs attention" />
      <div className="grid gap-1 px-3 pb-3">
        {items.length === 0 ? <p className="px-2 pb-4 text-[13.5px] text-muted">Nothing is waiting. Everything posted today is billed and matched.</p> : null}
        {items.map((i) => (
          <Link textOnly key={i.label} href={i.href} className="group flex items-center gap-3 rounded-lg px-2 py-2.5 hover:bg-surface-2">
            <span className={`grid size-8 place-items-center rounded-lg [&_svg]:size-4 ${tones[i.tone]}`}>{i.icon}</span>
            <span className="min-w-0 flex-1 text-[13.5px] text-fg"><span className="font-semibold tabular">{i.n}</span> {i.label}</span>
            <ArrowRight className="size-4 text-faint transition-transform group-hover:translate-x-0.5 group-hover:text-accent" />
          </Link>
        ))}
      </div>
    </Card>
  );
}

function TopDebtors({ data }: { data: Snapshot }) {
  const max = Math.max(...data.topDebtors.map((d) => toNumber(d.balance)), 1);
  return (
    <Card>
      <CardHeader title="Largest balances" actions={<Link href="/reports/aged-receivables" className="text-[12.5px] font-medium text-accent hover:underline">Ageing report</Link>} />
      <div className="grid gap-3 px-5 pb-5">
        {data.topDebtors.map((d) => {
          const overdue = toNumber(d.overdue);
          const bal = toNumber(d.balance);
          return (
            <Link textOnly key={d.id} href={`/customers/${d.id}`} className="group grid gap-1.5">
              <div className="flex items-baseline justify-between gap-3 text-[13.5px]">
                <span className="truncate font-medium text-fg group-hover:text-accent">{d.name}</span>
                <span className="font-semibold text-ink tabular">{compactMoney(bal)}</span>
              </div>
              <div className="flex h-1.5 overflow-hidden rounded-full bg-surface-3">
                <div className="h-full bg-accent/80" style={{ width: `${((bal - overdue) / max) * 100}%` }} />
                <div className="h-full bg-[var(--age-3)]" style={{ width: `${(overdue / max) * 100}%` }} />
              </div>
              {overdue > 0 ? <span className="text-[11.5px] text-bad">{compactMoney(overdue)} overdue</span> : null}
            </Link>
          );
        })}
      </div>
    </Card>
  );
}

const ACTIVITY: Record<string, { label: string; cls: string; icon: React.ReactNode }> = {
  INVOICE: { label: "Invoice", cls: "bg-accent-soft text-accent-ink", icon: <FileText /> },
  RECEIPT: { label: "Receipt", cls: "bg-good-soft text-good", icon: <Banknote /> },
  HOLD: { label: "Held", cls: "bg-warn-soft text-warn", icon: <Ban /> },
  CREDIT_NOTE: { label: "Credit", cls: "bg-violet-soft text-violet", icon: <Receipt /> },
  WALLET_LOW: { label: "Low wallet", cls: "bg-warn-soft text-warn", icon: <Wallet /> },
  ORDER_DRAFT: { label: "Order drafted", cls: "bg-accent-soft text-accent-ink", icon: <FileText /> },
  ORDER_SUBMITTED: { label: "Order submitted", cls: "bg-accent-soft text-accent-ink", icon: <Inbox /> },
  ORDER_RETURNED: { label: "Order returned for changes", cls: "bg-violet-soft text-violet", icon: <RotateCcw /> },
  ORDER_APPROVED: { label: "Order approved", cls: "bg-good-soft text-good", icon: <ClipboardCheck /> },
  ORDER_CREDIT_HOLD: { label: "Order awaiting payment or credit", cls: "bg-warn-soft text-warn", icon: <Wallet /> },
  ORDER_CONFIRMED: { label: "Order confirmed", cls: "bg-good-soft text-good", icon: <Check /> },
  ORDER_LOADING: { label: "Order loading", cls: "bg-accent-soft text-accent-ink", icon: <Truck /> },
  ORDER_DISPATCHED: { label: "Order dispatched", cls: "bg-accent-soft text-accent-ink", icon: <Truck /> },
  ORDER_DELIVERED: { label: "Order delivered", cls: "bg-good-soft text-good", icon: <PackageCheck /> },
  ORDER_CLOSED: { label: "Order closed", cls: "bg-good-soft text-good", icon: <Check /> },
  ORDER_REJECTED: { label: "Order rejected", cls: "bg-warn-soft text-warn", icon: <Ban /> },
  ORDER_CANCELLED: { label: "Order cancelled", cls: "bg-warn-soft text-warn", icon: <Ban /> },
};

function ActivityFeed({ initial }: { initial: Snapshot["activity"] }) {
  const { activity: live } = useLive();
  const seen = new Set<string>();
  const merged: { key: string; type: string; ref: string | null; party: string | null; amount: string | null; at: string; fresh: boolean; detail?: string | null }[] = [];
  for (const a of live as Activity[]) {
    const k = `${a.type}:${a.ref}`;
    if (!seen.has(k)) { seen.add(k); merged.push({ key: k, type: a.type, ref: a.ref, party: a.party, amount: a.amount, at: a.at, fresh: true }); }
  }
  for (const a of initial) {
    const k = `${a.type}:${a.ref}`;
    if (!seen.has(k)) { seen.add(k); merged.push({ key: k, type: a.type, ref: a.ref, party: a.party, amount: a.amount, at: a.at, fresh: false, detail: a.detail }); }
  }
  return (
    <Card className="lg:col-span-2 2xl:col-span-1">
      <CardHeader title="Live activity" />
      <ol className="grid max-h-[420px] overflow-y-auto px-3 pb-3 scrollbar-thin">
        {merged.slice(0, 14).map((a) => {
          const t = ACTIVITY[a.type] ?? ACTIVITY.INVOICE;
          return (
            <li key={a.key} className={`flex items-center gap-3 rounded-lg px-2 py-2.5 ${a.fresh ? "animate-in fade-in-0 slide-in-from-top-1 duration-500" : ""}`}>
              <span className={`grid size-8 shrink-0 place-items-center rounded-lg [&_svg]:size-4 ${t.cls}`}>{t.icon}</span>
              <div className="min-w-0 flex-1">
                <p className="truncate text-[13.5px] text-fg">
                  <span className="font-mono text-[12.5px] text-accent-ink">{a.ref ?? t.label}</span>
                  <span className="text-muted"> · {a.party}</span>
                </p>
                <p className="truncate text-[12px] text-faint">{t.label}{a.detail ? ` · ${a.detail.split(",").map((x) => x.trim()).join(", ")}` : ""} · {relative(a.at)}</p>
              </div>
              {a.amount ? <span className={`shrink-0 text-[13.5px] font-semibold tabular ${a.type === "HOLD" ? "text-warn" : "text-ink"}`}>{money(a.amount)}</span> : null}
            </li>
          );
        })}
      </ol>
    </Card>
  );
}

function SkeletonGrid() {
  return (
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {Array.from({ length: 4 }).map((_, i) => (
        <div key={i} className="grid gap-3 rounded-xl border border-border bg-surface p-4 shadow-card">
          <Skeleton className="h-4 w-28" />
          <Skeleton className="h-8 w-40" />
          <Skeleton className="h-3 w-36" />
          <Skeleton className="h-11 w-full" />
        </div>
      ))}
    </div>
  );
}

function StatCard(props: React.ComponentProps<typeof BaseStatCard>) {
  const me = useMe();
  const permitted = !!props.href && canAccessPage(me, props.href);
  return <BaseStatCard {...props} href={permitted ? props.href : undefined} onNavigate={permitted ? props.onNavigate : undefined} />;
}
