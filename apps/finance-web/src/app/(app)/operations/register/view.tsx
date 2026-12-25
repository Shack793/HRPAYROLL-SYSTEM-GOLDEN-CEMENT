"use client";

import { Badge, Button, Card, CardHeader, type ColumnDef, DataTable, date as dayLabel, EmptyState, Input, PageHeader, Skeleton, StatCard, StatGrid, time, toNumber } from "@pms/ui";
import { CircleCheck, Download, FileText, Scale, TriangleAlert } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Breakdown, FilterNote, MonthlyChart, SPLIT } from "@/components/account/parts";
import { OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { TicketSheet } from "@/components/operations/ticket-sheet";
import { MiniTable, today } from "@/components/toolbar";
import { download, useApi } from "@/lib/api";
import { GATE_PURPOSE, kg, OPS, qty, RECONCILIATION, type RegisterDay, type RegisterTicket, OPERATION, OUTCOME, tonnesOf } from "@/lib/operations";

const hourOf = (at: string) => Number(new Date(at).toLocaleString("en-GB", { hour: "2-digit", hour12: false, timeZone: "Africa/Accra" })) % 24;
const hh = (h: number | string) => `${String(h).padStart(2, "0")}:00`;
const PRODUCT_COLORS = ["var(--chart-1)", "var(--chart-3)", "var(--chart-4)", "var(--chart-5)", "var(--chart-2)"];

/** The weighbridge register for a day: every weighing, what left and came in, time on site, and each dispatch checked against billing. */
export default function Register() {
  const [date, setDate] = useQueryState("date", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("ticket", parseAsString);
  const day = useApi<RegisterDay>(`${OPS}/weighbridge/register`, { date }, { refetchInterval: 15_000, keepPrevious: true });
  const d = day.data;
  const outKg = d?.dispatched.reduce((s, r) => s + toNumber(r.kg), 0) ?? 0;
  const outTrucks = d?.dispatched.reduce((s, r) => s + toNumber(r.trucks), 0) ?? 0;
  const inKg = d?.received.reduce((s, r) => s + toNumber(r.kg), 0) ?? 0;
  const inTrucks = d?.received.reduce((s, r) => s + toNumber(r.trucks), 0) ?? 0;
  const cementStay = d?.turnaround.find((t) => t.purpose === "CEMENT_DISPATCH");
  const rec = d?.reconciliation ?? [];
  const problems = rec.filter((r) => r.check === "NOT_BILLED" || r.check === "QUANTITY_DIFFERS").length;
  const waiting = rec.filter((r) => r.check === "AWAITING_INVOICE").length;
  const invoiced = rec.filter((r) => r.check === "OK").length;
  const [op, setOp] = React.useState<"DISPATCH" | "RECEIPT" | null>(null);
  const [hour, setHour] = React.useState<number | null>(null);
  const [product, setProduct] = React.useState<string | null>(null);
  const [onlyProblems, setOnlyProblems] = React.useState(false);
  React.useEffect(() => { setOp(null); setHour(null); setProduct(null); setOnlyProblems(false); }, [date]);
  const live = (d?.tickets ?? []).filter((t) => !t.voided_at);
  const hours = React.useMemo(() => {
    const seen = live.map((t) => hourOf(t.weighed_at));
    const first = Math.min(6, ...seen);
    const last = Math.max(18, ...seen);
    return Array.from({ length: last - first + 1 }, (_, i) => first + i).map((h) => ({
      month: String(h),
      out: live.filter((t) => t.operation === "DISPATCH" && hourOf(t.weighed_at) === h).length,
      in: live.filter((t) => t.operation === "RECEIPT" && hourOf(t.weighed_at) === h).length,
    }));
  }, [live]);
  const busiest = hours.reduce((b, h) => (h.out + h.in > b.out + b.in ? h : b), { month: "", out: 0, in: 0 });
  const products = (d?.dispatched ?? []).map((r, i) => ({ key: r.name, label: r.name, value: toNumber(r.kg) / 1000, color: PRODUCT_COLORS[i % PRODUCT_COLORS.length], note: `${r.trucks} truck${Number(r.trucks) === 1 ? "" : "s"}` }));
  const tickets = (d?.tickets ?? []).filter((t) => (!op || t.operation === op) && (hour === null || hourOf(t.weighed_at) === hour)
    && (!product || (t.operation === "DISPATCH" && t.item_name === product)));
  const filtered = op || hour !== null || product;
  const shownRec = onlyProblems ? rec.filter((r) => r.check === "NOT_BILLED" || r.check === "QUANTITY_DIFFERS") : rec;
  const weighings = React.useRef<HTMLDivElement>(null);
  const checks = React.useRef<HTMLDivElement>(null);
  const toTable = () => requestAnimationFrame(() => weighings.current?.scrollIntoView({ behavior: "smooth", block: "start" }));

  const cols = React.useMemo<ColumnDef<RegisterTicket, unknown>[]>(() => [
    { accessorKey: "ticket_no", header: "Weighing", cell: ({ row: { original: t } }) => <div><p className={`font-mono text-[12.5px] font-medium text-ink ${t.voided_at ? "line-through opacity-60" : ""}`}>{t.ticket_no}</p><p className="text-[11.5px] text-faint">{time(t.weighed_at)} · {OPERATION[t.operation]} · {t.source === "MANUAL" ? "by hand" : "scale"}</p></div> },
    { accessorKey: "vehicle_reg", header: "Truck", cell: ({ row: { original: t } }) => <span className="font-mono text-[13px] font-semibold text-ink">{t.vehicle_reg}</span> },
    { accessorKey: "party", header: "Customer or supplier", cell: ({ row: { original: t } }) => <div><p className="text-fg">{t.party ?? "Company trip"}</p><p className="text-[11.5px] text-faint">{t.item_name}{t.slip_no ? ` · ${t.slip_no}` : t.waybill_no ? ` · ${t.waybill_no}` : ""}</p></div> },
    { accessorKey: "gross_kg", header: "Gross", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular text-muted">{kg(t.gross_kg)}</span> },
    { accessorKey: "tare_kg", header: "Tare", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="tabular text-muted">{kg(t.tare_kg)}</span> },
    { accessorKey: "net_kg", header: "Net", meta: { align: "right" }, cell: ({ row: { original: t } }) => <span className="font-semibold tabular">{kg(t.net_kg)}</span> },
    { accessorKey: "outcome", header: "Outcome", cell: ({ row: { original: t } }) => <div className="flex flex-col items-start gap-0.5"><Badge tone={t.voided_at ? "neutral" : OUTCOME[t.outcome][1]}>{t.voided_at ? "Voided" : OUTCOME[t.outcome][0]}</Badge>{t.invoice_no ? <span className="font-mono text-[11.5px] text-faint">{t.invoice_no}</span> : null}</div> },
  ], []);

  return (
    <div className="ops-workspace">
      <PageHeader eyebrow="Plant operations" title="Weighbridge register"
        actions={<div className="flex items-center gap-2"><Button onClick={() => download(`${OPS}/weighbridge/register.pdf`, { date })}><FileText />PDF</Button><Button onClick={() => download(`${OPS}/weighbridge/register.csv`, { date })}><Download />CSV</Button></div>} />
      <OperationsNav />
      <div className="ops-section-heading"><div><h2>Daily closeout</h2></div><div className="flex flex-wrap gap-2"><Input type="date" value={date} max={today()} onChange={e => setDate(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" />{d && d.tickets.length === 0 && d.lastDay ? <Button size="sm" onClick={() => setDate(d.lastDay)}>Last weighings: {dayLabel(d.lastDay)}</Button> : null}<RefreshStatus updatedAt={day.dataUpdatedAt} refreshing={day.isFetching} onRefresh={() => day.refetch()} /></div></div>
      {day.error ? <OperationsError message={day.error.message} retry={() => day.refetch()} /> : null}
      <StatGrid cols={5} className="mb-5">
        <StatCard label="Weighings" value={d ? d.tickets.length : null} onClick={() => { setOp(null); setHour(null); setProduct(null); toTable(); }} active={!!d && !filtered}
          sub={d ? `${live.length} weighing${live.length === 1 ? "" : "s"} · ${d.onSite} truck${d.onSite === 1 ? "" : "s"} on site now` : undefined} />
        <StatCard label="Cement out" value={d ? outKg / 1000 : null} decimals={1} suffix="t" onClick={() => { setOp(op === "DISPATCH" && !product ? null : "DISPATCH"); setProduct(null); toTable(); }} active={op === "DISPATCH" && !product}
          sub={`${outTrucks} truck${outTrucks === 1 ? "" : "s"} · ${products.length} product${products.length === 1 ? "" : "s"}`} />
        <StatCard label="Material in" value={d ? inKg / 1000 : null} decimals={1} suffix="t" onClick={() => { setOp(op === "RECEIPT" ? null : "RECEIPT"); setProduct(null); toTable(); }} active={op === "RECEIPT"}
          sub={`${inTrucks} truck${inTrucks === 1 ? "" : "s"} · ${(d?.received ?? []).length} material${(d?.received ?? []).length === 1 ? "" : "s"}`} />
        <StatCard label="Cement truck time on site" value={d ? (cementStay ? toNumber(cementStay.avg_minutes) : null) : null} suffix="min"
          tone={cementStay && toNumber(cementStay.max_minutes) > 180 ? "warn" : undefined}
          sub={cementStay ? `Average · longest ${toNumber(cementStay.max_minutes)} min` : "No cement truck has left yet"} />
        <StatCard label="Billing check" value={d ? problems : null} tone={problems ? "bad" : rec.length ? "good" : undefined}
          meter={rec.length ? (invoiced / rec.length) * 100 : undefined}
          onClick={rec.length ? () => { setOnlyProblems(problems ? !onlyProblems : false); requestAnimationFrame(() => checks.current?.scrollIntoView({ behavior: "smooth", block: "start" })); } : undefined}
          active={onlyProblems}
          sub={rec.length ? `${invoiced} of ${rec.length} dispatches invoiced${waiting ? ` · ${waiting} awaiting invoice` : ""}` : "No dispatches to check"} />
      </StatGrid>

      <div className={`${SPLIT} mb-5`}>
        <Card>
          <CardHeader title="Trucks by hour" description={busiest.month ? `Busiest at ${hh(busiest.month)}: ${busiest.out + busiest.in} weighing${busiest.out + busiest.in === 1 ? "" : "s"}.` : "Weighings each hour, Ghana time"} />
          {!d ? <Skeleton className="mx-5 mb-5 h-[220px]" /> : (
            <MonthlyChart rows={hours} height={220} whole
              series={[{ key: "out", label: "Cement out", color: "var(--chart-1)" }, { key: "in", label: "Material in", color: "var(--chart-5)" }]}
              format={(v) => `${v} truck${v === 1 ? "" : "s"}`} axisFormat={(v) => String(v)}
              labelOf={(k) => hh(k)} titleOf={(k) => `${hh(k)}–${hh((Number(k) + 1) % 24)}`} clickHint="Click to show this hour"
              onMonth={(k) => { setHour(hour === Number(k) ? null : Number(k)); toTable(); }} picked={hour === null ? null : String(hour)} />
          )}
        </Card>
        <Card>
          <CardHeader title="Cement out by product" />
          {!d ? <Skeleton className="mx-5 mb-5 h-40" /> : products.length ? (
            <Breakdown parts={products} format={(v) => tonnesOf(v)} picked={product}
              onPick={(k) => { setProduct(k); setOp(k ? "DISPATCH" : null); if (k) toTable(); }} />
          ) : <p className="px-5 pb-5 text-[13px] text-muted">No cement left the plant on this day.</p>}
        </Card>
      </div>

      <div ref={checks} className="min-w-0 scroll-mt-20"><Card className="mb-5">
        <CardHeader title="Dispatches against billing" />
        {onlyProblems ? <FilterNote onClear={() => setOnlyProblems(false)}>{shownRec.length} dispatch{shownRec.length === 1 ? "" : "es"} not billed or billed a different quantity</FilterNote> : null}
        {!d ? <div className="p-5"><Skeleton className="h-32" /></div> : (
          <div className="border-t border-border p-4">
            <MiniTable rows={shownRec} empty="No cement left the plant on this day." pageSize={25} cols={[
              { h: "Truck", c: (r) => <div><p className="font-mono font-semibold text-ink">{r.vehicle_reg}</p><p className="font-mono text-[11.5px] text-faint">{r.ticket_no}</p></div> },
              { h: "Customer", c: (r) => <div><p>{r.customer_name}</p><p className="text-[11.5px] text-faint">{r.order_no} · {r.slip_no}</p></div> },
              { h: "Loaded", right: true, c: (r) => <div><p>{qty(r.loaded_quantity, r.uom)}</p><p className="text-[11.5px] text-faint">net {kg(r.net_kg)}</p></div> },
              { h: "Billed", right: true, c: (r) => r.billed_quantity ? qty(r.billed_quantity, r.uom) : "—" },
              { h: "Invoice", c: (r) => r.invoice_no ? <span className="font-mono">{r.invoice_no}</span> : <span className="text-faint">Not yet</span> },
              { h: "Check", c: (r) => { const [label, tone] = RECONCILIATION[r.check]; return <Badge tone={tone}>{label}</Badge>; } },
            ]} />
            {problems ? (
              <p className="mt-3 flex items-start gap-2 text-[12.5px] text-bad"><TriangleAlert className="mt-0.5 size-4 shrink-0" />Finance must check these before the day closes.</p>
            ) : rec.length ? (
              <p className="mt-3 flex items-center gap-2 text-[12.5px] text-good"><CircleCheck className="size-4" />Every truck that left is billed.</p>
            ) : null}
          </div>
        )}
      </Card></div>

      <div className="mb-5 grid gap-5 lg:grid-cols-2">
        <Card>
          <CardHeader title="Raw materials in" />
          <div className="border-t border-border p-4">
            <MiniTable rows={d?.received} empty="Nothing received." cols={[
              { h: "Material", c: (r) => r.name }, { h: "Trucks", right: true, c: (r) => r.trucks }, { h: "Received", right: true, c: (r) => tonnesOf(toNumber(r.kg) / 1000) },
            ]} />
          </div>
        </Card>
        <Card>
          <CardHeader title="Time on site" />
          <div className="border-t border-border p-4">
            <MiniTable rows={d?.turnaround} empty="No truck has left yet." cols={[
              { h: "Here for", c: (r) => GATE_PURPOSE[r.purpose] }, { h: "Trucks", right: true, c: (r) => r.trucks },
              { h: "Average", right: true, c: (r) => `${toNumber(r.avg_minutes)} min` }, { h: "Longest", right: true, c: (r) => `${toNumber(r.max_minutes)} min` },
            ]} />
          </div>
        </Card>
      </div>

      <div ref={weighings} className="min-w-0 scroll-mt-20"><Card>
        <CardHeader title="Every weighing" />
        {filtered ? (
          <FilterNote onClear={() => { setOp(null); setHour(null); setProduct(null); }}>
            {tickets.length} weighing{tickets.length === 1 ? "" : "s"}{product ? ` of ${product}` : op === "DISPATCH" ? " of cement out" : op === "RECEIPT" ? " of material in" : ""}{hour !== null ? ` between ${hh(hour)} and ${hh((hour + 1) % 24)}` : ""}
          </FilterNote>
        ) : null}
        <DataTable key={`${op}-${hour}-${product}`} columns={cols} data={d ? tickets : undefined} loading={day.isLoading} getRowId={(t) => t.id}
          onRowClick={(t) => setOpen(t.id)}
          empty={<EmptyState icon={<Scale />} title={filtered ? "No weighings match" : "No weighings on this day"}
            action={!filtered && d?.lastDay ? <Button size="sm" onClick={() => setDate(d.lastDay)}>Go to {dayLabel(d.lastDay)}</Button> : undefined} />} />
      </Card></div>
      <TicketSheet id={open} onClose={() => setOpen(null)} siblings={tickets.map((t) => t.id)} onNavigate={(id) => setOpen(id)} />
    </div>
  );
}
