// HSE environment: readings and groundwater against their limits, the spillage register, waste taken off site, the limits, and the period report.
"use client";

import { Badge, Button, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable, today, Toolbar } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import {
  allowedText, HSE, type LimitView, nowLocal, plain, type ReadingView, readingLabel, SPILL_SUBSTANCE, SPILL_UNIT, type SpillView, toIso, label,
} from "@/lib/hse";
import { useCan } from "@/lib/me";
import { addYears, decimalInput, decimalOk, localIn, localWithin } from "@/lib/operations";
import { invalidate } from "../parts";
import { WasteActions, WasteBoard, type WasteMode } from "../waste/board";

type Tab = "readings" | "groundwater" | "spills" | "waste" | "limits";
const MEDIUM: Record<string, string> = { AIR: "Air", NOISE: "Noise", WORKPLACE: "Workplace", GROUNDWATER: "Groundwater" };

export default function Environment() {
  const can = useCan();
  const [tabParam, setTab] = useQueryState("tab", parseAsString.withDefault("readings"));
  const tab = (["readings", "groundwater", "spills", "waste", "limits"].includes(tabParam) ? tabParam : "readings") as Tab;
  const [adding, setAdding] = React.useState(false);
  const [wasteAdding, setWasteAdding] = React.useState<WasteMode | null>(null);
  const [reporting, setReporting] = React.useState(false);
  const limits = useApi<LimitView[]>(`${HSE}/limits`);
  const water = tab === "groundwater";
  const measures = (limits.data ?? []).filter((l) => (l.medium === "GROUNDWATER") === water);
  const manage = can("HSE_MANAGE");
  const record = { readings: "Record reading", groundwater: "Record a sample", spills: "Record a spill" } as Partial<Record<Tab, string>>;
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Environment"
        description="Dust, noise and groundwater against the limits the plant works to, spills, and the waste taken off site."
        actions={<>
          <Button variant="ghost" onClick={() => setReporting(true)}>Report</Button>
          {tab === "waste" ? <WasteActions onAdd={setWasteAdding} /> : manage && record[tab] ? <Button variant="primary" onClick={() => setAdding(true)}>{record[tab]}</Button> : null}
        </>} />
      <Segmented className="mb-4" value={tab} onChange={(v) => { setAdding(false); setTab(v === "readings" ? null : v); }} options={[
        { value: "readings", label: "Readings" }, { value: "groundwater", label: "Groundwater" }, { value: "spills", label: "Spillages" },
        { value: "waste", label: "Waste" }, { value: "limits", label: "Limits" },
      ]} />
      {tab === "readings" || tab === "groundwater" ? <Readings key={tab} groundwater={water} measures={measures} /> : null}
      {tab === "spills" ? <Spills /> : null}
      {tab === "waste" ? <WasteBoard adding={wasteAdding} onAdding={setWasteAdding} /> : null}
      {tab === "limits" ? <Limits limits={limits.data} loading={limits.isLoading} /> : null}
      <ReadingDialog open={adding && (tab === "readings" || water)} onClose={() => setAdding(false)} limits={measures} groundwater={water} />
      <SpillDialog open={adding && tab === "spills"} onClose={() => setAdding(false)} />
      <ReportDialog open={reporting} onClose={() => setReporting(false)} />
    </>
  );
}

function Readings({ groundwater, measures }: { groundwater: boolean; measures: LimitView[] }) {
  const [param, setParam] = React.useState("");
  const [days, setDays] = React.useState(groundwater ? "90" : "30");
  const readings = useApi<ReadingView[]>(`${HSE}/readings`, { parameter: param || undefined, groundwater, days }, { keepPrevious: true });
  return (
    <>
      <Toolbar>
        <NativeSelect value={param} onChange={(e) => setParam(e.target.value)} className="h-9 w-56" aria-label="Measure">
          <option value="">All measures</option>{measures.map((l) => <option key={l.parameter} value={l.parameter}>{l.label}</option>)}
        </NativeSelect>
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-44" aria-label="Period">
          <option value="30">Last 30 days</option><option value="90">Last 90 days</option><option value="365">Last 12 months</option>
        </NativeSelect>
      </Toolbar>
      <MiniTable rows={readings.data} empty={readings.isLoading ? "Loading…" : groundwater ? "No groundwater samples in this period." : "No readings in this period."} pageSize={25} cols={[
        { h: "When", sort: (r) => r.measuredAt, c: (r) => <span className="whitespace-nowrap">{dateTime(r.measuredAt)}</span> },
        { h: "What", sort: (r) => r.label, c: (r) => r.label },
        { h: "Where", sort: (r) => r.point, c: (r) => <span>{r.point}{r.note ? <span className="block text-[11.5px] text-faint">{r.note}</span> : null}</span> },
        { h: "Value", right: true, sort: (r) => Number(r.value), c: (r) => `${plain(r.value)} ${r.unit}` },
        { h: "Allowed", right: true, c: (r) => allowedText(r.limitMin, r.limitValue, r.unit) },
        { h: "Status", sort: (r) => readingLabel(r)[0], c: (r) => <Badge tone={readingLabel(r)[1]}>{readingLabel(r)[0]}</Badge> },
      ]} />
    </>
  );
}

function Spills() {
  const [days, setDays] = React.useState("90");
  const [openId, setOpenId] = React.useState<string | null>(null);
  const spills = useApi<SpillView[]>(`${HSE}/spills`, { from: today(-Number(days)), to: today() }, { keepPrevious: true });
  const opened = spills.data?.find((s) => s.id === openId) ?? null;
  return (
    <>
      <Toolbar>
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-44" aria-label="Period">
          <option value="90">Last 90 days</option><option value="365">Last 12 months</option><option value="1825">Last 5 years</option>
        </NativeSelect>
      </Toolbar>
      <MiniTable rows={spills.data} empty={spills.isLoading ? "Loading…" : "No spills in this period."} pageSize={25} cols={[
        { h: "Spill", sort: (s) => s.occurredAt, c: (s) => (
          <span className="whitespace-nowrap">
            <button type="button" className="text-left font-mono text-accent hover:underline" onClick={() => setOpenId(s.id)}>{s.spillNo}</button>
            <span className="block text-[11.5px] text-faint">{dateTime(s.occurredAt)}</span>
          </span>
        ) },
        { h: "What", sort: (s) => s.substance, c: (s) => <span>{label(SPILL_SUBSTANCE, s.substance)}<span className="block text-[11.5px] text-faint">{amount(s)}</span></span> },
        { h: "Where", sort: (s) => s.location, c: (s) => s.location },
        { h: "Water", sort: (s) => (s.reachedWater ? 1 : 0), c: (s) => (s.reachedWater ? <Badge tone="bad">Reached water</Badge> : <span className="text-faint">No</span>) },
        { h: "EPA", c: (s) => (s.reportedToEpa ? <Badge tone="good">Reported</Badge> : <span className="text-faint">Not reported</span>) },
        { h: "Recorded by", c: (s) => s.recordedName },
      ]} />
      <Sheet open={!!opened} onOpenChange={(o) => !o && setOpenId(null)} title={opened ? `${label(SPILL_SUBSTANCE, opened.substance)} spill` : "Spill"}
        subtitle={opened ? `${opened.spillNo}, ${dateTime(opened.occurredAt)}` : undefined}>
        {opened ? (
          <div className="grid gap-6">
            <Facts cols={2} items={[
              ["Where", opened.location], ["How much", amount(opened)], ["Reached water", opened.reachedWater ? "Yes" : "No"],
              ["Reported to the EPA", opened.reportedToEpa ? "Yes" : "No"], ["Recorded by", `${opened.recordedName}, ${dateTime(opened.recordedAt)}`],
            ]} />
            <section className="grid gap-1.5">
              <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Cause</h3>
              <p className="whitespace-pre-line text-[13.5px] text-ink">{opened.cause ?? "Not recorded."}</p>
            </section>
            <section className="grid gap-1.5">
              <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Clean-up</h3>
              <p className="whitespace-pre-line text-[13.5px] text-ink">{opened.cleanup}</p>
            </section>
          </div>
        ) : null}
      </Sheet>
    </>
  );
}

function amount(s: SpillView): string {
  return s.quantity === null ? "Amount not measured" : `${plain(s.quantity)} ${label(SPILL_UNIT, s.unit)}`;
}

function Limits({ limits, loading }: { limits: LimitView[] | undefined; loading: boolean }) {
  const can = useCan();
  const [edit, setEdit] = React.useState<LimitView | null>(null);
  return (
    <>
      <MiniTable rows={limits} empty={loading ? "Loading…" : "No limits."} pageSize={25} cols={[
        { h: "Measure", sort: (l) => l.label, c: (l) => l.label },
        { h: "Kind", sort: (l) => l.medium, c: (l) => label(MEDIUM, l.medium) },
        { h: "Allowed", right: true, c: (l) => (l.limitValue === null && l.limitMin === null ? <span className="text-faint">No limit set</span> : allowedText(l.limitMin, l.limitValue, l.unit)) },
        { h: "Basis", c: (l) => l.basis ?? "—" },
        { h: "Last changed", sort: (l) => l.updatedAt, c: (l) => l.updatedAt ? <span>{dateTime(l.updatedAt)}<span className="block text-[11.5px] text-faint">{l.updatedName}</span></span> : "—" },
        { h: "", c: (l) => can("HSE_APPROVE") ? <Button size="sm" variant="ghost" onClick={() => setEdit(l)}>Edit</Button> : null },
      ]} />
      <LimitDialog limit={edit} onClose={() => setEdit(null)} />
    </>
  );
}

function ReadingDialog({ open, onClose, limits, groundwater }: { open: boolean; onClose: () => void; limits: LimitView[]; groundwater: boolean }) {
  const [f, setF] = React.useState({ parameter: "", point: "", measuredAt: "", value: "", note: "" });
  React.useEffect(() => { if (open) setF({ parameter: "", point: "", measuredAt: nowLocal(), value: "", note: "" }); }, [open]);
  const unit = limits.find((l) => l.parameter === f.parameter)?.unit;
  const save = useAction(() => api(`${HSE}/readings`, { body: { parameter: f.parameter, point: f.point.trim(), measuredAt: toIso(f.measuredAt), value: f.value, note: f.note.trim() || undefined } }),
    { success: groundwater ? "Sample recorded" : "Reading recorded", invalidate, onSuccess: onClose });
  const whenOk = localWithin(f.measuredAt, -90 * 24 * 60, 10);
  const valueOk = decimalOk(f.value, 0, 999_999.999, 3);
  const ok = !!f.parameter && !!f.point.trim() && whenOk && valueOk;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={groundwater ? "Record a groundwater sample" : "Record a reading"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4">
        <Field label="What was measured"><NativeSelect value={f.parameter} onChange={(e) => setF({ ...f, parameter: e.target.value })}><option value="">Choose…</option>
          {limits.map((l) => <option key={l.parameter} value={l.parameter}>{l.label}</option>)}</NativeSelect></Field>
        <Field label="Where"><Input value={f.point} maxLength={120} placeholder={groundwater ? "Borehole 2, monitoring well…" : "North fenceline, cement mill…"} onChange={(e) => setF({ ...f, point: e.target.value })} /></Field>
        <Field label={groundwater ? "When it was sampled" : "When"} error={f.measuredAt && !whenOk ? "In the last 90 days." : undefined}>
          <Input type="datetime-local" value={f.measuredAt} min={localIn(-90 * 24 * 60)} max={localIn(10)} onChange={(e) => setF({ ...f, measuredAt: e.target.value })} />
        </Field>
        <Field label={unit ? `Value (${unit})` : "Value"} error={f.value && !valueOk ? "From 0 to 999,999.999, with up to 3 decimals." : undefined}>
          <Input inputMode="decimal" value={f.value} className="text-right tabular" onChange={(e) => setF({ ...f, value: decimalInput(e.target.value) })} />
        </Field>
        <Field label="Note (optional)"><Textarea rows={2} value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

const SPILL_BLANK = { occurredAt: "", location: "", substance: "", quantity: "", unit: "", cause: "", cleanup: "", reachedWater: false, reportedToEpa: false };

function SpillDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [f, setF] = React.useState(SPILL_BLANK);
  React.useEffect(() => { if (open) setF({ ...SPILL_BLANK, occurredAt: nowLocal() }); }, [open]);
  const whenOk = localWithin(f.occurredAt, -365 * 24 * 60, 10);
  const amountOk = f.quantity === "" ? f.unit === "" : decimalOk(f.quantity, 0.001, 999_999.999, 3) && f.unit !== "";
  const ok = whenOk && f.location.trim().length >= 2 && !!f.substance && amountOk && f.cleanup.trim().length >= 2;
  const save = useAction(() => api(`${HSE}/spills`, { body: {
    occurredAt: toIso(f.occurredAt), location: f.location.trim(), substance: f.substance, quantity: f.quantity || undefined, unit: f.unit || undefined,
    cause: f.cause.trim() || undefined, cleanup: f.cleanup.trim(), reachedWater: f.reachedWater, reportedToEpa: f.reportedToEpa,
  } }), { success: "Spill recorded", invalidate, onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record a spill"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="What spilled"><NativeSelect value={f.substance} onChange={(e) => setF({ ...f, substance: e.target.value })}><option value="">Choose…</option>
            {Object.entries(SPILL_SUBSTANCE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
          <Field label="When" error={f.occurredAt && !whenOk ? "In the last 12 months." : undefined}>
            <Input type="datetime-local" value={f.occurredAt} min={localIn(-365 * 24 * 60)} max={localIn(10)} onChange={(e) => setF({ ...f, occurredAt: e.target.value })} />
          </Field>
        </div>
        <Field label="Where"><Input value={f.location} maxLength={120} placeholder="Diesel bay, packing house…" onChange={(e) => setF({ ...f, location: e.target.value })} /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="How much (optional)" error={f.quantity && !decimalOk(f.quantity, 0.001, 999_999.999, 3) ? "Above 0, with up to 3 decimals." : undefined}>
            <Input inputMode="decimal" value={f.quantity} className="text-right tabular" onChange={(e) => setF({ ...f, quantity: decimalInput(e.target.value) })} />
          </Field>
          <Field label="Unit" error={f.quantity && !f.unit ? "Choose the unit." : f.unit && !f.quantity ? "Enter the amount, or clear the unit." : undefined}>
            <NativeSelect value={f.unit} onChange={(e) => setF({ ...f, unit: e.target.value })}><option value="">—</option>
              {Object.entries(SPILL_UNIT).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect>
          </Field>
        </div>
        <Field label="Cause (optional)"><Textarea rows={2} value={f.cause} maxLength={1000} onChange={(e) => setF({ ...f, cause: e.target.value })} /></Field>
        <Field label="How it was cleaned up"><Textarea rows={2} value={f.cleanup} maxLength={1000} onChange={(e) => setF({ ...f, cleanup: e.target.value })} /></Field>
        <label className="flex items-center gap-2 text-[13.5px] text-fg">
          <input type="checkbox" checked={f.reachedWater} onChange={(e) => setF({ ...f, reachedWater: e.target.checked })} />It reached a drain, a stream or the groundwater
        </label>
        <label className="flex items-center gap-2 text-[13.5px] text-fg">
          <input type="checkbox" checked={f.reportedToEpa} onChange={(e) => setF({ ...f, reportedToEpa: e.target.checked })} />It was reported to the EPA
        </label>
      </div>
    </Dialog>
  );
}

function LimitDialog({ limit, onClose }: { limit: LimitView | null; onClose: () => void }) {
  const [f, setF] = React.useState({ value: "", min: "", basis: "" });
  React.useEffect(() => { if (limit) setF({ value: limit.limitValue ?? "", min: limit.limitMin ?? "", basis: limit.basis ?? "" }); }, [limit]);
  const range = limit?.medium === "GROUNDWATER";
  const save = useAction(() => api(`${HSE}/limits/${limit!.parameter}`, { method: "PUT", body: {
    limitValue: f.value === "" ? null : f.value, limitMin: range && f.min !== "" ? f.min : null, basis: f.basis.trim(),
  } }), { success: "Limit saved", invalidate, onSuccess: onClose });
  const valueOk = f.value === "" || decimalOk(f.value, 0.001, 9_999_999.999, 3);
  const minOk = !range || f.min === "" || decimalOk(f.min, 0.001, 9_999_999.999, 3);
  const orderOk = !range || f.min === "" || f.value === "" || Number(f.min) < Number(f.value);
  return (
    <Dialog open={!!limit} onOpenChange={(o) => !o && onClose()} title={limit ? `Limit for ${limit.label}` : "Limit"}
      description="Leave a value empty if there is none. Readings cannot be outside a limit that is not set."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!valueOk || !minOk || !orderOk || !f.basis.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <div className={range ? "grid gap-4 sm:grid-cols-2" : "grid gap-4"}>
          {range ? (
            <Field label={`Lowest allowed (${limit?.unit}, optional)`} error={!minOk ? "Above 0, with up to 3 decimals." : !orderOk ? "Under the highest allowed." : undefined}>
              <Input inputMode="decimal" value={f.min} className="text-right tabular" onChange={(e) => setF({ ...f, min: decimalInput(e.target.value) })} />
            </Field>
          ) : null}
          <Field label={limit?.unit ? `${range ? "Highest allowed" : "Limit"} (${limit.unit}, optional)` : "Limit (optional)"} error={valueOk ? undefined : "Above 0 and up to 9,999,999.999, with up to 3 decimals."}>
            <Input inputMode="decimal" value={f.value} className="text-right tabular" onChange={(e) => setF({ ...f, value: decimalInput(e.target.value) })} />
          </Field>
        </div>
        <Field label="Where the limit comes from" hint="The law, the permit or the company rule."><Textarea rows={2} value={f.basis} maxLength={300} onChange={(e) => setF({ ...f, basis: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function ReportDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [f, setF] = React.useState({ from: "", to: "" });
  React.useEffect(() => { if (open) setF({ from: `${today().slice(0, 8)}01`, to: today() }); }, [open]);
  const ok = !!f.from && !!f.to && f.from <= f.to && f.from >= addYears(f.to, -5);
  const get = (format: "xlsx" | "pdf") => download(`${HSE}/environment/report`, { from: f.from, to: f.to, format });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Environment report"
      description="Measurements against their limits, groundwater, spills and the waste taken off site, for the period you choose."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="ghost" disabled={!ok} onClick={() => get("xlsx")}>Excel</Button><Button variant="primary" disabled={!ok} onClick={() => get("pdf")}>PDF to print</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="From"><Input type="date" value={f.from} max={f.to || today()} onChange={(e) => setF({ ...f, from: e.target.value })} /></Field>
        <Field label="To" error={f.from && f.to && !ok ? "On or after the start, within five years." : undefined}>
          <Input type="date" value={f.to} min={f.from} onChange={(e) => setF({ ...f, to: e.target.value })} />
        </Field>
      </div>
    </Dialog>
  );
}
