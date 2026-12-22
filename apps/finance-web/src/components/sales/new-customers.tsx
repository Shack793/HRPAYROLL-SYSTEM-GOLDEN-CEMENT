"use client";

import { Badge, Button, Card, Dialog, Field, relative, Textarea } from "@pms/ui";
import { Check, UserPlus, X } from "lucide-react";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";

type Request = {
  id: string; requestNo: string; subjectId: string; subjectRef: string; summary: string; requestedName: string; requestedAt: string;
  signatureCount: number; approvalsRequired: number; signedBy?: string | null;
};
type Paged<T> = { items: T[] };

/**
 * New customers opened in finance wait for the sales manager's review and the finance manager's approval. The sales
 * manager signs here; the finance manager signs in Finance → Approvals. Oldest first.
 */
export function NewCustomersToReview() {
  const list = useApi<Paged<Request>>("/api/v1/approvals", { status: "PENDING", actionType: "CUSTOMER_ACTIVATION", awaitingMe: true, size: 50 },
    { refetchInterval: 60_000 });
  const [rejecting, setRejecting] = React.useState<Request | null>(null);
  const [note, setNote] = React.useState("");
  const invalidate = ["/api/v1/approvals", "/api/v1/customers"];
  const approve = useAction((r: Request) => api(`/api/v1/approvals/${r.id}/approve`, { body: { note: "Reviewed by sales" } }),
    { success: (_x, r) => `${r.subjectRef} reviewed`, invalidate });
  const reject = useAction((a: { r: Request; note: string }) => api(`/api/v1/approvals/${a.r.id}/reject`, { body: { note: a.note } }),
    { success: (_x, a) => `${a.r.subjectRef} sent back to finance`, invalidate, onSuccess: () => { setRejecting(null); setNote(""); } });
  const items = [...(list.data?.items ?? [])].sort((a, b) => a.requestedAt.localeCompare(b.requestedAt));
  if (!items.length) return null;

  return (
    <Card className="mb-5 p-4">
      <div className="mb-3 flex items-center gap-2">
        <UserPlus className="size-4 text-accent" />
        <h2 className="text-[14px] font-semibold text-fg">New customers to review</h2>
        <Badge tone="accent" dot={false}>{items.length}</Badge>
      </div>
      <ul className="grid gap-2">
        {items.map((r) => (
          <li key={r.id} className="flex flex-wrap items-center gap-3 rounded-lg border border-border bg-surface-2 px-3 py-2.5">
            <div className="min-w-0 flex-1">
              <p className="text-[13.5px] font-medium text-fg">{r.summary}</p>
              <p className="text-[12px] text-muted">
                {r.requestNo} · opened by {r.requestedName} · {relative(r.requestedAt)}
                {r.signatureCount ? ` · signed by ${r.signedBy}` : " · the finance manager approves after you"}
              </p>
            </div>
            <Button size="sm" onClick={() => setRejecting(r)}><X />Send back</Button>
            <Button size="sm" variant="primary" loading={approve.isPending && approve.variables?.id === r.id} onClick={() => approve.mutate(r)}><Check />Reviewed</Button>
          </li>
        ))}
      </ul>
      <Dialog open={!!rejecting} onOpenChange={(o) => !o && setRejecting(null)} title={`Send back ${rejecting?.subjectRef ?? ""}`}
        footer={<><Button onClick={() => setRejecting(null)}>Cancel</Button>
          <Button variant="primary" disabled={note.trim().length < 3} loading={reject.isPending} onClick={() => rejecting && reject.mutate({ r: rejecting, note: note.trim() })}>Send back</Button></>}>
        <Field label="What should finance correct?"><Textarea autoFocus value={note} onChange={(e) => setNote(e.target.value)} rows={3} /></Field>
      </Dialog>
    </Card>
  );
}
