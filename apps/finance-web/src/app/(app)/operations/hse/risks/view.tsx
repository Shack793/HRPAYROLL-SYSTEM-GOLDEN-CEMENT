// HSE hazard register and workplace inspections: lists, detail, and recording.
"use client";

import { Badge, Button, date, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { Plus } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { today } from "@/components/toolbar";
import { Facts, MiniTable, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  type ActionView, CONTROL_LEVEL, type FileView, fixTitle, HSE, INSPECTION_KIND, type InspectionItem, type InspectionView, label, plural, RATING, type Rating, RISK_ASPECT,
  RISK_OCCASION, riskBand, type RiskView,
} from "@/lib/hse";
import { useCan } from "@/lib/me";
import { addYears, tooShort } from "@/lib/operations";
import { ActionsBlock, Block, FilesBlock, invalidate, Muted, NewActionDialog, Text, useOptions } from "../parts";

function RatingBadge({ score, rating }: { score: number; rating: Rating }) {
  return <Badge tone={RATING[rating][1]}>{score} {RATING[rating][0]}</Badge>;
}

export default function Risks() {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("register"));
  const [create, setCreate] = useQueryState("new", parseAsString);
  const inspections = tab === "inspections";
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Risks and inspections"
        description="The hazards on site and how they are controlled, and the checks made on the ground."
        actions={manage ? <Button variant="primary" onClick={() => setCreate("1")}>{inspections ? "Record inspection" : "Add a risk"}</Button> : null} />
      <Segmented className="mb-4" value={inspections ? "inspections" : "register"} onChange={(v) => setTab(v === "register" ? null : v)}
        options={[{ value: "register", label: "Hazard register" }, { value: "inspections", label: "Inspections" }]} />
      {inspections ? <InspectionList manage={manage} creating={create === "1"} onClose={() => setCreate(null)} /> : <Register manage={manage} creating={create === "1"} onClose={() => setCreate(null)} />}
    </>
  );
}

function Register({ manage, creating, onClose }: { manage: boolean; creating: boolean; onClose: () => void }) {
  const [status, setStatus] = React.useState("ACTIVE");
  const [aspect, setAspect] = React.useState("");
  const [edit, setEdit] = React.useState<RiskView | null>(null);
  const [retire, setRetire] = React.useState<RiskView | null>(null);
  const [openId, setOpenId] = React.useState<string | null>(null);
  const list = useApi<RiskView[]>(`${HSE}/risks`, { status }, { keepPrevious: true });
  const gone = useAction(({ r, reason }: { r: RiskView; reason: string }) => api(`${HSE}/risks/${r.id}/retire`, { body: { reason } }), { success: "Risk retired", invalidate });
  return (
    <>
      <Toolbar>
        <NativeSelect value={status} onChange={(e) => setStatus(e.target.value)} className="h-9 w-48" aria-label="Show">
          <option value="ACTIVE">Active risks</option><option value="RETIRED">Retired risks</option><option value="ALL">All risks</option>
        </NativeSelect>
        <NativeSelect value={aspect} onChange={(e) => setAspect(e.target.value)} className="h-9 w-48" aria-label="Type">
          <option value="">Every type</option>
          {Object.keys(RISK_ASPECT).map((k) => <option key={k} value={k}>{RISK_ASPECT[k]}</option>)}
        </NativeSelect>
      </Toolbar>
      <MiniTable rows={aspect ? list.data?.filter((r) => r.aspect === aspect) : list.data} empty={list.isLoading ? "Loading…" : "No risks here."} pageSize={25} cols={[
        { h: "Number", sort: (r) => r.riskNo, c: (r) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(r.id)}>{r.riskNo}</button> },
        { h: "Area", sort: (r) => r.area, c: (r) => r.area },
        { h: "Hazard", sort: (r) => r.hazard, c: (r) => <span>{r.hazard}<span className="block text-[11.5px] text-faint">{r.activity}</span></span> },
        { h: "Type", sort: (r) => label(RISK_ASPECT, r.aspect), c: (r) => <span>{label(RISK_ASPECT, r.aspect)}<span className="block text-[11.5px] text-faint">{label(RISK_OCCASION, r.occasion)}</span></span> },
        { h: "Risk", sort: (r) => r.score, c: (r) => <RatingBadge score={r.score} rating={r.rating} /> },
        { h: "With controls", sort: (r) => r.residualScore, c: (r) => <RatingBadge score={r.residualScore} rating={r.residualRating} /> },
        { h: "Control", sort: (r) => r.controlLevel, c: (r) => label(CONTROL_LEVEL, r.controlLevel) },
        { h: "Owner", sort: (r) => r.ownerName, c: (r) => r.ownerName },
        { h: "Review", sort: (r) => r.reviewOn, c: (r) => <span className="whitespace-nowrap">{date(r.reviewOn)} {r.reviewDue && r.status === "ACTIVE" ? <Badge tone="warn">Due</Badge> : null}</span> },
        { h: "", c: (r) => manage && r.status === "ACTIVE" ? (
          <div className="flex gap-1.5">
            <Button size="sm" variant="ghost" onClick={() => setEdit(r)}>Edit</Button>
            <Button size="sm" variant="ghost" onClick={() => setRetire(r)}>Retire</Button>
          </div>) : null },
      ]} />
      <RiskSheet id={openId} onClose={() => setOpenId(null)} manage={manage} />
      <RiskDialog open={creating || !!edit} onClose={() => { setEdit(null); onClose(); }} initial={edit ?? undefined} />
      <ConfirmDialog open={!!retire} onClose={() => setRetire(null)} title="Retire risk" description={retire ? `${retire.riskNo}: ${retire.hazard}` : undefined}
        action="Retire" danger note="required" noteLabel="Reason" noteMin={1} onConfirm={(reason) => gone.mutateAsync({ r: retire!, reason })} />
    </>
  );
}

function RiskSheet({ id, onClose, manage }: { id: string | null; onClose: () => void; manage: boolean }) {
  const q = useApi<{ risk: RiskView; actions: ActionView[] }>(id ? `${HSE}/risks/${id}` : null);
  const r = q.data?.risk;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={r ? `${r.riskNo}: ${r.hazard}` : "Risk"} subtitle={r ? `${r.area}, ${r.activity}` : undefined}>
      {!r ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <Facts cols={2} items={[
            ["Type", label(RISK_ASPECT, r.aspect)], ["When it arises", label(RISK_OCCASION, r.occasion)],
            ["Risk", <RatingBadge key="a" score={r.score} rating={r.rating} />], ["With controls", <RatingBadge key="b" score={r.residualScore} rating={r.residualRating} />],
            ["Likelihood and severity", `${r.likelihood} and ${r.severity}`], ["With controls", `${r.residualLikelihood} and ${r.residualSeverity}`],
            ["Owner", r.ownerName], ["Next review", date(r.reviewOn)], ["Control", label(CONTROL_LEVEL, r.controlLevel)], ["Status", r.status === "ACTIVE" ? "Active" : "Retired"],
          ]} />
          <div className="mt-5 grid gap-4">
            <Text label="What could happen" value={r.consequence} />
            <Text label="Controls in place" value={r.controls} />
            {r.retireReason ? <Text label="Retired because" value={r.retireReason} /> : null}
          </div>
          <ActionsBlock actions={q.data?.actions} manage={manage && r.status === "ACTIVE"} source="RISK" sourceId={r.id} />
        </div>
      )}
    </Sheet>
  );
}

const SCALE = [1, 2, 3, 4, 5];

function Scale({ value, onChange, name }: { value: number; onChange: (n: number) => void; name: string }) {
  return (
    <NativeSelect value={value} onChange={(e) => onChange(Number(e.target.value))} aria-label={name}>
      {SCALE.map((n) => <option key={n} value={n}>{n}</option>)}
    </NativeSelect>
  );
}

const BLANK_RISK = {
  area: "", activity: "", hazard: "", consequence: "", aspect: "SAFETY", occasion: "ROUTINE", likelihood: 3, severity: 3, controls: "", controlLevel: "",
  residualLikelihood: 2, residualSeverity: 2, ownerName: "", reviewOn: "",
};

function RiskDialog({ open, onClose, initial }: { open: boolean; onClose: () => void; initial?: RiskView }) {
  const options = useOptions(open);
  const [f, setF] = React.useState(BLANK_RISK);
  React.useEffect(() => {
    if (!open) return;
    setF(initial ? {
      area: initial.area, activity: initial.activity, hazard: initial.hazard, consequence: initial.consequence ?? "", aspect: initial.aspect, occasion: initial.occasion,
      likelihood: initial.likelihood, severity: initial.severity, controls: initial.controls, controlLevel: initial.controlLevel,
      residualLikelihood: initial.residualLikelihood, residualSeverity: initial.residualSeverity, ownerName: initial.ownerName, reviewOn: initial.reviewOn,
    } : { ...BLANK_RISK, reviewOn: today(365) });
  }, [open, initial]);
  const score = f.likelihood * f.severity;
  const residual = f.residualLikelihood * f.residualSeverity;
  const save = useAction(() => {
    const body = { ...f, area: f.area.trim(), activity: f.activity.trim(), hazard: f.hazard.trim(), consequence: f.consequence.trim() || undefined, controls: f.controls.trim(), ownerName: f.ownerName.trim() };
    return initial ? api(`${HSE}/risks/${initial.id}`, { method: "PATCH", body }) : api(`${HSE}/risks`, { body });
  }, { success: initial ? "Risk updated" : "Risk added", invalidate, onSuccess: onClose });
  const first = today();
  const last = addYears(first, 3);
  const reviewOk = f.reviewOn >= first && f.reviewOn <= last;
  const ok = f.area.trim().length >= 2 && f.activity.trim().length >= 2 && f.hazard.trim().length >= 2 && f.controls.trim().length >= 2 && !!f.controlLevel
    && f.ownerName.trim().length >= 2 && reviewOk && residual <= score;
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={initial ? `Edit ${initial.riskNo}` : "Add a risk"} className="max-w-2xl"
      description="Score each from 1 to 5. Likelihood: 1 is rare, 5 is almost certain. Severity: 1 is minor, 5 is a death."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{initial ? "Save" : "Add"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Area" error={tooShort(f.area, 2)}><Input value={f.area} maxLength={120} onChange={set("area")} /></Field>
        <Field label="Activity" error={tooShort(f.activity, 2)}><Input value={f.activity} maxLength={200} onChange={set("activity")} /></Field>
        <Field label="Type"><NativeSelect value={f.aspect} onChange={set("aspect")}>
          {(options.data?.riskAspects ?? Object.keys(RISK_ASPECT)).map((k) => <option key={k} value={k}>{label(RISK_ASPECT, k)}</option>)}</NativeSelect></Field>
        <Field label="When it arises"><NativeSelect value={f.occasion} onChange={set("occasion")}>
          {(options.data?.riskOccasions ?? Object.keys(RISK_OCCASION)).map((k) => <option key={k} value={k}>{label(RISK_OCCASION, k)}</option>)}</NativeSelect></Field>
        <Field label="Hazard" className="sm:col-span-2" error={tooShort(f.hazard, 2)}><Input value={f.hazard} maxLength={300} onChange={set("hazard")} /></Field>
        <Field label="What could happen (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.consequence} maxLength={300} onChange={set("consequence")} /></Field>
        <Field label="Likelihood"><Scale name="Likelihood" value={f.likelihood} onChange={(n) => setF({ ...f, likelihood: n })} /></Field>
        <Field label="Severity"><Scale name="Severity" value={f.severity} onChange={(n) => setF({ ...f, severity: n })} /></Field>
        <p className="text-[13px] text-muted sm:col-span-2">Risk score: <RatingBadge score={score} rating={riskBand(score)} /></p>
        <Field label="Controls in place" className="sm:col-span-2" error={tooShort(f.controls, 2)}><Textarea rows={3} value={f.controls} maxLength={1000} onChange={set("controls")} /></Field>
        <Field label="Kind of control"><NativeSelect value={f.controlLevel} onChange={set("controlLevel")}><option value="">Choose…</option>
          {(options.data?.controlLevels ?? Object.keys(CONTROL_LEVEL)).map((k) => <option key={k} value={k}>{label(CONTROL_LEVEL, k)}</option>)}</NativeSelect></Field>
        <span />
        <Field label="Likelihood with controls"><Scale name="Likelihood with controls" value={f.residualLikelihood} onChange={(n) => setF({ ...f, residualLikelihood: n })} /></Field>
        <Field label="Severity with controls"><Scale name="Severity with controls" value={f.residualSeverity} onChange={(n) => setF({ ...f, residualSeverity: n })} /></Field>
        <p className="text-[13px] text-muted sm:col-span-2">
          Risk with controls: <RatingBadge score={residual} rating={riskBand(residual)} />
          {residual > score ? <span className="ml-2 text-bad">It cannot be higher than the risk without controls.</span> : null}
        </p>
        <Field label="Owner" error={tooShort(f.ownerName, 2)}><Input value={f.ownerName} maxLength={120} onChange={set("ownerName")} /></Field>
        <Field label="Review by" error={f.reviewOn && !reviewOk ? "From today to three years ahead." : undefined}>
          <Input type="date" value={f.reviewOn} min={first} max={last} onChange={set("reviewOn")} />
        </Field>
      </div>
    </Dialog>
  );
}

function InspectionList({ manage, creating, onClose }: { manage: boolean; creating: boolean; onClose: () => void }) {
  const [days, setDays] = React.useState("90");
  const [openId, setOpenId] = React.useState<string | null>(null);
  const [raise, setRaise] = React.useState<{ id: string; no: string; failed: InspectionItem[] } | null>(null);
  const list = useApi<InspectionView[]>(`${HSE}/inspections`, { days }, { keepPrevious: true });
  return (
    <>
      <Toolbar>
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-48" aria-label="Period">
          <option value="30">Last 30 days</option><option value="90">Last 90 days</option><option value="365">Last 12 months</option>
        </NativeSelect>
      </Toolbar>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No inspections in this period."} pageSize={25} cols={[
        { h: "Number", sort: (r) => r.inspectionNo, c: (r) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(r.id)}>{r.inspectionNo}</button> },
        { h: "Kind", sort: (r) => label(INSPECTION_KIND, r.kind), c: (r) => label(INSPECTION_KIND, r.kind) },
        { h: "Area", sort: (r) => r.area, c: (r) => r.area },
        { h: "Date", sort: (r) => r.inspectedOn, c: (r) => date(r.inspectedOn) },
        { h: "Checked", right: true, sort: (r) => r.checked, c: (r) => r.checked },
        { h: "Failed", sort: (r) => r.failed, c: (r) => r.failed ? <Badge tone="bad">{r.failed} failed</Badge> : <Badge tone="good">None</Badge> },
        { h: "Open actions", right: true, sort: (r) => r.openActions, c: (r) => r.openActions || "—" },
      ]} />
      <InspectionSheet id={openId} onClose={() => setOpenId(null)} manage={manage} />
      <InspectionDialog open={creating} onClose={onClose} onSaved={(r, failed) => { if (failed.length) setRaise({ id: r.id, no: r.inspectionNo, failed }); }} />
      <RaiseActions target={raise} onClose={() => setRaise(null)} />
    </>
  );
}

function InspectionSheet({ id, onClose, manage }: { id: string | null; onClose: () => void; manage: boolean }) {
  const q = useApi<{ inspection: InspectionView; items: InspectionItem[]; actions: ActionView[]; files: FileView[] }>(id ? `${HSE}/inspections/${id}` : null);
  const i = q.data?.inspection;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? `${i.inspectionNo}: ${label(INSPECTION_KIND, i.kind)}` : "Inspection"} subtitle={i ? `${i.area}, ${date(i.inspectedOn)}` : undefined}>
      {!i ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <Block title="Items checked">
            <ul className="grid gap-1.5">
              {(q.data?.items ?? []).map((it, n) => (
                <li key={n} className="flex items-start justify-between gap-3 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
                  <div><p className="text-ink">{it.item}</p>{it.note ? <p className="text-[12px] text-muted">{it.note}</p> : null}</div>
                  <Badge tone={it.na ? "neutral" : it.ok ? "good" : "bad"}>{it.na ? "N/A" : it.ok ? "Fine" : "Not fine"}</Badge>
                </li>
              ))}
            </ul>
          </Block>
          {i.note ? <div className="mt-4"><Text label="Note" value={i.note} /></div> : null}
          <ActionsBlock actions={q.data?.actions} manage={manage} source="INSPECTION" sourceId={i.id} />
          <FilesBlock subjectType="INSPECTION" subjectId={i.id} files={q.data?.files} manage={manage} />
        </div>
      )}
    </Sheet>
  );
}

type Row = { item: string; ok: boolean | null; note: string; na: boolean };

const MOST_ITEMS = 50;

function InspectionDialog({ open, onClose, onSaved }: { open: boolean; onClose: () => void; onSaved: (r: InspectionView, failed: InspectionItem[]) => void }) {
  const options = useOptions(open);
  const [f, setF] = React.useState({ kind: "", area: "", inspectedOn: "", note: "" });
  const [rows, setRows] = React.useState<Row[]>([]);
  const [extra, setExtra] = React.useState("");
  const extraId = React.useId();
  React.useEffect(() => { if (open) { setF({ kind: "", area: "", inspectedOn: today(), note: "" }); setRows([]); setExtra(""); } }, [open]);
  const pick = (kind: string) => {
    setF({ ...f, kind });
    setRows((options.data?.checklists[kind] ?? []).map((item) => ({ item, ok: null, note: "", na: false })));
  };
  const patch = (n: number, p: Partial<Row>) => setRows(rows.map((r, i) => (i === n ? { ...r, ...p } : r)));
  const items = (): InspectionItem[] => rows.map((r) => (r.na ? { item: r.item, ok: null, note: r.note.trim() || null, na: true }
    : { item: r.item, ok: r.ok === true, note: r.note.trim() || null }));
  const save = useAction(() => api<InspectionView>(`${HSE}/inspections`, {
    body: { kind: f.kind, area: f.area.trim(), inspectedOn: f.inspectedOn || undefined, items: items(), note: f.note.trim() || undefined },
  }), { success: "Inspection recorded", invalidate, onSuccess: (r) => { onSaved(r, items().filter((i) => i.ok === false)); onClose(); } });
  const first = today(-30);
  const last = today();
  const dayOk = !f.inspectedOn || (f.inspectedOn >= first && f.inspectedOn <= last);
  const full = rows.length >= MOST_ITEMS;
  const ok = !!f.kind && !!f.area.trim() && dayOk && rows.some((r) => !r.na) && rows.every((r) => r.na || (r.ok !== null && (r.ok || !!r.note.trim())));
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record an inspection" className="max-w-2xl"
      description="Mark every item fine, not fine or N/A. An item that is not fine needs a note saying what is wrong."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Kind of inspection"><NativeSelect value={f.kind} onChange={(e) => pick(e.target.value)}><option value="">Choose…</option>
          {(options.data ? Object.keys(options.data.checklists) : Object.keys(INSPECTION_KIND)).map((k) => <option key={k} value={k}>{label(INSPECTION_KIND, k)}</option>)}</NativeSelect></Field>
        <Field label="Date" hint="Empty: today" error={dayOk ? undefined : "In the last 30 days."}>
          <Input type="date" value={f.inspectedOn} min={first} max={last} onChange={(e) => setF({ ...f, inspectedOn: e.target.value })} />
        </Field>
        <Field label="Area" className="sm:col-span-2"><Input value={f.area} maxLength={120} onChange={(e) => setF({ ...f, area: e.target.value })} /></Field>
        <div className="grid gap-2 sm:col-span-2">
          {!rows.length ? <Muted>Choose a kind of inspection to see its checklist.</Muted> : rows.map((r, n) => (
            <fieldset key={n} className="rounded-lg border border-border p-3">
              <legend className="px-1 text-[13px] text-ink">{r.item}</legend>
              <div className="flex gap-4 text-[13px]">
                <label className="flex items-center gap-1.5"><input type="radio" name={`item-${n}`} checked={!r.na && r.ok === true} onChange={() => patch(n, { ok: true, na: false })} />Fine</label>
                <label className="flex items-center gap-1.5"><input type="radio" name={`item-${n}`} checked={!r.na && r.ok === false} onChange={() => patch(n, { ok: false, na: false })} />Not fine</label>
                <label className="flex items-center gap-1.5"><input type="radio" name={`item-${n}`} checked={r.na} onChange={() => patch(n, { ok: null, na: true })} />N/A</label>
              </div>
              {!r.na && r.ok === false ? (
                <Field label="What is wrong" className="mt-2"><Input value={r.note} maxLength={300} onChange={(e) => patch(n, { note: e.target.value })} /></Field>
              ) : null}
            </fieldset>
          ))}
          {rows.length ? (
            <Field label="Another item to check (optional)" htmlFor={extraId} hint={full ? `Up to ${MOST_ITEMS} items.` : undefined}>
              <div className="flex gap-2">
                <Input id={extraId} value={extra} maxLength={200} disabled={full} onChange={(e) => setExtra(e.target.value)} />
                <Button variant="ghost" disabled={full || !extra.trim()} onClick={() => { setRows([...rows, { item: extra.trim(), ok: null, note: "", na: false }]); setExtra(""); }}><Plus />Add</Button>
              </div>
            </Field>
          ) : null}
        </div>
        <Field label="Note (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.note} maxLength={1000} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function RaiseActions({ target, onClose }: { target: { id: string; no: string; failed: InspectionItem[] } | null; onClose: () => void }) {
  const [item, setItem] = React.useState<InspectionItem | null>(null);
  const [made, setMade] = React.useState<string[]>([]);
  React.useEffect(() => { setMade([]); setItem(null); }, [target?.id]);
  return (
    <>
      <Dialog open={!!target && !item} onOpenChange={(o) => !o && onClose()} title="Raise actions for the failed items"
        description={target ? `${target.no} has ${plural(target.failed.length, "failed item")}.` : undefined}
        footer={<Button variant="primary" onClick={onClose}>Done</Button>}>
        <ul className="grid gap-2">
          {(target?.failed ?? []).map((f) => (
            <li key={f.item} className="flex items-center justify-between gap-3 rounded-lg border border-border p-3 text-[13px]">
              <div><p className="text-ink">{f.item}</p>{f.note ? <p className="text-[12px] text-muted">{f.note}</p> : null}</div>
              {made.includes(f.item) ? <Badge tone="good">Raised</Badge> : <Button size="sm" variant="ghost" onClick={() => setItem(f)}>Raise action</Button>}
            </li>
          ))}
        </ul>
      </Dialog>
      <NewActionDialog open={!!item} onClose={() => setItem(null)} onSaved={() => item && setMade((m) => [...m, item.item])} source="INSPECTION" sourceId={target?.id} title={item ? fixTitle(item) : undefined} />
    </>
  );
}
