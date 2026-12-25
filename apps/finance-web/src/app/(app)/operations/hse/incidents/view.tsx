// HSE incidents: the list, each incident's detail, and recording, investigating, stopping work, the statutory notice and closing.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  accraDay, type ActionView, AUTHORITY, classDue, closeBlockers, DEPARTMENT, type FileView, HSE, hasDaysLost, INCIDENT_CLASS, INCIDENT_KIND, INCIDENT_STATUS,
  type IncidentComment, type IncidentInput, type IncidentNotice, type IncidentView, isRestricted, isSignificant, label, needsPerson, NO_PERSON, nowLocal,
  PERSON_TYPE, personBody, personLabel, personOk, type PersonValue, POTENTIAL, type Potential, type Summary, toggle, toIso, workStopped,
} from "@/lib/hse";
import { useCan, useMe } from "@/lib/me";
import { decimalInput, localIn, localWithin, tooShort } from "@/lib/operations";
import { ActionsBlock, Block, FilesBlock, invalidate, Muted, PersonField, Text, useOptions } from "../parts";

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
        { h: "What", sort: (r) => r.classLevel, c: (r) => (
          <span className="grid justify-items-start gap-1">
            <Badge tone={r.classLevel >= 4 ? "bad" : "neutral"}>{label(INCIDENT_KIND, r.kind)}</Badge>
            <span className="text-[11.5px] text-faint">Class {r.classLevel}{r.kinds?.length > 1 ? ` · ${r.kinds.length} kinds` : ""}</span>
          </span>) },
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

type Detail = { incident: IncidentView; actions: ActionView[]; files: FileView[]; comments: IncidentComment[]; notices: IncidentNotice[] };

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const options = useOptions(!!id);
  const q = useApi<Detail>(id ? `${HSE}/incidents/${id}` : null);
  const [naming, setNaming] = React.useState<"start" | "change" | null>(null);
  const [caseOpen, setCaseOpen] = React.useState(false);
  const [assessing, setAssessing] = React.useState(false);
  const [closing, setClosing] = React.useState(false);
  const i = q.data?.incident;
  const significant = !!i && isSignificant(i, options.data?.seriousKinds);
  const blocked = significant && !can("HSE_APPROVE");
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={i ? `${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)}` : "Incident"}
      subtitle={i ? <Badge tone={INCIDENT_STATUS[i.status][1]}>{INCIDENT_STATUS[i.status][0]}</Badge> : undefined}>
      {!i ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          {manage && i.status !== "CLOSED" ? (
            <div className="mb-5 flex flex-wrap items-center gap-2">
              {i.status === "REPORTED" ? <Button variant="ghost" onClick={() => setNaming("start")}>Start investigation</Button> : null}
              {i.status === "INVESTIGATING" ? <Button variant="ghost" onClick={() => setNaming("change")}>Change investigator</Button> : null}
              {hasDaysLost(i.kind) || isRestricted(i.kinds) ? <Button variant="ghost" onClick={() => setCaseOpen(true)}>Case details</Button> : null}
              <Button variant="ghost" onClick={() => setAssessing(true)}>Assess potential</Button>
              <Button variant="primary" disabled={blocked} onClick={() => setClosing(true)}>Close</Button>
              {blocked ? <span className="text-[12px] text-muted">The HSE manager closes incidents with consequences, a high potential or danger</span> : null}
            </div>
          ) : null}
          <Facts cols={2} items={[
            ["What happened", (i.kinds?.length ? i.kinds : [i.kind]).map((k) => label(INCIDENT_KIND, k)).join(", ")],
            ["Investigator", i.investigatorName ?? (i.status === "REPORTED" ? "Not started" : "—")],
            ["When", dateTime(i.occurredAt)], ["Where", i.area],
            ["Part of the plant", label(DEPARTMENT, i.department)], ["Potential severity", i.potential ? <PotentialBadge value={i.potential} /> : "Not assessed"],
            ["Danger now", i.dangerNow ? "Yes" : "No"],
            ["Person", i.personName ? `${i.personName} (${label(PERSON_TYPE, i.personType)})` : "—"],
            ...([["Phone", i.personPhone], ["Email", i.personEmail], ["Company", i.personCompany], ["Their department", i.personDepartment],
              ["Emergency contact", i.personEmergency]].filter(([, v]) => !!v) as [string, React.ReactNode][]),
            ["Days lost", i.daysLost ?? "—"],
            ...(isRestricted(i.kinds ?? []) ? [["Hours off work", i.hoursOff != null ? `${toNumber(i.hoursOff)} h` : "—"],
              ["Monitoring until", i.monitoringUntil ? date(i.monitoringUntil) : "—"]] as [string, React.ReactNode][] : []),
            [i.fromStaff ? "Reported by" : "Recorded by", `${i.reportedName ?? "—"}${i.fromStaff ? " (staff report)" : ""}`],
            [i.fromStaff ? "Reported" : "Recorded", dateTime(i.reportedAt)],
            ...(i.fromStaff && i.reviewedName ? [["Seen by", `${i.reviewedName}, ${dateTime(i.reviewedAt)}`] as [string, string]] : []),
            ["Department head review", i.headReviewAt ? `${i.headReviewName}, ${dateTime(i.headReviewAt)}` : i.department ? "Waiting" : "—"],
            ["Closed by", i.closedName ? `${i.closedName}, ${dateTime(i.closedAt)}` : "—"],
          ]} />
          <ClassBlock i={i} />
          <WorkPanel i={i} />
          <div className="mt-5 grid gap-4">
            <Text label="What happened" value={i.description} />
            <Text label="What was done straight away" value={i.immediateAction} />
            <Text label="Root cause" value={i.rootCause} />
            {i.closeNote ? <Text label="Closing note" value={i.closeNote} /> : null}
            {i.lessons ? <Text label="Lessons learnt" value={i.lessons} /> : null}
            {i.headReviewNote ? <Text label="The department head's review" value={i.headReviewNote} /> : null}
          </div>
          <Comments incident={i} comments={q.data?.comments} />
          <Notices i={i} notices={q.data?.notices} />
          <ActionsBlock actions={q.data?.actions} manage={manage && i.status !== "CLOSED"} source="INCIDENT" sourceId={i.id} />
          <FilesBlock subjectType="INCIDENT" subjectId={i.id} files={q.data?.files} manage={manage} />
          <InvestigatorDialog i={i} mode={naming} onClose={() => setNaming(null)} />
          <CaseDialog i={i} open={caseOpen} onClose={() => setCaseOpen(false)} />
          {closing ? <CloseDialog i={i} significant={significant} onClose={() => setClosing(false)} /> : null}
          {assessing ? <PotentialDialog i={i} onClose={() => setAssessing(false)} /> : null}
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

function ClassBlock({ i }: { i: IncidentView }) {
  const c = INCIDENT_CLASS[i.classLevel] ?? INCIDENT_CLASS[1];
  const due = classDue(i.reportedAt, i.classLevel);
  const late = i.status !== "CLOSED" && !!due && today() > due;
  return (
    <Block title="Class and investigation">
      <div className="grid gap-1.5 rounded-lg border border-border p-3 text-[13.5px]">
        <p className="flex flex-wrap items-center gap-2 font-medium text-ink">
          <Badge tone={i.classLevel >= 4 ? "bad" : i.classLevel === 3 ? "warn" : "neutral"}>Class {i.classLevel}</Badge>{c.label}
        </p>
        <p className="text-muted">Led by: <span className="text-ink">{c.lead}</span></p>
        <p className="text-muted">{c.deadline}: <span className={late ? "font-medium text-bad" : "text-ink"}>by {date(due)}{late ? ", overdue" : ""}</span></p>
        <p className="text-muted">Escalation: <span className="text-ink">{c.external ? "External: the general manager tells the authorities (DFI, Police, Labour office, GNFS)" : "Internal only"}</span></p>
      </div>
    </Block>
  );
}

function PotentialDialog({ i, onClose }: { i: IncidentView; onClose: () => void }) {
  const [value, setValue] = React.useState<string>(i.potential ?? "");
  const save = useAction(() => api<IncidentView>(`${HSE}/incidents/${i.id}/potential`, { body: { potential: value } }),
    { success: "Potential severity saved", invalidate });
  return (
    <ConfirmDialog open onClose={onClose} title="Assess potential" description={`${i.incidentNo}: how bad it could have been. Major makes it a serious incident for the general manager.`}
      action="Save" disabled={!value || value === i.potential} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label="Potential severity"><NativeSelect value={value} onChange={(e) => setValue(e.target.value)}><option value="">Choose…</option>
        {POTENTIALS.map((k) => <option key={k} value={k}>{POTENTIAL[k][0]}</option>)}</NativeSelect></Field>
    </ConfirmDialog>
  );
}

function Notices({ i, notices }: { i: IncidentView; notices: IncidentNotice[] | undefined }) {
  const me = useMe();
  const gm = (me.roles ?? []).includes("general_manager");
  const [open, setOpen] = React.useState(false);
  const external = i.classLevel === 5;
  const left = Object.keys(AUTHORITY).filter((a) => !(notices ?? []).some((n) => n.authority === a));
  return (
    <Block title="Notices to the authorities" actions={gm && external && i.status !== "CLOSED" && left.length
      ? <Button size="sm" variant="ghost" onClick={() => setOpen(true)}>Record a notice</Button> : null}>
      {notices?.length ? (
        <ul className="grid gap-1.5">
          {notices.map((n) => (
            <li key={n.id} className="text-[13.5px] text-ink">
              {label(AUTHORITY, n.authority)}, told on {date(n.notifiedOn)}{n.reference ? `, reference ${n.reference}` : ""}
              <span className="block text-[12px] text-muted">Recorded by {n.recordedName}, {dateTime(n.recordedAt)}</span>
            </li>
          ))}
        </ul>
      ) : null}
      {i.authority ? <p className="text-[13px] text-muted">Earlier notice: {i.authority}, {date(i.authorityNotifiedOn)}{i.authorityRef ? `, reference ${i.authorityRef}` : ""}.</p> : null}
      {!notices?.length && !i.authority ? (
        <Muted>{external ? (gm ? "Not recorded yet: record each authority you told." : "Not recorded yet: only the general manager records notices to the authorities.")
          : "Handled inside the company: only serious or fatal incidents go to the authorities."}</Muted>
      ) : null}
      {open ? <NoticeDialog i={i} choices={left} onClose={() => setOpen(false)} /> : null}
    </Block>
  );
}

function NoticeDialog({ i, choices, onClose }: { i: IncidentView; choices: string[]; onClose: () => void }) {
  const [f, setF] = React.useState({ authority: choices[0] ?? "", notifiedOn: today(), reference: "" });
  const save = useAction(() => api<IncidentNotice>(`${HSE}/incidents/${i.id}/notices`, {
    body: { authority: f.authority, notifiedOn: f.notifiedOn, reference: f.reference.trim() || undefined },
  }), { success: "Notice recorded", invalidate, onSuccess: onClose });
  const first = accraDay(i.occurredAt);
  const last = today();
  const dayOk = !!f.notifiedOn && f.notifiedOn >= first && f.notifiedOn <= last;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()} title="Record a notice" description="Which authority was told about it, when, and the reference they gave."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!f.authority || !dayOk} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Authority told" className="sm:col-span-2">
          <NativeSelect value={f.authority} onChange={(e) => setF({ ...f, authority: e.target.value })}>
            {choices.map((a) => <option key={a} value={a}>{AUTHORITY[a]}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Date told" error={dayOk ? undefined : "From the day it happened to today."}>
          <Input type="date" value={f.notifiedOn} min={first} max={last} onChange={(e) => setF({ ...f, notifiedOn: e.target.value })} />
        </Field>
        <Field label="Reference (optional)"><Input value={f.reference} maxLength={80} onChange={(e) => setF({ ...f, reference: e.target.value })} /></Field>
      </div>
    </Dialog>
  );
}

function CloseDialog({ i, significant, onClose }: { i: IncidentView; significant: boolean; onClose: () => void }) {
  const [root, setRoot] = React.useState(i.rootCause ?? "");
  const [lessons, setLessons] = React.useState("");
  const close = useAction(({ note }: { note: string }) => api(`${HSE}/incidents/${i.id}/close`, {
    body: { note, rootCause: root.trim() || undefined, lessons: lessons.trim() || undefined },
  }), { success: "Incident closed", invalidate });
  const blockers = closeBlockers(i);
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
  kinds: [] as string[], occurredAt: "", area: "", description: "", immediateAction: "", daysLost: "", rootCause: "", department: "",
  potential: "", dangerNow: false, hoursOff: "", monitoringUntil: "",
};
type TextKey = Exclude<keyof typeof BLANK, "dangerNow" | "kinds">;

function IncidentDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const options = useOptions(open);
  const [f, setF] = React.useState(BLANK);
  React.useEffect(() => {
    if (!open) return;
    setF({ ...BLANK, occurredAt: nowLocal() });
    setWho(NO_PERSON);
  }, [open]);
  const [who, setWho] = React.useState<PersonValue>(NO_PERSON);
  const person = needsPerson(f.kinds);
  const days = hasDaysLost(f.kinds);
  const restricted = isRestricted(f.kinds);
  const body = (): IncidentInput => ({
    kinds: f.kinds, occurredAt: toIso(f.occurredAt), area: f.area.trim(), description: f.description.trim(),
    immediateAction: f.immediateAction.trim() || undefined, ...(person ? personBody(who) : {}),
    daysLost: days && f.daysLost !== "" ? Number(f.daysLost) : undefined, rootCause: f.rootCause.trim() || undefined,
    department: f.department, potential: f.potential || undefined, dangerNow: f.dangerNow,
    hoursOff: restricted && f.hoursOff !== "" ? Number(f.hoursOff) : undefined, monitoringUntil: restricted && f.monitoringUntil ? f.monitoringUntil : undefined,
  });
  const save = useAction(() => api<IncidentView>(`${HSE}/incidents`, { body: body() }), { success: "Incident recorded", invalidate, onSuccess: onClose });
  const whenOk = localWithin(f.occurredAt, -365 * 24 * 60, 10);
  const daysOk = !days || f.daysLost === "" || Number(f.daysLost) <= 1000;
  const hoursOk = !restricted || f.hoursOff === "" || Number(f.hoursOff) <= 2000;
  const happened = f.occurredAt.slice(0, 10);
  const untilOk = !restricted || !f.monitoringUntil || !happened || f.monitoringUntil >= happened;
  const ok = f.kinds.length > 0 && !!f.department && whenOk && f.area.trim().length >= 2 && f.description.trim().length >= 5 && daysOk && hoursOk && untilOk
    && (!person || personOk(who));
  const set = (k: TextKey) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Record an incident" className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <fieldset className="grid gap-2 sm:col-span-2 sm:grid-cols-2">
          <legend className="mb-1 text-[13px] font-medium text-ink">What happened <span className="font-normal text-muted">(tick all that apply)</span></legend>
          {(options.data?.incidentKinds ?? Object.keys(INCIDENT_KIND)).map((k) => (
            <label key={k} className="flex items-center gap-2 text-[14px] text-ink">
              <input type="checkbox" checked={f.kinds.includes(k)} onChange={(e) => setF({ ...f, kinds: toggle(f.kinds, k, e.target.checked) })} />{label(INCIDENT_KIND, k)}
            </label>
          ))}
        </fieldset>
        <Field label="When" error={f.occurredAt && !whenOk ? "In the last 365 days." : undefined}>
          <Input type="datetime-local" value={f.occurredAt} min={localIn(-365 * 24 * 60)} max={localIn(10)} onChange={set("occurredAt")} />
        </Field>
        <Field label="Where" error={tooShort(f.area, 2)}><Input value={f.area} maxLength={120} onChange={set("area")} /></Field>
        <Field label="Department"><NativeSelect value={f.department} onChange={set("department")}><option value="">Choose…</option>
          {(options.data?.departments ?? Object.keys(DEPARTMENT)).map((k) => <option key={k} value={k}>{label(DEPARTMENT, k)}</option>)}</NativeSelect></Field>
        <Field label="Potential severity (optional)" hint="How bad it could have been."><NativeSelect value={f.potential} onChange={set("potential")}><option value="">Not assessed</option>
          {POTENTIALS.map((k) => <option key={k} value={k}>{POTENTIAL[k][0]}</option>)}</NativeSelect></Field>
        <label className="flex items-center gap-2 self-start text-[14px] text-ink sm:mt-7">
          <input type="checkbox" checked={f.dangerNow} onChange={(e) => setF({ ...f, dangerNow: e.target.checked })} />Someone is in danger now
        </label>
        {person ? <>
          <PersonField label={personLabel(f.kinds)} value={who} onChange={setWho} />
        </> : null}
        {days ? (
          <Field label="Days lost (optional)" error={daysOk ? undefined : "From 0 to 1,000."}>
            <Input inputMode="numeric" value={f.daysLost} onChange={(e) => setF({ ...f, daysLost: e.target.value.replace(/\D/g, "").slice(0, 4) })} className="text-right tabular" />
          </Field>
        ) : null}
        {restricted ? <>
          <Field label="Hours off work (optional)" hint="While they are kept under monitoring." error={hoursOk ? undefined : "Up to 2,000 hours."}>
            <Input inputMode="decimal" value={f.hoursOff} onChange={(e) => setF({ ...f, hoursOff: decimalInput(e.target.value).slice(0, 7) })} className="text-right tabular" />
          </Field>
          <Field label="Monitoring until (optional)" error={untilOk ? undefined : "On or after the day it happened."}>
            <Input type="date" value={f.monitoringUntil} min={happened || undefined} onChange={set("monitoringUntil")} />
          </Field>
        </> : null}
        <Field label="What happened, in detail" className="sm:col-span-2" error={tooShort(f.description, 5)}>
          <Textarea rows={4} value={f.description} maxLength={2000} onChange={set("description")} />
        </Field>
        <Field label="What was done straight away (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.immediateAction} maxLength={1000} onChange={set("immediateAction")} /></Field>
        <Field label="Root cause (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.rootCause} maxLength={2000} onChange={set("rootCause")} /></Field>
      </div>
    </Dialog>
  );
}

function InvestigatorDialog({ i, mode, onClose }: { i: IncidentView; mode: "start" | "change" | null; onClose: () => void }) {
  const me = useMe();
  const [name, setName] = React.useState("");
  React.useEffect(() => { if (mode) setName(mode === "change" ? i.investigatorName ?? "" : me.name ?? ""); }, [mode, i.investigatorName, me.name]);
  const save = useAction(() => api<IncidentView>(`${HSE}/incidents/${i.id}/${mode === "start" ? "investigate" : "investigator"}`, { body: { investigator: name.trim() } }),
    { success: mode === "start" ? "Investigation started" : "Investigator changed", invalidate });
  if (!mode) return null;
  const same = mode === "change" && name.trim() === (i.investigatorName ?? "");
  return (
    <ConfirmDialog open onClose={onClose} title={mode === "start" ? "Start investigation" : "Change investigator"} description={`${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)}`}
      action={mode === "start" ? "Start investigation" : "Save"} disabled={name.trim().length < 2 || same} onConfirm={() => save.mutateAsync(undefined)}>
      <Field label="Who is investigating"><Input value={name} maxLength={120} autoFocus onChange={(e) => setName(e.target.value)} /></Field>
    </ConfirmDialog>
  );
}

function CaseDialog({ i, open, onClose }: { i: IncidentView; open: boolean; onClose: () => void }) {
  const days = hasDaysLost(i.kind);
  const restricted = isRestricted(i.kinds ?? []);
  const [f, setF] = React.useState({ daysLost: "", hoursOff: "", monitoringUntil: "" });
  React.useEffect(() => {
    if (open) setF({ daysLost: i.daysLost == null ? "" : String(i.daysLost), hoursOff: i.hoursOff == null ? "" : String(toNumber(i.hoursOff)), monitoringUntil: i.monitoringUntil ?? "" });
  }, [open, i.daysLost, i.hoursOff, i.monitoringUntil]);
  const save = useAction(() => api<IncidentView>(`${HSE}/incidents/${i.id}/case`, { body: {
    daysLost: days && f.daysLost !== "" ? Number(f.daysLost) : undefined,
    hoursOff: restricted && f.hoursOff !== "" ? Number(f.hoursOff) : undefined,
    monitoringUntil: restricted && f.monitoringUntil ? f.monitoringUntil : undefined,
  } }), { success: "Case details saved", invalidate });
  if (!open) return null;
  const happened = accraDay(i.occurredAt);
  const daysOk = !days || f.daysLost === "" || Number(f.daysLost) <= 1000;
  const hoursOk = !restricted || f.hoursOff === "" || Number(f.hoursOff) <= 2000;
  const untilOk = !restricted || !f.monitoringUntil || f.monitoringUntil >= happened;
  return (
    <ConfirmDialog open onClose={onClose} title="Case details" description={`${i.incidentNo}: ${label(INCIDENT_KIND, i.kind)}`} action="Save"
      disabled={!daysOk || !hoursOk || !untilOk} onConfirm={() => save.mutateAsync(undefined)}>
      {days ? (
        <Field label="Days lost" error={daysOk ? undefined : "From 0 to 1,000."}>
          <Input inputMode="numeric" value={f.daysLost} onChange={(e) => setF({ ...f, daysLost: e.target.value.replace(/\D/g, "").slice(0, 4) })} className="text-right tabular" />
        </Field>
      ) : null}
      {restricted ? <>
        <Field label="Hours off work" hint="While they are kept under monitoring." error={hoursOk ? undefined : "Up to 2,000 hours."}>
          <Input inputMode="decimal" value={f.hoursOff} onChange={(e) => setF({ ...f, hoursOff: decimalInput(e.target.value).slice(0, 7) })} className="text-right tabular" />
        </Field>
        <Field label="Monitoring until" error={untilOk ? undefined : "On or after the day it happened."}>
          <Input type="date" value={f.monitoringUntil} min={happened} onChange={(e) => setF({ ...f, monitoringUntil: e.target.value })} />
        </Field>
      </> : null}
    </ConfirmDialog>
  );
}

function Comments({ incident, comments }: { incident: IncidentView; comments: IncidentComment[] | undefined }) {
  const can = useCan();
  const me = useMe();
  const canWrite = can("HSE_MANAGE") || (me.roles ?? []).includes("general_manager");
  const [body, setBody] = React.useState("");
  const add = useAction(() => api<IncidentComment>(`${HSE}/incidents/${incident.id}/comments`, { body: { body: body.trim() } }),
    { success: "Comment added", invalidate, onSuccess: () => setBody("") });
  return (
    <Block title="Comments">
      {comments?.length ? (
        <ol className="grid gap-3">
          {comments.map((c) => (
            <li key={c.id} className="grid gap-0.5 border-l-2 border-border pl-3">
              <p className="text-[12px] text-muted">{c.authorName} · {c.authorRole} · {dateTime(c.createdAt)}</p>
              <p className="whitespace-pre-line break-words text-[14px] text-ink">{c.body}</p>
            </li>
          ))}
        </ol>
      ) : <Muted>{canWrite ? "No comments yet. A report is never edited: corrections are added here." : "No comments yet."}</Muted>}
      {canWrite ? (
        <div className="grid gap-2">
          <Textarea rows={2} value={body} maxLength={2000} aria-label="Add a comment" placeholder="A comment or a correction" onChange={(e) => setBody(e.target.value)} />
          <div><Button size="sm" disabled={body.trim().length < 2} loading={add.isPending} onClick={() => add.mutate(undefined)}>Add comment</Button></div>
        </div>
      ) : null}
    </Block>
  );
}
