"use client";

import { Badge, Button, Card, date, dateTime, Dialog, EmptyState, Field, Input, Meter, NativeSelect, PageHeader, Segmented, Textarea, toNumber } from "@pms/ui";
import { Plus, Ship } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Tile } from "@/components/operations/bits";
import { MiniTable, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type Discharge, DISCHARGE_STATUS, SUPPLY, type SupplySummary, type Unmatched } from "@/lib/fleet";
import { useCan } from "@/lib/me";
import { decimalInput, kg, OPS, type Supplier, tonnesOf } from "@/lib/operations";

const invalidate = ["/api/v1/supply", "/api/v1/operations"];

/**
 * Bulk discharges of raw material: a vessel's cargo trucked from the port, a quarry run, a supplier's contract quantity.
 * Every load weighed in counts against its discharge; finishing compares what arrived with what was expected.
 */
export default function Supply() {
  const can = useCan();
  const router = useRouter();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("discharges"));
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault(""));
  const [opening, setOpening] = React.useState(false);
  const summary = useApi<SupplySummary>(`${SUPPLY}/summary`, undefined, { refetchInterval: 60_000 });
  const list = useApi<Discharge[]>(`${SUPPLY}/discharges`, { status: status || undefined }, { keepPrevious: true, refetchInterval: 60_000 });
  const unmatched = useApi<Unmatched[]>(tab === "unmatched" ? `${SUPPLY}/unmatched` : null, { days: 30 });
  const s = summary.data;
  return (
    <>
      <PageHeader eyebrow="Supply" title="Bulk discharges"
        description="Each load weighed in joins its discharge. When it is done, what arrived is compared with what was expected."
        actions={can("SUPPLY_MANAGE") ? <Button variant="primary" onClick={() => setOpening(true)}><Plus />Open a discharge</Button> : null} />
      <div className="mb-5 grid grid-cols-2 gap-3 md:grid-cols-4">
        <Tile label="Discharging" value={s?.open ?? "—"} />
        <Tile label="Waiting for sign-off" value={s?.awaitingSignOff ?? "—"} tone={s?.awaitingSignOff ? "warn" : undefined} />
        <Tile label="Loads in today" value={s ? s.loadsToday : "—"} sub={s ? tonnesOf(s.tonnesToday) : undefined} />
        <Tile label="Receipts on no discharge" value={s?.unmatched ?? "—"} tone={s?.unmatched ? "warn" : undefined} sub="Last 30 days" />
      </div>
      <Segmented className="mb-4" value={tab} onChange={(v) => setTab(v === "discharges" ? null : v)}
        options={[{ value: "discharges", label: "Discharges", count: list.data?.length }, { value: "unmatched", label: "Receipts on no discharge", count: s?.unmatched || undefined }]} />
      {tab === "unmatched" ? <UnmatchedList rows={unmatched.data} loading={unmatched.isLoading} manage={can("SUPPLY_MANAGE")} /> : <>
        <Toolbar>
          <NativeSelect value={status} onChange={(e) => setStatus(e.target.value || null)} className="h-9 w-56" aria-label="Status">
            <option value="">Every discharge</option>{Object.entries(DISCHARGE_STATUS).map(([k, v]) => <option key={k} value={k}>{v[0]}</option>)}
          </NativeSelect>
        </Toolbar>
        {!list.data?.length ? <Card><EmptyState icon={<Ship />} title={list.isLoading ? "Loading…" : "No discharge yet"} /></Card> : (
          <div className="grid gap-3">
            {list.data.map((d) => (
              <Link key={d.id} href={`/operations/supply/${d.id}`} className="block rounded-xl border border-border bg-surface p-4 shadow-card transition-colors hover:border-accent/50">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <p className="text-[14px] font-semibold text-ink">{d.itemName} from {d.supplierName}</p>
                    <p className="text-[12.5px] text-muted"><span className="font-mono">{d.dischargeNo}</span> · {d.source}{d.reference ? ` · ${d.reference}` : ""} · from {date(d.startsOn)}</p>
                  </div>
                  <Badge tone={DISCHARGE_STATUS[d.status][1]}>{DISCHARGE_STATUS[d.status][0]}</Badge>
                </div>
                <div className="mt-3 grid gap-1.5">
                  <div className="flex items-baseline justify-between text-[13px] tabular"><span className="font-semibold text-ink">{tonnesOf(d.receivedTonnes)} of {tonnesOf(d.expectedTonnes)}</span>
                    <span className="text-muted">{d.loads} load{d.loads === 1 ? "" : "s"} · {d.trucks} truck{d.trucks === 1 ? "" : "s"}{d.lastLoadAt ? ` · last ${dateTime(d.lastLoadAt)}` : ""}</span></div>
                  <Meter value={Math.min(100, toNumber(d.progressPct))} />
                  <p className={`text-[12px] ${d.status === "OPEN" ? "text-faint" : d.withinTolerance ? "text-good" : "text-warn"}`}>
                    {d.status === "OPEN" ? `${tonnesOf(d.remainingTonnes)} still to come` : d.comparison}</p>
                </div>
              </Link>
            ))}
          </div>
        )}
      </>}
      <OpenDischargeDialog open={opening} onClose={() => setOpening(false)} onOpened={(d) => router.push(`/operations/supply/${d.id}`)} />
    </>
  );
}

function UnmatchedList({ rows, loading, manage }: { rows: Unmatched[] | undefined; loading: boolean; manage: boolean }) {
  const assign = useAction(({ id, ticket }: { id: string; ticket: string }) => api(`${SUPPLY}/discharges/${id}/loads`, { body: { ticketIds: [ticket] } }),
    { success: "Load added to the discharge", invalidate });
  return (
    <Card className="p-4">
      <p className="mb-3 text-[12.5px] text-muted">Raw material received in the last 30 days that is on no discharge: no discharge was open for its supplier and material, or more than one was.</p>
      {loading ? <p className="text-[13px] text-muted">Loading…</p> : (
        <MiniTable rows={rows} empty="Every receipt is on a discharge." pageSize={25} cols={[
          { h: "Ticket", c: (u) => <div><p className="font-mono text-[12.5px] text-ink">{u.load.ticketNo}</p><p className="text-[11.5px] text-faint">{dateTime(u.load.weighedAt)}</p></div> },
          { h: "Truck", c: (u) => <div><p className="font-mono">{u.load.vehicleReg}</p><p className="text-[11.5px] text-faint">{u.load.companyTruck ? `Company truck${u.load.apptNo ? `, ${u.load.apptNo}` : ""}` : "Haulier"}</p></div> },
          { h: "Material · supplier", c: (u) => <span>{u.load.material ?? "—"}<span className="block text-[11.5px] text-faint">{u.load.supplierName ?? "—"}</span></span> },
          { h: "Net", right: true, c: (u) => kg(u.load.netKg) },
          { h: "Discharge", c: (u) => u.discharges.length && manage ? (
            <NativeSelect className="h-8 w-56" value="" onChange={(e) => e.target.value && assign.mutate({ id: e.target.value, ticket: u.load.ticketId })} aria-label={`Discharge for ${u.load.ticketNo}`}>
              <option value="">Add to…</option>{u.discharges.map((d) => <option key={d.id} value={d.id}>{d.dischargeNo} · {d.supplierName} · {d.source}</option>)}
            </NativeSelect>) : <span className="text-faint">{u.discharges.length ? "—" : "No open discharge for it"}</span> },
        ]} />
      )}
    </Card>
  );
}

function OpenDischargeDialog({ open, onClose, onOpened }: { open: boolean; onClose: () => void; onOpened: (d: Discharge) => void }) {
  const options = useApi<{ suppliers: Supplier[]; materials: { code: string; name: string }[] }>(open ? `${SUPPLY}/options` : null);
  const blank = { itemCode: "", supplierId: "", source: "", reference: "", expectedTonnes: "", tolerancePct: "", startsOn: "", dueBy: "", note: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => { if (open) setF(blank); }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = useAction(() => api<Discharge>(`${SUPPLY}/discharges`, {
    body: { ...f, reference: f.reference || null, tolerancePct: f.tolerancePct || null, startsOn: f.startsOn || null, dueBy: f.dueBy || null, note: f.note || null },
  }), { success: (d) => `${d.dischargeNo} opened`, invalidate, onSuccess: (d) => { onClose(); onOpened(d); } });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  const ok = !!f.itemCode && !!f.supplierId && f.source.trim().length >= 2 && toNumber(f.expectedTonnes) > 0;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Open a discharge" className="max-w-2xl"
      description="Loads from this supplier for this material join it as they are weighed in. Company trucks can be booked for it, for several loads each."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Open</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Material"><NativeSelect value={f.itemCode} onChange={set("itemCode")}><option value="">Choose…</option>
          {(options.data?.materials ?? []).map((m) => <option key={m.code} value={m.code}>{m.name}</option>)}</NativeSelect></Field>
        <Field label="Supplier"><NativeSelect value={f.supplierId} onChange={set("supplierId")}><option value="">Choose…</option>
          {(options.data?.suppliers ?? []).filter((s) => s.category === "RAW_MATERIAL").map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}</NativeSelect></Field>
        <Field label="Where it comes from" className="sm:col-span-2"><Input value={f.source} onChange={set("source")} maxLength={200} placeholder="Tema Port, MV Atlantic Star" /></Field>
        <Field label="Reference (bill of lading, order)"><Input value={f.reference} onChange={set("reference")} maxLength={80} /></Field>
        <Field label="Tonnes expected"><Input inputMode="decimal" value={f.expectedTonnes} onChange={(e) => setF({ ...f, expectedTonnes: decimalInput(e.target.value) })} className="text-right tabular" /></Field>
        <Field label="Tolerance (%)" hint="Empty: the plant's usual tolerance"><Input inputMode="decimal" value={f.tolerancePct} onChange={(e) => setF({ ...f, tolerancePct: decimalInput(e.target.value) })} className="text-right tabular" placeholder="0.50" /></Field>
        <Field label="Starts"><Input type="date" value={f.startsOn} onChange={set("startsOn")} /></Field>
        <Field label="Due to finish (optional)"><Input type="date" value={f.dueBy} onChange={set("dueBy")} /></Field>
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} onChange={set("note")} maxLength={1000} /></Field>
      </div>
    </Dialog>
  );
}
