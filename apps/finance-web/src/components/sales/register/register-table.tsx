"use client";

import { Badge, Button, cn, compactMoney, money, number, Pagination, Skeleton, time, toNumber } from "@pms/ui";
import {
  ArrowDownUp, Banknote, ChevronDown, ChevronRight, CircleDollarSign, Container, MapPin, Package, Receipt, Search, Truck, UserRound, X,
} from "lucide-react";
import * as React from "react";
import { dayOf, shortDay } from "@/lib/sales";
import { PAID_LABEL, PAID_TONE, PAY_LABEL, productLabel, type RegisterSummary, type SaleList, type SaleRow, useRegisterFilters } from "@/lib/sales-register";

type Filters = ReturnType<typeof useRegisterFilters>;
export type Chip = { label: string; clear: () => void };

const t1 = (v: unknown) => toNumber(v as string).toLocaleString("en-GH", { maximumFractionDigits: 1 });
const LONG_DAY = new Intl.DateTimeFormat("en-GB", { weekday: "long", day: "numeric", month: "long", timeZone: "UTC" });
const longDay = (d: string) => { const day = dayOf(d); return day ? LONG_DAY.format(new Date(`${day}T12:00:00Z`)) : ""; };

/** Initials and a steady colour per distributor, so the same name always looks the same. */
function avatar(name: string) {
  const words = name.replace(/[^A-Za-z0-9 ]/g, " ").trim().split(/\s+/);
  const initials = ((words[0]?.[0] ?? "") + (words[1]?.[0] ?? words[0]?.[1] ?? "")).toUpperCase();
  let h = 0;
  for (const c of name) h = (h * 31 + c.charCodeAt(0)) >>> 0;
  return { initials, tone: h % 6 };
}

function Pick({ icon, label, value, onChange, children, hidden }: {
  icon: React.ReactNode; label: string; value: string; onChange: (v: string) => void; children: React.ReactNode; hidden?: boolean;
}) {
  if (hidden) return null;
  return (
    <label className={cn("rt-pick", value && "is-set")}>
      {icon}
      <select aria-label={label} value={value} onChange={(e) => onChange(e.target.value)}>{children}</select>
      <ChevronDown className="rt-pick-chev" />
    </label>
  );
}

/** The search box: types freely, applies a moment after typing stops. */
function Find({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const [local, setLocal] = React.useState(value);
  React.useEffect(() => setLocal(value), [value]);
  React.useEffect(() => {
    if (local === value) return;
    const t = setTimeout(() => onChange(local), 250);
    return () => clearTimeout(t);
  }, [local, value, onChange]);
  return (
    <label className="rt-find">
      <Search />
      <input value={local} onChange={(e) => setLocal(e.target.value)} placeholder="Invoice, order, distributor, truck or driver" aria-label="Search sales"
        onKeyDown={(e) => { if (e.key === "Enter") onChange(local); if (e.key === "Escape" && local) { e.stopPropagation(); setLocal(""); onChange(""); } }} />
      {local ? <button type="button" aria-label="Clear search" onClick={() => { setLocal(""); onChange(""); }}><X /></button> : null}
    </label>
  );
}

/**
 * Every sale in the period: a toolbar of search and filters, the filtered totals, and the list itself, grouped by day.
 * Rows open the sale; on phones they become cards.
 */
export function SalesList({ f, s, list, mine, fresh, chips, onOpen }: {
  f: Filters; s?: RegisterSummary; list: { data?: SaleList; isLoading: boolean; isPlaceholderData?: boolean }; mine: boolean;
  fresh: Record<string, number>; chips: Chip[]; onOpen: (id: string) => void;
}) {
  const rows = list.data?.items ?? [];
  const totals = list.data?.totals;
  const byDay = (f.sort === "newest" || f.sort === "oldest") && f.dates.from !== f.dates.to;
  const rowKey = (e: React.KeyboardEvent, id: string) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onOpen(id); } };
  const span = 7;

  return (
    <section className="rt-card" aria-label="Every sale">
      {/* header: what's showing and its totals */}
      <header className="rt-head">
        <div className="rt-title">
          <span className="rt-title-icon"><Receipt /></span>
          <span>
            <span className="rt-title-text">Every sale</span>
            <span className="rt-title-sub">{f.dates.from === f.dates.to ? shortDay(f.dates.from) : `${shortDay(f.dates.from)} – ${shortDay(f.dates.to)}`}{f.filtered ? " · filtered" : ""}</span>
          </span>
        </div>
        <div className="rt-sums" aria-live="polite">
          {totals ? <>
            <span className="rt-sum"><b>{number(totals.sales)}</b>{Number(totals.sales) === 1 ? "sale" : "sales"}</span>
            <span className="rt-sum"><b>{t1(totals.tonnes)}</b>t</span>
            <span className="rt-sum is-value"><b>{money(totals.value, { decimals: false })}</b></span>
            {toNumber(totals.owed) > 0 ? <span className="rt-sum is-owed"><b>{money(totals.owed, { decimals: false })}</b>owed</span> : null}
          </> : <Skeleton className="h-8 w-72 rounded-full" />}
        </div>
      </header>

      {/* toolbar */}
      <div className="rt-tools">
        <div className="rt-tools-top">
          <Find value={f.q} onChange={f.setQ} />
          <Pick icon={<ArrowDownUp />} label="Sort" value={f.sort === "newest" ? "" : f.sort} onChange={(v) => f.setSort(v || "newest")}>
            <option value="">Newest first</option><option value="oldest">Oldest first</option><option value="value">Highest value</option><option value="tonnes">Most tonnes</option>
          </Pick>
        </div>
        <div className="rt-picks">
          <Pick icon={<Package />} label="Cement" value={f.product} onChange={f.setProduct}>
            <option value="">All cement</option>
            {s?.choices.products.map((x) => <option key={x.sku} value={x.sku}>{productLabel(x.name)}</option>)}
          </Pick>
          <Pick icon={<MapPin />} label="Region" value={f.region} onChange={f.setRegion}>
            <option value="">All regions</option>
            {s?.choices.regions.map((x) => <option key={x} value={x}>{x}</option>)}
          </Pick>
          <Pick icon={<UserRound />} label="Sales officer" value={f.officer} onChange={f.setOfficer} hidden={mine}>
            <option value="">All officers</option>
            {s?.choices.officers.map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
            <option value="NONE">No officer</option>
          </Pick>
          <Pick icon={<Banknote />} label="Payment" value={f.payment} onChange={f.setPayment}>
            <option value="">All payments</option>
            {Object.entries(PAY_LABEL).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
          </Pick>
          <Pick icon={<Truck />} label="Truck" value={f.transport} onChange={f.setTransport}>
            <option value="">All trucks</option><option value="OWN">Own trucks</option><option value="COMPANY">Golden Cement trucks</option>
          </Pick>
          <Pick icon={<CircleDollarSign />} label="Paid" value={f.paid} onChange={f.setPaid}>
            <option value="">Paid and owed</option><option value="PAID">Paid</option><option value="PART_PAID">Part paid</option><option value="OWED">Owed</option>
          </Pick>
        </div>
      </div>
      {chips.length ? (
        <div className="rt-chips">
          {chips.map((c) => <button key={c.label} type="button" className="register-chip" onClick={c.clear}>{c.label}<X /></button>)}
          <button type="button" className="rt-clear" onClick={f.clear}>Clear all</button>
        </div>
      ) : null}

      {/* the list: a table on wider screens */}
      <div className={cn("rt-scroll", list.isPlaceholderData && "is-busy")}>
        <table className="rt-table">
          <thead>
            <tr>
              <th className="rt-c-time">Time</th>
              <th>Distributor</th>
              <th className="rt-c-inv">Invoice</th>
              <th>Cement</th>
              <th className="rt-c-truck">Truck</th>
              <th className="rt-c-pay">{mine ? "Payment" : "Officer · payment"}</th>
              <th className="rt-c-value">Value</th>
            </tr>
          </thead>
          <tbody>
            {list.isLoading ? Array.from({ length: 6 }, (_, i) => (
              <tr key={`s${i}`} className="rt-skel"><td colSpan={span}><Skeleton className="h-9 w-full rounded-lg" /></td></tr>
            )) : null}
            {rows.map((r, i) => {
              const day = byDay && (i === 0 || rows[i - 1].invoice_date !== r.invoice_date);
              return (
                <React.Fragment key={r.id}>
                  {day ? <tr className="rt-day"><td colSpan={span}><span>{longDay(r.invoice_date)}</span></td></tr> : null}
                  <Row r={r} mine={mine} grouped={byDay} fresh={!!fresh[r.id]} onOpen={onOpen} onKey={rowKey} />
                </React.Fragment>
              );
            })}
          </tbody>
        </table>
        {list.data && !rows.length ? <Empty f={f} /> : null}
      </div>

      {/* the list: cards on phones */}
      <div className="rt-cards">
        {list.isLoading ? [0, 1, 2].map((i) => <Skeleton key={i} className="h-[104px] rounded-2xl" />) : null}
        {rows.map((r, i) => {
          const day = byDay && (i === 0 || rows[i - 1].invoice_date !== r.invoice_date);
          const a = avatar(r.customer_name);
          return (
            <React.Fragment key={r.id}>
              {day ? <p className="rt-cards-day">{longDay(r.invoice_date)}</p> : null}
              <button type="button" className={cn("rt-mcard", fresh[r.id] && "register-row-new")} onClick={() => onOpen(r.id)}>
                <span className="rt-mcard-top">
                  <span className={cn("rt-avatar", `t${a.tone}`)}>{a.initials}</span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium text-fg">{r.customer_name}</span>
                    <span className="block font-mono text-[11px] text-faint">{r.invoice_no} · {time(r.at)}</span>
                  </span>
                  <Badge tone={PAID_TONE[r.paid_state]}>{PAID_LABEL[r.paid_state]}</Badge>
                </span>
                <span className="rt-mcard-bot">
                  <span className="flex min-w-0 items-center gap-2">
                    {r.vehicle ? <span className="sale-plate">{r.vehicle}</span> : null}
                    <span className="truncate text-[12.5px] text-muted">{productLabel(r.product)} · {t1(r.tonnes)} t</span>
                  </span>
                  <span className="font-semibold tabular text-ink">{compactMoney(r.total)}</span>
                </span>
              </button>
            </React.Fragment>
          );
        })}
        {list.data && !rows.length ? <Empty f={f} /> : null}
      </div>

      {list.data && list.data.total > 0 ? (
        <footer className="rt-foot">
          <Pagination page={f.page} pageSize={f.size} total={list.data.total} onPageChange={f.setPage} onPageSizeChange={f.setSize} />
        </footer>
      ) : null}
    </section>
  );
}

function Row({ r, mine, grouped, fresh, onOpen, onKey }: {
  r: SaleRow; mine: boolean; grouped: boolean; fresh: boolean; onOpen: (id: string) => void; onKey: (e: React.KeyboardEvent, id: string) => void;
}) {
  const a = avatar(r.customer_name);
  const total = toNumber(r.total);
  const paidPct = total > 0 ? Math.max(0, Math.min(100, ((total - toNumber(r.owed)) / total) * 100)) : 0;
  const bulk = !toNumber(r.bags);
  const company = r.transport === "COMPANY";
  return (
    <tr className={cn("rt-row", fresh && "register-row-new", `is-${r.paid_state.toLowerCase()}`)} tabIndex={0} role="link" aria-label={`${r.invoice_no}, ${r.customer_name}`}
      onClick={() => onOpen(r.id)} onKeyDown={(e) => onKey(e, r.id)}>
      <td className="rt-c-time">
        <span className="rt-time">{time(r.at)}</span>
        {!grouped ? <span className="rt-sub">{shortDay(r.invoice_date)}</span> : null}
      </td>
      <td>
        <span className="rt-who">
          <span className={cn("rt-avatar", `t${a.tone}`)} aria-hidden>{a.initials}</span>
          <span className="min-w-0">
            <span className="rt-name">{r.customer_name}</span>
            <span className="rt-sub">{r.customer_code}{r.region ? ` · ${r.region}` : ""}</span>
          </span>
        </span>
      </td>
      <td className="rt-c-inv">
        <span className="rt-mono">{r.invoice_no}</span>
        <span className="rt-sub rt-mono-sub">{r.order_no ?? "No order"}</span>
      </td>
      <td>
        <span className="rt-what">
          <span className={cn("rt-kind", bulk && "is-bulk")} title={bulk ? "Bulk" : "Bagged"}>{bulk ? <Container /> : <Package />}</span>
          <span className="min-w-0">
            <span className="rt-prod">{productLabel(r.product)}{r.products > 1 ? <em> +{r.products - 1}</em> : null}</span>
            <span className="rt-sub tabular">{r.bags && !bulk ? `${number(r.bags)} bags · ` : ""}{t1(r.tonnes)} t</span>
          </span>
        </span>
      </td>
      <td className="rt-c-truck">
        {r.vehicle ? <span className="sale-plate">{r.vehicle}</span> : <span className="rt-sub">No truck</span>}
        <span className={cn("rt-transport", company && "is-company")}><Truck />{company ? "Golden Cement" : "Own truck"}</span>
      </td>
      <td className="rt-c-pay">
        {!mine ? <span className="rt-officer">{r.officer_name ?? "No officer"}</span> : null}
        <span className={mine ? "rt-pay" : "rt-sub"}>{PAY_LABEL[r.payment] ?? r.payment}</span>
      </td>
      <td className="rt-c-value">
        <span className="rt-value">
          <span className="rt-money">{money(r.total)}</span>
          <span className="rt-paid">
            <span className="rt-paid-track"><span className="rt-paid-fill" style={{ width: `${paidPct}%` }} /></span>
            <span className={cn("rt-paid-label", `is-${r.paid_state.toLowerCase()}`)}>
              {r.paid_state === "PAID" ? "Paid" : r.paid_state === "PART_PAID" ? `${compactMoney(r.owed)} owed` : "Owed"}
            </span>
          </span>
        </span>
        <ChevronRight className="rt-go" aria-hidden />
      </td>
    </tr>
  );
}

function Empty({ f }: { f: Filters }) {
  const today = f.period === "today";
  return (
    <div className="rt-empty">
      <span className="rt-empty-art" aria-hidden><Receipt /></span>
      <p className="rt-empty-title">{f.filtered ? "No sales match these filters" : today ? "No sales yet today" : "No sales in this period"}</p>
      <p className="rt-empty-sub">A sale is made when a distributor's truck leaves the gate, or when they confirm a Golden Cement delivery.</p>
      <div className="rt-empty-actions">
        {f.filtered ? <Button variant="secondary" size="sm" onClick={f.clear}>Clear filters</Button> : null}
        {!f.filtered && today ? <Button variant="secondary" size="sm" onClick={() => f.setPeriod("yesterday")}>Yesterday</Button> : null}
        {!f.filtered && f.period !== "month" ? <Button variant="primary" size="sm" onClick={() => f.setPeriod("month")}>This month</Button> : null}
      </div>
    </div>
  );
}
