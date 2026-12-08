"use client";

import { Button, Dialog, Field, Input, NativeSelect, Textarea } from "@pms/ui";
import * as React from "react";
import { today } from "@/components/toolbar";
import { api, useAction } from "@/lib/api";

/** Log a call, visit or note with a distributor, optionally as a follow-up for later. */
export function ActivityDialog({ target, onClose }: { target: { id: string; name: string } | null; onClose: () => void }) {
  const [kind, setKind] = React.useState("CALL");
  const [note, setNote] = React.useState("");
  const [due, setDue] = React.useState("");
  React.useEffect(() => { if (target) { setKind("CALL"); setNote(""); setDue(""); } }, [target]);
  const save = useAction(() => api(`/api/v1/sales/distributors/${target!.id}/activities`, { body: { kind, note, dueOn: due || null, done: !due || due <= today() } }),
    { success: "Saved", invalidate: ["/api/v1/sales"], onSuccess: onClose });
  return (
    <Dialog open={!!target} onOpenChange={(o) => !o && onClose()} title={`Log for ${target?.name ?? ""}`}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button><Button variant="primary" disabled={!note.trim()} loading={save.isPending} onClick={() => save.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="What"><NativeSelect value={kind} onChange={(e) => setKind(e.target.value)}><option value="CALL">Call</option><option value="VISIT">Visit</option><option value="NOTE">Note</option></NativeSelect></Field>
        <Field label="Follow up on (optional)" hint="A later date makes it a reminder"><Input type="date" value={due} min={today()} onChange={(e) => setDue(e.target.value)} /></Field>
        <Field label="What was said or agreed" className="sm:col-span-2"><Textarea rows={3} autoFocus value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
    </Dialog>
  );
}
