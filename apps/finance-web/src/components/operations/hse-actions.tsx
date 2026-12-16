// HSE corrective actions outside the HSE office's own lists: what each one needs, and the actions a department owns, to mark done with evidence.
"use client";

import { Badge, Button, date, Dialog } from "@pms/ui";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { ConfirmDialog } from "@/components/operations/bits";
import { Section } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { EVIDENCE_RULES } from "@/lib/files";
import { type ActionView, DEPARTMENT, ESCALATION, evidenceText, HSE, label, MOST_FILES, ownerStatus, PRIORITY } from "@/lib/hse";

const OWNED = `${HSE}/reports/department-actions`;

export function ActionMeta({ a }: { a: ActionView }) {
  const [priority, tone] = PRIORITY[a.priority];
  return (
    <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-[12px] text-muted">
      <Badge tone={tone}>{priority} priority</Badge>
      {a.status === "OPEN" && ESCALATION[a.escalation] ? <Badge tone="bad">{ESCALATION[a.escalation]}</Badge> : null}
      {a.department ? <span>{label(DEPARTMENT, a.department)}</span> : null}
      <span>{evidenceText(a.evidence)}</span>
    </div>
  );
}

export function DepartmentActions({ title, only }: { title: string; only?: string }) {
  const q = useApi<ActionView[]>(OWNED, undefined, { refetchInterval: 60_000 });
  const [done, setDone] = React.useState<ActionView | null>(null);
  const [adding, setAdding] = React.useState<ActionView | null>(null);
  const finish = useAction(({ a, note }: { a: ActionView; note: string }) => api(`${OWNED}/${a.id}/done`, { body: { note } }),
    { success: "Action marked done", invalidate: [HSE] });
  const rows = (q.data ?? []).filter((a) => !only || a.department === only);
  if (!rows.length) return null;
  return (
    <Section title={title}>
      <ul className="grid gap-3 lg:grid-cols-2">
        {rows.map((a) => {
          const [status, tone] = ownerStatus(a);
          return (
            <li key={a.id} className="grid content-start gap-1.5 rounded-xl border border-border bg-surface p-4 text-[13px] shadow-card">
              <p className="break-words font-medium text-ink">{a.title}</p>
              <p className="text-[12px] text-muted">
                <span className="font-mono">{a.actionNo}</span>{a.sourceNo ? ` from ${a.sourceNo}` : ""} · {a.ownerName} · due {date(a.dueOn)}
                {a.status === "OPEN" && a.overdue ? ", overdue" : ""}
              </p>
              <div><Badge tone={tone} className="whitespace-normal break-words rounded-lg">{status}</Badge></div>
              <ActionMeta a={a} />
              {a.status !== "OPEN" && a.doneNote ? <p className="break-words text-[12px] text-muted">Done: {a.doneNote}</p> : null}
              {a.status === "OPEN" ? (
                <div className="mt-1 flex flex-wrap gap-2">
                  <Button size="sm" variant="primary" onClick={() => setDone(a)}>Mark done</Button>
                  {a.evidence < MOST_FILES ? <Button size="sm" variant="ghost" onClick={() => setAdding(a)}>Add evidence</Button> : null}
                </div>
              ) : null}
            </li>
          );
        })}
      </ul>
      <ConfirmDialog open={!!done} onClose={() => setDone(null)} title="Mark action done" description={done ? `${done.actionNo}: ${done.title}` : undefined}
        action="Mark done" note="required" noteLabel="What was done" noteMin={1} noteMax={1000} onConfirm={(note) => finish.mutateAsync({ a: done!, note })}>
        <p className="text-[13px] text-muted">Add a photo or a document as evidence first if you have one. The HSE office then checks that it worked.</p>
      </ConfirmDialog>
      <EvidenceDialog action={adding} onClose={() => setAdding(null)} />
    </Section>
  );
}

function EvidenceDialog({ action, onClose }: { action: ActionView | null; onClose: () => void }) {
  const [picked, setPicked] = React.useState<File[]>([]);
  const close = () => { setPicked([]); onClose(); };
  const send = useAction(async ({ id, files }: { id: string; files: File[] }) => {
    for (const file of files) {
      const body = new FormData();
      body.append("file", file);
      await api(`${OWNED}/${id}/files`, { body });
    }
  }, { success: "Evidence added", invalidate: [HSE], onSuccess: close });
  const room = MOST_FILES - (action?.evidence ?? 0);
  return (
    <Dialog open={!!action} onOpenChange={(o) => !o && !send.isPending && close()} title="Add evidence"
      description={action ? `${action.actionNo}: ${action.title}` : undefined}
      footer={<>
        <Button variant="ghost" disabled={send.isPending} onClick={close}>Back</Button>
        <Button variant="primary" disabled={!picked.length} loading={send.isPending} onClick={() => send.mutate({ id: action!.id, files: picked })}>Upload</Button>
      </>}>
      <FileDrop label="Photos or PDFs of the work done" files={picked} onChange={setPicked} busy={send.isPending}
        rules={{ ...EVIDENCE_RULES, max: Math.max(1, Math.min(EVIDENCE_RULES.max, room)) }} />
    </Dialog>
  );
}
