// Pieces the corporate affairs screens share: options, the request dialog and the evidence upload.
"use client";

import { Badge, Button, Dialog, Field, Input, NativeSelect, Textarea } from "@pms/ui";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { today } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import {
  CAC, EVIDENCE_KIND, type EvidenceKind, type LicenceView, type Options, PILLAR, type PillarKey, type RequestInput, type RequestView, statusLabel, TRIGGER,
  type TriggerKind,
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
  const licences = useApi<LicenceView[]>(open ? `${CAC}/licences` : null, { all: false });
  const [pillar, setPillar] = React.useState<PillarKey>("GOVERNMENT");
  const [trigger, setTrigger] = React.useState<TriggerKind>("REQUEST");
  const [title, setTitle] = React.useState("");
  const [details, setDetails] = React.useState("");
  const [ownerId, setOwnerId] = React.useState("");
  const [approverId, setApproverId] = React.useState("");
  const [dueOn, setDueOn] = React.useState("");
  const [licenceId, setLicenceId] = React.useState("");
  const pillars = options.data?.pillars ?? [];
  const pillarApprover = (p: PillarKey) => pillars.find((x) => x.pillar === p)?.approverId ?? "";
  React.useEffect(() => {
    if (!open) return;
    const src = edit ?? null;
    const p = src?.pillar ?? preset?.pillar ?? "GOVERNMENT";
    setPillar(p);
    setTrigger(src?.trigger ?? preset?.trigger ?? "REQUEST");
    setTitle(src?.title ?? preset?.title ?? "");
    setDetails(src?.details ?? preset?.details ?? "");
    setOwnerId(src?.ownerId ?? me.id ?? "");
    setApproverId(src?.approverId ?? "");
    setDueOn(src?.dueOn ?? preset?.dueOn ?? today(14));
    setLicenceId(src?.licenceId ?? preset?.licenceId ?? "");
  }, [open, edit, preset, me.id]);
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
  const save = useAction(() => {
    const body: RequestInput = {
      pillar, trigger, title: title.trim(), details: details.trim(), ownerId: ownerId || undefined, approverId: chosen || undefined, dueOn,
      licenceId: licenceId || undefined,
    };
    return edit ? api<RequestView>(`${CAC}/requests/${edit.id}`, { method: "PATCH", body }) : api<RequestView>(`${CAC}/requests`, { body });
  }, { success: edit ? "Request changed" : "Request logged", invalidate, onSuccess: (r) => { onClose(); onSaved?.(r); } });
  const ok = title.trim().length >= 3 && details.trim().length >= 5 && dueOk && (!!chosen || !!usable) && !!pillar;
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title={edit ? "Change request" : "New request"}
      description="Say what is needed, who does it and by when. The approver signs it before work starts."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(undefined)}>{edit ? "Save" : "Log request"}</Button></>}>
      <div className="grid gap-4">
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Pillar">
            <NativeSelect value={pillar} onChange={(e) => setPillar(e.target.value as PillarKey)}>
              {(Object.keys(PILLAR) as PillarKey[]).map((k) => <option key={k} value={k}>{pillars.find((p) => p.pillar === k)?.label ?? PILLAR[k]}</option>)}
            </NativeSelect>
          </Field>
          <Field label="Trigger">
            <NativeSelect value={trigger} onChange={(e) => setTrigger(e.target.value as TriggerKind)}>
              {(options.data?.triggers ?? (Object.keys(TRIGGER) as TriggerKind[])).map((t) => <option key={t} value={t}>{TRIGGER[t]}</option>)}
            </NativeSelect>
          </Field>
        </div>
        <Field label="Title" error={tooShort(title, 3)}><Input value={title} onChange={(e) => setTitle(e.target.value)} maxLength={200} /></Field>
        <Field label="Details" error={tooShort(details, 5)}><Textarea rows={4} value={details} onChange={(e) => setDetails(e.target.value)} maxLength={4000} /></Field>
        <div className="grid gap-4 sm:grid-cols-2">
          <Field label="Owner">
            <NativeSelect value={ownerId} onChange={(e) => setOwnerId(e.target.value)}>
              {owners.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
            </NativeSelect>
          </Field>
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
          <Field label="Licence (optional)">
            <NativeSelect value={licenceId} onChange={(e) => setLicenceId(e.target.value)}>
              <option value="">None</option>
              {(licences.data ?? []).map((l) => <option key={l.id} value={l.id}>{l.name}</option>)}
            </NativeSelect>
          </Field>
        </div>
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
