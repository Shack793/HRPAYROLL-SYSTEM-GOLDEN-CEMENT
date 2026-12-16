// HSE legal register, training and drills, and hours worked.
"use client";

import { Badge, Button, date, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  HSE, type HoursView, label, monthLabel, monthStartOf, plain, type StandardView, STANDARD_STATUS, type StandardStatus, TRAINING_KIND, type TrainingView,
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
  const current = tab === "training" || tab === "hours" ? tab : "legal";
  const buttons: Record<string, string> = { legal: "Add a law or standard", training: "Record training", hours: "Enter hours" };
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Training and standards"
        description="The laws and standards we must meet, the training and drills held, and the hours worked."
        actions={manage ? <Button variant="primary" onClick={() => setAdding(true)}>{buttons[current]}</Button> : null} />
      <Segmented className="mb-4" value={current} onChange={(v) => setTab(v === "legal" ? null : v)}
        options={[{ value: "legal", label: "Legal register" }, { value: "training", label: "Training and drills" }, { value: "hours", label: "Hours worked" }]} />
      {current === "legal" ? <Legal manage={manage} adding={adding} onClose={() => setAdding(false)} /> : null}
      {current === "training" ? <Training adding={adding} onClose={() => setAdding(false)} /> : null}
      {current === "hours" ? <Hours adding={adding} onClose={() => setAdding(false)} /> : null}
    </>
  );
}

function Legal({ manage, adding, onClose }: { manage: boolean; adding: boolean; onClose: () => void }) {
  const list = useApi<StandardView[]>(`${HSE}/standards`);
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
  React.useEffect(() => {
    if (open && standard) setF({ status: standard.status, howWeComply: standard.howWeComply ?? "", reviewedOn: standard.reviewedOn ?? today(), nextReviewOn: standard.nextReviewOn ?? "", ownerName: standard.ownerName ?? "" });
  }, [open, standard]);
  const save = useAction(() => api(`${HSE}/standards/${standard!.id}`, {
    method: "PATCH", body: { status: f.status, howWeComply: f.howWeComply.trim(), reviewedOn: f.reviewedOn || null, nextReviewOn: f.nextReviewOn || null, ownerName: f.ownerName.trim() },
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
      </div>
    </Dialog>
  );
}

function AddStandardDialog({ open, onClose, taken }: { open: boolean; onClose: () => void; taken: string[] }) {
  const [f, setF] = React.useState({ reference: "", title: "", authority: "", requirement: "", howWeComply: "", ownerName: "", nextReviewOn: "" });
  React.useEffect(() => { if (open) setF({ reference: "", title: "", authority: "", requirement: "", howWeComply: "", ownerName: "", nextReviewOn: "" }); }, [open]);
  const save = useAction(() => api(`${HSE}/standards`, {
    body: { reference: f.reference.trim(), title: f.title.trim(), authority: f.authority.trim(), requirement: f.requirement.trim(), howWeComply: f.howWeComply.trim() || undefined, ownerName: f.ownerName.trim() || undefined, nextReviewOn: f.nextReviewOn || undefined },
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
      </div>
    </Dialog>
  );
}

function Training({ adding, onClose }: { adding: boolean; onClose: () => void }) {
  const options = useOptions(adding);
  const [days, setDays] = React.useState("365");
  const list = useApi<TrainingView[]>(`${HSE}/trainings`, { days }, { keepPrevious: true });
  const [f, setF] = React.useState({ kind: "", topic: "", heldOn: "", facilitator: "", attendees: "", note: "" });
  React.useEffect(() => { if (adding) setF({ kind: "", topic: "", heldOn: today(), facilitator: "", attendees: "", note: "" }); }, [adding]);
  const save = useAction(() => api(`${HSE}/trainings`, { body: { kind: f.kind, topic: f.topic.trim(), heldOn: f.heldOn, facilitator: f.facilitator.trim(), attendees: Number(f.attendees), note: f.note.trim() || undefined } }),
    { success: "Training recorded", invalidate, onSuccess: onClose });
  const first = today(-90);
  const last = today();
  const dayOk = f.heldOn >= first && f.heldOn <= last;
  const peopleOk = Number(f.attendees) >= 1 && Number(f.attendees) <= 2000;
  const ok = !!f.kind && !!f.topic.trim() && dayOk && !!f.facilitator.trim() && peopleOk;
  return (
    <>
      <div className="mb-4">
        <NativeSelect value={days} onChange={(e) => setDays(e.target.value)} className="h-9 w-48" aria-label="Period">
          <option value="90">Last 90 days</option><option value="365">Last 12 months</option><option value="1825">Last 5 years</option>
        </NativeSelect>
      </div>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No training in this period."} pageSize={25} cols={[
        { h: "Date", sort: (t) => t.heldOn, c: (t) => date(t.heldOn) },
        { h: "Kind", sort: (t) => label(TRAINING_KIND, t.kind), c: (t) => label(TRAINING_KIND, t.kind) },
        { h: "Topic", sort: (t) => t.topic, c: (t) => <span>{t.topic}{t.note ? <span className="block text-[11.5px] text-faint">{t.note}</span> : null}</span> },
        { h: "Led by", sort: (t) => t.facilitator, c: (t) => t.facilitator },
        { h: "People", right: true, sort: (t) => t.attendees, c: (t) => t.attendees },
      ]} />
      <Dialog open={adding} onOpenChange={(o) => !o && onClose()} title="Record training"
        footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Record</Button></>}>
        <div className="grid gap-4">
          <Field label="Kind"><NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="">Choose…</option>
            {(options.data?.trainingKinds ?? Object.keys(TRAINING_KIND)).map((k) => <option key={k} value={k}>{label(TRAINING_KIND, k)}</option>)}</NativeSelect></Field>
          <Field label="Topic"><Input value={f.topic} maxLength={200} onChange={(e) => setF({ ...f, topic: e.target.value })} /></Field>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Date" error={f.heldOn && !dayOk ? "In the last 90 days." : undefined}>
              <Input type="date" value={f.heldOn} min={first} max={last} onChange={(e) => setF({ ...f, heldOn: e.target.value })} />
            </Field>
            <Field label="How many people" error={f.attendees && !peopleOk ? "From 1 to 2,000." : undefined}>
              <Input inputMode="numeric" value={f.attendees} className="text-right tabular" onChange={(e) => setF({ ...f, attendees: e.target.value.replace(/\D/g, "").slice(0, 5) })} />
            </Field>
          </div>
          <Field label="Led by"><Input value={f.facilitator} maxLength={120} onChange={(e) => setF({ ...f, facilitator: e.target.value })} /></Field>
          <Field label="Note (optional)"><Textarea rows={2} value={f.note} maxLength={500} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
        </div>
      </Dialog>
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
  return (
    <>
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
          <Field label="Hours worked by employees" error={f.employeeHours && !hoursOk(f.employeeHours) ? hoursError : undefined}>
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
