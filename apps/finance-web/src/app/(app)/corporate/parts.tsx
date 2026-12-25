// Pieces the corporate affairs screens share: options, the request dialog and the evidence upload.
"use client";

import { Badge, Button, Dialog, Field, Input, NativeSelect, Textarea } from "@pms/ui";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  CAC, EVIDENCE_KIND, type EvidenceKind, type LicenceView, type Options, type PillarKey, type RequestInput, type RequestView, statusLabel, type TriggerKind,
} from "@/lib/corporate";
import { EVIDENCE_RULES } from "@/lib/files";
import { useMe } from "@/lib/me";
import { addYears, tooShort } from "@/lib/operations";

export const invalidate = [CAC];

const ONE_FILE = { ...EVIDENCE_RULES, max: 1 };

export function useOptions(enabled = true) {
  return useApi<Options>(enabled ? `${CAC}/options` : null);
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

export function StatusBadge({ request }: { request: Pick<RequestView, "status" | "overdue"> }) {
  const [text, tone] = statusLabel(request);
  return <Badge tone={tone}>{text}</Badge>;
}

export type Preset = Partial<RequestInput>;

export function RequestDialog({ open, onClose, edit, preset, onSaved }: {
  open: boolean; onClose: () => void; edit?: RequestView | null; preset?: Preset | null; onSaved?: (r: RequestView) => void;
}) {
  const me = useMe();
  const options = useOptions(open);
  const licences = useApi<LicenceView[]>(open ? `${CAC}/licences` : null, { view: "ACTIVE" });
  const [pillar, setPillar] = React.useState<PillarKey>("");
  const [trigger, setTrigger] = React.useState<TriggerKind | undefined>(undefined);
  const [title, setTitle] = React.useState("");
  const [details, setDetails] = React.useState("");
  const [ownerId, setOwnerId] = React.useState("");
  const [approverId, setApproverId] = React.useState("");
  const [dueOn, setDueOn] = React.useState("");
  const [licenceId, setLicenceId] = React.useState("");
  const [done, setDone] = React.useState(false);
  const [doneOn, setDoneOn] = React.useState("");
  const [files, setFiles] = React.useState<File[]>([]);
  const [kind, setKind] = React.useState<EvidenceKind>("PHOTO");
  const pillars = options.data?.pillars ?? [];
  const pillarApprover = (p: PillarKey) => pillars.find((x) => x.pillar === p)?.approverId ?? "";
  React.useEffect(() => {
    if (!open) return;
    const src = edit ?? null;
    setPillar(src?.pillar ?? preset?.pillar ?? "");
    setTrigger(src?.trigger ?? preset?.trigger);
    setTitle(src?.title ?? preset?.title ?? "");
    setDetails(src?.details ?? preset?.details ?? "");
    setOwnerId(src?.ownerId ?? me.id ?? "");
    setApproverId(src?.approverId ?? "");
    setDueOn(src?.dueOn ?? preset?.dueOn ?? today(14));
    setLicenceId(src?.licenceId ?? preset?.licenceId ?? "");
    setDone(false);
    setDoneOn(today());
    setFiles([]);
    setKind("PHOTO");
  }, [open, edit, preset, me.id]);
  React.useEffect(() => {
    if (open && pillars.length) setPillar((current) => current || pillars[0].pillar);
  }, [open, pillars]);
  const owners = React.useMemo(() => {
    const list = options.data?.owners ?? [];
    return me.id && !list.some((o) => o.id === me.id) ? [{ id: me.id, name: me.name ?? "Me" }, ...list] : list;
  }, [options.data, me.id, me.name]);
  const approvers = (options.data?.approvers ?? []).filter((a) => a.id !== me.id && a.id !== ownerId && a.id !== edit?.createdBy);
  React.useEffect(() => {
    if (!open || edit || !options.data) return;
    const def = pillars.find((x) => x.pillar === pillar)?.approverId ?? "";
    setApproverId(def && def !== me.id && def !== ownerId ? def : "");
  }, [open, edit, options.data, pillar, ownerId]);
  const fallback = pillarApprover(pillar);
  const usable = approvers.find((a) => a.id === fallback);
  const chosen = approvers.some((a) => a.id === approverId) ? approverId : "";
  const first = today();
  const last = addYears(first, 2);
  const dueOk = dueOn >= first && dueOn <= last;
  const doneOk = doneOn >= addYears(first, -1) && doneOn <= first;
  const save = useAction(async () => {
    const body: RequestInput = {
      pillar, trigger, title: title.trim(), details: details.trim(), ownerId: ownerId || undefined, licenceId: licenceId || undefined,
      ...(done ? { doneOn } : { approverId: chosen || undefined, dueOn }),
    };
    const saved = edit ? await api<RequestView>(`${CAC}/requests/${edit.id}`, { method: "PATCH", body }) : await api<RequestView>(`${CAC}/requests`, { body });
    for (const f of edit ? [] : files) {
      const form = new FormData();
      form.append("file", f, f.name);
      form.append("kind", kind);
      await api(`${CAC}/requests/${saved.id}/evidence`, { body: form });
    }
    return saved;
  }, {
    success: edit ? "Request changed" : done ? "Logged as done" : files.length ? `Request logged with ${files.length === 1 ? "its evidence" : `${files.length} files`}` : "Request logged",
    invalidate, onSuccess: (r) => { onClose(); onSaved?.(r); },
  });
  const ok = title.trim().length >= 3 && details.trim().length >= 5 && pillars.some((p) => p.pillar === pillar)
    && (done ? doneOk && files.length > 0 : dueOk && (!!chosen || !!usable));
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={edit ? "Change request" : "New request"}
      description={done ? "Something already done counts toward the pillar once its evidence is filed." : "Say what is needed, who does it and by when. The approver signs it before work starts."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{edit ? "Save" : done ? "Log it" : "Log request"}</Button></>}>
      <div className="grid gap-4">
        <Field label="Pillar">
          <NativeSelect value={pillar} onChange={(e) => setPillar(e.target.value)}>
            {pillars.some((p) => p.pillar === pillar) ? null : <option value="">Choose a pillar</option>}
            {pillars.map((p) => <option key={p.pillar} value={p.pillar}>{p.label}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Title" error={tooShort(title, 3)}><Input value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} /></Field>
        <Field label="Details" error={tooShort(details, 5)}><Textarea rows={4} value={details} onChange={(e) => setDetails(e.target.value)} maxLength={4000} /></Field>
        {!edit ? (
          <label className="flex items-center gap-2 text-[13.5px] text-fg">
            <input type="checkbox" checked={done} onChange={(e) => setDone(e.target.checked)} />Already done (for example a training held or a CSR activity performed)
          </label>
        ) : null}
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label={done ? "Done by" : "Owner"}>
            <NativeSelect value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
              {owners.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
            </NativeSelect>
          </Field>
          {done ? (
            <Field label="Date done" error={doneOn && !doneOk ? "In the last 12 months." : undefined}>
              <Input type="date" value={doneOn} min={addYears(first, -1)} max={first} onChange={(e) => setDoneOn(e.target.value)} />
            </Field>
          ) : (
            <>
              <Field label="Approver" hint={chosen || usable ? undefined
                : fallback ? "Someone other than you and the owner signs it. Choose an approver." : "This pillar has no default approver. Choose one."}>
                <NativeSelect value={chosen} onChange={(e) => setApproverId(e.target.value)}>
                  <option value="">{usable ? `Default approver (${usable.name})` : "Choose an approver"}</option>
                  {approvers.map((a) => <option key={a.id} value={a.id}>{a.name}</option>)}
                </NativeSelect>
              </Field>
              <Field label="Due by" error={dueOn && !dueOk ? "From today to two years ahead." : undefined}>
                <Input type="date" value={dueOn} min={first} max={last} onChange={(e) => setDueOn(e.target.value)} />
              </Field>
            </>
          )}
          <Field label="Licence (optional)">
            <NativeSelect value={licenceId} onChange={(e) => setLicenceId(e.target.value)}>
              <option value="">None</option>
              {(licences.data ?? []).map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
            </NativeSelect>
          </Field>
        </div>
        {!edit ? (
          <div className="grid gap-3">
            <FileDrop label={done ? "Evidence: photos or PDFs" : "Evidence (optional): photos or PDFs"} files={files} onChange={setFiles} rules={EVIDENCE_RULES} compact busy={save.isPending} />
            {files.length ? (
              <Field label="Kind of evidence">
                <NativeSelect value={kind} onChange={(e) => setKind(e.target.value as EvidenceKind)}>
                  {(Object.keys(EVIDENCE_KIND) as EvidenceKind[]).map((k) => <option key={k} value={k}>{EVIDENCE_KIND[k]}</option>)}
                </NativeSelect>
              </Field>
            ) : null}
            {done && !files.length ? <p className="text-[12.5px] text-muted">Add the evidence: it is what makes the item count.</p> : null}
          </div>
        ) : null}
      </div>
    </Dialog>
  );
}

export function EvidenceUpload({ requestId, kinds, onDone, completes }: { requestId: string; kinds?: EvidenceKind[]; onDone?: () => void; completes?: boolean }) {
  const [kind, setKind] = React.useState<EvidenceKind>("MINUTES");
  const [files, setFiles] = React.useState<File[]>([]);
  const send = useAction(async () => {
    for (const f of files) {
      const body = new FormData();
      body.append("file", f, f.name);
      body.append("kind", kind);
      await api(`${CAC}/requests/${requestId}/evidence`, { body });
    }
  }, { success: completes ? "Evidence filed and request completed" : "Evidence filed", invalidate, onSuccess: () => { setFiles([]); onDone?.(); } });
  return (
    <div className="grid gap-3">
      <Field label="Kind of evidence">
        <NativeSelect value={kind} onChange={(e) => setKind(e.target.value as EvidenceKind)}>
          {(kinds ?? (Object.keys(EVIDENCE_KIND) as EvidenceKind[])).map((k) => <option key={k} value={k}>{EVIDENCE_KIND[k]}</option>)}
        </NativeSelect>
      </Field>
      <FileDrop label="Photo or PDF" files={files} onChange={setFiles} rules={ONE_FILE} compact busy={send.isPending} />
      <div><Button variant="primary" size="sm" disabled={!files.length} loading={send.isPending} onClick={() => send.mutate(undefined)}>File evidence</Button></div>
    </div>
  );
}
