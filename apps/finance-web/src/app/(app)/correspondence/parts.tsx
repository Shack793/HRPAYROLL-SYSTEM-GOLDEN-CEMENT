"use client";

import { Badge, Button, date, dateTime, Dialog, Field, Input, NativeSelect, Sheet, Skeleton, Textarea, toast } from "@pms/ui";
import { Download, Eye, FileText, Pencil, Plus, Printer, Send, Trash2 } from "lucide-react";
import * as React from "react";
import { FileDrop } from "@/components/file-drop";
import { ConfirmDialog } from "@/components/operations/bits";
import { Facts, Section, today } from "@/components/toolbar";
import { api, download, url, useAction, useApi } from "@/lib/api";
import {
  ACTION_REQUIRED, canApprove, canClose, canDispatch, canEdit, canMinute, canReturnOutgoing, canReturnToSecretary, canSubmitApproval, canSubmitGm,
  CORR, ENTRY_KIND, FILE_KIND, type Detail, type Direction, type EntryView, type EventView, type LetterInput, type LetterView, type Options,
  PRIORITY, type PersonView, ROUTE_KIND, ROUTE_STATUS, type RouteInput, type RouteView, STATUS, STEP,
} from "@/lib/correspondence";
import { fileSize, PROOF_RULES } from "@/lib/files";

export function LetterStatusBadge({ status }: { status: string }) {
  const [label, tone] = STATUS[status] ?? [status, "neutral" as const];
  return <Badge tone={tone}>{label}</Badge>;
}

export function PriorityBadge({ priority }: { priority: string }) {
  const [label, tone] = PRIORITY[priority] ?? [priority, "neutral" as const];
  return <Badge tone={tone}>{label}</Badge>;
}

export function RouteStatusBadge({ status }: { status: string }) {
  const [label, tone] = ROUTE_STATUS[status] ?? [status, "neutral" as const];
  return <Badge tone={tone}>{label}</Badge>;
}

export function ActionBadge({ action }: { action: string }) {
  const [label, tone] = ACTION_REQUIRED[action] ?? [action, "neutral" as const];
  return <Badge tone={tone}>{label}</Badge>;
}

export function RouteKindBadge({ kind }: { kind: string }) {
  const [label, tone] = ROUTE_KIND[kind] ?? [kind, "neutral" as const];
  return <Badge tone={tone}>{label}</Badge>;
}

export function FileKindBadge({ kind }: { kind: string }) {
  return <Badge tone="neutral">{FILE_KIND[kind] ?? kind}</Badge>;
}

type CallIn = { path: string; body?: unknown; done: string };

async function printPdf(id: string) {
  try {
    const res = await fetch(url(`${CORR}/letters/${id}/pdf`));
    if (!res.ok) throw new Error("Could not load the PDF.");
    const link = URL.createObjectURL(await res.blob());
    const frame = document.createElement("iframe");
    frame.style.position = "fixed";
    frame.style.right = "0";
    frame.style.bottom = "0";
    frame.style.width = "0";
    frame.style.height = "0";
    frame.style.border = "0";
    frame.src = link;
    frame.onload = () => {
      try {
        frame.contentWindow?.focus();
        frame.contentWindow?.print();
      } catch {
        window.open(link, "_blank", "noopener");
      }
      setTimeout(() => { frame.remove(); URL.revokeObjectURL(link); }, 60_000);
    };
    document.body.appendChild(frame);
  } catch {
    toast.error("Could not print the letter", { description: "Open the PDF and print it from the viewer instead." });
  }
}

export function LetterDetailSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const q = useApi<Detail>(id ? `${CORR}/letters/${id}` : null);
  const d = id ? q.data : undefined;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={d?.letter.subject ?? "Letter"}
      subtitle={d ? `${d.letter.referenceNo} · ${d.letter.correspondent}` : undefined} width="max-w-3xl">
      {d ? <DetailBody key={d.letter.id} d={d} onClose={onClose} /> : <Skeleton className="h-72" />}
    </Sheet>
  );
}

function DetailBody({ d, onClose }: { d: Detail; onClose: () => void }) {
  const { letter: l, routes, entries, events, files } = d;
  const options = useApi<Options>(`${CORR}/options`);
  const [dialog, setDialog] = React.useState<null | "edit" | "minute" | "returnGm" | "approve" | "returnOut" | "dispatch" | "close" | "submitApproval">(null);
  const [preview, setPreview] = React.useState(false);
  const [reply, setReply] = React.useState<RouteView | null>(null);
  const [done, setDone] = React.useState<RouteView | null>(null);
  const [comment, setComment] = React.useState("");
  const call = useAction(async (x: CallIn) => { await api(x.path, { body: x.body ?? {} }); return x; }, {
    success: (x) => x.done, invalidate: [CORR],
  });
  const addComment = useAction(async (text: string) => {
    await api(`${CORR}/letters/${l.id}/comment`, { body: { body: text } });
    return text;
  }, { success: "Comment added", invalidate: [CORR], onSuccess: () => setComment("") });
  const post = (path: string, body: unknown, done: string) => call.mutateAsync({ path: `${CORR}/letters/${l.id}/${path}`, body, done });

  const actions: React.ReactNode[] = [];
  if (d.canManage) {
    if (canEdit(l)) actions.push(<Button key="edit" size="sm" variant="ghost" onClick={() => setDialog("edit")}><Pencil className="size-3.5" />Edit</Button>);
    if (canSubmitGm(l)) actions.push(<Button key="gm" size="sm" variant="primary" loading={call.isPending}
      onClick={() => call.mutate({ path: `${CORR}/letters/${l.id}/submit-to-gm`, done: "Sent to the general manager" })}><Send className="size-3.5" />Send to GM</Button>);
    if (canSubmitApproval(l)) actions.push(<Button key="approval" size="sm" variant="primary" onClick={() => setDialog("submitApproval")}>Submit for approval</Button>);
    if (canDispatch(l)) actions.push(<Button key="dispatch" size="sm" variant="primary" onClick={() => setDialog("dispatch")}>Dispatch</Button>);
  }
  if (d.canMinute) {
    if (canMinute(l)) actions.push(<Button key="minute" size="sm" variant="primary" onClick={() => setDialog("minute")}>Minute and forward</Button>);
    if (canReturnToSecretary(l)) actions.push(<Button key="returnGm" size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("returnGm")}>Return to secretary</Button>);
    if (canApprove(l)) actions.push(<Button key="approve" size="sm" variant="primary" onClick={() => setDialog("approve")}>Approve</Button>);
    if (canReturnOutgoing(l)) actions.push(<Button key="returnOut" size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setDialog("returnOut")}>Return for changes</Button>);
  }
  if ((d.canManage || d.canMinute) && canClose(l)) actions.push(<Button key="close" size="sm" variant="ghost" onClick={() => setDialog("close")}>Close letter</Button>);

  const canComment = l.status !== "CLOSED" && (d.canManage || d.canMinute || d.myRouteIds.length > 0);

  return (
    <div className="grid gap-5">
      <div className="flex flex-wrap items-center gap-2">
        <LetterStatusBadge status={l.status} />
        <PriorityBadge priority={l.priority} />
        <Badge tone="neutral">{l.category}</Badge>
        {l.routeCount > 0 ? <Badge tone="neutral">{l.openRouteCount} of {l.routeCount} routes open</Badge> : null}
        <div className="ml-auto flex flex-wrap gap-1.5">
          <Button size="sm" variant="ghost" onClick={() => setPreview(true)}><Eye className="size-3.5" />Preview</Button>
          <Button size="sm" variant="ghost" onClick={() => download(`${CORR}/letters/${l.id}/pdf`)}><FileText className="size-3.5" />Download PDF</Button>
          <Button size="sm" variant="ghost" onClick={() => printPdf(l.id)}><Printer className="size-3.5" />Print</Button>
        </div>
      </div>

      <Dialog open={preview} onOpenChange={setPreview} className="max-w-3xl" title={l.direction === "OUT" ? "Letterhead preview" : "Letter preview"}
        description={`${l.referenceNo} · ${l.subject}`}
        footer={<>
          <Button variant="ghost" onClick={() => setPreview(false)}>Close</Button>
          <Button variant="ghost" onClick={() => download(`${CORR}/letters/${l.id}/pdf`)}><FileText className="size-3.5" />Download PDF</Button>
          <Button variant="primary" onClick={() => printPdf(l.id)}><Printer className="size-3.5" />Print</Button>
        </>}>
        <div className="max-h-[70vh] overflow-auto rounded-lg border border-border bg-surface-2 p-2">
          <img src={url(`${CORR}/letters/${l.id}/page.png`, { dpi: 150 })} alt={`Page 1 of ${l.referenceNo}`} className="mx-auto w-full max-w-2xl bg-white shadow" />
        </div>
      </Dialog>
      {actions.length ? <div className="flex flex-wrap gap-2">{actions}</div> : null}

      <Facts cols={3} items={[
        ["Direction", l.direction === "IN" ? "Incoming" : "Outgoing"],
        [l.direction === "IN" ? "From" : "To", l.correspondent],
        ...(l.direction === "OUT" ? [
          ["Organisation", l.recipientOrganisation || "—"],
          ["Address", l.recipientAddress || "—"],
          ["Attention", l.attention || "—"],
        ] as [string, React.ReactNode][] : []),
        ["Correspondent reference", l.correspondentRef || "—"],
        ["Date on letter", date(l.letterDate)],
        ["Received on", l.receivedOn ? date(l.receivedOn) : "—"],
        ["Due on", l.dueOn ? date(l.dueOn) : "—"],
        ["Signatory", l.signatory || "—"],
        ["Recorded by", l.createdName || "—"],
        ["Recorded at", dateTime(l.createdAt)],
      ]} />

      {l.body ? (
        <Section title="Letter body">
          <p className="whitespace-pre-line rounded-xl border border-border bg-surface p-4 text-[14px] leading-relaxed text-ink">{l.body}</p>
        </Section>
      ) : null}
      {l.notes ? (
        <Section title="Notes">
          <p className="whitespace-pre-line rounded-xl border border-border bg-surface p-4 text-[14px] text-muted">{l.notes}</p>
        </Section>
      ) : null}

      {l.minuteNote ? (
        <Section title="General manager's minute">
          <div className="rounded-xl border border-border bg-surface-2 p-4">
            <p className="whitespace-pre-line text-[14px] text-ink">{l.minuteNote}</p>
            <p className="mt-2 text-[12px] text-faint">{l.minutedByName} · {dateTime(l.minutedAt)}</p>
          </div>
        </Section>
      ) : null}

      {l.returnReason ? (
        <Section title="Returned for changes">
          <div className="rounded-xl border border-bad/30 bg-bad/5 p-4 text-[14px] text-ink">
            <p className="whitespace-pre-line">{l.returnReason}</p>
            <p className="mt-2 text-[12px] text-faint">{l.returnedByName} · {dateTime(l.returnedAt)}</p>
          </div>
        </Section>
      ) : null}

      {l.approvalNote ? (
        <Section title="Approval">
          <div className="rounded-xl border border-border bg-surface-2 p-4">
            <p className="whitespace-pre-line text-[14px] text-ink">{l.approvalNote}</p>
            <p className="mt-2 text-[12px] text-faint">{l.approvedByName} · {dateTime(l.approvedAt)}</p>
          </div>
        </Section>
      ) : null}

      {l.dispatchNote || l.dispatchedAt ? (
        <Section title="Dispatch">
          <div className="rounded-xl border border-border bg-surface-2 p-4">
            <p className="whitespace-pre-line text-[14px] text-ink">{l.dispatchNote || "Dispatched."}</p>
            <p className="mt-2 text-[12px] text-faint">{l.dispatchedByName} · {dateTime(l.dispatchedAt)}</p>
          </div>
        </Section>
      ) : null}

      {l.closedAt ? (
        <Section title="Closing">
          <div className="rounded-xl border border-border bg-surface-2 p-4">
            <p className="whitespace-pre-line text-[14px] text-ink">{l.closeNote}</p>
            <p className="mt-2 text-[12px] text-faint">{l.closedByName} · {dateTime(l.closedAt)}</p>
          </div>
        </Section>
      ) : null}

      {routes.length ? (
        <Section title="Routing">
          <div className="grid gap-2.5">
            {routes.map((r) => {
              const mine = d.myRouteIds.includes(r.id);
              const open = l.status !== "CLOSED";
              const copy = r.kind === "CC";
              const canRespond = mine && open && !copy && ["PENDING", "UNDER_REVIEW"].includes(r.status);
              const canComplete = mine && open && r.status !== "ACTION_COMPLETED" && (copy || r.actionRequired === "FOR_INFORMATION" || r.status === "RESPONSE_SUBMITTED");
              return (
                <div key={r.id} className="grid gap-2 rounded-xl border border-border bg-surface p-3.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="text-[14px] font-semibold text-ink">{r.staffName}</span>
                    {mine ? <Badge tone="accent">You</Badge> : null}
                    <RouteKindBadge kind={r.kind} />
                    <ActionBadge action={r.actionRequired} />
                    <RouteStatusBadge status={r.status} />
                    {r.overdue && r.status !== "ACTION_COMPLETED" ? <Badge tone="bad">Overdue</Badge> : null}
                    <span className="ml-auto text-[12px] text-faint">Assigned by {r.assignedName} · {dateTime(r.assignedAt)}</span>
                  </div>
                  {copy ? <p className="text-[12px] text-muted">Copy for information only: view the letter and instructions; the primary recipient responds.</p> : null}
                  {r.instructions ? <p className="whitespace-pre-line text-[13.5px] text-ink">{r.instructions}</p> : null}
                  <div className="flex flex-wrap items-center gap-3 text-[12.5px] text-muted">
                    {r.dueOn && !copy ? <span>Due {date(r.dueOn)}</span> : null}
                    {r.startedAt ? <span>Opened {dateTime(r.startedAt)}</span> : null}
                    {r.submittedAt ? <span>Responded {dateTime(r.submittedAt)}</span> : null}
                    {r.completedAt ? <span>{copy ? "Acknowledged" : "Completed"} {dateTime(r.completedAt)} by {r.completedName}</span> : null}
                    {canRespond ? <Button size="sm" variant="primary" className="ml-auto" onClick={() => setReply(r)}>Respond</Button> : null}
                    {canComplete ? <Button size="sm" variant={canRespond ? "ghost" : "primary"} className={canRespond ? undefined : "ml-auto"} onClick={() => setDone(r)}>{copy ? "Acknowledge" : "Mark complete"}</Button> : null}
                  </div>
                  {r.completionNote ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[13px] text-muted">{r.completionNote}</p> : null}
                </div>
              );
            })}
          </div>
        </Section>
      ) : null}

      <FilesBlock d={d} />

      {entries.length ? (
        <Section title="Trail">
          <div className="grid gap-2">
            {entries.map((e) => <EntryCard key={e.id} e={e} />)}
          </div>
        </Section>
      ) : null}

      {canComment ? (
        <Section title="Add a comment">
          <div className="grid gap-2">
            <Textarea rows={2} value={comment} maxLength={8000} placeholder="Write a comment for the trail" onChange={(e) => setComment(e.target.value)} />
            <div><Button size="sm" variant="primary" disabled={comment.trim().length < 1} loading={addComment.isPending} onClick={() => addComment.mutate(comment.trim())}>Add comment</Button></div>
          </div>
        </Section>
      ) : null}

      {events.length ? (
        <Section title="History">
          <ol className="grid gap-2">
            {events.map((e) => <EventRow key={e.id} e={e} />)}
          </ol>
        </Section>
      ) : null}

      <div className="flex justify-end border-t border-border pt-4"><Button variant="ghost" onClick={onClose}>Close</Button></div>

      {options.data ? <LetterDialog open={dialog === "edit"} onClose={() => setDialog(null)} direction={l.direction} edit={l} options={options.data} /> : null}
      <MinuteDialog open={dialog === "minute"} onClose={() => setDialog(null)} letter={l} />
      <ConfirmDialog open={dialog === "returnGm"} onClose={() => setDialog(null)} title="Return to the secretary" description="The secretary sees your reason and can send the letter to you again."
        action="Return" danger note="required" noteLabel="Reason"
        onConfirm={(text) => post("return-to-secretary", { reason: text }, "Returned to the secretary")} />
      <ConfirmDialog open={dialog === "approve"} onClose={() => setDialog(null)} title="Approve outgoing letter" description={`${l.referenceNo} to ${l.correspondent}`}
        action="Approve" note="optional" noteLabel="Note"
        onConfirm={(text) => post("approve", { note: text || null }, "Approved for dispatch")} />
      <ConfirmDialog open={dialog === "returnOut"} onClose={() => setDialog(null)} title="Return outgoing letter" description="The secretary sees your reason and can correct the letter."
        action="Return" danger note="required" noteLabel="Reason"
        onConfirm={(text) => post("return", { reason: text }, "Returned to the secretary")} />
      <ConfirmDialog open={dialog === "dispatch"} onClose={() => setDialog(null)} title="Dispatch outgoing letter" description={`${l.referenceNo} to ${l.correspondent}`}
        action="Dispatch" note="optional" noteLabel="Dispatch note"
        onConfirm={(text) => post("dispatch", { note: text || null }, "Dispatched")} />
      <ConfirmDialog open={dialog === "close"} onClose={() => setDialog(null)} title="Close letter" description={`${l.referenceNo} · ${l.subject}`}
        action="Close letter" note="required" noteLabel="Why it is being closed"
        onConfirm={(text) => post("close", { note: text }, "Letter closed")} />
      <ConfirmDialog open={dialog === "submitApproval"} onClose={() => setDialog(null)} title="Submit for approval"
        description="The general manager reviews the outgoing letter before it is dispatched." action="Submit" note="optional" noteLabel="Note to the GM"
        onConfirm={(text) => post("submit-approval", { note: text || null }, "Submitted for approval")} />
      <ReplyDialog route={reply} onClose={() => setReply(null)} />
      <ConfirmDialog open={!!done} onClose={() => setDone(null)} title={done?.kind === "CC" ? "Acknowledge copy" : "Mark action complete"}
        description={done ? `${done.staffName} · ${done.kind === "CC" ? "Copy for information" : ACTION_REQUIRED[done.actionRequired]?.[0] ?? done.actionRequired}` : undefined}
        action={done?.kind === "CC" ? "Acknowledge" : "Mark complete"} note="optional" noteLabel="Completion note"
        onConfirm={async (text) => { if (done) await call.mutateAsync({ path: `${CORR}/routes/${done.id}/complete`, body: { note: text || null }, done: done.kind === "CC" ? "Copy acknowledged" : "Action completed" }); }} />
    </div>
  );
}

function EntryCard({ e }: { e: EntryView }) {
  return (
    <div className="rounded-xl border border-border bg-surface p-3.5">
      <div className="flex flex-wrap items-center gap-2 text-[12px] text-faint">
        <Badge tone="neutral">{ENTRY_KIND[e.kind] ?? e.kind}</Badge>
        <span>{e.actorName || "System"}</span>
        <span>·</span>
        <span>{dateTime(e.at)}</span>
      </div>
      <p className="mt-1.5 whitespace-pre-line text-[14px] text-ink">{e.body}</p>
    </div>
  );
}

function EventRow({ e }: { e: EventView }) {
  return (
    <li className="flex gap-3 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
      <span className="mt-0.5 size-2 shrink-0 rounded-full bg-accent" aria-hidden />
      <div className="min-w-0">
        <p className="font-medium text-ink">{STEP[e.step] ?? e.step}</p>
        {e.note ? <p className="whitespace-pre-line text-muted">{e.note}</p> : null}
        <p className="text-[12px] text-faint">{e.actorName || "System"} · {dateTime(e.at)}</p>
      </div>
    </li>
  );
}

function FilesBlock({ d }: { d: Detail }) {
  const l = d.letter;
  const room = 20 - d.files.length;
  const kinds = d.canManage ? (d.canMinute ? ["SCAN", "ATTACHMENT", "MINUTE"] : ["SCAN", "ATTACHMENT"]) : ["MINUTE"];
  const [kind, setKind] = React.useState(kinds[0]);
  const [picked, setPicked] = React.useState<File[]>([]);
  const canUpload = l.status !== "CLOSED" && (d.canManage || d.canMinute) && room > 0;
  const up = useAction(async (list: File[]) => {
    for (const file of list) {
      const body = new FormData();
      body.append("file", file);
      body.append("kind", kind);
      await api(`${CORR}/letters/${l.id}/files`, { body });
    }
    return list.length;
  }, { success: (n) => `${n} file${n === 1 ? "" : "s"} added`, invalidate: [CORR], onSuccess: () => setPicked([]) });
  return (
    <Section title={`Files (${d.files.length})`}>
      {d.files.length ? (
        <ul className="grid gap-1.5">
          {d.files.map((f) => (
            <li key={f.id} className="flex flex-wrap items-center gap-2 rounded-lg border border-border bg-surface px-3 py-2 text-[13px]">
              <FileKindBadge kind={f.kind} />
              <span className="min-w-0 flex-1 truncate text-ink">{f.fileName}<span className="ml-2 text-faint">{fileSize(f.sizeBytes)}</span></span>
              <span className="text-[12px] text-faint">{f.uploadedName} · {dateTime(f.uploadedAt)}</span>
              <Button size="sm" variant="ghost" onClick={() => download(`${CORR}/files/${f.id}`)} aria-label={`Open ${f.fileName}`}><Download className="size-3.5" />Open</Button>
            </li>
          ))}
        </ul>
      ) : <p className="text-[13px] text-muted">No files attached yet.</p>}
      {canUpload ? (
        <div className="grid gap-2 rounded-xl border border-border bg-surface-2 p-3">
          <div className="flex flex-wrap items-end gap-2">
            <Field label="File is" className="w-52">
              <NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}>
                {kinds.map((k) => <option key={k} value={k}>{FILE_KIND[k] ?? k}</option>)}
              </NativeSelect>
            </Field>
          </div>
          <FileDrop label="Attach a file" files={picked} onChange={setPicked} rules={{ ...PROOF_RULES, max: Math.min(PROOF_RULES.max, room) }} compact busy={up.isPending} />
          {picked.length ? <div><Button size="sm" variant="primary" loading={up.isPending} onClick={() => up.mutate(picked)}>Upload</Button></div> : null}
        </div>
      ) : null}
    </Section>
  );
}

export function LetterDialog({ open, onClose, direction, edit, options, onSaved }: {
  open: boolean; onClose: () => void; direction: Direction; edit?: LetterView | null; options: Options; onSaved?: (l: LetterView) => void;
}) {
  const initial = (): LetterInput => ({
    subject: "", category: options.categories[0] ?? "", priority: "NORMAL", correspondent: "", correspondentRef: "",
    recipientOrganisation: "", recipientAddress: "", attention: "",
    letterDate: today(), receivedOn: direction === "IN" ? today() : null, dueOn: null, signatory: "", body: "", notes: "",
  });
  const [f, setF] = React.useState<LetterInput>(initial);
  React.useEffect(() => {
    if (!open) return;
    setF(edit ? {
      subject: edit.subject, category: edit.category, priority: edit.priority, correspondent: edit.correspondent,
      correspondentRef: edit.correspondentRef ?? "", recipientOrganisation: edit.recipientOrganisation ?? "",
      recipientAddress: edit.recipientAddress ?? "", attention: edit.attention ?? "",
      letterDate: edit.letterDate, receivedOn: edit.receivedOn, dueOn: edit.dueOn,
      signatory: edit.signatory ?? "", body: edit.body ?? "", notes: edit.notes ?? "",
    } : {
      subject: "", category: options.categories[0] ?? "", priority: "NORMAL", correspondent: "", correspondentRef: "",
      recipientOrganisation: "", recipientAddress: "", attention: "",
      letterDate: today(), receivedOn: direction === "IN" ? today() : null, dueOn: null, signatory: "", body: "", notes: "",
    });
  }, [open, edit, direction]);
  const save = useAction((d: LetterInput) => edit
    ? api<LetterView>(`${CORR}/letters/${edit.id}`, { method: "PUT", body: d })
    : api<LetterView>(`${CORR}/letters`, { method: "POST", query: { direction }, body: d }), {
    success: (l) => edit ? `${l.referenceNo} updated` : `${l.referenceNo} recorded`, invalidate: [CORR],
    onSuccess: (l) => { onSaved?.(l); onClose(); },
  });
  const subjectOk = f.subject.trim().length >= 3;
  const correspondentOk = f.correspondent.trim().length >= 2;
  const bodyOk = direction === "IN" || (f.body ?? "").trim().length >= 5;
  const dateOk = !!f.letterDate && f.letterDate <= today();
  const ok = subjectOk && correspondentOk && bodyOk && dateOk && !!f.category;
  const payload = (): LetterInput => ({
    subject: f.subject.trim(), category: f.category, priority: f.priority, correspondent: f.correspondent.trim(),
    correspondentRef: f.correspondentRef?.trim() || null,
    recipientOrganisation: direction === "OUT" ? f.recipientOrganisation?.trim() || null : null,
    recipientAddress: direction === "OUT" ? f.recipientAddress?.trim() || null : null,
    attention: direction === "OUT" ? f.attention?.trim() || null : null,
    letterDate: f.letterDate,
    receivedOn: direction === "IN" ? f.receivedOn || today() : null,
    dueOn: direction === "IN" ? f.dueOn || null : null,
    signatory: f.signatory?.trim() || null, body: f.body?.trim() || null, notes: f.notes?.trim() || null,
  });
  const blank = (n: string) => !n.trim();
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl"
      title={edit ? "Edit letter" : direction === "IN" ? "Record incoming letter" : "New outgoing letter"}
      description={edit ? edit.referenceNo : direction === "IN" ? "Record the letter as received; attach the scanned copy after saving." : "Draft the letter. It goes to the general manager for approval before dispatch."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ok} loading={save.isPending} onClick={() => save.mutate(payload())}>{edit ? "Save changes" : direction === "IN" ? "Record letter" : "Save draft"}</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Subject" className="sm:col-span-2" error={!blank(f.subject) && !subjectOk ? "Enter at least 3 characters." : undefined}>
          <Input value={f.subject} maxLength={300} onChange={(e) => setF({ ...f, subject: e.target.value })} />
        </Field>
        <Field label="Category">
          <NativeSelect value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>
            {options.categories.map((c) => <option key={c} value={c}>{c}</option>)}
          </NativeSelect>
        </Field>
        <Field label="Priority">
          <NativeSelect value={f.priority} onChange={(e) => setF({ ...f, priority: e.target.value })}>
            {options.priorities.map((p) => <option key={p} value={p}>{PRIORITY[p]?.[0] ?? p}</option>)}
          </NativeSelect>
        </Field>
        <Field label={direction === "IN" ? "From (correspondent)" : "To (addressee)"} error={!blank(f.correspondent) && !correspondentOk ? "Enter at least 2 characters." : undefined}>
          <Input value={f.correspondent} maxLength={200} onChange={(e) => setF({ ...f, correspondent: e.target.value })} />
        </Field>
        <Field label="Their reference (optional)">
          <Input value={f.correspondentRef ?? ""} maxLength={120} onChange={(e) => setF({ ...f, correspondentRef: e.target.value })} />
        </Field>
        {direction === "OUT" ? (
          <>
            <Field label="Recipient organisation (optional)">
              <Input value={f.recipientOrganisation ?? ""} maxLength={200} onChange={(e) => setF({ ...f, recipientOrganisation: e.target.value })} />
            </Field>
            <Field label="Attention (optional)" hint="Name or designation of the person being addressed.">
              <Input value={f.attention ?? ""} maxLength={200} onChange={(e) => setF({ ...f, attention: e.target.value })} />
            </Field>
            <Field label="Recipient address (optional)" className="sm:col-span-2">
              <Textarea rows={2} value={f.recipientAddress ?? ""} maxLength={500} onChange={(e) => setF({ ...f, recipientAddress: e.target.value })} />
            </Field>
          </>
        ) : null}
        <Field label="Date on the letter" error={!blank(f.letterDate) && !dateOk ? "Not in the future." : undefined}>
          <Input type="date" value={f.letterDate} max={today()} onChange={(e) => setF({ ...f, letterDate: e.target.value })} />
        </Field>
        {direction === "IN" ? (
          <>
            <Field label="Date received">
              <Input type="date" value={f.receivedOn ?? ""} max={today()} onChange={(e) => setF({ ...f, receivedOn: e.target.value })} />
            </Field>
            <Field label="Due date (optional)" hint="When a response is expected from staff.">
              <Input type="date" value={f.dueOn ?? ""} onChange={(e) => setF({ ...f, dueOn: e.target.value || null })} />
            </Field>
            <Field label="Signatory (optional)" className="sm:col-span-2">
              <Input value={f.signatory ?? ""} maxLength={160} onChange={(e) => setF({ ...f, signatory: e.target.value })} />
            </Field>
          </>
        ) : null}
        <Field label={direction === "OUT" ? "Letter body" : "Summary or body (optional)"} className="sm:col-span-2"
          error={direction === "OUT" && !blank(f.body ?? "") && !bodyOk ? "Enter at least 5 characters." : undefined}>
          <Textarea rows={5} value={f.body ?? ""} maxLength={20000} onChange={(e) => setF({ ...f, body: e.target.value })}
            placeholder={direction === "OUT" ? "The text that appears on the letterhead PDF." : "Short summary of what the letter says."} />
        </Field>
        {direction === "OUT" ? (
          <Field label="Signatory (optional)" className="sm:col-span-2">
            <Input value={f.signatory ?? ""} maxLength={160} onChange={(e) => setF({ ...f, signatory: e.target.value })} />
          </Field>
        ) : null}
        <Field label="Notes (optional)" className="sm:col-span-2">
          <Textarea rows={2} value={f.notes ?? ""} maxLength={4000} onChange={(e) => setF({ ...f, notes: e.target.value })} />
        </Field>
      </div>
    </Dialog>
  );
}

type RouteRow = { staffId: string; kind: string; actionRequired: string; dueOn: string; instructions: string };

export function MinuteDialog({ open, onClose, letter }: { open: boolean; onClose: () => void; letter: LetterView }) {
  const confidential = letter.priority === "CONFIDENTIAL";
  const recipients = useApi<PersonView[]>(open ? `${CORR}/recipients` : null);
  const [note, setNote] = React.useState("");
  const [rows, setRows] = React.useState<RouteRow[]>([]);
  React.useEffect(() => { if (open) { setNote(""); setRows([]); } }, [open]);
  const send = useAction((body: { note: string; routes: RouteInput[] }) => api(`${CORR}/letters/${letter.id}/minute`, { body }), {
    success: "Minute recorded", invalidate: [CORR], onSuccess: onClose,
  });
  const people = recipients.data ?? [];
  const set = (i: number, patch: Partial<RouteRow>) => setRows((r) => r.map((x, j) => {
    if (j !== i) return x;
    const next = { ...x, ...patch };
    if (next.kind === "CC") {
      next.actionRequired = "FOR_INFORMATION";
      next.dueOn = "";
    }
    return next;
  }));
  const add = () => setRows((r) => [...r, { staffId: "", kind: "PRIMARY", actionRequired: "FOR_ACTION", dueOn: "", instructions: "" }]);
  const routes = (): RouteInput[] => rows.map((r) => ({
    staffId: r.staffId, kind: confidential ? "PRIMARY" : r.kind,
    actionRequired: r.kind === "CC" ? "FOR_INFORMATION" : r.actionRequired,
    dueOn: r.kind === "CC" ? null : r.dueOn || null, instructions: r.instructions.trim() || null,
  }));
  const ok = note.trim().length >= 3 && rows.length <= 40 && rows.every((r) => !!r.staffId);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-2xl" title="Minute and forward"
      description={`${letter.referenceNo} · ${letter.subject}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ok} loading={send.isPending} onClick={() => send.mutate({ note: note.trim(), routes: routes() })}>
          {rows.length ? "Record minute and forward" : "Record minute"}
        </Button></>}>
      <div className="grid gap-4">
        <Field label="General manager's minute" error={note.length > 0 && note.trim().length < 3 ? "Enter at least 3 characters." : undefined}>
          <Textarea rows={4} value={note} maxLength={8000} onChange={(e) => setNote(e.target.value)} placeholder="Instructions or direction for the secretary or staff." />
        </Field>
        <div className="grid gap-2">
          <div className="flex items-center justify-between gap-2">
            <p className="text-[13px] font-semibold text-ink">Route to staff (optional)</p>
            <Button size="sm" variant="ghost" disabled={rows.length >= 40 || people.length === 0} onClick={add}><Plus className="size-3.5" />Add recipient</Button>
          </div>
          {confidential ? <p className="text-[12.5px] text-muted">This is a confidential letter: it is never copied (CC) to anyone.</p> : null}
          {!rows.length ? <p className="text-[13px] text-muted">No staff chosen: the letter is minuted only, without a route to staff.</p> : null}
          {rows.map((r, i) => (
            <div key={i} className="grid gap-2 rounded-xl border border-border bg-surface-2 p-3">
              <div className="grid gap-3 sm:grid-cols-2">
                <Field label="Member of staff">
                  <NativeSelect value={r.staffId} onChange={(e) => set(i, { staffId: e.target.value })}>
                    <option value="">Choose…</option>
                    {people.map((p) => <option key={p.id} value={p.id}>{p.name}{p.email ? ` — ${p.email}` : ""}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Sent as">
                  <NativeSelect value={confidential ? "PRIMARY" : r.kind} disabled={confidential} onChange={(e) => set(i, { kind: e.target.value })}>
                    <option value="PRIMARY">Primary recipient</option>
                    {confidential ? null : <option value="CC">Copy (CC)</option>}
                  </NativeSelect>
                </Field>
                <Field label="What is required">
                  <NativeSelect value={r.kind === "CC" ? "FOR_INFORMATION" : r.actionRequired} disabled={r.kind === "CC"}
                    onChange={(e) => set(i, { actionRequired: e.target.value })}>
                    {Object.keys(ACTION_REQUIRED).map((k) => <option key={k} value={k}>{ACTION_REQUIRED[k][0]}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Due date (optional)" hint={r.kind === "CC" ? "Copies for information carry no due date." : undefined}>
                  <Input type="date" value={r.dueOn} min={today()} disabled={r.kind === "CC"} onChange={(e) => set(i, { dueOn: e.target.value })} />
                </Field>
              </div>
              <Field label="Instructions (optional)">
                <Input value={r.instructions} maxLength={2000} onChange={(e) => set(i, { instructions: e.target.value })} />
              </Field>
              <div><Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => setRows((x) => x.filter((_, j) => j !== i))}><Trash2 className="size-3.5" />Remove</Button></div>
            </div>
          ))}
        </div>
      </div>
    </Dialog>
  );
}

export function ReplyDialog({ route, onClose }: { route: RouteView | null; onClose: () => void }) {
  const [text, setText] = React.useState("");
  const [files, setFiles] = React.useState<File[]>([]);
  const routeId = route?.id;
  React.useEffect(() => { setText(""); setFiles([]); }, [routeId]);
  const send = useAction(async (input: { route: RouteView; text: string; files: File[] }) => {
    for (const file of input.files) {
      const body = new FormData();
      body.append("file", file);
      body.append("kind", "RESPONSE");
      body.append("routeId", input.route.id);
      await api(`${CORR}/letters/${input.route.letterId}/files`, { body });
    }
    await api(`${CORR}/routes/${input.route.id}/respond`, { body: { note: input.text.trim() } });
    return input;
  }, { success: "Response submitted", invalidate: [CORR], onSuccess: onClose });
  const ok = text.trim().length >= 3;
  return (
    <Dialog open={!!route} onOpenChange={(o) => !o && onClose()} className="max-w-2xl" title="Respond to the letter"
      description={route ? `${route.staffName} · ${ACTION_REQUIRED[route.actionRequired]?.[0] ?? route.actionRequired}` : undefined}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" disabled={!ok || send.isPending} loading={send.isPending} onClick={() => route && send.mutate({ route, text, files })}>Submit response</Button></>}>
      <div className="grid gap-4">
        <Field label="Your response">
          <Textarea rows={5} value={text} maxLength={8000} onChange={(e) => setText(e.target.value)} placeholder="What you did or found, and any outcome." />
        </Field>
        <div className="grid gap-2">
          <p className="text-[13px] font-medium text-ink">Reply files (optional)</p>
          <FileDrop label="Add a reply file" files={files} onChange={setFiles} rules={PROOF_RULES} compact busy={send.isPending} />
        </div>
      </div>
    </Dialog>
  );
}
