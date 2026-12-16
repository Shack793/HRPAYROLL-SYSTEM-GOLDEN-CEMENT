// HSE permits to work: the list, each permit's detail, requesting, and the decisions on it.
"use client";

import { Badge, Button, dateTime, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { Facts, MiniTable } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { type FileView, HSE, label, nowLocal, PERMIT_KIND, PERMIT_STATE, type PermitView, permitLengthOk, toIso, toLocalInput, type Summary } from "@/lib/hse";
import { useCan, useMe } from "@/lib/me";
import { localIn, localWithin, tooShort } from "@/lib/operations";
import { FilesBlock, invalidate, PermitDecision, type PermitMode, Text, useOptions } from "../parts";

const TABS = { current: ["Current", "CURRENT"], waiting: ["Waiting", "REQUESTED"], closed: ["Closed", "CLOSED"], all: ["All", "ALL"] } as const;
type Tab = keyof typeof TABS;

export default function Permits() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("current"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const current = (tab in TABS ? tab : "current") as Tab;
  const list = useApi<PermitView[]>(`${HSE}/permits`, { status: TABS[current][1] }, { keepPrevious: true });
  const summary = useApi<Summary>(`${HSE}/summary`);
  return (
    <>
      <PageHeader eyebrow="Health, safety and environment" title="Permits to work"
        description="Hot work, confined spaces, work at height, lockout, digging and lifting need an approved permit first."
        actions={can("HSE_MANAGE") ? <Button variant="primary" onClick={() => setCreate("1")}>Request permit</Button> : null} />
      <Segmented className="mb-4" value={current} onChange={(v) => setTab(v === "current" ? null : v)}
        options={(Object.keys(TABS) as Tab[]).map((k) => ({ value: k, label: TABS[k][0], count: k === "waiting" ? summary.data?.permitsAwaiting || undefined : undefined }))} />
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No permits here."} pageSize={25} cols={[
        { h: "Number", sort: (p) => p.validFrom, c: (p) => <button type="button" className="font-mono text-accent hover:underline" onClick={() => setOpenId(p.id)}>{p.permitNo}</button> },
        { h: "Kind", sort: (p) => label(PERMIT_KIND, p.kind), c: (p) => label(PERMIT_KIND, p.kind) },
        { h: "Where", sort: (p) => p.location, c: (p) => p.location },
        { h: "Valid", sort: (p) => p.validFrom, c: (p) => <span className="whitespace-nowrap">{dateTime(p.validFrom)} to {dateTime(p.validTo)}</span> },
        { h: "State", sort: (p) => p.state, c: (p) => <Badge tone={PERMIT_STATE[p.state][1]}>{PERMIT_STATE[p.state][0]}</Badge> },
        { h: "Requested by", sort: (p) => p.requestedName, c: (p) => p.requestedName ?? "—" },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <RequestDialog open={create === "1"} onClose={() => setCreate(null)} />
    </>
  );
}

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const me = useMe();
  const q = useApi<{ permit: PermitView; files: FileView[] }>(id ? `${HSE}/permits/${id}` : null);
  const [mode, setMode] = React.useState<PermitMode | null>(null);
  const p = q.data?.permit;
  const manage = can("HSE_MANAGE");
  const own = !!p && p.requestedBy === me.id;
  const canDecide = can("HSE_APPROVE") && !own;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={p ? `${p.permitNo}: ${label(PERMIT_KIND, p.kind)}` : "Permit"}
      subtitle={p ? <Badge tone={PERMIT_STATE[p.state][1]}>{PERMIT_STATE[p.state][0]}</Badge> : undefined}>
      {!p ? <p className="text-[13px] text-muted">{q.isLoading ? "Loading…" : "Not found."}</p> : (
        <div>
          <div className="mb-5 flex flex-wrap gap-2">
            {p.status === "REQUESTED" && canDecide ? <>
              <Button variant="primary" onClick={() => setMode("approve")}>Approve</Button>
              <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setMode("reject")}>Refuse</Button>
            </> : null}
            {p.status === "APPROVED" && manage ? <Button variant="primary" onClick={() => setMode("close")}>Close</Button> : null}
            {(p.status === "REQUESTED" ? manage || own : p.status === "APPROVED" && manage && p.state !== "EXPIRED") ? <Button variant="ghost" onClick={() => setMode("cancel")}>Cancel</Button> : null}
          </div>
          {p.status === "REQUESTED" && own && can("HSE_APPROVE") ? <p className="mb-4 text-[12px] text-muted">Someone else must approve a permit you asked for.</p> : null}
          <Facts cols={2} items={[
            ["Where", p.location], ["Crew", p.crew],
            ["From", dateTime(p.validFrom)], ["To", dateTime(p.validTo)],
            ["Requested by", `${p.requestedName ?? "—"}, ${dateTime(p.requestedAt)}`],
            ["Decided by", p.decidedName ? `${p.decidedName}, ${dateTime(p.decidedAt)}` : "—"],
            ["Gas test", p.gasTest ?? "—"], ["Closed by", p.closedName ? `${p.closedName}, ${dateTime(p.closedAt)}` : "—"],
          ]} />
          <div className="mt-5 grid gap-4">
            <Text label="Work to be done" value={p.work} />
            <Text label="Precautions" value={p.precautions} />
            {p.isolationPoints ? <Text label="Isolation points" value={p.isolationPoints} /> : null}
            {p.decisionNote ? <Text label="Decision note" value={p.decisionNote} /> : null}
            {p.closeNote ? <Text label="Closing note" value={p.closeNote} /> : null}
            {p.cancelReason ? <Text label="Cancelled because" value={p.cancelReason} /> : null}
          </div>
          <FilesBlock subjectType="PERMIT" subjectId={p.id} files={q.data?.files} manage={manage} />
          <PermitDecision permit={p} mode={mode} onClose={() => setMode(null)} />
        </div>
      )}
    </Sheet>
  );
}

function RequestDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const options = useOptions(open);
  const blank = { kind: "", location: "", work: "", crew: "", precautions: "", isolationPoints: "", gasTest: "", validFrom: "", validTo: "" };
  const [f, setF] = React.useState(blank);
  React.useEffect(() => {
    if (open) setF({ ...blank, validFrom: nowLocal(), validTo: toLocalInput(new Date(Date.now() + 8 * 3_600_000)) });
  }, [open]);
  const save = useAction(() => api(`${HSE}/permits`, {
    body: {
      kind: f.kind, location: f.location.trim(), work: f.work.trim(), crew: f.crew.trim(), precautions: f.precautions.trim(),
      isolationPoints: f.kind === "ELECTRICAL_ISOLATION" ? f.isolationPoints.trim() : undefined, gasTest: f.kind === "CONFINED_SPACE" && f.gasTest.trim() ? f.gasTest.trim() : undefined,
      validFrom: toIso(f.validFrom), validTo: toIso(f.validTo),
    },
  }), { success: "Permit requested", invalidate, onSuccess: onClose });
  const isolation = f.kind === "ELECTRICAL_ISOLATION";
  const fromOk = localWithin(f.validFrom, -60, 14 * 24 * 60);
  const ok = !!f.kind && f.location.trim().length >= 2 && f.work.trim().length >= 5 && f.crew.trim().length >= 2 && f.precautions.trim().length >= 5
    && (!isolation || !!f.isolationPoints.trim()) && fromOk && permitLengthOk(f.validFrom, f.validTo);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>) => setF({ ...f, [k]: e.target.value });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Request a permit" className="max-w-2xl"
      description="A permit lasts from 15 minutes to 24 hours and starts within 14 days. Someone else approves it."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Request</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Kind of work"><NativeSelect value={f.kind} onChange={set("kind")}><option value="">Choose…</option>
          {(options.data?.permitKinds ?? Object.keys(PERMIT_KIND)).map((k) => <option key={k} value={k}>{label(PERMIT_KIND, k)}</option>)}</NativeSelect></Field>
        <Field label="Where" error={tooShort(f.location, 2)}><Input value={f.location} maxLength={120} onChange={set("location")} /></Field>
        <Field label="From" error={f.validFrom && !fromOk ? "From an hour ago to 14 days ahead." : undefined}>
          <Input type="datetime-local" value={f.validFrom} min={localIn(-60)} max={localIn(14 * 24 * 60)} onChange={set("validFrom")} />
        </Field>
        <Field label="To" error={f.validTo && !permitLengthOk(f.validFrom, f.validTo) ? "Between 15 minutes and 24 hours after the start." : undefined}>
          <Input type="datetime-local" value={f.validTo} onChange={set("validTo")} /></Field>
        <Field label="Work to be done" className="sm:col-span-2" error={tooShort(f.work, 5)}><Textarea rows={3} value={f.work} maxLength={1000} onChange={set("work")} /></Field>
        <Field label="Who is working (names)" className="sm:col-span-2" error={tooShort(f.crew, 2)}><Textarea rows={2} value={f.crew} maxLength={300} onChange={set("crew")} /></Field>
        <Field label="Precautions" className="sm:col-span-2" error={tooShort(f.precautions, 5)}><Textarea rows={3} value={f.precautions} maxLength={2000} onChange={set("precautions")} /></Field>
        {isolation ? <Field label="Isolation points (what is locked off)" className="sm:col-span-2"><Textarea rows={2} value={f.isolationPoints} maxLength={500} onChange={set("isolationPoints")} /></Field> : null}
        {f.kind === "CONFINED_SPACE" ? <Field label="Gas test result (optional)" hint="The approver can record it instead." className="sm:col-span-2"><Input value={f.gasTest} maxLength={300} onChange={set("gasTest")} /></Field> : null}
      </div>
    </Dialog>
  );
}
