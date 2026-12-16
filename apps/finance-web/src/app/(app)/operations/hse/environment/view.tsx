// HSE environment: monitoring readings against their limits, and the limits themselves.
"use client";

import { Badge, Button, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MiniTable, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { HSE, type LimitView, nowLocal, plain, type ReadingView, readingLabel, toIso } from "@/lib/hse";
import { useCan } from "@/lib/me";
import { decimalInput, decimalOk, localIn, localWithin } from "@/lib/operations";
import { invalidate } from "../parts";

export default function Environment() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("readings"));
  const [param, setParam] = useQueryState("measure", parseAsString.withDefault(""));
  const [days, setDays] = React.useState("30");
  const [adding, setAdding] = React.useState(false);
  const [edit, setEdit] = React.useState<LimitView | null>(null);
  const limits = useApi<LimitView[]>(`${HSE}/limits`);
  const readings = useApi<ReadingView[]>(tab === "limits" ? null : `${HSE}/readings`, { parameter: param || undefined, days }, { keepPrevious: true });
  const limitsTab = tab === "limits";
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Environment"
        description="Dust, noise, water and other measurements, checked against the limits the plant works to."
        actions={can("HSE_MANAGE") && !limitsTab ? <Button variant="primary" onClick={() => setAdding(true)}>Record reading</Button> : null} />
      <Segmented className="mb-4" value={limitsTab ? "limits" : "readings"} onChange={(v) => setTab(v === "readings" ? null : v)}
        options={[{ value: "readings", label: "Readings" }, { value: "limits", label: "Limits" }]} />
      {limitsTab ? (
        <MiniTable rows={limits.data} empty={limits.isLoading ? "Loading…" : "No limits."} pageSize={25} cols={[
          { h: "Measure", sort: (l) => l.label, c: (l) => l.label },
          { h: "Limit", right: true, sort: (l) => (l.limitValue === null ? null : Number(l.limitValue)), c: (l) => l.limitValue === null ? <span className="text-faint">No limit set</span> : `${plain(l.limitValue)} ${l.unit}` },
          { h: "Basis", c: (l) => l.basis ?? "—" },
          { h: "Last changed", sort: (l) => l.updatedAt, c: (l) => l.updatedAt ? <span>{dateTime(l.updatedAt)}<span className="block text-[11.5px] text-faint">{l.updatedName}</span></span> : "—" },
          { h: "", c: (l) => can("HSE_APPROVE") ? <Button size="sm" variant="ghost" onClick={() => setEdit(l)}>Edit</Button> : null },
        ]} />
      ) : (
        <>
          <Toolbar>
            <NativeSelect value={param} onChange={(e) => setParam(e.target.value || null)} className="h-9 w-56" aria-label="Measure">
              <option value="">All measures</option>{(limits.data ?? []).map((l) => <option key={l.parameter} value={l.parameter}>{l.label}</option>)}
            </NativeSelect>
            <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-44" aria-label="Period">
              <option value="30">Last 30 days</option><option value="90">Last 90 days</option><option value="365">Last 12 months</option>
            </NativeSelect>
          </Toolbar>
          <MiniTable rows={readings.data} empty={readings.isLoading ? "Loading…" : "No readings in this period."} pageSize={25} cols={[
            { h: "When", sort: (r) => r.measuredAt, c: (r) => <span className="whitespace-nowrap">{dateTime(r.measuredAt)}</span> },
            { h: "What", sort: (r) => r.label, c: (r) => r.label },
            { h: "Where", sort: (r) => r.point, c: (r) => <span>{r.point}{r.note ? <span className="block text-[11.5px] text-faint">{r.note}</span> : null}</span> },
            { h: "Value", right: true, sort: (r) => Number(r.value), c: (r) => `${plain(r.value)} ${r.unit}` },
            { h: "Limit", right: true, c: (r) => r.limitValue === null ? "—" : `${plain(r.limitValue)} ${r.unit}` },
            { h: "Status", sort: (r) => readingLabel(r)[0], c: (r) => <Badge tone={readingLabel(r)[1]}>{readingLabel(r)[0]}</Badge> },
          ]} />
        </>
      )}
      <ReadingDialog open={adding} onClose={() => setAdding(false)} limits={limits.data ?? []} />
      <LimitDialog limit={edit} onClose={() => setEdit(null)} />
    </>
  );
}

function ReadingDialog({ open, onClose, limits }: { open: boolean; onClose: () => void; limits: LimitView[] }) {
  const [f, setF] = React.useState({ parameter: "", point: "", measuredAt: "", value: "", note: "" });
  React.useEffect(() => { if (open) setF({ parameter: "", point: "", measuredAt: nowLocal(), value: "", note: "" }); }, [open]);
  const unit = limits.find((l) => l.parameter === f.parameter)?.unit;
  const save = useAction(() => api(`${HSE}/readings`, { body: { parameter: f.parameter, point: f.point.trim(), measuredAt: toIso(f.measuredAt), value: f.value, note: f.note.trim() || undefined } }),
    { success: "Reading recorded", invalidate, onSuccess: onClose });
  const whenOk = localWithin(f.measuredAt, -90 * 24 * 60, 10);
  const valueOk = decimalOk(f.value, 0, 999_999.999, 3);
  const ok = !!f.parameter && !!f.point.trim() && whenOk && valueOk;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record a reading"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4">
        <Field label="What was measured"><NativeSelect value={f.parameter} onChange={(e) => setF({ ...f, parameter: e.target.value })}><option value="">Choose…</option>
          {limits.map((l) => <option key={l.parameter} value={l.parameter}>{l.label}</option>)}</NativeSelect></Field>
        <Field label="Where"><Input value={f.point} maxLength={120} onChange={(e) => setF({ ...f, point: e.target.value })} /></Field>
        <Field label="When" error={f.measuredAt && !whenOk ? "In the last 90 days." : undefined}>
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

function LimitDialog({ limit, onClose }: { limit: LimitView | null; onClose: () => void }) {
  const [f, setF] = React.useState({ value: "", basis: "" });
  React.useEffect(() => { if (limit) setF({ value: limit.limitValue ?? "", basis: limit.basis ?? "" }); }, [limit]);
  const save = useAction(() => api(`${HSE}/limits/${limit!.parameter}`, { method: "PUT", body: { limitValue: f.value === "" ? null : f.value, basis: f.basis.trim() } }),
    { success: "Limit saved", invalidate, onSuccess: onClose });
  const valueOk = f.value === "" || decimalOk(f.value, 0.001, 9_999_999.999, 3);
  return (
    <Dialog open={!!limit} onOpenChange={(o) => !o && onClose()} title={limit ? `Limit for ${limit.label}` : "Limit"}
      description="Leave the value empty if there is no limit. Readings cannot be over a limit that is not set."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!valueOk || !f.basis.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label={limit?.unit ? `Limit (${limit.unit}, optional)` : "Limit (optional)"} error={valueOk ? undefined : "Above 0 and up to 9,999,999.999, with up to 3 decimals."}>
          <Input inputMode="decimal" value={f.value} className="text-right tabular" onChange={(e) => setF({ ...f, value: decimalInput(e.target.value) })} />
        </Field>
        <Field label="Where the limit comes from" hint="The law, the permit or the company rule."><Textarea rows={2} value={f.basis} maxLength={300} onChange={(e) => setF({ ...f, basis: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}
