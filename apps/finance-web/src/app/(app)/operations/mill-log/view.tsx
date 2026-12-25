// The cement mill log: the control room logs the DCS readings every hour; supervisors, production, the lab and the GM read them and download them as Excel.
"use client";

import { Badge, Button, Card, type ColumnDef, DataTable, date, dateTime, Dialog, EmptyState, Field, Input, NativeSelect, PageHeader, Sheet, Textarea, toNumber } from "@pms/ui";
import { Download, Gauge, Plus } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MillTests } from "@/components/operations/mill-tests";
import { OperationsError } from "@/components/operations/workspace";
import { DateRange, Facts, Section, Toolbar, today } from "@/components/toolbar";
import { api, download, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  correctable, FIELDS, GROUPS, hourText, MILL_LOG, type MillLogEntry, type MillLogInput, type MillLogPage, type MillLogProduct, type Reading, trimmed,
} from "@/lib/mill-log";
import { decimalInput, decimalOk } from "@/lib/operations";

const invalidate = [MILL_LOG];
const MAX_DAYS = 92;
const accraHour = () => Number(new Date().toLocaleString("en-GB", { hour: "2-digit", hour12: false, timeZone: "Africa/Accra" })) % 24;
const withUnit = (v: string | null | undefined, unit: string) => (v === null || v === undefined || v === "" ? "—" : `${trimmed(v)} ${unit}`);

type FormState = { entry: MillLogEntry | null; day?: string; hour?: number };

export default function MillLog() {
  const can = useCan();
  const record = can("MILL_LOG_RECORD");
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(today()));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(today()));
  const [open, setOpen] = useQueryState("open", parseAsString);
  const [form, setForm] = React.useState<FormState | null>(null);
  const span = (Date.parse(to) - Date.parse(from)) / 86_400_000;
  const rangeOk = !Number.isNaN(span) && span >= 0 && span < MAX_DAYS;
  const page = useApi<MillLogPage>(rangeOk ? MILL_LOG : null, { from, to }, { keepPrevious: true, refetchInterval: 60_000 });
  const entries = rangeOk ? page.data?.entries : [];
  const missing = rangeOk ? page.data?.missingHours ?? [] : [];
  const current = open ? entries?.find((e) => e.id === open) ?? null : null;
  const cols = React.useMemo<ColumnDef<MillLogEntry, unknown>[]>(() => [
    { id: "when", accessorFn: (e) => `${e.logDate} ${hourText(e.hour)}`, header: "Hour", cell: ({ row: { original: e } }) => (
      <div><p className="font-mono text-[12.5px] font-medium text-ink">{hourText(e.hour)}</p>
        <p className="flex flex-wrap items-center gap-1.5 text-[11.5px] text-faint">{date(e.logDate)}{e.correctedAt ? <Badge tone="warn">Corrected</Badge> : null}</p></div>) },
    { accessorKey: "product", header: "Product", cell: ({ row: { original: e } }) => <span className="block min-w-52 text-fg">{e.product}</span> },
    { id: "mix", header: "Clinker · gypsum · limestone · additive", enableSorting: false, cell: ({ row: { original: e } }) => (
      <span className="tabular text-muted">{[e.clinkerPct, e.gypsumPct, e.limestonePct, e.additivePct].map((v) => trimmed(v)).join(" · ")} %</span>) },
    { id: "totalFeed", accessorFn: (e) => toNumber(e.totalFeed), header: "Total feed", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular text-fg">{withUnit(e.totalFeed, "t/h")}</span> },
    { id: "millOutput", accessorFn: (e) => toNumber(e.millOutput), header: "Output", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular font-medium text-ink">{withUnit(e.millOutput, "t/h")}</span> },
    { id: "blaine", accessorFn: (e) => toNumber(e.blaine), header: "Blaine", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular text-fg">{withUnit(e.blaine, "cm²/g")}</span> },
    { id: "residue45", accessorFn: (e) => toNumber(e.residue45), header: "45 µm residue", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular text-fg">{withUnit(e.residue45, "%")}</span> },
    { id: "outletTemp", accessorFn: (e) => toNumber(e.outletTemp), header: "Outlet temp", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular text-fg">{withUnit(e.outletTemp, "°C")}</span> },
    { id: "powerKw", accessorFn: (e) => toNumber(e.powerKw), header: "Power", meta: { align: "right" }, cell: ({ row: { original: e } }) => <span className="tabular text-fg">{withUnit(e.powerKw, "kW")}</span> },
    { id: "initials", accessorFn: (e) => e.operatorInitials, header: "Initials", cell: ({ row: { original: e } }) => (
      <span className="font-mono text-[12.5px] text-muted">{e.operatorInitials}{e.supervisorInitials ? ` / ${e.supervisorInitials}` : ""}</span>) },
  ], []);
  return (
    <>
      <PageHeader eyebrow="Plant operations" title="Cement mill log" description="The control room's readings from the DCS, one line for every hour."
        actions={<>
          <Button disabled={!rangeOk} onClick={() => download(`${MILL_LOG}/export`, { from, to })}><Download />Excel</Button>
          {record ? <Button variant="primary" onClick={() => setForm({ entry: null })}><Plus />Log an hour</Button> : null}
        </>} />
      <Toolbar>
        <DateRange from={from} to={to} onChange={(f, t) => { setFrom(f === today() ? null : f || null); setTo(t === today() ? null : t || null); }} />
      </Toolbar>
      {missing.length ? (
        <div className="mb-4 flex flex-wrap items-center gap-2 rounded-xl border border-warn/30 bg-warn-soft px-3 py-2 text-[13px] text-warn">
          <span className="font-medium">Still to log today:</span>
          {missing.map((h) => record
            ? <Button key={h} size="sm" variant="ghost" onClick={() => setForm({ entry: null, day: today(), hour: h })}>{hourText(h)}</Button>
            : <span key={h} className="font-mono">{hourText(h)}</span>)}
        </div>
      ) : null}
      {page.error ? <OperationsError message={page.error.message} retry={() => page.refetch()} /> : null}
      <Card>
        <DataTable columns={cols} data={entries} loading={rangeOk && page.isLoading} getRowId={(e) => e.id} onRowClick={(e) => setOpen(e.id)}
          empty={!rangeOk ? <EmptyState icon={<Gauge />} title={`Choose a date range of up to ${MAX_DAYS} days`} />
            : <EmptyState icon={<Gauge />} title="No hours logged in these dates" />} />
      </Card>
      <div className="mt-6"><MillTests /></div>
      <EntrySheet entry={current} canCorrect={record} onClose={() => setOpen(null)} onCorrect={(e) => setForm({ entry: e })} />
      <EntryDialog value={form} lastProduct={page.data?.entries[0]?.itemId} onClose={() => setForm(null)} onSaved={(e) => setOpen(e.id)} />
    </>
  );
}

function EntrySheet({ entry: e, canCorrect, onClose, onCorrect }: {
  entry: MillLogEntry | null; canCorrect: boolean; onClose: () => void; onCorrect: (e: MillLogEntry) => void;
}) {
  return (
    <Sheet open={!!e} onOpenChange={(o) => !o && onClose()} title={e ? `${date(e.logDate)} · ${hourText(e.hour)}` : "Mill log"} subtitle={e?.product}
      actions={e?.correctedAt ? <Badge tone="warn">Corrected</Badge> : undefined}>
      {e ? (
        <div className="grid gap-6">
          {GROUPS.map((g) => (
            <Section key={g.title} title={g.title}>
              <Facts cols={g.fields.length === 4 ? 4 : 3} items={[
                ...g.fields.map((f) => [`${f.label}`, withUnit(e[f.key], f.unit)] as [string, string]),
                ...(g.title === "Feed rates" ? [["Total feed", withUnit(e.totalFeed, "t/h")] as [string, string]] : []),
              ]} />
            </Section>
          ))}
          <Section title="Notes and initials">
            <Facts cols={2} items={[
              ["Observations, alarms, corrective action", e.observations], ["Operator", e.operatorInitials], ["Supervisor", e.supervisorInitials],
              ["Logged by", `${e.enteredName}, ${dateTime(e.enteredAt)}`],
              ...(e.correctedAt ? [["Corrected by", `${e.correctedName ?? "—"}, ${dateTime(e.correctedAt)}`], ["What was wrong", e.correctionReason]] as [string, string | null][] : []),
            ]} />
          </Section>
          {canCorrect && correctable(e) ? <div><Button onClick={() => onCorrect(e)}>Correct this hour</Button></div> : null}
        </div>
      ) : null}
    </Sheet>
  );
}

const blank = (): Record<Reading, string> => Object.fromEntries(FIELDS.map((f) => [f.key, ""])) as Record<Reading, string>;

function EntryDialog({ value, lastProduct, onClose, onSaved }: {
  value: FormState | null; lastProduct?: string; onClose: () => void; onSaved: (e: MillLogEntry) => void;
}) {
  const open = !!value;
  const editing = value?.entry ?? null;
  const products = useApi<MillLogProduct[]>(open ? `${MILL_LOG}/products` : null);
  const [day, setDay] = React.useState(today());
  const [hour, setHour] = React.useState("");
  const [item, setItem] = React.useState("");
  const [readings, setReadings] = React.useState<Record<Reading, string>>(blank);
  const [observations, setObservations] = React.useState("");
  const [operator, setOperator] = React.useState("");
  const [supervisor, setSupervisor] = React.useState("");
  const [reason, setReason] = React.useState("");
  const logged = useApi<MillLogPage>(open && !editing ? MILL_LOG : null, { from: day, to: day });
  React.useEffect(() => {
    if (!value) return;
    const e = value.entry;
    setDay(e?.logDate ?? value.day ?? today());
    setHour(e ? String(e.hour) : value.hour !== undefined ? String(value.hour) : String(accraHour()));
    setItem(e?.itemId ?? lastProduct ?? "");
    setReadings(e ? (Object.fromEntries(FIELDS.map((f) => [f.key, String(toNumber(e[f.key]))])) as Record<Reading, string>) : blank());
    setObservations(e?.observations ?? "");
    setOperator(e?.operatorInitials ?? "");
    setSupervisor(e?.supervisorInitials ?? "");
    setReason("");
  }, [value, lastProduct]);
  const isToday = day === today();
  const taken = new Set((logged.data?.entries ?? []).map((x) => x.hour));
  const hours = Array.from({ length: isToday ? accraHour() + 1 : 24 }, (_, h) => h);
  const bad = FIELDS.filter((f) => readings[f.key] !== "" && !decimalOk(readings[f.key], f.min, f.max, f.places));
  const empty = FIELDS.filter((f) => readings[f.key] === "");
  const mix = ["clinkerPct", "gypsumPct", "limestonePct", "additivePct"].reduce((s, k) => s + (Number(readings[k as Reading]) || 0), 0);
  const mixFilled = ["clinkerPct", "gypsumPct", "limestonePct", "additivePct"].every((k) => readings[k as Reading] !== "");
  const mixOk = !mixFilled || Math.abs(mix - 100) <= 0.5;
  const totalFeed = ["clinkerFeed", "gypsumFeed", "limestoneFeed", "additiveFeed"].reduce((s, k) => s + (Number(readings[k as Reading]) || 0), 0);
  const initialsOk = (v: string) => !v.trim() || /^[A-Za-z.]{1,6}$/.test(v.trim());
  const hourOk = hour !== "" && (!!editing || (hours.includes(Number(hour)) && !taken.has(Number(hour))));
  const ok = !!item && hourOk && !empty.length && !bad.length && mixOk && initialsOk(operator) && initialsOk(supervisor) && (!editing || reason.trim().length >= 3);
  const save = useAction(() => {
    const body: MillLogInput = {
      ...readings, itemId: item, observations: observations.trim() || undefined, operatorInitials: operator.trim() || undefined,
      supervisorInitials: supervisor.trim() || undefined,
    };
    if (editing) return api<MillLogEntry>(`${MILL_LOG}/${editing.id}`, { method: "PUT", body: { ...body, correctionReason: reason.trim() } });
    return api<MillLogEntry>(MILL_LOG, { body: { ...body, logDate: day, hour: Number(hour) } });
  }, { success: editing ? "Hour corrected" : "Hour logged", invalidate, onSuccess: (e) => { onClose(); onSaved(e); } });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-3xl"
      title={editing ? `Correct ${hourText(editing.hour)}, ${date(editing.logDate)}` : "Log an hour"}
      description={editing ? "Corrections are allowed for 24 hours after logging. Say what was wrong." : "Copy the readings from the DCS for this hour."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{editing ? "Save correction" : "Log hour"}</Button></>}>
      <div className="grid gap-6">
        <div className="grid gap-3 sm:grid-cols-3">
          {editing ? null : <>
            <Field label="Day">
              <Input type="date" value={day} min={today(-1)} max={today()} onChange={(e) => { setDay(e.target.value || today()); setHour(""); }} />
            </Field>
            <Field label="Hour" error={hour !== "" && !hourOk ? "This hour is already logged or hasn't come yet." : undefined}>
              <NativeSelect value={hour} onChange={(e) => setHour(e.target.value)}>
                <option value="">Choose the hour</option>
                {hours.map((h) => <option key={h} value={h} disabled={taken.has(h)}>{hourText(h)}{taken.has(h) ? " · logged" : ""}</option>)}
              </NativeSelect>
            </Field>
          </>}
          <Field label="Product type" className={editing ? "sm:col-span-3" : undefined}>
            <NativeSelect value={item} onChange={(e) => setItem(e.target.value)}>
              <option value="">Choose the cement</option>
              {(products.data ?? []).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </NativeSelect>
          </Field>
        </div>
        {GROUPS.map((g) => (
          <Section key={g.title} title={g.title}
            actions={g.title === "Mix" && mixFilled ? <span className={mixOk ? "text-[12.5px] text-muted" : "text-[12.5px] text-bad"}>Total {trimmed(mix)} %</span>
              : g.title === "Feed rates" ? <span className="text-[12.5px] text-muted">Total feed {trimmed(totalFeed)} t/h</span> : undefined}>
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
              {g.fields.map((f) => (
                <Field key={f.key} label={`${f.label} (${f.unit})`}
                  error={bad.includes(f) ? `${f.min} to ${f.max.toLocaleString("en-GB")}${f.places ? `, up to ${f.places} decimals` : ", whole number"}.` : undefined}>
                  <Input inputMode="decimal" className="tabular" value={readings[f.key]} onChange={(e) => setReadings((r) => ({ ...r, [f.key]: decimalInput(e.target.value) }))} />
                </Field>
              ))}
            </div>
            {g.title === "Mix" && !mixOk ? <p className="text-[12.5px] text-bad">Clinker, gypsum, limestone and additive must add up to 100 %.</p> : null}
          </Section>
        ))}
        <Section title="Notes and initials">
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Observations, alarms, corrective action (optional)" className="sm:col-span-2">
              <Textarea rows={2} value={observations} onChange={(e) => setObservations(e.target.value)} maxLength={1000} />
            </Field>
            <Field label="Operator initials" hint="Empty: yours" error={initialsOk(operator) ? undefined : "Up to 6 letters."}>
              <Input value={operator} onChange={(e) => setOperator(e.target.value.toUpperCase())} maxLength={6} />
            </Field>
            <Field label="Supervisor initials (optional)" error={initialsOk(supervisor) ? undefined : "Up to 6 letters."}>
              <Input value={supervisor} onChange={(e) => setSupervisor(e.target.value.toUpperCase())} maxLength={6} />
            </Field>
            {editing ? (
              <Field label="What was wrong" className="sm:col-span-2" error={reason.trim() && reason.trim().length < 3 ? "At least 3 characters." : undefined}>
                <Textarea rows={2} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} />
              </Field>
            ) : null}
          </div>
        </Section>
      </div>
    </Dialog>
  );
}
