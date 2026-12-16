// Pieces the lab screens share: options, small text helpers and the silo release dialog.
"use client";

import { Button, Dialog, dateTime, Field, NativeSelect, Textarea } from "@pms/ui";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { LAB, type LabOptions, type SampleView, type Silo, type SiloDecision, STAGE } from "@/lib/lab";

export const invalidate = [LAB];

export function useOptions(enabled = true) {
  return useApi<LabOptions>(enabled ? `${LAB}/options` : null);
}

export function Muted({ children }: { children: React.ReactNode }) {
  return <p className="text-[13px] text-muted">{children}</p>;
}

export function Sub({ children }: { children: React.ReactNode }) {
  return <span className="block text-[11.5px] text-faint">{children}</span>;
}

export function Dash() {
  return <span className="text-faint">—</span>;
}

export function SiloDialog({ open, onClose, start }: { open: boolean; onClose: () => void; start?: Silo | null }) {
  const options = useOptions(open);
  const silos = useApi<Silo[]>(open ? `${LAB}/silos` : null);
  const recent = useApi<SampleView[]>(open ? `${LAB}/samples` : null, { days: 14 });
  const [silo, setSilo] = React.useState("");
  const [grade, setGrade] = React.useState("");
  const [decision, setDecision] = React.useState<SiloDecision>("RELEASED");
  const [sampleId, setSampleId] = React.useState("");
  const [note, setNote] = React.useState("");
  React.useEffect(() => {
    if (!open) return;
    setSilo(start?.silo ?? "");
    setGrade(start?.subject ?? "");
    setDecision("RELEASED");
    setSampleId("");
    setNote("");
  }, [open, start]);
  const samples = (recent.data ?? []).filter((s) => ["SILO", "DISPATCH", "MILL"].includes(s.stage) && s.status !== "CANCELLED" && s.subject === grade && s.results > 0 && s.outOfSpec === 0);
  const save = useAction(() => api(`${LAB}/silos`, {
    body: { silo: silo.trim(), subject: grade, decision, sampleId: decision === "RELEASED" ? sampleId : undefined, note: note.trim() || undefined },
  }), { success: "Silo decision saved", invalidate, onSuccess: onClose });
  const ok = !!silo.trim() && !!grade && (decision === "RELEASED" ? !!sampleId : !!note.trim());
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Release or hold a silo"
      description="Release needs a sample of that grade with results and none out of specification."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label="Silo">
          <input list="lab-silos" value={silo} onChange={(e) => setSilo(e.target.value)} maxLength={60} placeholder="Silo 1"
            className="h-9 w-full rounded-lg border border-border bg-surface px-3 text-[14px] text-fg" />
        </Field>
        <datalist id="lab-silos">{(silos.data ?? []).map((s) => <option key={s.id} value={s.silo} />)}</datalist>
        <Field label="Grade">
          <NativeSelect value={grade} onChange={(e) => { setGrade(e.target.value); setSampleId(""); }}>
            <option value="">Choose a grade</option>{(options.data?.grades ?? []).map((g) => <option key={g} value={g}>{g}</option>)}
          </NativeSelect>
        </Field>
        <fieldset className="grid gap-1.5">
          <legend className="text-[13px] font-medium text-fg">Decision</legend>
          <div className="flex gap-5 text-[14px]">
            {([["RELEASED", "Release for dispatch"], ["HELD", "Put on hold"]] as const).map(([v, l]) => (
              <label key={v} className="flex items-center gap-2"><input type="radio" name="silo-decision" checked={decision === v} onChange={() => setDecision(v)} />{l}</label>
            ))}
          </div>
        </fieldset>
        {decision === "RELEASED" ? (
          <Field label="Sample the release is based on" hint={grade && !samples.length ? "No sample of this grade from the last 14 days has results and none out of specification." : undefined}>
            <NativeSelect value={sampleId} onChange={(e) => setSampleId(e.target.value)} disabled={!grade}>
              <option value="">Choose a sample</option>
              {samples.map((s) => <option key={s.id} value={s.id}>{s.sampleNo} · {STAGE[s.stage]}{s.point ? ` · ${s.point}` : ""} · {dateTime(s.sampledAt)}</option>)}
            </NativeSelect>
          </Field>
        ) : null}
        <Field label={decision === "HELD" ? "Why it is on hold" : "Note (optional)"}>
          <Textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} />
        </Field>
      </div>
    </Dialog>
  );
}
