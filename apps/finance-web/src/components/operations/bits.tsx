"use client";

import { Badge, Button, cn, Dialog, Field, Textarea } from "@pms/ui";
import * as React from "react";
import { statusMeta } from "@/lib/operations";

export function OpsBadge({ status, context, className }: { status: string; context?: "count" | "trip" | "slip" | "breakdown"; className?: string }) {
  const [label, tone] = statusMeta(status, context);
  return <Badge tone={tone} className={className}>{label}</Badge>;
}

/** A labelled figure in a quiet tile. */
export function Tile({ label, value, sub, tone, className }: {
  label: string; value: React.ReactNode; sub?: React.ReactNode; tone?: "good" | "warn" | "bad"; className?: string;
}) {
  return (
    <div className={cn("rounded-xl border border-border bg-surface p-4 shadow-card", className)}>
      <p className="text-[12px] font-medium text-muted">{label}</p>
      <p className={cn("mt-1 text-[22px] font-semibold leading-tight tabular text-ink",
        tone === "good" && "text-good", tone === "warn" && "text-warn", tone === "bad" && "text-bad")}>{value}</p>
      {sub ? <p className="mt-1 text-[12px] text-faint">{sub}</p> : null}
    </div>
  );
}

/** The figures a person checks before a change to stock or a decision goes through. */
export function Figures({ rows }: { rows: [React.ReactNode, React.ReactNode][] }) {
  return (
    <dl className="grid gap-2 rounded-xl border border-border bg-surface-2 p-4 text-[13.5px]">
      {rows.map(([k, v], i) => (
        <div key={i} className="flex items-baseline justify-between gap-4">
          <dt className="text-muted">{k}</dt>
          <dd className="text-right font-semibold tabular text-ink">{v ?? "—"}</dd>
        </div>
      ))}
    </dl>
  );
}

/**
 * Confirms an action and shows its figures. {@code note} adds a note field: "required" needs three
 * characters or more, "optional" may stay empty.
 */
export function ConfirmDialog({ open, onClose, title, description, figures, action, danger, note, noteLabel = "Note", placeholder, onConfirm, disabled, wide, children }: {
  open: boolean; onClose: () => void; title: string; description?: string; figures?: [React.ReactNode, React.ReactNode][];
  action: string; danger?: boolean; note?: "required" | "optional"; noteLabel?: string; placeholder?: string;
  onConfirm: (note: string) => Promise<unknown>; disabled?: boolean; wide?: boolean; children?: React.ReactNode;
}) {
  const [text, setText] = React.useState("");
  const [busy, setBusy] = React.useState(false);
  React.useEffect(() => { if (open) setText(""); }, [open]);
  const ok = !disabled && (note !== "required" || text.trim().length >= 3);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && !busy && onClose()} title={title} description={description} className={wide ? "max-w-2xl" : undefined}
      footer={<>
        <Button variant="ghost" onClick={onClose} disabled={busy}>Back</Button>
        <Button variant={danger ? "danger" : "primary"} disabled={!ok} loading={busy} onClick={async () => {
          setBusy(true);
          try { await onConfirm(text.trim()); onClose(); } catch { /* the toast says why */ } finally { setBusy(false); }
        }}>{action}</Button>
      </>}>
      <div className="grid gap-4">
        {figures?.length ? <Figures rows={figures} /> : null}
        {children}
        {note ? (
          <Field label={note === "optional" ? `${noteLabel} (optional)` : noteLabel}>
            <Textarea rows={3} value={text} onChange={(e) => setText(e.target.value)} maxLength={500} placeholder={placeholder} />
          </Field>
        ) : null}
      </div>
    </Dialog>
  );
}

/** Approve or decline someone else's request. Declining needs a reason. */
export function DecideDialog({ value, onClose, what, figures, onDecide, children }: {
  value: "approve" | "decline" | null; onClose: () => void; what: string; figures?: [React.ReactNode, React.ReactNode][];
  onDecide: (approve: boolean, note: string) => Promise<unknown>; children?: React.ReactNode;
}) {
  const approve = value === "approve";
  return (
    <ConfirmDialog open={!!value} onClose={onClose} title={`${approve ? "Approve" : "Decline"} ${what}`}
      description={approve ? undefined : "The person who asked sees your reason."} figures={figures}
      action={approve ? "Approve" : "Decline"} danger={!approve} note={approve ? "optional" : "required"} noteLabel={approve ? "Note" : "Reason"}
      onConfirm={(note) => onDecide(approve, note)}>{children}</ConfirmDialog>
  );
}

/** Approve and decline buttons for a request waiting on the supervisor. */
export function DecideButtons({ onPick, size = "sm" }: { onPick: (v: "approve" | "decline") => void; size?: "sm" | "md" }) {
  return (
    <div className="flex gap-2">
      <Button size={size} variant="primary" onClick={() => onPick("approve")}>Approve</Button>
      <Button size={size} variant="ghost" className="text-bad hover:text-bad" onClick={() => onPick("decline")}>Decline</Button>
    </div>
  );
}
