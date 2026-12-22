"use client";

import { Button, cn, Dialog, Field, Input, Textarea, dateTime } from "@pms/ui";
import { Wrench } from "lucide-react";
import * as React from "react";
import { api, useAction } from "@/lib/api";
import type { SlipView } from "@/lib/sales";

/**
 * What happened to a truck that broke down: at the plant before loading (its slip came back to the distributor for another
 * truck), or on the road after it left with the cement (the truck that took the load on).
 */
export function BreakdownNote({ s, className }: { s: SlipView; className?: string }) {
  if (s.roadBreakdownAt) {
    return <p className={cn("rounded-lg bg-warn-soft px-2.5 py-1.5 text-[12px] text-warn", className)}>
      <span className="font-medium">Broke down on the road{s.roadBreakdownReg ? `, load moved to ${s.roadBreakdownReg}` : ""}.</span>{" "}
      {s.roadBreakdownNote} <span className="text-warn/80">· {dateTime(s.roadBreakdownAt)}</span>
    </p>;
  }
  if (!s.brokeDownAt || !s.brokeDownReg) return null;
  if (s.status === "ISSUED" && !s.vehicleReg) {
    return <p className={cn("rounded-lg bg-warn-soft px-2.5 py-1.5 text-[12px] text-warn", className)}>
      <span className="font-medium">{s.brokeDownReg} broke down at the plant.</span> Name a replacement truck for this slip.
    </p>;
  }
  return <p className={cn("text-[11.5px] text-faint", className)}>Replaces {s.brokeDownReg}, which broke down at the plant.</p>;
}

/** The distributor reports their truck broke down on the road after it left the plant, and the truck that took the load on. */
export function RoadBreakdownButton({ s, icon = false, className }: { s: SlipView; icon?: boolean; className?: string }) {
  const [open, setOpen] = React.useState(false);
  const [note, setNote] = React.useState("");
  const [reg, setReg] = React.useState("");
  React.useEffect(() => { if (open) { setNote(s.roadBreakdownNote ?? ""); setReg(s.roadBreakdownReg ?? ""); } }, [open, s.roadBreakdownNote, s.roadBreakdownReg]);
  const save = useAction(() => api<SlipView>(`/api/v1/portal/slips/${s.id}/road-breakdown`, { body: { note: note.trim(), replacementReg: reg.trim() || null } }),
    { success: "Breakdown reported: your sales officer has been told", invalidate: ["/api/v1/portal"], onSuccess: () => setOpen(false) });
  if (s.status !== "DISPATCHED") return null;
  const label = s.roadBreakdownAt ? "Update breakdown" : "Report a breakdown";
  return <>
    {icon
      ? <Button size="sm" variant="ghost" className={cn("h-7 px-2", className)} onClick={() => setOpen(true)} aria-label={`${label}: ${s.vehicleReg ?? s.slipNo}`} title={label}><Wrench /></Button>
      : <Button size="sm" variant="ghost" className={className} onClick={() => setOpen(true)}><Wrench />{label}</Button>}
    <Dialog open={open} onOpenChange={(o) => !o && !save.isPending && setOpen(false)} title={`${s.vehicleReg ?? s.slipNo} broke down`}
      description="The cement is already billed and yours. This tells us what happened."
      footer={<><Button variant="ghost" onClick={() => setOpen(false)} disabled={save.isPending}>Back</Button>
        <Button variant="primary" disabled={note.trim().length < 3} loading={save.isPending} onClick={() => save.mutate(undefined)}>{label}</Button></>}>
      <div className="grid gap-4">
        <Field label="What happened"><Textarea rows={3} maxLength={300} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Tyre burst at Ashaiman" /></Field>
        <Field label="Truck that took the load (optional)"><Input value={reg} maxLength={20} onChange={(e) => setReg(e.target.value.toUpperCase())} placeholder="GR 1234-24" /></Field>
      </div>
    </Dialog>
  </>;
}
