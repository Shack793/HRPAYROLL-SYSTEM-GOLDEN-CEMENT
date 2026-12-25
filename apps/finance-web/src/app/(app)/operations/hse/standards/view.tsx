// HSE legal register, training and drills by department, and hours worked.
"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import { Plus, X } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, SearchBox } from "@/components/toolbar";
import { api, ApiError, useAction, useApi } from "@/lib/api";
import {
  type Attendee, DEPARTMENT, departmentsText, HSE, type PersonHit, type ToolboxTask, TRAINING_METHOD, type TrainingRecord, type HoursView, label, monthLabel, monthStartOf, plain, type StandardView, STANDARD_STATUS, type StandardStatus, toggle,
  TRAINING_KIND, type TrainingView,
} from "@/lib/hse";
import { today } from "@/components/toolbar";
import { useCan } from "@/lib/me";
import { addYears, decimalInput, decimalOk } from "@/lib/operations";
import { FilesBlock, invalidate, Text, useOptions } from "../parts";

export default function Standards() {
  const can = useCan();
  const manage = can("HSE_MANAGE");
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("legal"));
  const [adding, setAdding] = React.useState(false);
  const [department, setDepartment] = useQueryState("department", parseAsString);
  const current = tab === "training" || tab === "records" || tab === "hours" ? tab : "legal";
  const buttons: Record<string, string> = { legal: "Add a law or standard", training: "Record training", hours: "Enter hours" };
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Training and standards"
        description="The laws and standards we must meet, the training and drills held, and the hours worked."
        actions={manage && buttons[current] ? <Button variant="primary" onClick={() => setAdding(true)}>{buttons[current]}</Button> : null} />
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Segmented value={current} onChange={(v) => setTab(v === "legal" ? null : v)}
          options={[{ value: "legal", label: "Legal register" }, { value: "training", label: "Training and drills" }, { value: "records", label: "Training records" },
            { value: "hours", label: "Hours worked" }]} />
        {current === "legal" || current === "training" ? (
          <NativeSelect value={department ?? ""} onChange={(e) => setDepartment(e.target.value || null)} className="h-9 w-52" aria-label="Department">
            <option value="">All departments</option>
            {Object.keys(DEPARTMENT).map((k) => <option key={k} value={k}>{DEPARTMENT[k]}</option>)}
          </NativeSelect>
        ) : null}
      </div>
      {current === "legal" ? <Legal manage={manage} adding={adding} onClose={() => setAdding(false)} department={department} /> : null}
      {current === "training" ? <Training adding={adding} onClose={() => setAdding(false)} department={department} /> : null}
      {current === "records" ? <Records /> : null}
      {current === "hours" ? <Hours adding={adding} onClose={() => setAdding(false)} /> : null}
    </>
  );
}

function DepartmentsField({ value, onChange, wide }: { value: string[]; onChange: (v: string[]) => void; wide?: boolean }) {
  return (
    <fieldset className={wide ? "grid gap-2 sm:col-span-2" : "grid gap-2"}>
      <legend className="mb-1 text-[13px] font-medium text-ink">Departments it applies to</legend>
      <div className="grid gap-2 sm:grid-cols-2">
        <label className="flex items-center gap-2 text-[14px] text-ink">
          <input type="checkbox" checked={value.length === 0} onChange={(e) => e.target.checked && onChange([])} />All departments
        </label>
        {Object.keys(DEPARTMENT).map((k) => (
          <label key={k} className="flex items-center gap-2 text-[14px] text-ink">
            <input type="checkbox" checked={value.includes(k)} onChange={(e) => onChange(toggle(value, k, e.target.checked))} />{DEPARTMENT[k]}
          </label>
        ))}
      </div>
    </fieldset>
  );
}

function Legal({ manage, adding, onClose, department }: { manage: boolean; adding: boolean; onClose: () => void; department: string | null }) {
  const list = useApi<StandardView[]>(`${HSE}/standards`, { department: department ?? undefined }, { keepPrevious: true });
  const [openId, setOpenId] = React.useState<string | null>(null);
  const [assess, setAssess] = React.useState(false);
  const [removing, setRemoving] = React.useState(false);
  const s = list.data?.find((x) => x.id === openId);
  const remove = useAction((reason: string) => api(`${HSE}/standards/${s!.id}/remove`, { body: { reason } }),
    { success: "Deleted from the register", invalidate, onSuccess: () => { setRemoving(false); setOpenId(null); } });
  return (
    <>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "Nothing in the register yet."} pageSize={25} cols={[
        { h: "Reference", sort: (r) => r.reference, c: (r) => <button type="button" className="text-left font-mono text-accent hover:underline" onClick={() => setOpenId(r.id)}>{r.reference}</button> },
        { h: "Title", sort: (r) => r.title, c: (r) => r.title },
        { h: "Authority", sort: (r) => r.authority, c: (r) => r.authority },
        { h: "Departments", sort: (r) => departmentsText(r.departments), c: (r) => <span className="text-[12.5px] text-muted">{departmentsText(r.departments)}</span> },
        { h: "Status", sort: (r) => STANDARD_STATUS[r.status][0], c: (r) => <Badge tone={STANDARD_STATUS[r.status][1]}>{STANDARD_STATUS[r.status][0]}</Badge> },
        { h: "Next review", sort: (r) => r.nextReviewOn, c: (r) => <span className="whitespace-nowrap">{r.nextReviewOn ? date(r.nextReviewOn) : "—"} {r.reviewDue ? <Badge tone="warn">Due</Badge> : null}</span> },
      ]} />
      <Sheet open={!!s} onOpenChange={(o) => !o && setOpenId(null)} title={s?.reference ?? "Standard"} subtitle={s ? `${s.title}, ${s.authority}` : undefined}
        actions={manage && s ? (
          <div className="flex flex-wrap gap-2">
            <Button variant="primary" size="sm" onClick={() => setAssess(true)}>Assess</Button>
            <Button variant="ghost" size="sm" className="text-bad hover:text-bad" onClick={() => setRemoving(true)}>Delete</Button>
          </div>
        ) : undefined}>
        {s ? (
          <div>
            <Facts cols={2} items={[
              ["Status", <Badge key="s" tone={STANDARD_STATUS[s.status][1]}>{STANDARD_STATUS[s.status][0]}</Badge>], ["Owner", s.ownerName ?? "—"],
              ["Last reviewed", s.reviewedOn ? date(s.reviewedOn) : "—"], ["Next review", s.nextReviewOn ? date(s.nextReviewOn) : "—"],
              ["Departments", departmentsText(s.departments)],
            ]} />
            <div className="mt-5 grid gap-4">
              <Text label="What it requires" value={s.requirement} />
              <Text label="How we comply" value={s.howWeComply} />
            </div>
            <FilesBlock subjectType="STANDARD" subjectId={s.id} files={undefined} manage={manage} />
          </div>
        ) : null}
      </Sheet>
      <AssessDialog open={assess} onClose={() => setAssess(false)} standard={s} />
      <ConfirmDialog open={removing && !!s} onClose={() => setRemoving(false)} title={s ? `Delete ${s.reference}` : "Delete"}
        description={s ? `${s.title} leaves the legal register and its counts. The audit trail keeps who deleted it and why.` : undefined}
        action="Delete" danger note="required" noteLabel="Why it is deleted" noteMin={3} noteMax={500} onConfirm={(reason) => remove.mutateAsync(reason)} />
      <AddStandardDialog open={adding} onClose={onClose} taken={(list.data ?? []).map((x) => x.reference.toLowerCase())} />
    </>
  );
}

function AssessDialog({ open, onClose, standard }: { open: boolean; onClose: () => void; standard: StandardView | undefined }) {
  const options = useOptions(open);
  const [f, setF] = React.useState({ status: "NOT_ASSESSED", howWeComply: "", reviewedOn: "", nextReviewOn: "", ownerName: "" });
  const [departments, setDepartments] = React.useState<string[]>([]);
  React.useEffect(() => {
    if (!open || !standard) return;
    setF({ status: standard.status, howWeComply: standard.howWeComply ?? "", reviewedOn: standard.reviewedOn ?? today(), nextReviewOn: standard.nextReviewOn ?? "", ownerName: standard.ownerName ?? "" });
    setDepartments(standard.departments ?? []);
  }, [open, standard]);
  const save = useAction(() => api(`${HSE}/standards/${standard!.id}`, {
    method: "PATCH", body: { status: f.status, howWeComply: f.howWeComply.trim(), reviewedOn: f.reviewedOn || null, nextReviewOn: f.nextReviewOn || null, ownerName: f.ownerName.trim(), departments },
  }), { success: "Assessment saved", invalidate, onSuccess: onClose });
  const now = today();
  const reviewedOk = !f.reviewedOn || (f.reviewedOn >= addYears(now, -5) && f.reviewedOn <= now);
  const nextOk = !f.nextReviewOn || (f.nextReviewOn >= (f.reviewedOn || now) && f.nextReviewOn <= addYears(now, 5));
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={standard ? `Assess ${standard.reference}` : "Assess"}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!reviewedOk || !nextOk} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label="Do we comply?"><NativeSelect value={f.status} onChange={(e) => setF({ ...f, status: e.target.value })}>
          {(options.data?.standardStatuses ?? Object.keys(STANDARD_STATUS)).map((k) => <option key={k} value={k}>{STANDARD_STATUS[k as StandardStatus]?.[0] ?? k}</option>)}</NativeSelect></Field>
        <Field label="How we comply (optional)"><Textarea rows={3} value={f.howWeComply} maxLength={1000} onChange={(e) => setF({ ...f, howWeComply: e.target.value })} /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Reviewed on (optional)" error={reviewedOk ? undefined : "In the last five years."}>
            <Input type="date" value={f.reviewedOn} min={addYears(now, -5)} max={now} onChange={(e) => setF({ ...f, reviewedOn: e.target.value })} />
          </Field>
          <Field label="Review again by (optional)" error={nextOk ? undefined : f.reviewedOn ? "From the last review to five years ahead." : "From today to five years ahead."}>
            <Input type="date" value={f.nextReviewOn} min={f.reviewedOn || now} max={addYears(now, 5)} onChange={(e) => setF({ ...f, nextReviewOn: e.target.value })} />
          </Field>
        </div>
        <Field label="Owner (optional)"><Input value={f.ownerName} maxLength={120} onChange={(e) => setF({ ...f, ownerName: e.target.value })} /></Field>
        <DepartmentsField value={departments} onChange={setDepartments} />
      </div>
    </Dialog>
  );
}

function AddStandardDialog({ open, onClose, taken }: { open: boolean; onClose: () => void; taken: string[] }) {
  const [f, setF] = React.useState({ reference: "", title: "", authority: "", requirement: "", howWeComply: "", ownerName: "", nextReviewOn: "" });
  const [departments, setDepartments] = React.useState<string[]>([]);
  React.useEffect(() => {
    if (!open) return;
    setF({ reference: "", title: "", authority: "", requirement: "", howWeComply: "", ownerName: "", nextReviewOn: "" });
    setDepartments([]);
  }, [open]);
  const save = useAction(() => api(`${HSE}/standards`, {
    body: { departments, reference: f.reference.trim(), title: f.title.trim(), authority: f.authority.trim(), requirement: f.requirement.trim(), howWeComply: f.howWeComply.trim() || undefined, ownerName: f.ownerName.trim() || undefined, nextReviewOn: f.nextReviewOn || undefined },
  }), { success: "Added to the register", invalidate, onSuccess: onClose });
  const now = today();
  const duplicate = taken.includes(f.reference.trim().toLowerCase());
  const nextOk = !f.nextReviewOn || (f.nextReviewOn >= now && f.nextReviewOn <= addYears(now, 5));
  const ok = !!f.reference.trim() && !duplicate && !!f.title.trim() && !!f.authority.trim() && !!f.requirement.trim() && nextOk;
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Add a law or standard" className="max-w-2xl"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Add</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Reference (for example Act 651 s.9)" error={duplicate ? "Already in the register." : undefined}><Input value={f.reference} maxLength={80} onChange={set("reference")} /></Field>
        <Field label="Who sets it"><Input value={f.authority} maxLength={160} onChange={set("authority")} /></Field>
        <Field label="Title" className="sm:col-span-2"><Input value={f.title} maxLength={300} onChange={set("title")} /></Field>
        <Field label="What it requires" className="sm:col-span-2"><Textarea rows={3} value={f.requirement} maxLength={1000} onChange={set("requirement")} /></Field>
        <Field label="How we comply (optional)" className="sm:col-span-2"><Textarea rows={2} value={f.howWeComply} maxLength={1000} onChange={set("howWeComply")} /></Field>
        <Field label="Owner (optional)"><Input value={f.ownerName} maxLength={120} onChange={set("ownerName")} /></Field>
        <Field label="Review by (optional)" error={nextOk ? undefined : "From today to five years ahead."}>
          <Input type="date" value={f.nextReviewOn} min={now} max={addYears(now, 5)} onChange={set("nextReviewOn")} />
        </Field>
        <DepartmentsField value={departments} onChange={setDepartments} wide />
      </div>
    </Dialog>
  );
}

const TRAINING_BLANK = { kind: "", topic: "", heldOn: "", facilitator: "", attendees: "", note: "", method: "" };

function Training({ adding, onClose, department }: { adding: boolean; onClose: () => void; department: string | null }) {
  const options = useOptions(adding);
  const [days, setDays] = React.useState("365");
  const [openId, setOpenId] = React.useState<string | null>(null);
  const list = useApi<TrainingView[]>(`${HSE}/trainings`, { days, department: department ?? undefined }, { keepPrevious: true });
  const [f, setF] = React.useState(TRAINING_BLANK);
  const [departments, setDepartments] = React.useState<string[]>([]);
  const [people, setPeople] = React.useState<Attendee[]>([]);
  const [tasks, setTasks] = React.useState<ToolboxTask[]>([{ task: "", hazards: "", controls: "" }]);
  React.useEffect(() => {
    if (!adding) return;
    setF({ ...TRAINING_BLANK, heldOn: today() });
    setDepartments(department ? [department] : []);
    setPeople([]);
    setTasks([{ task: "", hazards: "", controls: "" }]);
  }, [adding, department]);
  const talk = f.kind === "TOOLBOX_TALK";
  const filled = tasks.filter((t) => t.task.trim());
  const save = useAction(() => api(`${HSE}/trainings`, { body: {
    departments, kind: f.kind, topic: f.topic.trim(), heldOn: f.heldOn, facilitator: f.facilitator.trim(), attendees: people.length || Number(f.attendees),
    note: f.note.trim() || undefined, method: f.method || undefined, people, tasks: talk ? filled.map((t) => ({ task: t.task.trim(), hazards: t.hazards.trim(), controls: t.controls.trim() })) : undefined,
  } }), { success: "Training recorded", invalidate, onSuccess: onClose });
  const first = today(-90);
  const last = today();
  const dayOk = f.heldOn >= first && f.heldOn <= last;
  const peopleOk = people.length > 0 || (Number(f.attendees) >= 1 && Number(f.attendees) <= 2000);
  const tasksOk = !talk || (filled.length > 0 && filled.every((t) => t.hazards.trim().length >= 2 && t.controls.trim().length >= 2));
  const ok = !!f.kind && !!f.topic.trim() && dayOk && !!f.facilitator.trim() && peopleOk && tasksOk;
  return (
    <>
      <div className="mb-4">
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-48" aria-label="Period">
          <option value="90">Last 90 days</option><option value="365">Last 12 months</option><option value="1825">Last 5 years</option>
        </NativeSelect>
      </div>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No training in this period."} pageSize={25} cols={[
        { h: "Date", sort: (t) => t.heldOn, c: (t) => <button type="button" className="text-left text-accent hover:underline" onClick={() => setOpenId(t.id)}>{date(t.heldOn)}</button> },
        { h: "Kind", sort: (t) => label(TRAINING_KIND, t.kind), c: (t) => label(TRAINING_KIND, t.kind) },
        { h: "Topic", sort: (t) => t.topic, c: (t) => <span>{t.topic}{t.note ? <span className="block text-[11.5px] text-faint">{t.note}</span> : null}</span> },
        { h: "How", sort: (t) => t.method, c: (t) => t.method ? label(TRAINING_METHOD, t.method) : <span className="text-faint">—</span> },
        { h: "Led by", sort: (t) => t.facilitator, c: (t) => t.facilitator },
        { h: "Departments", sort: (t) => departmentsText(t.departments), c: (t) => <span className="text-[12.5px] text-muted">{departmentsText(t.departments)}</span> },
        { h: "People", right: true, sort: (t) => t.attendees, c: (t) => <span>{t.attendees}{t.named ? <span className="block text-[11.5px] text-faint">named</span> : null}</span> },
      ]} />
      <TrainingSheet id={openId} onClose={() => setOpenId(null)} />
      <Dialog open={adding} onOpenChange={(o) => !o && onClose()} title="Record training" className="max-w-2xl"
        footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
        <div className="grid gap-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Kind"><NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="">Choose…</option>
              {(options.data?.trainingKinds ?? Object.keys(TRAINING_KIND)).map((k) => <option key={k} value={k}>{label(TRAINING_KIND, k)}</option>)}</NativeSelect></Field>
            <Field label="How it was given (optional)"><NativeSelect value={f.method} onChange={(e) => setF({ ...f, method: e.target.value })}><option value="">Not said</option>
              {Object.keys(TRAINING_METHOD).map((k) => <option key={k} value={k}>{TRAINING_METHOD[k]}</option>)}</NativeSelect></Field>
          </div>
          <Field label="Topic"><Input value={f.topic} maxLength={200} onChange={(e) => setF({ ...f, topic: e.target.value })} /></Field>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Date" error={f.heldOn && !dayOk ? "In the last 90 days." : undefined}>
              <Input type="date" value={f.heldOn} min={first} max={last} onChange={(e) => setF({ ...f, heldOn: e.target.value })} />
            </Field>
            {people.length ? (
              <Field label="How many people"><Input value={String(people.length)} disabled className="text-right tabular" /></Field>
            ) : (
              <Field label="How many people" error={f.attendees && !peopleOk ? "From 1 to 2,000." : undefined}>
                <Input inputMode="numeric" value={f.attendees} className="text-right tabular" onChange={(e) => setF({ ...f, attendees: e.target.value.replace(/\D/g, "").slice(0, 5) })} />
              </Field>
            )}
          </div>
          <Field label="Led by"><Input value={f.facilitator} maxLength={120} onChange={(e) => setF({ ...f, facilitator: e.target.value })} /></Field>
          {talk ? <TasksField value={tasks} onChange={setTasks} /> : null}
          <AttendeesField value={people} onChange={setPeople} />
          <Field label="Note (optional)"><Textarea rows={2} value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
          <DepartmentsField value={departments} onChange={setDepartments} />
        </div>
      </Dialog>
    </>
  );
}

function AttendeesField({ value, onChange }: { value: Attendee[]; onChange: (v: Attendee[]) => void }) {
  const [q, setQ] = React.useState("");
  const [term, setTerm] = React.useState("");
  React.useEffect(() => {
    const t = setTimeout(() => setTerm(q.trim()), 250);
    return () => clearTimeout(t);
  }, [q]);
  const hits = useApi<PersonHit[]>(term.length >= 2 ? "/api/v1/hse/reports/people" : null, { type: "EMPLOYEE", q: term }, { keepPrevious: true });
  const unavailable = hits.error instanceof ApiError && hits.error.problem.code === "HR_UNAVAILABLE";
  const add = (a: Attendee) => {
    if (!value.some((x) => x.name.toLowerCase() === a.name.toLowerCase())) onChange([...value, a]);
    setQ("");
    setTerm("");
  };
  return (
    <fieldset className="grid gap-2">
      <legend className="mb-1 text-[13px] font-medium text-ink">Who attended <span className="font-normal text-muted">(optional: names go into the training records)</span></legend>
      <div className="flex gap-2">
        <Input value={q} maxLength={120} aria-label="Search staff or type a name" placeholder="Search staff, or type a name and add it" onChange={(e) => setQ(e.target.value)} />
        <Button variant="ghost" size="sm" disabled={q.trim().length < 2} onClick={() => add({ ref: null, name: q.trim(), department: null })}><Plus />Add</Button>
      </div>
      {unavailable ? <p className="text-[12.5px] text-muted">{hits.error?.message}</p> : null}
      {term.length >= 2 && !unavailable && hits.data?.length ? (
        <ul className="grid max-h-40 overflow-y-auto rounded-lg border border-border">
          {hits.data.map((h) => (
            <li key={h.ref}>
              <button type="button" className="flex w-full items-center justify-between gap-3 px-3 py-1.5 text-left text-[13.5px] hover:bg-surface-2"
                onClick={() => add({ ref: h.ref, name: h.name, department: h.detail || null })}>
                <span className="text-ink">{h.name}</span><span className="text-[12px] text-muted">{h.detail}</span>
              </button>
            </li>
          ))}
        </ul>
      ) : null}
      {value.length ? (
        <ul className="flex flex-wrap items-start gap-1.5">
          {value.map((a, i) => (
            <li key={`${a.name}-${i}`} className="flex items-center gap-1.5 rounded-full border border-border px-2.5 py-1 text-[12.5px] text-ink">
              {a.name}{a.department ? <span className="text-muted">· {a.department}</span> : null}
              <button type="button" aria-label={`Remove ${a.name}`} className="text-muted hover:text-bad" onClick={() => onChange(value.filter((_, j) => j !== i))}><X className="size-3.5" /></button>
            </li>
          ))}
        </ul>
      ) : null}
    </fieldset>
  );
}

function TasksField({ value, onChange }: { value: ToolboxTask[]; onChange: (v: ToolboxTask[]) => void }) {
  const set = (n: number, k: keyof ToolboxTask, v: string) => onChange(value.map((t, i) => (i === n ? { ...t, [k]: v } : t)));
  return (
    <fieldset className="grid gap-2">
      <legend className="mb-1 text-[13px] font-medium text-ink">Tasks discussed, with their hazards and controls</legend>
      {value.map((t, n) => (
        <div key={n} className="grid gap-2 rounded-lg border border-border p-3 sm:grid-cols-[1fr_1fr_1fr_auto]">
          <Input value={t.task} maxLength={200} placeholder="Task" aria-label={`Task ${n + 1}`} onChange={(e) => set(n, "task", e.target.value)} />
          <Input value={t.hazards} maxLength={500} placeholder="Hazards" aria-label={`Hazards of task ${n + 1}`} onChange={(e) => set(n, "hazards", e.target.value)} />
          <Input value={t.controls} maxLength={500} placeholder="Controls" aria-label={`Controls for task ${n + 1}`} onChange={(e) => set(n, "controls", e.target.value)} />
          <Button variant="ghost" size="sm" aria-label={`Remove task ${n + 1}`} disabled={value.length === 1} onClick={() => onChange(value.filter((_, i) => i !== n))}><X /></Button>
        </div>
      ))}
      <div><Button variant="ghost" size="sm" disabled={value.length >= 20} onClick={() => onChange([...value, { task: "", hazards: "", controls: "" }])}><Plus />Add task</Button></div>
    </fieldset>
  );
}

function TrainingSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const q = useApi<{ training: TrainingView; people: Attendee[]; tasks: ToolboxTask[] }>(id ? `${HSE}/trainings/${id}` : null);
  const t = q.data?.training;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={t ? label(TRAINING_KIND, t.kind) : "Training"} subtitle={t ? `${t.topic}, ${date(t.heldOn)}` : undefined}>
      {!t ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div className="grid gap-6">
          <Facts cols={2} items={[
            ["Led by", t.facilitator], ["How", t.method ? label(TRAINING_METHOD, t.method) : "—"], ["People", t.attendees],
            ["Departments", departmentsText(t.departments)], ["Recorded by", `${t.recordedName ?? "—"}, ${dateTime(t.recordedAt)}`],
          ]} />
          {t.note ? <p className="whitespace-pre-line text-[13.5px] text-muted">{t.note}</p> : null}
          {q.data?.tasks.length ? (
            <section className="grid gap-2.5">
              <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Tasks, hazards and controls</h3>
              <MiniTable rows={q.data.tasks} cols={[
                { h: "Task", c: (k) => k.task }, { h: "Hazards", c: (k) => k.hazards }, { h: "Controls", c: (k) => k.controls },
              ]} />
            </section>
          ) : null}
          <section className="grid gap-2.5">
            <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Who attended</h3>
            {q.data?.people.length ? (
              <ul className="grid gap-1 sm:grid-cols-2">
                {q.data.people.map((a) => <li key={a.name} className="text-[13.5px] text-ink">{a.name}{a.department ? <span className="text-muted"> · {a.department}</span> : null}</li>)}
              </ul>
            ) : <p className="text-[13px] text-muted">No names were recorded, only the number of people.</p>}
          </section>
        </div>
      )}
    </Sheet>
  );
}

function Records() {
  const [q, setQ] = React.useState("");
  const [term, setTerm] = React.useState("");
  React.useEffect(() => {
    const t = setTimeout(() => setTerm(q.trim()), 250);
    return () => clearTimeout(t);
  }, [q]);
  const list = useApi<TrainingRecord[]>(`${HSE}/training-records`, { q: term || undefined }, { keepPrevious: true });
  return (
    <>
      <div className="mb-4"><SearchBox value={q} onChange={(v) => setQ(v ?? "")} placeholder="Search a name or department" className="sm:w-72" /></div>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No one has been recorded by name yet. Add names when recording training."} pageSize={25} cols={[
        { h: "Name", sort: (r) => r.name, c: (r) => r.name },
        { h: "Department", sort: (r) => r.department, c: (r) => r.department ?? <span className="text-faint">—</span> },
        { h: "Date", sort: (r) => r.heldOn, c: (r) => date(r.heldOn) },
        { h: "Training", sort: (r) => label(TRAINING_KIND, r.kind), c: (r) => <span>{label(TRAINING_KIND, r.kind)}<span className="block text-[11.5px] text-faint">{r.topic}</span></span> },
        { h: "How", sort: (r) => r.method, c: (r) => r.method ? label(TRAINING_METHOD, r.method) : <span className="text-faint">—</span> },
        { h: "Led by", sort: (r) => r.facilitator, c: (r) => r.facilitator },
      ]} />
    </>
  );
}

function Hours({ adding, onClose }: { adding: boolean; onClose: () => void }) {
  const list = useApi<HoursView[]>(`${HSE}/hours`);
  const [f, setF] = React.useState({ month: "", employeeHours: "", contractorHours: "" });
  React.useEffect(() => { if (adding) setF({ month: today().slice(0, 7), employeeHours: "", contractorHours: "" }); }, [adding]);
  const save = useAction(() => api(`${HSE}/hours`, { method: "PUT", body: { month: monthStartOf(f.month), employeeHours: f.employeeHours, contractorHours: f.contractorHours || undefined } }),
    { success: "Hours saved", invalidate, onSuccess: onClose });
  const latest = today().slice(0, 7);
  const earliest = `${Number(latest.slice(0, 4)) - 2}${latest.slice(4)}`;
  const monthOk = !!monthStartOf(f.month) && f.month >= earliest && f.month <= latest;
  const hoursOk = (v: string) => decimalOk(v, 0, 99_999_999.9, 1);
  const contractorsOk = !f.contractorHours || hoursOk(f.contractorHours);
  const ok = monthOk && hoursOk(f.employeeHours) && contractorsOk;
  const hoursError = "Up to 99,999,999.9, with 1 decimal at most.";
  const monthEnd = monthOk ? new Date(Date.UTC(Number(f.month.slice(0, 4)), Number(f.month.slice(5, 7)), 0)).toISOString().slice(0, 10) : null;
  const hr = useApi<StaffHoursView>(adding && monthOk ? `${HSE}/staff-hours` : null, { from: monthStartOf(f.month), to: monthEnd ?? undefined });
  const fromHr = hr.data && toNumber(hr.data.total) > 0 ? hr.data : null;
  return (
    <>
      <StaffHours />
      <p className="mb-3 text-[13px] text-muted">The safety rates count lost-time injuries and other recordable injuries per million hours worked by employees and contractors.</p>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No hours entered yet."} pageSize={24} cols={[
        { h: "Month", sort: (h) => h.month, c: (h) => monthLabel(h.month) },
        { h: "Employees", right: true, sort: (h) => Number(h.employeeHours), c: (h) => plain(h.employeeHours) },
        { h: "Contractors", right: true, sort: (h) => Number(h.contractorHours), c: (h) => plain(h.contractorHours) },
        { h: "Total", right: true, sort: (h) => Number(h.employeeHours) + Number(h.contractorHours), c: (h) => plain(Number(h.employeeHours) + Number(h.contractorHours)) },
      ]} />
      <Dialog open={adding} onOpenChange={(o) => !o && onClose()} title="Enter hours worked" description="Entering a month that already has hours replaces them."
        footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
        <div className="grid gap-4">
          <Field label="Month" error={f.month && !monthOk ? "In the last two years." : undefined}>
            <Input type="month" value={f.month} min={earliest} max={latest} onChange={(e) => setF({ ...f, month: e.target.value })} />
          </Field>
          <Field label="Hours worked by employees" error={f.employeeHours && !hoursOk(f.employeeHours) ? hoursError : undefined}
            hint={fromHr ? <button type="button" className="text-accent hover:underline" onClick={() => setF({ ...f, employeeHours: String(toNumber(fromHr.total)) })}>
              Use HR attendance: {plain(fromHr.total)} h</button> : undefined}>
            <Input inputMode="decimal" value={f.employeeHours} className="text-right tabular" onChange={(e) => setF({ ...f, employeeHours: decimalInput(e.target.value) })} />
          </Field>
          <Field label="Hours worked by contractors (optional)" error={contractorsOk ? undefined : hoursError}>
            <Input inputMode="decimal" value={f.contractorHours} className="text-right tabular" onChange={(e) => setF({ ...f, contractorHours: decimalInput(e.target.value) })} />
          </Field>
        </div>
      </Dialog>
    </>
  );
}

type StaffHoursView = { from: string; to: string; total: string | number; departments: { department: string; hours: string | number; people: number }[] };

function StaffHours() {
  const [from, setFrom] = React.useState(today().slice(0, 8) + "01");
  const [to, setTo] = React.useState(today());
  const ok = !!from && !!to && from <= to;
  const q = useApi<StaffHoursView>(ok ? `${HSE}/staff-hours` : null, { from, to }, { keepPrevious: true });
  const unavailable = q.error instanceof ApiError && q.error.problem.code === "HR_UNAVAILABLE";
  return (
    <section className="mb-6 grid gap-2.5">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <h3 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">Staff hours from HR attendance</h3>
        <div className="flex flex-wrap items-center gap-2">
          <Input type="date" value={from} max={to || undefined} onChange={(e) => setFrom(e.target.value)} className="h-9 w-40" aria-label="From" />
          <span className="text-[13px] text-muted">to</span>
          <Input type="date" value={to} min={from || undefined} max={today()} onChange={(e) => setTo(e.target.value)} className="h-9 w-40" aria-label="To" />
        </div>
      </div>
      {unavailable ? <p className="text-[13px] text-muted">{q.error?.message}</p> : (
        <MiniTable rows={q.data?.departments} empty={q.isLoading ? "Loading…" : "No attendance recorded in these dates."} cols={[
          { h: "Department", sort: (d) => d.department, c: (d) => d.department },
          { h: "People", right: true, sort: (d) => d.people, c: (d) => d.people },
          { h: "Hours worked", right: true, sort: (d) => toNumber(d.hours), c: (d) => plain(d.hours) },
        ]} />
      )}
      {q.data && !unavailable ? <p className="text-right text-[13px] text-ink">Total: <span className="font-semibold tabular">{plain(q.data.total)} h</span>, less breaks; absences left out.</p> : null}
    </section>
  );
}
