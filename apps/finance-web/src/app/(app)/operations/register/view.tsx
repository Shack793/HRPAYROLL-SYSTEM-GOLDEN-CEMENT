"use client";

import { Badge, Button, Card, CardHeader, type ColumnDef, DataTable, EmptyState, Input, PageHeader, Skeleton, time, toNumber, StatCard } from "@pms/ui";
import { CircleCheck, Download, Scale, TriangleAlert } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OperationsNav, OperationsError, RefreshStatus } from "@/components/operations/workspace";
import { OpsBadge, Tile } from "@/components/operations/bits";
import { MiniTable, today } from "@/components/toolbar";
import { download, useApi } from "@/lib/api";
import { GATE_PURPOSE, kg, OPS, qty, RECONCILIATION, type RegisterDay, type RegisterTicket, OPERATION, OUTCOME, tonnesOf } from "@/lib/operations";

/** The weighbridge register for a day: every weighing, what left and came in, time on site, and each dispatch checked against billing. */
export default function Register() {
  const [date, setDate] = useQueryState("date", parseAsString.withDefault(today()));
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

  const cols = React.useMemo<ColumnDef<RegisterTicket, unknown>[]>(() => [
    { accessorKey: "ticket_no", header: "Ticket", cell: ({ row: { original: t } }) => <div><p className={`font-mono text-[12.5px] font-medium text-ink ${t.voided_at ? "line-through opacity-60" : ""}`}>{t.ticket_no}</p><p className="text-[11.5px] text-faint">{time(t.weighed_at)} · {OPERATION[t.operation]} · {t.source === "MANUAL" ? "by hand" : "scale"}</p></div> },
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
        actions={<Button onClick={() => download(`${OPS}/weighbridge/register.csv`, { date })}><Download />Download CSV</Button>} />
      <OperationsNav />
      <div className="ops-section-heading"><div><h2>Daily closeout</h2></div><div className="flex flex-wrap gap-2"><Input type="date" value={date} max={today()} onChange={e => setDate(e.target.value === today() ? null : e.target.value || null)} className="h-9 w-40" aria-label="Day" /><RefreshStatus updatedAt={day.dataUpdatedAt} refreshing={day.isFetching} onRefresh={() => day.refetch()} /></div></div>
      {day.error ? <OperationsError message={day.error.message} retry={() => day.refetch()} /> : null}
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">
        <StatCard label="Tickets" icon={<Scale />} value={d ? d.tickets.length : 0} />
        <StatCard label="Cement out" icon={<Download />} value={outKg / 1000} decimals={1} suffix="t" />
        <StatCard label="Material in" icon={<Download />} value={inKg / 1000} decimals={1} suffix="t" />
        <StatCard label="Cement truck time on site" icon={<Scale />} value={cementStay ? toNumber(cementStay.avg_minutes) : 0} suffix=" min" upIsGood={false} />
        <StatCard label="Billing check" icon={<CircleCheck />} value={problems} upIsGood={false} />
      </div>

      <Card className="mb-5">
        <CardHeader title="Dispatches against billing" />
        {!d ? <div className="p-5"><Skeleton className="h-32" /></div> : (
          <div className="border-t border-border p-4">
            <MiniTable rows={rec} empty="No cement left the plant on this day." pageSize={25} cols={[
              { h: "Truck", c: (r) => <div><p className="font-mono font-semibold text-ink">{r.vehicle_reg}</p><p className="font-mono text-[11.5px] text-faint">{r.ticket_no}</p></div> },
              { h: "Customer", c: (r) => <div><p>{r.customer_name}</p><p className="text-[11.5px] text-faint">{r.order_no} · {r.slip_no}</p></div> },
              { h: "Loaded", right: true, c: (r) => <div><p>{qty(r.loaded_quantity, r.uom)}</p><p className="text-[11.5px] text-faint">net {kg(r.net_kg)}</p></div> },
              { h: "Billed", right: true, c: (r) => r.billed_quantity ? qty(r.billed_quantity, r.uom) : "—" },
              { h: "Invoice", c: (r) => r.invoice_no ? <span className="font-mono">{r.invoice_no}</span> : <span className="text-faint">Not yet</span> },
              { h: "Check", c: (r) => { const [label, tone] = RECONCILIATION[r.check]; return <Badge tone={tone}>{label}</Badge>; } },
            ]} />
            {problems ? (
              <p className="mt-3 flex items-start gap-2 text-[12.5px] text-bad"><TriangleAlert className="mt-0.5 size-4 shrink-0" />A truck that left without a billing line, or billed for a different quantity, needs finance to look at it before the day is closed.</p>
            ) : rec.length ? (
              <p className="mt-3 flex items-center gap-2 text-[12.5px] text-good"><CircleCheck className="size-4" />Every truck that left is on a billing line for what it carried.</p>
            ) : null}
          </div>
        )}
      </Card>

      <div className="mb-5 grid gap-5 lg:grid-cols-3">
        <Card>
          <CardHeader title="Cement out" />
          <div className="border-t border-border p-4">
            <MiniTable rows={d?.dispatched} empty="Nothing dispatched." cols={[
              { h: "Product", c: (r) => r.name }, { h: "Trucks", right: true, c: (r) => r.trucks }, { h: "Net", right: true, c: (r) => tonnesOf(toNumber(r.kg) / 1000) },
            ]} />
          </div>
        </Card>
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

      <Card>
        <CardHeader title="Every weighing" />
        <DataTable columns={cols} data={d?.tickets} loading={day.isLoading} getRowId={(t) => t.id}
          empty={<EmptyState icon={<Scale />} title="No weighings on this day" />} />
      </Card>
    </div>
  );
}
