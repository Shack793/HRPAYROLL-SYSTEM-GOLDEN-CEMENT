"use client";

import { Badge, Button, Card, Dialog, EmptyState, Field, PageHeader, relative, Segmented, Skeleton, StatusBadge, Textarea, toNumber } from "@pms/ui";
import { MessageSquareWarning } from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import type { ClaimView } from "@/lib/sales";
import { financePath } from "@/lib/paths";

type Photo = { id: string; filename: string; content_type: string };

/** Short and broken bags reported by distributors. Accepting one asks finance for the credit note. */
export default function Claims() {
  const can = useCan();
  const [status, setStatus] = useQueryState("status", parseAsString.withDefault("OPEN"));
  const claims = useApi<ClaimView[]>("/api/v1/sales/claims", { status });
  const [deciding, setDeciding] = React.useState<{ claim: ClaimView; status: "ACCEPTED" | "REJECTED" } | null>(null);
  return (
    <>
      <PageHeader eyebrow="Sales" title="Claims" description="Problems distributors report with deliveries. Accepted claims go to finance for a credit note." />
      <Segmented className="mb-4" value={status} onChange={setStatus} options={[{ value: "OPEN", label: "Open" }, { value: "ACCEPTED", label: "Accepted" }, { value: "REJECTED", label: "Not accepted" }, { value: "ALL", label: "All" }]} />
      {!claims.data ? <Skeleton className="h-48" /> : !claims.data.length ? (
        <Card><EmptyState icon={<MessageSquareWarning />} title={status === "OPEN" ? "No open claims" : "Nothing here"} description="Distributors report short or broken bags from their order page." /></Card>
      ) : (
        <div className="grid gap-3 lg:grid-cols-2">
          {claims.data.map((c) => <ClaimCard key={c.id} c={c} canDecide={can("SALES_APPROVE")} onDecide={(s) => setDeciding({ claim: c, status: s })} />)}
        </div>
      )}
      <DecideDialog value={deciding} onClose={() => setDeciding(null)} />
    </>
  );
}

function ClaimCard({ c, canDecide, onDecide }: { c: ClaimView; canDecide: boolean; onDecide: (s: "ACCEPTED" | "REJECTED") => void }) {
  const photos = useApi<Photo[]>(c.photos ? `/api/v1/sales/claims/${c.id}/photos` : null);
  return (
    <article className="grid gap-3 rounded-xl border border-border bg-surface p-5 shadow-card">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div><p className="font-semibold text-ink">{c.customerName}</p><p className="text-[12px] text-faint"><span className="font-mono">{c.claimNo}</span> · <Link href={`/sales/orders/${c.orderId}`} className="font-mono hover:text-accent">{c.orderNo}</Link>{c.slipNo ? ` · ${c.slipNo}` : ""} · {relative(c.createdAt)}</p></div>
        <div className="flex items-center gap-2"><Badge tone="warn" dot={false}>{c.kind === "BROKEN" ? "Broken bags" : c.kind === "SHORT" ? "Short" : "Other"}{c.quantity ? ` · ${toNumber(c.quantity)}` : ""}</Badge><StatusBadge status={c.status} /></div>
      </div>
      <p className="text-[13.5px] text-fg">{c.description}</p>
      {photos.data?.length ? (
        <div className="flex flex-wrap gap-2">
          {photos.data.map((p) => p.content_type.startsWith("image/") ? (
            <a key={p.id} href={financePath(`/api/bff/api/v1/sales/claims/${c.id}/photos/${p.id}`)} target="_blank" rel="noopener" className="block size-20 overflow-hidden rounded-lg border border-border">
              {/* eslint-disable-next-line @next/next/no-img-element */}
              <img src={financePath(`/api/bff/api/v1/sales/claims/${c.id}/photos/${p.id}`)} alt={p.filename} className="size-full object-cover" />
            </a>
          ) : <a key={p.id} href={financePath(`/api/bff/api/v1/sales/claims/${c.id}/photos/${p.id}`)} target="_blank" rel="noopener" className="text-[12.5px] text-accent hover:underline">{p.filename}</a>)}
        </div>
      ) : null}
      <p className="text-[12px] text-muted">Reported by {c.raisedName}</p>
      {c.resolution ? <p className="rounded-lg bg-surface-2 px-3 py-2 text-[12.5px] text-fg">{c.decidedName}: {c.resolution}</p> : null}
      {c.status === "OPEN" && canDecide ? (
        <div className="flex gap-2">
          <Button size="sm" variant="primary" onClick={() => onDecide("ACCEPTED")}>Accept</Button>
          <Button size="sm" variant="ghost" className="text-bad hover:text-bad" onClick={() => onDecide("REJECTED")}>Don't accept</Button>
        </div>
      ) : null}
    </article>
  );
}

function DecideDialog({ value, onClose }: { value: { claim: ClaimView; status: "ACCEPTED" | "REJECTED" } | null; onClose: () => void }) {
  const [text, setText] = React.useState("");
  React.useEffect(() => { if (value) setText(""); }, [value]);
  const save = useAction(() => api(`/api/v1/sales/claims/${value!.claim.id}/decide`, { body: { status: value!.status, resolution: text || null } }),
    { success: (_o) => value?.status === "ACCEPTED" ? "Accepted: finance has been asked for the credit note" : "Claim not accepted", invalidate: ["/api/v1/sales"], onSuccess: onClose });
  const accept = value?.status === "ACCEPTED";
  return (
    <Dialog open={!!value} onOpenChange={(o) => !o && onClose()} title={accept ? `Accept ${value?.claim.claimNo}` : `Don't accept ${value?.claim.claimNo ?? ""}`}
      description={accept ? "Finance raises the credit note against the order's invoice. Say what was agreed." : "The distributor sees your reason."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant={accept ? "primary" : "danger"} disabled={!accept && text.trim().length < 3} loading={save.isPending} onClick={() => save.mutate(undefined)}>{accept ? "Accept" : "Don't accept"}</Button></>}>
      <Field label={accept ? "What was agreed" : "Why"}><Textarea rows={3} autoFocus value={text} onChange={(e) => setText(e.target.value)} placeholder={accept ? "For example: credit 14 bags at the invoice price" : ""} /></Field>
    </Dialog>
  );
}
