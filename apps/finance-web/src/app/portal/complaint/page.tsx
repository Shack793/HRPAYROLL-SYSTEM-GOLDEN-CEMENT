"use client";

import { Button, Field, NativeSelect, PageHeader, Textarea, Input, Badge } from "@pms/ui";
import { Copy, EyeOff, Search, ShieldCheck } from "lucide-react";
import * as React from "react";
import { toast } from "sonner";
import { api, useAction } from "@/lib/api";
import { type ComplaintTopic, type Followup, normaliseReference, STATUS_TEXT, TOPICS } from "@/lib/complaints";

/** A complaint sent with no name: nothing kept says who sent it. The reference is the only way to read the reply. */
export default function PortalComplaint() {
  const [topic, setTopic] = React.useState<ComplaintTopic | "">("");
  const [message, setMessage] = React.useState("");
  const [sent, setSent] = React.useState<Followup | null>(null);
  const send = useAction(() => api<Followup>("/api/v1/portal/complaints", { body: { topic, message } }), {
    onSuccess: (out) => { setSent(out); setTopic(""); setMessage(""); },
  });
  const ready = !!topic && message.trim().length >= 10 && message.trim().length <= 2000;
  return (
    <div className="portal-lounge portal-enter">
      <PageHeader title="Send a complaint" />
      <div className="grid gap-5 lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <section className="portal-panel" aria-label="Complaint">
          <div className="mb-4 flex items-start gap-3 rounded-xl bg-good-soft p-3.5 text-[13px] text-good">
            <EyeOff className="mt-0.5 size-4 shrink-0" />
            <p><b>Anonymous.</b> We don't keep your name, your account or the time you send it. Management reads it without knowing who wrote it.</p>
          </div>
          {sent ? (
            <div className="grid gap-4">
              <div className="flex items-start gap-3"><ShieldCheck className="mt-0.5 size-5 shrink-0 text-good" /><div><p className="font-semibold text-ink">Sent</p><p className="text-[13px] text-muted">Keep this reference to read management's reply. It's the only way back to you.</p></div></div>
              <div className="flex flex-wrap items-center gap-2">
                <span className="rounded-lg border border-border bg-surface-2 px-4 py-2.5 font-mono text-lg font-semibold tracking-wider text-ink">{sent.reference}</span>
                <Button variant="secondary" onClick={() => { void navigator.clipboard?.writeText(sent.reference).then(() => toast.success("Reference copied"), () => toast.error("Couldn't copy it")); }}><Copy />Copy</Button>
              </div>
              <div><Button variant="ghost" onClick={() => setSent(null)}>Send another</Button></div>
            </div>
          ) : (
            <div className="grid gap-4">
              <Field label="What is it about?">
                <NativeSelect value={topic} onChange={(e) => setTopic(e.target.value as ComplaintTopic)}>
                  <option value="" disabled>Choose…</option>
                  {Object.entries(TOPICS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
                </NativeSelect>
              </Field>
              <Field label="What happened?" hint={`${message.trim().length} / 2,000`}
                error={message.trim().length > 2000 ? "Keep it under 2,000 characters." : undefined}>
                <Textarea rows={7} value={message} onChange={(e) => setMessage(e.target.value)} maxLength={2100}
                  placeholder="Say what happened, where and when, without your name if you don't want to be recognised." />
              </Field>
              <div><Button variant="primary" disabled={!ready} loading={send.isPending} onClick={() => send.mutate(undefined)}>Send anonymously</Button></div>
            </div>
          )}
        </section>
        <ReplyCheck first={sent?.reference} />
      </div>
    </div>
  );
}

function ReplyCheck({ first }: { first?: string }) {
  const [ref, setRef] = React.useState("");
  const [found, setFound] = React.useState<Followup | null>(null);
  React.useEffect(() => { if (first) setRef(first); }, [first]);
  const look = useAction((r: string) => api<Followup>(`/api/v1/portal/complaints/${encodeURIComponent(r)}`), { onSuccess: setFound });
  const go = () => { const r = normaliseReference(ref); setRef(r); setFound(null); look.mutate(r); };
  return (
    <section className="portal-panel" aria-label="Read a reply">
      <div className="portal-section-head"><div><h2>Read a reply</h2><p>Enter the reference you were given.</p></div></div>
      <div className="flex gap-2">
        <Input aria-label="Complaint reference" value={ref} onChange={(e) => setRef(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter" && ref.trim()) go(); }} placeholder="C-XXXX-XXXX" className="font-mono uppercase" />
        <Button variant="secondary" disabled={!ref.trim()} loading={look.isPending} onClick={go}><Search />Check</Button>
      </div>
      {found ? (
        <div className="mt-4 grid gap-2 rounded-xl border border-border bg-surface-2 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <p className="text-[13px] text-muted">{TOPICS[found.topic]} · sent {new Date(found.receivedOn).toLocaleDateString("en-GH", { day: "numeric", month: "short", year: "numeric" })}</p>
            <Badge tone={found.status === "CLOSED" ? "good" : found.status === "READ" ? "accent" : "neutral"}>{STATUS_TEXT[found.status]}</Badge>
          </div>
          {found.reply ? <p className="whitespace-pre-wrap text-[13.5px] text-fg"><span className="font-semibold">Management: </span>{found.reply}</p> : <p className="text-[13px] text-muted">No reply yet.</p>}
        </div>
      ) : null}
    </section>
  );
}
