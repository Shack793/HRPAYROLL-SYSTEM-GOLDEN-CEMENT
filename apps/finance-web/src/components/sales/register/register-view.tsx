"use client";

import {
  Button, Card, CardHeader, cn, compactMoney, Menu, money, number, relative, Ring, Segmented, Skeleton, StatCard, StatGrid, time, toNumber,
} from "@pms/ui";
import { ArrowUp, Download, FileSpreadsheet, Radio } from "lucide-react";
import * as React from "react";
import { DateRange } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import { shortDay } from "@/lib/sales";
import {
  change, compareLabel, PAID_LABEL, PAY_LABEL, PERIODS, type PeriodKey, productLabel, type RegisterSummary, type SaleList, TRANSPORT_LABEL,
  useRegisterFilters,
} from "@/lib/sales-register";
import { Breakdown, type Metric, RegisterChart } from "./register-chart";
import { type Chip, SalesList } from "./register-table";
import { SaleWindow } from "./sale-window";

type Dim = "product" | "region" | "officer" | "payment" | "transport" | "paid";
const t0 = (v: unknown) => toNumber(v as string).toLocaleString("en-GH", { maximumFractionDigits: 0 });
const t1 = (v: unknown) => toNumber(v as string).toLocaleString("en-GH", { maximumFractionDigits: 1 });

/**
 * Every sale made: one per tax invoice for cement. Cards for the period with a comparison, a live strip of the newest
 * sales, an interactive chart, where the sales went, and the full list with search, filters, export and the sale itself.
 * `prefix` keeps its filters apart in the address when it sits on another page (an officer's day).
 */
export function SalesRegisterView({ prefix = "", compact = false }: { prefix?: string; compact?: boolean }) {
  const f = useRegisterFilters(prefix);
  const summary = useApi<RegisterSummary>("/api/v1/sales/register/summary", f.query, { keepPrevious: true, refetchInterval: 30_000 });
  const list = useApi<SaleList>("/api/v1/sales/register", { ...f.query, sort: f.sort === "newest" ? undefined : f.sort, page: f.page, size: f.size },
    { keepPrevious: true, refetchInterval: 30_000 });
  const [metric, setMetric] = React.useState<Metric>("tonnes");
  const [dim, setDim] = React.useState<Dim>("product");
  const listRef = React.useRef<HTMLDivElement>(null);
  const liveRef = React.useRef<HTMLDivElement>(null);
  const s = summary.data;
  const mine = s?.period.scope === "MINE";

  // New sales since the page opened glow in the live strip; a pill offers them when scrolled away.
  const seen = React.useRef<Set<string> | null>(null);
  const [fresh, setFresh] = React.useState<Record<string, number>>({});
  const [unseen, setUnseen] = React.useState(0);
  React.useEffect(() => {
    const latest = s?.latest;
    if (!latest) return;
    if (!seen.current) { seen.current = new Set(latest.map((r) => r.id)); return; }
    const added = latest.filter((r) => !seen.current!.has(r.id));
    if (!added.length) return;
    added.forEach((r) => seen.current!.add(r.id));
    const now = Date.now();
    setFresh((m) => ({ ...m, ...Object.fromEntries(added.map((r) => [r.id, now])) }));
    if (window.scrollY > 520) setUnseen((n) => n + added.length);
    const t = setTimeout(() => setFresh((m) => Object.fromEntries(Object.entries(m).filter(([, at]) => Date.now() - at < 5000))), 5200);
    return () => clearTimeout(t);
  }, [s?.latest]);
  React.useEffect(() => {
    const onScroll = () => { if (window.scrollY < 300) setUnseen(0); };
    window.addEventListener("scroll", onScroll, { passive: true });
    return () => window.removeEventListener("scroll", onScroll);
  }, []);

  const toList = () => listRef.current?.scrollIntoView({ behavior: "smooth", block: "start" });
  const rows = list.data?.items ?? [];
  const openAt = rows.findIndex((r) => r.id === f.sale);
  const exportUrl = (format: "xlsx" | "csv") => {
    const qs = new URLSearchParams();
    Object.entries(f.query).forEach(([k, v]) => { if (v !== undefined && v !== "") qs.set(k, String(v)); });
    qs.set("format", format);
    return `/api/bff/api/v1/sales/register/export?${qs}`;
  };

  const k = s?.kpis;
  const p = s?.previous;
  const cmp = s ? compareLabel(f.period, s.period.partial) : undefined;
  const target = toNumber(s?.month.target);
  const mtd = toNumber(s?.month.tonnes);
  const pct = target ? Math.round((mtd / target) * 100) : 0;
  const paidShare = k && toNumber(k.value) ? Math.round((toNumber(k.paid) / toNumber(k.value)) * 100) : null;
  const weekly = !!s && !s.period.hourly && s.series.length > 1 && daysBetween(s.period.from, s.period.to) > 92;
  const nowHour = s && s.period.hourly && s.period.to === s.period.today ? new Date().getUTCHours() : null;
  const groups = s ? { product: s.byProduct, region: s.byRegion, officer: s.byOfficer, payment: s.byPayment, transport: s.byTransport, paid: s.byPaid }[dim] : [];
  const activeFor: Record<Dim, string> = { product: f.product, region: f.region, officer: f.officer, payment: f.payment, transport: f.transport, paid: f.paid };
  const pickFor: Record<Dim, (v: string) => void> = { product: f.setProduct, region: f.setRegion, officer: f.setOfficer, payment: f.setPayment, transport: f.setTransport, paid: f.setPaid };
  const dimLabel = (d: Dim) => (key: string, label: string) =>
    d === "payment" ? PAY_LABEL[key] ?? key : d === "transport" ? TRANSPORT_LABEL[key] ?? key : d === "paid" ? PAID_LABEL[key as keyof typeof PAID_LABEL] ?? key : d === "product" ? productLabel(label) : label;

  const chips: Chip[] = [
    ...(f.hour != null ? [{ label: `${String(f.hour).padStart(2, "0")}:00–${String((f.hour + 1) % 24).padStart(2, "0")}:00`, clear: () => f.setHour(null) }] : []),
    ...(f.product ? [{ label: productLabel(s?.choices.products.find((x) => x.sku === f.product)?.name ?? f.product), clear: () => f.setProduct("") }] : []),
    ...(f.region ? [{ label: f.region === "NONE" ? "No region" : f.region, clear: () => f.setRegion("") }] : []),
    ...(f.officer ? [{ label: s?.choices.officers.find((x) => x.id === f.officer)?.name ?? (f.officer === "NONE" ? "No officer" : "Officer"), clear: () => f.setOfficer("") }] : []),
    ...(f.payment ? [{ label: PAY_LABEL[f.payment] ?? f.payment, clear: () => f.setPayment("") }] : []),
    ...(f.transport ? [{ label: TRANSPORT_LABEL[f.transport] ?? f.transport, clear: () => f.setTransport("") }] : []),
    ...(f.paid ? [{ label: PAID_LABEL[f.paid as keyof typeof PAID_LABEL] ?? f.paid, clear: () => f.setPaid("") }] : []),
    ...(f.q ? [{ label: `“${f.q}”`, clear: () => f.setQ("") }] : []),
  ];

  return (
    <div className="sales-register">
      {/* period and live status */}
      <div className="mb-5 flex flex-wrap items-center gap-2.5">
        <Segmented value={f.period} onChange={(v) => f.setPeriod(v as PeriodKey)} options={PERIODS.map((x) => ({ value: x.value, label: x.label }))} />
        {f.period === "custom" ? <DateRange from={f.dates.from} to={f.dates.to} onChange={(a, b) => f.setRange(a, b)} /> : null}
        <span className="register-range">{f.dates.from === f.dates.to ? shortDay(f.dates.from) : `${shortDay(f.dates.from)} – ${shortDay(f.dates.to)}`}</span>
        <span className="ml-auto flex items-center gap-2">
          <span className="register-live" title="Refreshes every 30 seconds"><span className="register-live-dot" />Live{summary.dataUpdatedAt ? ` · ${time(new Date(summary.dataUpdatedAt))}` : ""}</span>
          <Menu trigger={<Button variant="secondary" size="sm"><Download />Export</Button>} items={[
            { label: "Excel (.xlsx)", icon: <FileSpreadsheet />, onSelect: () => { window.location.href = exportUrl("xlsx"); } },
            { label: "CSV", icon: <Download />, onSelect: () => { window.location.href = exportUrl("csv"); } },
          ]} />
        </span>
      </div>

      {/* the cards */}
      <StatGrid className="mb-5">
        <StatCard label={f.period === "today" ? "Sales today" : "Sales"} value={k ? Number(k.sales) : null} onClick={toList}
          delta={k && p ? change(Number(k.sales), Number(p.sales)) : null} deltaLabel={cmp}
          trend={s?.series.map((b) => toNumber(b.sales))} trendFormat={(v) => `${number(v)} sales`}
          sub={k ? `${number(k.distributors)} distributor${Number(k.distributors) === 1 ? "" : "s"} · average ${compactMoney(k.average_value)}` : undefined} />
        <StatCard label="Tonnes" value={k ? toNumber(k.tonnes) : null} suffix=" t" decimals={1} onClick={() => { f.setSort("tonnes"); toList(); }}
          delta={k && p ? change(toNumber(k.tonnes), toNumber(p.tonnes)) : null} deltaLabel={cmp}
          sub={k ? `${t0(k.bag_tonnes)} t bagged${toNumber(k.bags) ? ` (${number(k.bags)} bags)` : ""} · ${t0(k.bulk_tonnes)} t bulk` : undefined} />
        <StatCard label="Value" value={k ? toNumber(k.value) : null} money onClick={() => { f.setSort("value"); toList(); }}
          delta={k && p ? change(toNumber(k.value), toNumber(p.value)) : null} deltaLabel={cmp} meter={paidShare}
          sub={k ? `${compactMoney(k.paid)} paid · ${compactMoney(k.owed)} owed` : undefined} />
        <button type="button" onClick={() => f.setPeriod("month")} className="premium-card register-month flex items-center gap-4 rounded-xl border border-border bg-surface p-5 text-left shadow-card">
          {s ? <Ring value={Math.min(100, pct)} size={74} tone={pct >= 100 ? "good" : pct >= 70 ? "accent" : "warn"}><span className="text-[15px] font-semibold tabular">{target ? `${pct}%` : "—"}</span></Ring> : <Skeleton className="size-[74px] rounded-full" />}
          <span className="min-w-0">
            <span className="block text-[12.5px] font-medium text-muted">{mine ? "My month so far" : "Month so far"}</span>
            <span className="block text-[22px] font-semibold tabular text-ink">{t0(mtd)} t</span>
            <span className="block text-[12px] text-faint">{target ? `of ${t0(target)} t target` : "No target set"} · {compactMoney(s?.month.value)}</span>
          </span>
        </button>
      </StatGrid>

      {/* the live strip */}
      <div ref={liveRef} className="register-strip mb-5">
        <div className="register-strip-head">
          <span className="register-live"><span className="register-live-dot" /><Radio className="size-3.5" />Latest sales</span>
          {s?.returns && Number(s.returns.notes) ? <span className="text-[12px] text-muted">{number(s.returns.notes)} credit note{Number(s.returns.notes) === 1 ? "" : "s"} in this period · {money(s.returns.value, { decimals: false })}</span> : null}
        </div>
        <div className="register-strip-row scrollbar-thin">
          {!s ? [0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-[92px] w-[230px] shrink-0 rounded-xl" />) : null}
          {s?.latest.map((r) => (
            <button key={r.id} type="button" className={cn("register-ticket", fresh[r.id] && "is-new")} onClick={() => f.setSale(r.id)}>
              <span className="register-ticket-top"><span className="truncate font-medium text-fg">{r.customer_name}</span><span className="shrink-0 text-[11px] text-faint">{relative(r.at)}</span></span>
              <span className="register-ticket-mid">{r.vehicle ? <span className="sale-plate">{r.vehicle}</span> : null}<span className="truncate text-[12px] text-muted">{productLabel(r.product)}</span></span>
              <span className="register-ticket-bot"><span className="tabular text-[12px] text-muted">{r.bags ? `${number(r.bags)} bags` : `${t1(r.tonnes)} t`}</span><span className="font-semibold tabular text-ink">{compactMoney(r.total)}</span></span>
            </button>
          ))}
          {s && !s.latest.length ? <p className="px-2 py-6 text-[13px] text-muted">No sales in the last 30 days.</p> : null}
        </div>
      </div>

      {/* chart and where the sales went */}
      {!compact ? (
        <div className="mb-5 grid items-start gap-5 xl:grid-cols-[minmax(0,1.65fr)_minmax(0,1fr)]">
          <Card>
            <CardHeader title={s?.period.hourly ? "Hour by hour" : weekly ? "Week by week" : "Day by day"}
              actions={<Segmented value={metric} onChange={(v) => setMetric(v as Metric)} options={[{ value: "tonnes", label: "Tonnes" }, { value: "value", label: "Value" }, { value: "sales", label: "Sales" }]} />} />
            <div className="px-5 pb-5">
              {s ? (
                <RegisterChart buckets={s.series} average={s.averageDay} hourly={s.period.hourly} weekly={weekly} metric={metric}
                  selectedHour={f.hour} nowHour={nowHour} onPickHour={(h) => { f.setHour(h); if (h !== null) toList(); }}
                  onPickDay={(day) => f.setRange(day, weekly ? shiftTo(day, 6, s.period.to) : day)} />
              ) : <Skeleton className="h-[236px]" />}
            </div>
          </Card>
          <Card>
            <CardHeader title="Where the sales went" />
            <div className="px-5 pb-2">
              <Segmented className="register-dims" value={dim} onChange={(v) => setDim(v as Dim)} options={([
                { value: "product", label: "Cement" }, { value: "region", label: "Region" }, ...(mine ? [] : [{ value: "officer", label: "Officer" }]),
                { value: "payment", label: "Payment" }, { value: "transport", label: "Truck" }, { value: "paid", label: "Paid" },
              ] as { value: Dim; label: string }[])} />
            </div>
            <div className="px-3 pb-4">
              {s ? <Breakdown key={dim} groups={groups} active={activeFor[dim]} onPick={(v) => pickFor[dim](v)} format={dimLabel(dim)} /> : <Skeleton className="mx-2 h-[200px]" />}
            </div>
          </Card>
        </div>
      ) : null}

      {/* the list */}
      <div ref={listRef} className="scroll-mt-24">
        <SalesList f={f} s={s} list={list} mine={mine} fresh={fresh} chips={chips} onOpen={(id) => f.setSale(id)} />
      </div>

      {unseen ? (
        <button type="button" className="register-new-pill" onClick={() => { setUnseen(0); liveRef.current?.scrollIntoView({ behavior: "smooth", block: "center" }); }}>
          <ArrowUp />{unseen} new sale{unseen === 1 ? "" : "s"}
        </button>
      ) : null}

      <SaleWindow id={f.sale} onClose={() => f.setSale(null)}
        onPrev={openAt > 0 ? () => f.setSale(rows[openAt - 1].id) : undefined}
        onNext={openAt >= 0 && openAt < rows.length - 1 ? () => f.setSale(rows[openAt + 1].id) : undefined} />
    </div>
  );
}

function daysBetween(a: string, b: string): number {
  return Math.round((Date.parse(`${b}T12:00:00Z`) - Date.parse(`${a}T12:00:00Z`)) / 86_400_000) + 1;
}

function shiftTo(day: string, by: number, cap: string): string {
  const d = new Date(`${day}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + by);
  const v = d.toISOString().slice(0, 10);
  return v > cap ? cap : v;
}
