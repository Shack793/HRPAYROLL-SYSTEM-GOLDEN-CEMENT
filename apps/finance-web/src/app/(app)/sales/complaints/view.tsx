"use client";

import { Badge, Button, Card, Dialog, EmptyState, Field, PageHeader, Segmented, Skeleton, Textarea } from "@pms/ui";
import { EyeOff, MessageSquareWarning } from "lucide-react";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { type ComplaintView, STATUS_TEXT, TOPICS } from "@/lib/complaints";

const day = (d: string) => new Date(d).toLocaleDateString("en-GH", { weekday: "short", day: "numeric", month: "short", year: "numeric" });

/** Anonymous complaints from distributors and retailers. Nobody here can see who sent one. */
export default function Complaints() {
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("OPEN"));
  const list = useApi<ComplaintView[]>("/api/v1/sales/complaints", { status: status === "OPEN" ? undefined : status }, { refetchInterval: 60_000 });
  const rows = (list.data ?? []).filter((c) => status !== "OPEN" || c.status !== "CLOSED");
  const [replying, setReplying] = React.useState<ComplaintView | null>(null);
  const read = useAction((c: ComplaintView) => api(`/api/v1/sales/complaints/${c.id}`, { body: { status: "READ" } }), { invalidate: ["/api/v1/sales/complaints"] });
  return (
    <>
      <PageHeader eyebrow="Sales" title="Complaints" />
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Segmented value={status} onChange={setStatus} options={[{ value: "OPEN", label: "Open" }, { value: "NEW", label: "New" }, { value: "CLOSED", label: "Closed" }, { value: "ALL", label: "All" }]} />
        <span className="inline-flex items-center gap-1.5 text-[12.5px] text-muted"><EyeOff className="size-3.5" />Sent anonymously: the sender isn't recorded.</span>
      </div>
      {!list.data ? <Skeleton className="h-48" /> : !rows.length ? (
        <Card><EmptyState icon={<MessageSquareWarning />} title={status === "OPEN" ? "No open complaints" : "Nothing here"} /></Card>
      ) : (
        <div className="grid gap-3 lg:grid-cols-2">
          {rows.map((c) => (
            <article key={c.id} className="grid content-start gap-3 rounded-xl border border-border bg-surface p-5 shadow-card">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div><p className="font-semibold text-ink">{TOPICS[c.topic]}</p><p className="text-[12px] text-faint"><span className="font-mono">{c.reference}</span> · {day(c.receivedOn)}</p></div>
                <Badge tone={c.status === "NEW" ? "warn" : c.status === "READ" ? "accent" : "good"}>{STATUS_TEXT[c.status]}</Badge>
              </div>
              <p className="whitespace-pre-wrap text-[13.5px] text-fg">{c.message}</p>
              {c.reply ? <p className="whitespace-pre-wrap rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-fg"><span className="font-medium">Reply{c.handledName ? ` (${c.handledName})` : ""}: </span>{c.reply}</p> : null}
              {c.status !== "CLOSED" ? (
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" variant="primary" onClick={() => setReplying(c)}>Reply and close</Button>
                  {c.status === "NEW" ? <Button size="sm" variant="ghost" loading={read.isPending && read.variables?.id === c.id} onClick={() => read.mutate(c)}>Mark as read</Button> : null}
                </div>
              ) : null}
            </article>
          ))}
        </div>
      )}
      <ReplyDialog value={replying} onClose={() => setReplying(null)} />
    </>
  );
}

function ReplyDialog({ value, onClose }: { value: ComplaintView | null; onClose: () => void }) {
  const [text, setText] = React.useState("");
  React.useEffect(() => { if (value) setText(value.reply ?? ""); }, [value]);
  const save = useAction(() => api(`/api/v1/sales/complaints/${value!.id}`, { body: { status: "CLOSED", reply: text.trim() || null } }),
    { success: "Closed", invalidate: ["/api/v1/sales/complaints"], onSuccess: onClose });
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={`Close ${value?.reference ?? ""}`}
      description="The sender reads your reply with their reference."
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" loading={save.isPending} onClick={() => save.mutate(undefined)}>Close</Button></>}>
      <Field label="Reply (optional)"><Textarea rows={4} autoFocus maxLength={2000} value={text} onChange={(e) => setText(e.target.value)} placeholder="What was done about it" /></Field>
    </Dialog>
  );
}
