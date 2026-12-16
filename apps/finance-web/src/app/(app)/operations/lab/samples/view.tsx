// Samples and results: the list, registering a sample, and each sample's tests and decisions.
"use client";

import { Badge, Button, dateTime, date, Dialog, Field, Input, NativeSelect, PageHeader, Segmented, Sheet, Textarea } from "@pms/ui";
import { Check } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, MiniTable, Section, today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  DECISION, DISPATCH_KIND, dueFrom, isDue, LAB, nowLocal, type Planned, plural, rangeText, type Receipt, type ResultsSaved, type ResultView, SAMPLE_STATUS,
  type SampleDetail, type SampleInput, type SampleView, savedText, specLabel, STAGE, type Stage, toIso, trim, whereText,
} from "@/lib/lab";
import { useCan } from "@/lib/me";
import { decimalInput, decimalOk, localIn, localWithin } from "@/lib/operations";
import { Dash, invalidate, Muted, Sub, useOptions } from "../parts";

const STATUSES = { TESTING: "Testing", COMPLETE: "Complete", ALL: "All" } as const;
type StatusTab = keyof typeof STATUSES;

export default function Samples() {
  const can = useCan();
  const record = can("QUALITY_RECORD");
  const [stage, setStage] = useQueryState("stage", parseAsString.withDefault(""));
  const [tab, setTab] = useQueryState("status", parseAsString.withDefault("TESTING"));
  const [openId, setOpenId] = useQueryState("open", parseAsString);
  const [create, setCreate] = useQueryState("new", parseAsString);
  const current = (tab in STATUSES ? tab : "TESTING") as StatusTab;
  const list = useApi<SampleView[]>(`${LAB}/samples`, {
    stage: stage || undefined, status: current === "ALL" ? undefined : current, days: current === "TESTING" ? undefined : 30,
  }, { keepPrevious: true, refetchInterval: 60_000 });
  return (
    <>
      <PageHeader eyebrow="Laboratory" title="Samples and results" description="Every sample taken, the tests planned for it and what they showed."
        actions={record ? <Button variant="primary" onClick={() => setCreate("1")}>Register sample</Button> : null} />
      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <NativeSelect value={stage} onChange={(e) => setStage(e.target.value || null)} className="h-9 w-64" aria-label="Stage">
          <option value="">Every stage</option>{Object.entries(STAGE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </NativeSelect>
        <Segmented value={current} onChange={(v) => setTab(v === "TESTING" ? null : v)} options={(Object.keys(STATUSES) as StatusTab[]).map((k) => ({ value: k, label: STATUSES[k] }))} />
        {current !== "TESTING" ? <span className="text-[12.5px] text-faint">Last 30 days</span> : null}
      </div>
      <MiniTable rows={list.data} empty={list.isLoading ? "Loading…" : "No samples here."} pageSize={25} cols={[
        { h: "Number", sort: (s) => s.sampledAt, c: (s) => (
          <button type="button" className="text-left" onClick={() => setOpenId(s.id)}>
            <span className="block font-mono text-accent hover:underline">{s.sampleNo}</span><Sub>{dateTime(s.sampledAt)}</Sub>
          </button>) },
        { h: "Stage", sort: (s) => s.stage, c: (s) => <span>{STAGE[s.stage]}{s.dispatchKind ? <Sub>{DISPATCH_KIND[s.dispatchKind]}</Sub> : null}</span> },
        { h: "Grade or material", sort: (s) => s.subject, c: (s) => s.subject ?? <Dash /> },
        { h: "Where", sort: (s) => whereText(s), c: (s) => whereText(s) },
        { h: "Results", right: true, sort: (s) => s.results, c: (s) => <span>{s.results}{s.outOfSpec ? <Badge tone="bad" className="ml-2">{s.outOfSpec} out of spec</Badge> : null}</span> },
        { h: "Status", sort: (s) => s.status, c: (s) => (
          <div className="grid justify-items-start gap-1">
            <Badge tone={SAMPLE_STATUS[s.status][1]}>{SAMPLE_STATUS[s.status][0]}</Badge>
            {s.decision ? <Badge tone={DECISION[s.decision][1]}>{DECISION[s.decision][0]}</Badge> : null}
          </div>) },
      ]} />
      <Detail id={openId} onClose={() => setOpenId(null)} />
      <RegisterDialog open={create === "1"} onClose={() => setCreate(null)} onDone={(s) => setOpenId(s.id)} />
    </>
  );
}

function RegisterDialog({ open, onClose, onDone }: { open: boolean; onClose: () => void; onDone: (s: SampleView) => void }) {
  const options = useOptions(open);
  const [stage, setStage] = React.useState<Stage>("MILL");
  const [ticket, setTicket] = React.useState("");
  const [grade, setGrade] = React.useState("");
  const [point, setPoint] = React.useState("");
  const [kind, setKind] = React.useState("BAG");
  const [seal, setSeal] = React.useState("");
  const [when, setWhen] = React.useState(nowLocal());
  const [note, setNote] = React.useState("");
  const receipts = useApi<Receipt[]>(open && stage === "RAW_MATERIAL" ? `${LAB}/receipts` : null);
  React.useEffect(() => {
    if (!open) return;
    setStage("MILL"); setTicket(""); setGrade(""); setPoint(""); setKind("BAG"); setSeal(""); setWhen(nowLocal()); setNote("");
  }, [open]);
  const raw = stage === "RAW_MATERIAL";
  const dispatch = stage === "DISPATCH";
  const save = useAction(() => {
    const body: SampleInput = { stage, sampledAt: toIso(when) || undefined, note: note.trim() || undefined };
    if (raw) body.ticketId = ticket;
    else {
      body.subject = grade;
      body.point = point.trim() || undefined;
      if (dispatch) { body.dispatchKind = kind as "BAG" | "BULK"; body.sealNo = seal.trim(); }
    }
    return api<{ sample?: SampleView } & SampleView>(`${LAB}/samples`, { body });
  }, { success: "Sample registered", invalidate, onSuccess: (s) => { onClose(); onDone(s.sample ?? s); } });
  const whenOk = !when || localWithin(when, -7 * 24 * 60, 10);
  const ok = whenOk && (raw ? !!ticket : !!grade && (stage === "MILL" || stage === "SILO" ? !!point.trim() : true) && (!dispatch || !!seal.trim()));
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Register sample"
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Register</Button></>}>
      <div className="grid gap-4">
        <Field label="Stage">
          <NativeSelect value={stage} onChange={(e) => setStage(e.target.value as Stage)}>
            {(options.data?.stages ?? Object.keys(STAGE) as Stage[]).map((s) => <option key={s} value={s}>{STAGE[s]}</option>)}
          </NativeSelect>
        </Field>
        {raw ? (
          <Field label="Delivery" hint={receipts.data && !receipts.data.length ? "No delivery from the last 3 days is waiting for a sample." : undefined}>
            <NativeSelect value={ticket} onChange={(e) => setTicket(e.target.value)}>
              <option value="">Choose a delivery</option>
              {(receipts.data ?? []).map((r) => <option key={r.id} value={r.id}>{r.ticket_no} · {r.material ?? "—"} · {r.supplier_name ?? "—"} · {r.vehicle_reg ?? "—"}</option>)}
            </NativeSelect>
          </Field>
        ) : (
          <>
            <Field label="Grade">
              <NativeSelect value={grade} onChange={(e) => setGrade(e.target.value)}>
                <option value="">Choose a grade</option>{(options.data?.grades ?? []).map((g) => <option key={g} value={g}>{g}</option>)}
              </NativeSelect>
            </Field>
            <Field label={dispatch ? "Packer or truck (optional)" : stage === "MILL" ? "Mill" : "Silo"}>
              <Input value={point} onChange={(e) => setPoint(e.target.value)} maxLength={120} placeholder={dispatch ? "Packer 1" : stage === "MILL" ? "Mill 1" : "Silo 2"} />
            </Field>
          </>
        )}
        {dispatch ? (
          <>
            <Field label="Where it came from">
              <NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}>
                {Object.entries(DISPATCH_KIND).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
              </NativeSelect>
            </Field>
            <Field label="Seal number"><Input value={seal} onChange={(e) => setSeal(e.target.value)} maxLength={40} /></Field>
          </>
        ) : null}
        <Field label="Sampled at" hint="Empty: now" error={whenOk ? undefined : "In the last seven days."}>
          <Input type="datetime-local" value={when} min={localIn(-7 * 24 * 60)} max={localIn(10)} onChange={(e) => setWhen(e.target.value)} />
        </Field>
        <Field label="Note (optional)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} /></Field>
      </div>
    </Dialog>
  );
}

type Dialogs = "complete" | "cancel" | "accept" | "reject" | null;

function Detail({ id, onClose }: { id: string | null; onClose: () => void }) {
  const can = useCan();
  const record = can("QUALITY_RECORD");
  const approve = can("QUALITY_APPROVE");
  const q = useApi<SampleDetail>(id ? `${LAB}/samples/${id}` : null);
  const [dialog, setDialog] = React.useState<Dialogs>(null);
  const d = q.data;
  const s = d?.sample;
  const post = useAction(({ path, body }: { path: string; body: object }) => api(`${LAB}/samples/${id}/${path}`, { body }), { invalidate });
  const planned = d?.planned ?? [];
  const missing = planned.filter((p) => !p.done);
  const outOfSpec = !!d?.results.some((r) => r.inSpec === false);
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={s?.sampleNo ?? "Sample"} subtitle={s ? `${STAGE[s.stage]}${s.subject ? ` · ${s.subject}` : ""}` : undefined}
      actions={s ? <Badge tone={SAMPLE_STATUS[s.status][1]}>{SAMPLE_STATUS[s.status][0]}</Badge> : undefined}>
      {!d || !s ? <Muted>{q.isError ? "This sample could not be loaded." : "Loading…"}</Muted> : (
        <div className="grid gap-6">
          <Facts items={[
            ["Sampled", dateTime(s.sampledAt)], ["Where", whereText(s)], ["Supplier", s.supplierName],
            ["Kind", s.dispatchKind ? DISPATCH_KIND[s.dispatchKind] : null], ["Seal number", s.sealNo], ["Kept until", s.retainUntil ? date(s.retainUntil) : null],
            ["Registered by", s.createdName], ["Note", s.note],
            ...(s.status === "COMPLETE" ? [["Completed with", s.completeNote ?? "No note"] as [string, string]] : []),
            ...(s.status === "CANCELLED" ? [["Cancelled because", s.cancelReason] as [string, string | null]] : []),
          ]} />
          {s.decision ? (
            <div className="rounded-xl border border-border bg-surface p-4 text-[13.5px]">
              <Badge tone={DECISION[s.decision][1]}>{DECISION[s.decision][0]}</Badge>
              <p className="mt-2 text-muted">By {s.decidedName ?? "—"}{s.decidedAt ? `, ${dateTime(s.decidedAt)}` : ""}</p>
              {s.decisionNote ? <p className="mt-1 text-fg">{s.decisionNote}</p> : null}
            </div>
          ) : null}
          <Section title="Planned tests">
            <MiniTable rows={planned} empty="No tests planned." cols={[
              { h: "Test", c: (p) => p.label },
              { h: "Range", c: (p) => rangeText(p.minValue, p.maxValue, p.unit) },
              { h: "Due", c: (p) => p.dueOn ? date(p.dueOn) : <Dash /> },
              { h: "Done", c: (p) => p.done ? <Check className="size-4 text-good" aria-label="Done" /> : <Dash /> },
            ]} />
          </Section>
          <Section title="Results">
            <MiniTable rows={d.results} empty="No results yet." cols={[
              { h: "Test", c: (r) => planned.find((p) => p.parameter === r.parameter)?.label ?? r.parameter },
              { h: "Result", right: true, c: (r) => `${trim(r.value)} ${unitOf(planned, r)}`.trim() },
              { h: "Range", c: (r) => rangeText(r.minValue, r.maxValue, unitOf(planned, r)) },
              { h: "Against specification", c: (r) => <Badge tone={specLabel(r.inSpec)[1]}>{specLabel(r.inSpec)[0]}</Badge> },
              { h: "Tested", c: (r) => (
                <span>{dateTime(r.testedAt)}{r.testedName ? <Sub>{r.testedName}</Sub> : null}
                  {r.corrections ? <Sub>Corrected {plural(r.corrections, "time")}{r.correctionNote ? `: ${r.correctionNote}` : ""}</Sub> : null}</span>) },
            ]} />
          </Section>
          {record && s.status === "TESTING" ? <ResultsForm detail={d} /> : null}
          {s.status === "TESTING" || (s.stage === "RAW_MATERIAL" && !s.decision && s.status !== "CANCELLED") ? (
            <div className="flex flex-wrap gap-2">
              {record && s.status === "TESTING" ? <Button variant="primary" onClick={() => setDialog("complete")}>Complete</Button> : null}
              {approve && s.stage === "RAW_MATERIAL" && !s.decision && s.results > 0 ? <>
                <Button variant="primary" onClick={() => setDialog("accept")}>Accept delivery</Button>
                <Button variant="danger" onClick={() => setDialog("reject")}>Reject delivery</Button>
              </> : null}
              {record && s.status === "TESTING" && !s.decision ? <Button variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("cancel")}>Cancel sample</Button> : null}
            </div>
          ) : null}
        </div>
      )}
      <ConfirmDialog open={dialog === "complete"} onClose={() => setDialog(null)} title="Complete sample" action="Complete"
        description={missing.length ? `Not yet tested: ${missing.map((p) => p.label).join(", ")}. Say why it is complete without them.` : undefined}
        note={missing.length ? "required" : "optional"} noteMin={1} onConfirm={(note) => post.mutateAsync({ path: "complete", body: { note: note || undefined } })} />
      <ConfirmDialog open={dialog === "cancel"} onClose={() => setDialog(null)} title="Cancel sample" action="Cancel sample" danger note="required" noteLabel="Reason" noteMin={1}
        onConfirm={(reason) => post.mutateAsync({ path: "cancel", body: { reason } })} />
      <ConfirmDialog open={dialog === "accept"} onClose={() => setDialog(null)} title="Accept delivery" action="Accept"
        description={outOfSpec ? "Some results are out of specification. Say why the delivery is accepted." : undefined}
        note={outOfSpec ? "required" : "optional"} noteMin={1} onConfirm={(note) => post.mutateAsync({ path: "decision", body: { decision: "ACCEPTED", note: note || undefined } })} />
      <ConfirmDialog open={dialog === "reject"} onClose={() => setDialog(null)} title="Reject delivery" action="Reject" danger note="required" noteLabel="Reason" noteMin={1}
        onConfirm={(note) => post.mutateAsync({ path: "decision", body: { decision: "REJECTED", note } })} />
    </Sheet>
  );
}

function unitOf(planned: Planned[], r: ResultView): string {
  return planned.find((p) => p.parameter === r.parameter)?.unit ?? "";
}

const MOST_RESULTS = 20;

function ResultsForm({ detail }: { detail: SampleDetail }) {
  const options = useOptions();
  const [values, setValues] = React.useState<Record<string, string>>({});
  const [extra, setExtra] = React.useState<string[]>([]);
  const [reason, setReason] = React.useState("");
  const id = detail.sample.id;
  const now = today();
  const open = detail.planned.filter((p) => !p.done);
  const plannedCodes = new Set(detail.planned.map((p) => p.parameter));
  const recorded = new Set(detail.results.map((r) => r.parameter));
  const entered = Object.entries(values).filter(([, v]) => v.trim() !== "");
  const correcting = entered.some(([p]) => recorded.has(p));
  const save = useAction(() => api<ResultsSaved>(`${LAB}/samples/${id}/results`, {
    body: { results: entered.map(([parameter, value]) => ({ parameter, value: value.trim() })), correctionNote: correcting ? reason.trim() : undefined },
  }), { success: (r) => savedText(r.toldMill), invalidate, onSuccess: () => { setValues({}); setExtra([]); setReason(""); } });
  const choices = (options.data?.parameters ?? []).filter((p) => !open.some((o) => o.parameter === p.code) && !extra.includes(p.code)
    && isDue(p.ageDays === null ? null : dueFrom(detail.sample.sampledAt, p.ageDays), now));
  const unit = (code: string) => options.data?.parameters.find((p) => p.code === code)?.unit ?? detail.planned.find((p) => p.parameter === code)?.unit ?? "";
  const name = (code: string) => options.data?.parameters.find((p) => p.code === code)?.label ?? detail.planned.find((p) => p.parameter === code)?.label ?? code;
  const set = (code: string, v: string) => setValues((m) => ({ ...m, [code]: decimalInput(v) }));
  const valueOk = (v: string) => decimalOk(v.trim(), 0, 9_999_999.999, 3);
  const error = (code: string) => (values[code] && !valueOk(values[code]) ? "From 0 to 9,999,999.999, with up to 3 decimals." : undefined);
  const ok = entered.length > 0 && entered.length <= MOST_RESULTS && entered.every(([, v]) => valueOk(v)) && (!correcting || !!reason.trim());
  return (
    <Section title="Enter results">
      <div className="grid gap-3 rounded-xl border border-border bg-surface p-4">
        {open.map((p) => {
          const due = isDue(p.dueOn, now);
          return (
            <Field key={p.parameter} label={`${p.label}${p.unit ? ` (${p.unit})` : ""}`} error={error(p.parameter)}
              hint={due ? rangeText(p.minValue, p.maxValue, p.unit) : `Can be entered from ${p.dueOn ? date(p.dueOn) : "its due date"}`}>
              <Input inputMode="decimal" value={values[p.parameter] ?? ""} disabled={!due} onChange={(e) => set(p.parameter, e.target.value)} />
            </Field>
          );
        })}
        {extra.map((code) => (
          <Field key={code} label={`${name(code)}${unit(code) ? ` (${unit(code)})` : ""}`} error={error(code)}>
            <div className="flex gap-2">
              <Input inputMode="decimal" value={values[code] ?? ""} onChange={(e) => set(code, e.target.value)} />
              <Button variant="ghost" onClick={() => { setExtra((x) => x.filter((c) => c !== code)); setValues((m) => { const n = { ...m }; delete n[code]; return n; }); }}>Remove</Button>
            </div>
          </Field>
        ))}
        {choices.length ? (
          <NativeSelect value="" onChange={(e) => e.target.value && setExtra((x) => [...x, e.target.value])} aria-label="Add another test">
            <option value="">Add another test</option>{choices.map((p) => <option key={p.code} value={p.code}>{p.label}</option>)}
          </NativeSelect>
        ) : null}
        {correcting ? (
          <Field label="Reason for the correction" hint="A result is already recorded for a test you entered.">
            <Textarea rows={2} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} />
          </Field>
        ) : null}
        {entered.length > MOST_RESULTS ? <p className="text-[13px] text-bad">Up to {MOST_RESULTS} results at a time.</p> : null}
        <div><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save results</Button></div>
      </div>
      {plannedCodes.size === 0 ? <Muted>No tests are planned for this sample. Add the tests you ran.</Muted> : null}
    </Section>
  );
}
