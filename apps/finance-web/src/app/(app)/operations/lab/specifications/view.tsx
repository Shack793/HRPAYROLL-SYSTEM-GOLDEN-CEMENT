// Specifications: the limits for each grade and raw material, and the bag and sample keeping settings.
"use client";

import { Button, Card, CardHeader, date, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader } from "@pms/ui";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { MiniTable, Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { LAB, plural, rangeText, type Settings, type SpecView, SPEC_STAGES, STAGE, trim } from "@/lib/lab";
import { useCan } from "@/lib/me";
import { decimalInput, decimalOk } from "@/lib/operations";
import { Dash, invalidate, Muted, Sub, useOptions } from "../parts";

export default function Specifications() {
  const can = useCan();
  const approve = can("QUALITY_APPROVE");
  const specs = useApi<SpecView[]>(`${LAB}/specs`, { all: false });
  const settings = useApi<Settings>(`${LAB}/settings`);
  const [editing, setEditing] = React.useState<{ spec: SpecView | null } | null>(null);
  const [retire, setRetire] = React.useState<SpecView | null>(null);
  const [setting, setSetting] = React.useState(false);
  const drop = useAction((id: string) => api(`${LAB}/specs/${id}/retire`, { body: {} }), { success: "Limit retired", invalidate });
  const groups = React.useMemo(() => {
    const by = new Map<string, SpecView[]>();
    for (const s of specs.data ?? []) {
      const key = `${s.subjectKind}|${s.subject}`;
      by.set(key, [...(by.get(key) ?? []), s]);
    }
    return [...by.entries()].sort(([a], [b]) => a.localeCompare(b));
  }, [specs.data]);
  const grades = groups.filter(([k]) => k.startsWith("PRODUCT|"));
  const materials = groups.filter(([k]) => k.startsWith("MATERIAL|"));
  const s = settings.data;
  return (
    <>
      <PageHeader eyebrow="Laboratory" title="Specifications" description="The limits each result is checked against."
        actions={approve ? <Button variant="primary" onClick={() => setEditing({ spec: null })}>Add or change a limit</Button> : null} />
      <p className="mb-5 text-[13px] text-muted">Limits marked &lsquo;to confirm&rsquo; are plant targets to be set from plant trials or supply contracts.</p>
      <div className="grid gap-6">
        {s ? (
          <Card>
            <CardHeader title="Settings" actions={approve ? <Button size="sm" variant="ghost" onClick={() => setSetting(true)}>Edit</Button> : null}
              description={s.updatedName ? `Changed by ${s.updatedName}${s.updatedAt ? `, ${date(s.updatedAt)}` : ""}` : undefined} />
            <dl className="grid gap-x-6 gap-y-4 px-5 pb-4 sm:grid-cols-2">
              <Setting name="Bag weight" value={`${trim(s.bagNominalKg)} kg, give or take ${trim(s.bagToleranceKg)} kg`} basis={s.bagBasis} />
              <Setting name="Reference samples are kept for" value={plural(s.retainDays, "day")} basis={s.retainBasis} />
            </dl>
          </Card>
        ) : null}
        {!specs.data ? <Muted>Loading…</Muted> : !groups.length ? <Card><EmptyState title="No limits set yet" /></Card> : null}
        {[...grades, ...materials].map(([key, rows]) => (
          <Section key={key} title={`${key.startsWith("PRODUCT|") ? "Cement grade" : "Raw material"}: ${rows[0].subject}`}>
            <MiniTable rows={rows} pageSize={25} cols={[
              { h: "Test", c: (r) => r.label },
              { h: "Stages", c: (r) => r.stages.map((x) => STAGE[x as keyof typeof STAGE] ?? x).join(", ") },
              { h: "Range", c: (r) => rangeText(r.minValue, r.maxValue, r.unit) },
              { h: "Basis", c: (r) => <Basis value={r.basis} /> },
              { h: "Changed", c: (r) => r.updatedAt ? <span>{date(r.updatedAt)}{r.updatedName ? <Sub>{r.updatedName}</Sub> : null}</span> : <Dash /> },
              ...(approve ? [{ h: "", c: (r: SpecView) => (
                <div className="flex gap-1">
                  <Button size="sm" variant="ghost" onClick={() => setEditing({ spec: r })}>Change</Button>
                  <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setRetire(r)}>Retire</Button>
                </div>) }] : []),
            ]} />
          </Section>
        ))}
      </div>
      <SpecDialog value={editing} onClose={() => setEditing(null)} />
      <SettingsDialog open={setting} value={s} onClose={() => setSetting(false)} />
      <ConfirmDialog open={!!retire} onClose={() => setRetire(null)} title="Retire limit" action="Retire" danger
        description={retire ? `${retire.label} for ${retire.subject} will no longer be checked.` : undefined} onConfirm={() => drop.mutateAsync(retire!.id)} />
    </>
  );
}

function Basis({ value }: { value: string | null }) {
  if (!value) return <Dash />;
  return <span className={/confirm/i.test(value) ? "text-warn" : undefined}>{value}</span>;
}

function Setting({ name, value, basis }: { name: string; value: string; basis: string | null }) {
  return (
    <div className="grid gap-0.5">
      <dt className="text-[12px] text-muted">{name}</dt>
      <dd className="text-[14px] font-medium text-fg">{value}</dd>
      <dd className="text-[12px]"><Basis value={basis} /></dd>
    </div>
  );
}

const NEW = "__new";

function SpecDialog({ value, onClose }: { value: { spec: SpecView | null } | null; onClose: () => void }) {
  const open = !!value;
  const options = useOptions(open);
  const [kind, setKind] = React.useState<"PRODUCT" | "MATERIAL">("PRODUCT");
  const [subject, setSubject] = React.useState("");
  const [fresh, setFresh] = React.useState("");
  const [parameter, setParameter] = React.useState("");
  const [stages, setStages] = React.useState<string[]>([]);
  const [min, setMin] = React.useState("");
  const [max, setMax] = React.useState("");
  const [basis, setBasis] = React.useState("");
  React.useEffect(() => {
    if (!value) return;
    const s = value.spec;
    setKind(s?.subjectKind ?? "PRODUCT"); setSubject(s?.subject ?? ""); setFresh(""); setParameter(s?.parameter ?? ""); setStages(s?.stages ?? ["MILL", "SILO", "DISPATCH"]);
    setMin(s?.minValue ? trim(s.minValue) : ""); setMax(s?.maxValue ? trim(s.maxValue) : ""); setBasis(s?.basis ?? "");
  }, [value]);
  const product = kind === "PRODUCT";
  const names = (product ? options.data?.grades : options.data?.materials) ?? [];
  const name = subject === NEW ? fresh.trim() : subject;
  const save = useAction(() => api(`${LAB}/specs`, {
    method: "PUT",
    body: { subject: name, subjectKind: kind, parameter, stages: product ? stages : ["RAW_MATERIAL"], minValue: min ? min : undefined, maxValue: max ? max : undefined, basis: basis.trim() },
  }), { success: "Limit saved", invalidate, onSuccess: onClose });
  const limitOk = (v: string) => !v || decimalOk(v, 0, 9_999_999.999, 3);
  const ordered = !min || !max || Number(min) <= Number(max);
  const ok = !!name && !!parameter && (!product || stages.length > 0) && (!!min || !!max) && !!basis.trim() && limitOk(min) && limitOk(max) && ordered;
  const limitError = "From 0 to 9,999,999.999, with up to 3 decimals.";
  const fixed = !!value?.spec;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={fixed ? "Change a limit" : "Add or change a limit"}
      description="A limit for a grade and test that already exists is replaced."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label="Applies to">
          <NativeSelect value={kind} disabled={fixed} onChange={(e) => { setKind(e.target.value as "PRODUCT" | "MATERIAL"); setSubject(""); }}>
            <option value="PRODUCT">Cement grade</option><option value="MATERIAL">Raw material</option>
          </NativeSelect>
        </Field>
        <Field label={product ? "Grade" : "Material"}>
          <NativeSelect value={subject} disabled={fixed} onChange={(e) => setSubject(e.target.value)}>
            <option value="">Choose</option>{names.map((n) => <option key={n} value={n}>{n}</option>)}<option value={NEW}>{product ? "A new grade" : "A new material"}</option>
          </NativeSelect>
        </Field>
        {subject === NEW ? <Field label={product ? "New grade" : "New material"}><Input value={fresh} onChange={(e) => setFresh(e.target.value)} maxLength={80} /></Field> : null}
        <Field label="Test">
          <NativeSelect value={parameter} disabled={fixed} onChange={(e) => setParameter(e.target.value)}>
            <option value="">Choose a test</option>{(options.data?.parameters ?? []).map((p) => <option key={p.code} value={p.code}>{p.label}{p.unit ? ` (${p.unit})` : ""}</option>)}
          </NativeSelect>
        </Field>
        {product ? (
          <fieldset className="grid gap-1.5">
            <legend className="text-[13px] font-medium text-fg">Checked at</legend>
            <div className="flex flex-wrap gap-5 text-[14px]">
              {SPEC_STAGES.map((st) => (
                <label key={st} className="flex items-center gap-2">
                  <input type="checkbox" checked={stages.includes(st)} onChange={(e) => setStages((x) => e.target.checked ? [...x, st] : x.filter((y) => y !== st))} />{STAGE[st]}
                </label>
              ))}
            </div>
          </fieldset>
        ) : null}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Lowest allowed" hint="Fill in one or both." error={limitOk(min) ? undefined : limitError}>
            <Input inputMode="decimal" value={min} onChange={(e) => setMin(decimalInput(e.target.value))} />
          </Field>
          <Field label="Highest allowed" error={!limitOk(max) ? limitError : ordered ? undefined : "Not below the lowest."}>
            <Input inputMode="decimal" value={max} onChange={(e) => setMax(decimalInput(e.target.value))} />
          </Field>
        </div>
        <Field label="Basis" hint="For example the standard it comes from, or 'to confirm'.">
          <Input value={basis} onChange={(e) => setBasis(e.target.value)} maxLength={300} />
        </Field>
      </div>
    </Dialog>
  );
}

function SettingsDialog({ open, value, onClose }: { open: boolean; value: Settings | undefined; onClose: () => void }) {
  const [nominal, setNominal] = React.useState("");
  const [tolerance, setTolerance] = React.useState("");
  const [bagBasis, setBagBasis] = React.useState("");
  const [days, setDays] = React.useState("");
  const [retainBasis, setRetainBasis] = React.useState("");
  React.useEffect(() => {
    if (!open || !value) return;
    setNominal(trim(value.bagNominalKg)); setTolerance(trim(value.bagToleranceKg)); setBagBasis(value.bagBasis ?? ""); setDays(String(value.retainDays)); setRetainBasis(value.retainBasis ?? "");
  }, [open, value]);
  const save = useAction(() => api(`${LAB}/settings`, {
    method: "PUT",
    body: { bagNominalKg: nominal, bagToleranceKg: tolerance, bagBasis: bagBasis.trim(), retainDays: Number(days), retainBasis: retainBasis.trim() },
  }), { success: "Settings saved", invalidate, onSuccess: onClose });
  const nominalOk = decimalOk(nominal, 1, 100, 2);
  const toleranceOk = decimalOk(tolerance, 0.001, 9.999, 3);
  const daysOk = Number(days) >= 1 && Number(days) <= 3650;
  const ok = nominalOk && toleranceOk && daysOk && !!bagBasis.trim() && !!retainBasis.trim();
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Edit settings"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Bag weight (kg)" error={nominal && !nominalOk ? "From 1 to 100 kg, with up to 2 decimals." : undefined}>
            <Input inputMode="decimal" value={nominal} onChange={(e) => setNominal(decimalInput(e.target.value))} />
          </Field>
          <Field label="Tolerance (kg)" error={tolerance && !toleranceOk ? "From 0.001 to 9.999 kg, with up to 3 decimals." : undefined}>
            <Input inputMode="decimal" value={tolerance} onChange={(e) => setTolerance(decimalInput(e.target.value))} />
          </Field>
        </div>
        <Field label="Basis for the bag weight"><Input value={bagBasis} onChange={(e) => setBagBasis(e.target.value)} maxLength={300} /></Field>
        <Field label="Keep reference samples for (days)" error={days && !daysOk ? "From 1 to 3,650 days." : undefined}>
          <Input inputMode="numeric" value={days} onChange={(e) => setDays(e.target.value.replace(/\D/g, "").slice(0, 5))} />
        </Field>
        <Field label="Basis for keeping them"><Input value={retainBasis} onChange={(e) => setRetainBasis(e.target.value)} maxLength={300} /></Field>
      </div>
    </Dialog>
  );
}
