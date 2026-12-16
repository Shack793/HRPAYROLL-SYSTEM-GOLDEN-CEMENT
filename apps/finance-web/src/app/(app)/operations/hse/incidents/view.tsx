// HSE incidents: the list, each incident's detail, and recording, investigating, stopping work, the statutory notice and closing.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  accraDay, type ActionView, closeBlockers, DEPARTMENT, type FileView, HSE, hasDaysLost, INCIDENT_KIND, INCIDENT_STATUS, type IncidentInput, type IncidentView,
  isSignificant, label, needsPerson, nowLocal, PERSON_TYPE, POTENTIAL, type Potential, REPORTABLE_KINDS, type Summary, toIso, toLocalInput, workStopped,
} from "@/lib/hse";
import { useCan } from "@/lib/me";
import { localIn, localWithin, tooShort } from "@/lib/operations";
import { ActionsBlock, Block, FilesBlock, invalidate, Muted, Text, useOptions } from "../parts";

const TABS = { open: ["Open", "OPEN"], new: ["New reports", "NEW"], stopped: ["Work stopped", "STOPPED"], closed: ["Closed", "CLOSED"], all: ["All", "ALL"] } as const;
type Tab = keyof typeof TABS;

const POTENTIALS = Object.keys(POTENTIAL) as Potential[];

function PotentialBadge({ value }: { value: Potential | null }) {
  return value ? <Badge tone={POTENTIAL[value][1]}>{POTENTIAL[value][0]}</Badge> : <span className="text-faint">—</span>;
}

export default function Incidents() {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("open"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const current = (tab in TABS ? tab : "open") as Tab;
  const list = useApi<IncidentView[]>(`${HSE}/incidents`, { status: TABS[current][1] }, { keepPrevious: true });
  const summary = useApi<Summary>(`${HSE}/summary`);
  const counts: Partial<Record<Tab, number | undefined>> = { new: summary.data?.newReports || undefined, stopped: summary.data?.workStopped || undefined };
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Incidents"
        description="Injuries, near misses, fires, spills and unsafe conditions, from staff reports and from the safety team."
        actions={manage ? <Button variant="primary" onClick={() => setCreate("1")}>Record incident</Button> : null} />
      <Segmented className="mb-4 flex-wrap" value={current} onChange={(v) => setTab(v === "open" ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0], count: counts[k] }))} />
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No incidents here."} pageSize={25} cols={[
        { h: "Number", sort: (r) => r.occurredAt, c: (r) => (
          <button type="button" className="text-left" onClick={() => setOpenId(r.id)}>
            <span className="block font-mono text-accent hover:underline">{r.incidentNo}</span><span className="text-[11.5px] text-faint">{date(r.occurredAt)}</span>
          </button>) },
        { h: "What", sort: (r) => label(INCIDENT_KIND, r.kind), c: (r) => <Badge tone={r.kind === "FATALITY" || r.kind === "LOST_TIME" ? "bad" : "neutral"}>{label(INCIDENT_KIND, r.kind)}</Badge> },
        { h: "Where", sort: (r) => r.area, c: (r) => <span>{r.area}{r.department ? <span className="block text-[11.5px] text-faint">{label(DEPARTMENT, r.department)}</span> : null}</span> },
        { h: "Person", sort: (r) => r.personName, c: (r) => r.personName ? <span>{r.personName}<span className="block text-[11.5px] text-faint">{label(PERSON_TYPE, r.personType)}</span></span> : <span className="text-faint">—</span> },
        { h: "Potential", sort: (r) => (r.potential ? POTENTIALS.indexOf(r.potential) : null), c: (r) => <PotentialBadge value={r.potential} /> },
        { h: "Status", sort: (r) => r.status, c: (r) => (
          <div className="flex flex-col items-start gap-1">
            <Badge tone={INCIDENT_STATUS[r.status][1]}>{INCIDENT_STATUS[r.status][0]}</Badge>
            {workStopped(r) ? <Badge tone="bad">Work stopped</Badge> : null}
            {r.dangerNow && r.status !== "CLOSED" ? <Badge tone="bad">Danger now</Badge> : null}
          </div>) },
        { h: "Actions", right: true, sort: (r) => r.openActions, c: (r) => r.openActions || "—" },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <IncidentDialog open={create === "1"} onClose={() => setCreate(null)} />
    </>
  );
}

type Detail = { incident: IncidentView; actions: ActionView[]; files: FileView[] };

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const options = useOptions(!!id);
  const q = useApi<Detail>(id ? `${HSE}/incidents/${id}` : null);
  const [editing, setEditing] = React.useState(false);
  const [closing, setClosing] = React.useState(false);
  const i = q.data?.incident;
  const significant = !!i && isSignificant(i, options.data?.seriousKinds);
  const investigate = useAction(() => api(`${HSE}/incidents/${id}/investigate`, { method: "POST" }), { success: "Investigation started", invalidate });
  const blocked = significant && !can("HSE_APPROVE");
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? `${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)}` : "Incident"}
      subtitle={i ? <Badge tone={INCIDENT_STATUS[i.status][1]}>{INCIDENT_STATUS[i.status][0]}</Badge> : undefined}>
      {!i ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          {manage && i.status !== "CLOSED" ? (
            <div className="mb-5 flex flex-wrap items-center gap-2">
              <Button variant="ghost" onClick={() => setEditing(true)}>Edit</Button>
              {i.status === "REPORTED" ? <Button variant="ghost" loading={investigate.isPending} onClick={() => investigate.mutate(undefined)}>Start investigation</Button> : null}
              <Button variant="primary" disabled={blocked} onClick={() => setClosing(true)}>Close</Button>
              {blocked ? <span className="text-[12px] text-muted">The HSE manager closes incidents with consequences, a high potential or danger</span> : null}
            </div>
          ) : null}
          <Facts cols={2} items={[
            ["When", dateTime(i.occurredAt)], ["Where", i.area],
            ["Part of the plant", label(DEPARTMENT, i.department)], ["Potential severity", i.potential ? <PotentialBadge value={i.potential} /> : "Not assessed"],
            ["Danger now", i.dangerNow ? "Yes" : "No"],
            ["Person", i.personName ? `${i.personName} (${label(PERSON_TYPE, i.personType)})` : "—"],
            ["Days lost", i.daysLost ?? "—"],
            [i.fromStaff ? "Reported by" : "Recorded by", `${i.reportedName ?? "—"}${i.fromStaff ? " (staff report)" : ""}`],
            [i.fromStaff ? "Reported" : "Recorded", dateTime(i.reportedAt)],
            ...(i.fromStaff && i.reviewedName ? [["Seen by", `${i.reviewedName}, ${dateTime(i.reviewedAt)}`] as [string, string]] : []),
            ["Closed by", i.closedName ? `${i.closedName}, ${dateTime(i.closedAt)}` : "—"],
          ]} />
          <WorkPanel i={i} />
          <div className="mt-5 grid gap-4">
            <Text label="What happened" value={i.description} />
            <Text label="What was done straight away" value={i.immediateAction} />
            <Text label="Root cause" value={i.rootCause} />
            {i.closeNote ? <Text label="Closing note" value={i.closeNote} /> : null}
            {i.lessons ? <Text label="Lessons learnt" value={i.lessons} /> : null}
          </div>
          <Notice i={i} manage={manage} reportable={(options.data?.reportableKinds ?? REPORTABLE_KINDS).includes(i.kind)} />
          <ActionsBlock actions={q.data?.actions} manage={manage && i.status !== "CLOSED"} source="INCIDENT" sourceId={i.id} />
          <FilesBlock subjectType="INCIDENT" subjectId={i.id} files={q.data?.files} manage={manage} />
          <IncidentDialog open={editing} onClose={() => setEditing(false)} initial={i} />
          {closing ? <CloseDialog i={i} significant={significant} reportable={options.data?.reportableKinds} onClose={() => setClosing(false)} /> : null}
        </div>
      )}
    </Sheet>
  );
}

function WorkPanel({ i }: { i: IncidentView }) {
  const can = useCan();
  const [mode, setMode] = React.useState<"stop" | "resume" | null>(null);
  const stopped = workStopped(i);
  const canStop = (can("HSE_MANAGE") || can("OPERATIONS_APPROVE")) && i.status !== "CLOSED" && !stopped;
  const canResume = can("HSE_APPROVE") && stopped;
  const send = useAction(({ m, note }: { m: "stop" | "resume"; note: string }) => api(`${HSE}/incidents/${i.id}/${m === "stop" ? "stop-work" : "resume-work"}`, { body: { note } }),
    { success: (_, x) => (x.m === "stop" ? "Work stopped" : "Work can restart"), invalidate });
  if (!i.workStoppedAt && !canStop) return null;
  return (
    <Block title="Work stopped">
      <div className="grid gap-2 rounded-xl border border-border bg-surface p-4 text-[13px] text-ink">
        <div>{stopped ? <Badge tone="bad">Work is stopped</Badge> : i.workResumedAt ? <Badge tone="good">Work restarted</Badge> : <Badge>Work not stopped</Badge>}</div>
        {i.workStoppedAt ? <p className="break-words">Stopped {dateTime(i.workStoppedAt)} by {i.workStoppedName ?? "—"}: {i.workStopNote}</p> : null}
        {i.workResumedAt ? <p className="break-words">Restarted {dateTime(i.workResumedAt)} by {i.workResumedName ?? "—"}. Controls now in place: {i.workResumeNote}</p> : null}
        {stopped && !canResume ? <p className="text-[12px] text-muted">The HSE manager lets work restart once the controls are in place.</p> : null}
        {canStop || canResume ? (
          <div className="flex flex-wrap gap-2">
            {canResume ? <Button size="sm" variant="primary" onClick={() => setMode("resume")}>Let work restart</Button> : null}
            {canStop ? <Button size="sm" variant="danger" onClick={() => setMode("stop")}>Stop work</Button> : null}
          </div>
        ) : null}
      </div>
      <ConfirmDialog open={!!mode} onClose={() => setMode(null)} title={mode === "resume" ? "Let work restart" : "Stop work"}
        description={`${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)} at ${i.area}`} action={mode === "resume" ? "Let work restart" : "Stop work"} danger={mode !== "resume"}
        note="required" noteLabel={mode === "resume" ? "The controls now in place" : "Which work is stopped, and where"} noteMin={1} noteMax={mode === "resume" ? 1000 : 500}
        onConfirm={(note) => send.mutateAsync({ m: mode!, note })} />
    </Block>
  );
}

function Notice({ i, manage, reportable }: { i: IncidentView; manage: boolean; reportable: boolean }) {
  const [open, setOpen] = React.useState(false);
  return (
    <Block title="Statutory notice" actions={manage && i.status !== "CLOSED"
      ? <Button size="sm" variant="ghost" onClick={() => setOpen(true)}>{i.authority ? "Change" : "Record notice"}</Button> : null}>
      {i.authority
        ? <p className="break-words text-[14px] text-ink">Told {i.authority} on {date(i.authorityNotifiedOn)}{i.authorityRef ? `, reference ${i.authorityRef}` : ""}.</p>
        : <Muted>Not recorded.</Muted>}
      <p className={reportable && !i.authority ? "text-[12px] text-bad" : "text-[12px] text-muted"}>
        {reportable ? "Needed before this incident is closed: a lost-time injury or a fatality is reported to the authority." : "Needed before closing a lost-time injury or a fatality."}
      </p>
      {open ? <NoticeDialog i={i} onClose={() => setOpen(false)} /> : null}
    </Block>
  );
}

function NoticeDialog({ i, onClose }: { i: IncidentView; onClose: () => void }) {
  const [f, setF] = React.useState(() => ({ authority: i.authority ?? "", notifiedOn: i.authorityNotifiedOn ?? today(), reference: i.authorityRef ?? "" }));
  const save = useAction(() => api(`${HSE}/incidents/${i.id}/authority`, {
    body: { authority: f.authority.trim(), notifiedOn: f.notifiedOn, reference: f.reference.trim() || undefined },
  }), { success: "Statutory notice recorded", invalidate, onSuccess: onClose });
  const first = accraDay(i.occurredAt);
  const last = today();
  const dayOk = !!f.notifiedOn && f.notifiedOn >= first && f.notifiedOn <= last;
  const ok = f.authority.trim().length >= 2 && dayOk;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Statutory notice" description="Which authority was told about it, when, and the reference they gave."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Authority told" className="sm:col-span-2" hint="For example the Factories Inspectorate." error={tooShort(f.authority, 2)}>
          <Input value={f.authority} maxLength={120} onChange={(e) => setF({ ...f, authority: e.target.value })} />
        </Field>
        <Field label="Date told" error={dayOk ? undefined : "From the day it happened to today."}>
          <Input type="date" value={f.notifiedOn} min={first} max={last} onChange={(e) => setF({ ...f, notifiedOn: e.target.value })} />
        </Field>
        <Field label="Reference (optional)"><Input value={f.reference} maxLength={80} onChange={(e) => setF({ ...f, reference: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function CloseDialog({ i, significant, reportable, onClose }: { i: IncidentView; significant: boolean; reportable?: string[]; onClose: () => void }) {
  const [root, setRoot] = React.useState(i.rootCause ?? "");
  const [lessons, setLessons] = React.useState("");
  const close = useAction(({ note }: { note: string }) => api(`${HSE}/incidents/${i.id}/close`, {
    body: { note, rootCause: root.trim() || undefined, lessons: lessons.trim() || undefined },
  }), { success: "Incident closed", invalidate });
  const blockers = closeBlockers(i, reportable);
  const missing = significant && (!root.trim() || !lessons.trim());
  return (
    <ConfirmDialog open onClose={onClose} title="Close incident" description={`${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)}`} wide
      action="Close incident" note="required" noteLabel="Closing note" noteMin={1} noteMax={1000} disabled={blockers.length > 0 || missing}
      onConfirm={(note) => close.mutateAsync({ note })}>
      {blockers.length ? (
        <div className="grid gap-1 rounded-lg border border-border bg-surface-2 p-3 text-[13px]">
          <p className="font-medium text-bad">It cannot be closed yet:</p>
          <ul className="list-disc pl-5 text-ink">{blockers.map((b) => <li key={b}>{b}</li>)}</ul>
        </div>
      ) : null}
      <Field label={significant ? "Root cause" : "Root cause (optional)"} hint={significant ? "Needed: it had consequences, a high potential or danger." : undefined}>
        <Textarea rows={3} value={root} maxLength={2000} onChange={(e) => setRoot(e.target.value)} />
      </Field>
      <Field label={significant ? "Lessons learnt" : "Lessons learnt (optional)"} hint="Plant staff see this on the report page, so leave out names.">
        <Textarea rows={3} value={lessons} maxLength={2000} onChange={(e) => setLessons(e.target.value)} />
      </Field>
    </ConfirmDialog>
  );
}

const BLANK = {
  kind: "", occurredAt: "", area: "", description: "", immediateAction: "", personName: "", personType: "", daysLost: "", rootCause: "", department: "", potential: "",
  dangerNow: false,
};
type TextKey = Exclude<keyof typeof BLANK, "dangerNow">;

function IncidentDialog({ open, onClose, initial }: { open: boolean; onClose: () => void; initial?: IncidentView }) {
  const options = useOptions(open);
  const [f, setF] = React.useState(BLANK);
  React.useEffect(() => {
    if (!open) return;
    setF(initial ? {
      kind: initial.kind, occurredAt: toLocalInput(initial.occurredAt), area: initial.area, description: initial.description, immediateAction: initial.immediateAction ?? "",
      personName: initial.personName ?? "", personType: initial.personType ?? "", daysLost: initial.daysLost == null ? "" : String(initial.daysLost), rootCause: initial.rootCause ?? "",
      department: initial.department ?? "", potential: initial.potential ?? "", dangerNow: initial.dangerNow,
    } : { ...BLANK, occurredAt: nowLocal() });
  }, [open, initial]);
  const person = needsPerson(f.kind);
  const days = hasDaysLost(f.kind);
  const body = (): IncidentInput => ({
    kind: f.kind, occurredAt: toIso(f.occurredAt), area: f.area.trim(), description: f.description.trim(),
    immediateAction: f.immediateAction.trim() || undefined, personName: person ? f.personName.trim() : undefined, personType: person ? f.personType : undefined,
    daysLost: days && f.daysLost !== "" ? Number(f.daysLost) : undefined, rootCause: f.rootCause.trim() || undefined,
    department: f.department || undefined, potential: f.potential || undefined, dangerNow: f.dangerNow,
  });
  const save = useAction(() => initial ? api(`${HSE}/incidents/${initial.id}`, { method: "PATCH", body: body() }) : api<IncidentView>(`${HSE}/incidents`, { body: body() }),
    { success: initial ? "Incident updated" : "Incident recorded", invalidate, onSuccess: onClose });
  const whenOk = localWithin(f.occurredAt, -365 * 24 * 60, 10);
  const daysOk = !days || f.daysLost === "" || Number(f.daysLost) <= 1000;
  const ok = !!f.kind && whenOk && f.area.trim().length >= 2 && f.description.trim().length >= 5 && daysOk && (!person || (!!f.personName.trim() && !!f.personType));
  const set = (k: TextKey) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={initial ? `Edit ${initial.incidentNo}` : "Record an incident"} className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{initial ? "Save" : "Record"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="What happened"><NativeSelect value={f.kind} onChange={set("kind")}><option value="">Choose…</option>
          {(options.data?.incidentKinds ?? Object.keys(INCIDENT_KIND)).map((k) => <option key={k} value={k}>{label(INCIDENT_KIND, k)}</option>)}</NativeSelect></Field>
        <Field label="When" error={f.occurredAt && !whenOk ? "In the last 365 days." : undefined}>
          <Input type="datetime-local" value={f.occurredAt} min={localIn(-365 * 24 * 60)} max={localIn(10)} onChange={set("occurredAt")} />
        </Field>
        <Field label="Where" error={tooShort(f.area, 2)}><Input value={f.area} maxLength={120} onChange={set("area")} /></Field>
        <Field label="Part of the plant (optional)"><NativeSelect value={f.department} onChange={set("department")}><option value="">Not set</option>
          {(options.data?.departments ?? Object.keys(DEPARTMENT)).map((k) => <option key={k} value={k}>{label(DEPARTMENT, k)}</option>)}</NativeSelect></Field>
        <Field label="Potential severity (optional)" hint="How bad it could have been."><NativeSelect value={f.potential} onChange={set("potential")}><option value="">Not assessed</option>
          {POTENTIALS.map((k) => <option key={k} value={k}>{POTENTIAL[k][0]}</option>)}</NativeSelect></Field>
        <label className="flex items-center gap-2 self-start text-[14px] text-ink sm:mt-7">
          <input type="checkbox" checked={f.dangerNow} onChange={(e) => setF({ ...f, dangerNow: e.target.checked })} />Someone is in danger now
        </label>
        {person ? <>
          <Field label={f.kind === "CHEMICAL_EXPOSURE" ? "Who was exposed" : "Who was hurt"}><Input value={f.personName} maxLength={120} onChange={set("personName")} /></Field>
          <Field label="They are"><NativeSelect value={f.personType} onChange={set("personType")}><option value="">Choose…</option>
            {(options.data?.personTypes ?? Object.keys(PERSON_TYPE)).map((k) => <option key={k} value={k}>{label(PERSON_TYPE, k)}</option>)}</NativeSelect></Field>
        </> : null}
        {days ? (
          <Field label="Days lost (optional)" error={daysOk ? undefined : "From 0 to 1,000."}>
            <Input inputMode="numeric" value={f.daysLost} onChange={(e) => setF({ ...f, daysLost: e.target.value.replace(/\D/g, "").slice(0, 4) })} className="text-right tabular" />
          </Field>
        ) : null}
        <Field label="What happened, in detail" className="sm:col-span-2" error={tooShort(f.description, 5)}>
          <Textarea rows={4} value={f.description} maxLength={2000} onChange={set("description")} />
        </Field>
        <Field label="What was done straight away (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.immediateAction} maxLength={1000} onChange={set("immediateAction")} /></Field>
        <Field label="Root cause (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.rootCause} maxLength={2000} onChange={set("rootCause")} /></Field>
      </div>
    </Dialog>
  );
}
