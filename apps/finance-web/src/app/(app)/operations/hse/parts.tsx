// Pieces the HSE screens share: files, actions with their checks and evidence, lessons, and the permit decision dialogs.
"use client";

import { Badge, Button, cn, date, dateTime, Dialog, Field, Input, NativeSelect } from "@pms/ui";
import { Download, Plus } from "lucide-react";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { ActionMeta } from "@/components/operations/hse-actions";
import { today } from "@/components/toolbar";
import { FileDrop } from "@/components/file-drop";
import { api, ApiError, download, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES, fileSize } from "@/lib/files";
import {
  type ActionSource, type ActionView, actionLabel, ACTION_SOURCE, DEPARTMENT, type FileSubject, type FileView, HSE, type HseOptions, INCIDENT_KIND, label,
  type Lesson, LOOKED_UP, MOST_FILES, NO_PERSON, PERSON_TYPE, PERSON_TYPES, type PermitView, type PersonHit, type PersonValue, PRIORITY, type Priority,
} from "@/lib/hse";
import { useMe } from "@/lib/me";
import { addYears, tooShort } from "@/lib/operations";

export const invalidate = [HSE];

export function useOptions(enabled = true) {
  return useApi<HseOptions>(enabled ? `${HSE}/options` : null);
}

export function Muted({ children }: { children: React.ReactNode }) {
  return <p className="text-[13px] text-muted">{children}</p>;
}

export function Block({ title, children, actions, className }: { title: string; children: React.ReactNode; actions?: React.ReactNode; className?: string }) {
  return (
    <section className={cn("mt-6 grid gap-2.5", className)}>
      <div className="flex items-center justify-between gap-3">
        <h4 className="text-[13px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</h4>
        {actions}
      </div>
      {children}
    </section>
  );
}

export function Text({ label, value }: { label: string; value: string | null | undefined }) {
  return (
    <div className="grid gap-0.5">
      <p className="text-[12px] text-muted">{label}</p>
      <p className="whitespace-pre-line break-words text-[14px] text-ink">{value || "—"}</p>
    </div>
  );
}

export function FilesBlock({ subjectType, subjectId, files: given, manage, className }: {
  subjectType: FileSubject; subjectId: string; files: FileView[] | undefined; manage: boolean; className?: string;
}) {
  const fetched = useApi<FileView[]>(given === undefined ? `${HSE}/files` : null, { subjectId });
  const files = given ?? fetched.data;
  const room = MOST_FILES - (files?.length ?? 0);
  const [picked, setPicked] = React.useState<File[]>([]);
  const send = useAction(async (list: File[]) => {
    for (const f of list) {
      const body = new FormData();
      body.append("subjectType", subjectType);
      body.append("subjectId", subjectId);
      body.append("file", f);
      await api(`${HSE}/files`, { body });
    }
  }, { success: "Files added", invalidate, onSuccess: () => setPicked([]) });
  return (
    <Block title="Files" className={className}>
      {files?.length ? (
        <ul className="grid gap-1.5">
          {files.map((f) => (
            <li key={f.id} className="flex items-center justify-between gap-3 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
              <span className="min-w-0 truncate text-ink">{f.fileName}<span className="ml-2 text-faint">{fileSize(f.sizeBytes)}</span></span>
              <Button size="sm" variant="ghost" onClick={() => download(`${HSE}/files/${f.id}`)} aria-label={`Download ${f.fileName}`}><Download />Open</Button>
            </li>
          ))}
        </ul>
      ) : <Muted>No files yet.</Muted>}
      {manage && room > 0 ? (
        <div className="grid gap-2">
          <FileDrop label="Add a photo or PDF" files={picked} onChange={setPicked} rules={{ ...EVIDENCE_RULES, max: Math.min(EVIDENCE_RULES.max, room) }} compact busy={send.isPending} />
          {picked.length ? <div><Button variant="primary" size="sm" loading={send.isPending} onClick={() => send.mutate(picked)}>Upload</Button></div> : null}
        </div>
      ) : manage ? <Muted>A record can have up to {MOST_FILES} files.</Muted> : null}
    </Block>
  );
}

const PRIORITIES = Object.keys(PRIORITY) as Priority[];

export function NewActionDialog({ open, onClose, source, sourceId, title, onSaved }: { open: boolean; onClose: () => void; source: ActionSource; sourceId?: string; title?: string; onSaved?: () => void }) {
  const [f, setF] = React.useState({ title: "", ownerName: "", dueOn: "", priority: "MEDIUM", department: "" });
  React.useEffect(() => { if (open) setF({ title: title ?? "", ownerName: "", dueOn: today(7), priority: "MEDIUM", department: "" }); }, [open, title]);
  const save = useAction(() => api(`${HSE}/actions`, {
    body: { source, sourceId, title: f.title.trim(), ownerName: f.ownerName.trim(), dueOn: f.dueOn, priority: f.priority, department: f.department || undefined },
  }), { success: "Action added", invalidate, onSuccess: () => { onSaved?.(); onClose(); } });
  const first = today();
  const last = addYears(first, 1);
  const dueOk = f.dueOn >= first && f.dueOn <= last;
  const ok = f.title.trim().length >= 3 && f.ownerName.trim().length >= 2 && dueOk;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Add an action" description="Say what must be done, who does it and by when."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Add</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="What must be done" className="sm:col-span-2" error={tooShort(f.title, 3)}><Input value={f.title} maxLength={300} onChange={(e) => setF({ ...f, title: e.target.value })} /></Field>
        <Field label="Who does it" className="sm:col-span-2" error={tooShort(f.ownerName, 2)}><Input value={f.ownerName} maxLength={120} onChange={(e) => setF({ ...f, ownerName: e.target.value })} /></Field>
        <Field label="Priority">
          <NativeSelect value={f.priority} onChange={(e) => setF({ ...f, priority: e.target.value })}>
            {PRIORITIES.map((k) => <option key={k} value={k}>{PRIORITY[k][0]}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Due by" error={f.dueOn && !dueOk ? "From today to a year ahead." : undefined}>
          <Input type="date" value={f.dueOn} min={first} max={last} onChange={(e) => setF({ ...f, dueOn: e.target.value })} />
        </Field>
        <Field label="Department (optional)" className="sm:col-span-2" hint={source === "INCIDENT" ? "Empty: the incident's part of the plant." : undefined}>
          <NativeSelect value={f.department} onChange={(e) => setF({ ...f, department: e.target.value })}>
            <option value="">Not set</option>
            {Object.keys(DEPARTMENT).map((k) => <option key={k} value={k}>{DEPARTMENT[k]}</option>)}
          </NativeSelect>
        </Field>
      </div>
    </Dialog>
  );
}

export function ActionsBlock({ actions, manage, source, sourceId }: { actions: ActionView[] | undefined; manage: boolean; source: ActionSource; sourceId: string }) {
  const me = useMe();
  const [adding, setAdding] = React.useState(false);
  const [target, setTarget] = React.useState<{ a: ActionView; mode: "done" | "cancel" } | null>(null);
  const [check, setCheck] = React.useState<ActionView | null>(null);
  const [evidence, setEvidence] = React.useState<ActionView | null>(null);
  const finish = useAction(({ a, mode, note }: { a: ActionView; mode: "done" | "cancel"; note: string }) =>
    api(`${HSE}/actions/${a.id}/${mode}`, { body: mode === "done" ? { note } : { reason: note } }),
    { success: (_, i) => (i.mode === "done" ? "Action marked done" : "Action cancelled"), invalidate });
  return (
    <Block title="Actions" actions={manage ? <Button size="sm" variant="ghost" onClick={() => setAdding(true)}><Plus />Add</Button> : null}>
      {actions?.length ? (
        <ul className="grid gap-2">
          {actions.map((a) => {
            const [text, tone] = actionLabel(a);
            const live = a.status === "OPEN" || a.status === "DONE";
            return (
              <li key={a.id} className="rounded-lg border border-border bg-surface p-3 text-[13px]">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <p className="break-words font-medium text-ink">{a.title}</p>
                    <p className="text-[12px] text-muted"><span className="font-mono">{a.actionNo}</span> · {a.ownerName} · due {date(a.dueOn)}</p>
                    <ActionMeta a={a} />
                    {a.reworkNote ? <p className="mt-1 break-words text-[12px] text-bad">Sent back by HSE: {a.reworkNote}</p> : null}
                    {a.doneNote ? <p className="break-words text-[12px] text-muted">Done{a.doneName ? ` by ${a.doneName}` : ""}: {a.doneNote}</p> : null}
                    {a.verifiedName ? <p className="break-words text-[12px] text-muted">Checked by {a.verifiedName}{a.verifyNote ? `: ${a.verifyNote}` : ""}</p> : null}
                    {a.cancelReason ? <p className="break-words text-[12px] text-muted">Cancelled: {a.cancelReason}</p> : null}
                  </div>
                  <Badge tone={tone}>{text}</Badge>
                </div>
                {manage || a.evidence ? (
                  <div className="mt-2 flex flex-wrap items-center gap-2">
                    {manage && a.status === "OPEN" ? <>
                      <Button size="sm" variant="primary" onClick={() => setTarget({ a, mode: "done" })}>Mark done</Button>
                      <Button size="sm" variant="ghost" onClick={() => setTarget({ a, mode: "cancel" })}>Cancel</Button>
                    </> : null}
                    {manage && a.status === "DONE" ? (a.doneBy !== me.id
                      ? <Button size="sm" variant="primary" onClick={() => setCheck(a)}>Check it worked</Button>
                      : <span className="text-[12px] text-muted">Someone else checks that it worked.</span>) : null}
                    {a.evidence || (manage && live) ? <Button size="sm" variant="ghost" onClick={() => setEvidence(a)}>{a.evidence ? "Evidence" : "Add evidence"}</Button> : null}
                  </div>
                ) : null}
              </li>
            );
          })}
        </ul>
      ) : <Muted>No actions.</Muted>}
      <NewActionDialog open={adding} onClose={() => setAdding(false)} source={source} sourceId={sourceId} />
      <ActionDecision target={target} onClose={() => setTarget(null)} onConfirm={(note) => finish.mutateAsync({ a: target!.a, mode: target!.mode, note })} />
      {check ? <CheckDialog action={check} onClose={() => setCheck(null)} /> : null}
      <EvidenceDialog action={evidence} manage={manage} onClose={() => setEvidence(null)} />
    </Block>
  );
}

export function ActionDecision({ target, onClose, onConfirm }: { target: { a: ActionView; mode: "done" | "cancel" } | null; onClose: () => void; onConfirm: (note: string) => Promise<unknown> }) {
  const done = target?.mode === "done";
  return (
    <ConfirmDialog open={!!target} onClose={onClose} title={done ? "Mark action done" : "Cancel action"} description={target ? `${target.a.actionNo}: ${target.a.title}` : undefined}
      action={done ? "Mark done" : "Cancel action"} danger={!done} note="required" noteLabel={done ? "What was done" : "Reason"} noteMin={1} noteMax={done ? 1000 : 500}
      onConfirm={onConfirm} />
  );
}

export function CheckDialog({ action, onClose }: { action: ActionView; onClose: () => void }) {
  const [worked, setWorked] = React.useState<boolean | null>(null);
  const [dueOn, setDueOn] = React.useState(() => today(7));
  const send = useAction(({ effective, note }: { effective: boolean; note: string }) =>
    api(`${HSE}/actions/${action.id}/verify`, { body: { effective, note: note || undefined, dueOn: effective ? undefined : dueOn } }),
    { success: (_, i) => (i.effective ? "Checked: it worked" : "Sent back to be done again"), invalidate });
  const first = today();
  const last = addYears(first, 1);
  const dueOk = dueOn >= first && dueOn <= last;
  const failed = worked === false;
  return (
    <ConfirmDialog open onClose={onClose} title="Check it worked" description={`${action.actionNo}: ${action.title}`}
      action={failed ? "Send it back" : "It worked"} danger={failed} note={failed ? "required" : "optional"}
      noteLabel={failed ? "Why it did not work and what must be done again" : "Note"} noteMin={1} noteMax={1000}
      disabled={worked === null || (failed && !dueOk)} onConfirm={(note) => send.mutateAsync({ effective: worked === true, note })}>
      <Text label={`Done by ${action.doneName ?? "—"}, ${dateTime(action.doneAt)}`} value={action.doneNote} />
      <FilesBlock subjectType="ACTION" subjectId={action.id} files={undefined} manage={false} className="mt-0" />
      <fieldset className="grid gap-2">
        <legend className="mb-1 text-[13px] font-medium text-ink">Did it work?</legend>
        <label className="flex items-center gap-2 text-[14px] text-ink"><input type="radio" name="worked" checked={worked === true} onChange={() => setWorked(true)} />It worked</label>
        <label className="flex items-center gap-2 text-[14px] text-ink"><input type="radio" name="worked" checked={failed} onChange={() => setWorked(false)} />It did not work</label>
      </fieldset>
      {failed ? (
        <Field label="New due date" error={dueOk ? undefined : "From today to a year ahead."}>
          <Input type="date" value={dueOn} min={first} max={last} onChange={(e) => setDueOn(e.target.value)} />
        </Field>
      ) : null}
    </ConfirmDialog>
  );
}

export function EvidenceDialog({ action, manage, onClose }: { action: ActionView | null; manage: boolean; onClose: () => void }) {
  const live = action?.status === "OPEN" || action?.status === "DONE";
  return (
    <Dialog open={!!action} onOpenChange={(o) => !o && onClose()} title="Evidence" description={action ? `${action.actionNo}: ${action.title}` : undefined}
      footer={<Button variant="ghost" onClick={onClose}>Done</Button>}>
      {action ? <FilesBlock subjectType="ACTION" subjectId={action.id} files={undefined} manage={manage && live} className="mt-0" /> : null}
    </Dialog>
  );
}

export function LessonList({ lessons, numbers }: { lessons: Lesson[]; numbers?: boolean }) {
  return (
    <ul className="grid gap-3 md:grid-cols-2">
      {lessons.map((l) => (
        <li key={l.incidentNo} className="grid content-start gap-1 rounded-xl border border-border bg-surface p-4 shadow-card">
          <p className="break-words text-[13.5px] font-medium text-ink">{label(INCIDENT_KIND, l.kind)}, {l.area}</p>
          <p className="text-[12px] text-faint">{numbers ? <><span className="font-mono">{l.incidentNo}</span> · </> : null}Closed {date(l.closedAt)}</p>
          <p className="mt-1 whitespace-pre-line break-words text-[13px] text-fg">{l.lessons}</p>
        </li>
      ))}
    </ul>
  );
}

export type PermitMode = "approve" | "reject" | "close" | "cancel";

const MODE_TEXT: Record<PermitMode, { title: string; action: string; label: string; required: boolean; danger: boolean; max: number }> = {
  approve: { title: "Approve permit", action: "Approve", label: "Note", required: false, danger: false, max: 500 },
  reject: { title: "Refuse permit", action: "Refuse", label: "Reason", required: true, danger: true, max: 500 },
  close: { title: "Close permit", action: "Close permit", label: "Note (work finished, area left safe)", required: true, danger: false, max: 1000 },
  cancel: { title: "Cancel permit", action: "Cancel permit", label: "Reason", required: true, danger: true, max: 500 },
};

export function PermitDecision({ permit, mode, onClose }: { permit: PermitView | null; mode: PermitMode | null; onClose: () => void }) {
  const [gas, setGas] = React.useState("");
  React.useEffect(() => { setGas(""); }, [permit?.id, mode]);
  const send = useAction(({ p, m, note }: { p: PermitView; m: PermitMode; note: string }) => {
    const body = m === "approve" ? { note: note || undefined, gasTest: gas.trim() || undefined } : m === "cancel" ? { reason: note } : { note };
    return api(`${HSE}/permits/${p.id}/${m}`, { body });
  }, { success: (_, i) => ({ approve: "Permit approved", reject: "Permit refused", close: "Permit closed", cancel: "Permit cancelled" })[i.m], invalidate });
  const t = mode ? MODE_TEXT[mode] : MODE_TEXT.approve;
  const needGas = mode === "approve" && permit?.kind === "CONFINED_SPACE" && !permit.gasTest;
  const ended = mode === "approve" && !!permit && new Date(permit.validTo).getTime() <= Date.now();
  return (
    <ConfirmDialog open={!!permit && !!mode} onClose={onClose} title={t.title} description={permit ? `${permit.permitNo}: ${permit.work}` : undefined}
      action={t.action} danger={t.danger} note={t.required ? "required" : "optional"} noteLabel={t.label} noteMin={1} noteMax={t.max}
      disabled={ended || (needGas && !gas.trim())} onConfirm={(note) => send.mutateAsync({ p: permit!, m: mode!, note })}>
      {ended ? <p className="text-[13px] text-bad">This permit has already run out. Ask for a new one.</p> : null}
      {needGas ? <Field label="Gas test result" hint="Needed before anyone enters a confined space."><Input value={gas} maxLength={300} onChange={(e) => setGas(e.target.value)} /></Field> : null}
    </ConfirmDialog>
  );
}

export function sourceName(a: ActionView): string {
  return a.sourceNo ? `${ACTION_SOURCE[a.source]} ${a.sourceNo}` : ACTION_SOURCE[a.source];
}

export function PersonField({ label: legend, value, onChange }: { label: string; value: PersonValue; onChange: (v: PersonValue) => void }) {
  const [q, setQ] = React.useState("");
  const [term, setTerm] = React.useState("");
  React.useEffect(() => {
    const t = setTimeout(() => setTerm(q.trim()), 250);
    return () => clearTimeout(t);
  }, [q]);
  const lookup = LOOKED_UP.includes(value.type);
  const hits = useApi<PersonHit[]>(lookup && !value.ref && term.length >= 2 ? "/api/v1/hse/reports/people" : null, { type: value.type, q: term }, { keepPrevious: true });
  const unavailable = hits.error instanceof ApiError && hits.error.problem.code === "HR_UNAVAILABLE";
  const pick = (t: string) => { onChange({ ...NO_PERSON, type: t }); setQ(""); setTerm(""); };
  return (
    <fieldset className="grid gap-2 sm:col-span-2">
      <legend className="mb-1 text-[13px] font-medium text-ink">{legend}</legend>
      <div className="flex flex-wrap gap-x-5 gap-y-2">
        {PERSON_TYPES.map((t) => (
          <label key={t} className="flex items-center gap-2 text-[14px] text-ink">
            <input type="radio" name="person-type" checked={value.type === t} onChange={() => pick(t)} />{PERSON_TYPE[t]}
          </label>
        ))}
      </div>
      {lookup && value.ref ? (
        <div className="flex items-center justify-between gap-3 rounded-lg border border-border px-3 py-2 text-[14px]">
          <span className="min-w-0 truncate"><span className="text-ink">{value.name}</span>{value.detail ? <span className="ml-2 text-[12.5px] text-muted">{value.detail}</span> : null}</span>
          <Button size="sm" variant="ghost" onClick={() => pick(value.type)}>Change</Button>
        </div>
      ) : lookup && !unavailable ? (
        <div className="grid gap-1.5">
          <Input value={q} maxLength={60} onChange={(e) => setQ(e.target.value)} aria-label={`Search by name (${PERSON_TYPE[value.type].toLowerCase()})`}
            placeholder={value.type === "CLIENT" ? "Type the customer's name or code" : value.type === "VISITOR" ? "Type the visitor's name (last 30 days)" : "Type a name or staff number"} />
          {term.length >= 2 && hits.data ? (hits.data.length ? (
            <ul className="grid max-h-48 overflow-y-auto rounded-lg border border-border">
              {hits.data.map((h) => (
                <li key={h.ref}>
                  <button type="button" className="flex w-full items-center justify-between gap-3 px-3 py-2 text-left text-[14px] hover:bg-surface-2"
                    onClick={() => onChange({ ...NO_PERSON, type: value.type, ref: h.ref, name: h.name, detail: h.detail })}>
                    <span className="text-ink">{h.name}</span><span className="text-[12.5px] text-muted">{h.detail}</span>
                  </button>
                </li>
              ))}
            </ul>
          ) : <p className="text-[12.5px] text-muted">No one found: check the spelling.</p>) : null}
        </div>
      ) : value.type ? (
        <div className="grid gap-3 sm:grid-cols-2">
          {unavailable ? <p className="text-[12.5px] text-muted sm:col-span-2">{hits.error?.message}</p> : null}
          <Field label="Name"><Input value={value.name} maxLength={120} onChange={(e) => onChange({ ...value, name: e.target.value })} /></Field>
          <Field label="Phone (optional)"><Input inputMode="tel" value={value.phone} maxLength={40} onChange={(e) => onChange({ ...value, phone: e.target.value })} /></Field>
          {value.type === "CONTRACTOR" ? (
            <Field label="Company" className="sm:col-span-2"><Input value={value.company} maxLength={160} onChange={(e) => onChange({ ...value, company: e.target.value })} /></Field>
          ) : null}
        </div>
      ) : null}
    </fieldset>
  );
}
