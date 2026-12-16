// Open lab feedback for the mill, with a dialog to say what was adjusted.
"use client";

import { Button, Card, CardHeader, dateTime } from "@pms/ui";
import * as React from "react";
import { ConfirmDialog } from "@/components/operations/bits";
import { api, useAction, useApi } from "@/lib/api";
import { FEEDBACK, type Feedback, LAB } from "@/lib/lab";
import { useCan } from "@/lib/me";

export function AcknowledgeFeedback({ item, onClose }: { item: Feedback | null; onClose: () => void }) {
  const save = useAction(({ id, note }: { id: string; note: string }) => api(`${FEEDBACK}/${id}/acknowledge`, { body: { note } }),
    { success: "Feedback acknowledged", invalidate: [LAB] });
  return (
    <ConfirmDialog open={!!item} onClose={onClose} title="Acknowledge feedback" description={item?.message} action="Acknowledge"
      note="required" noteLabel="What was adjusted on the mill?" noteMin={1} onConfirm={(note) => save.mutateAsync({ id: item!.id, note })} />
  );
}

export function LabFeedback() {
  const can = useCan();
  const act = can("FINISHED_GOODS_MANAGE") || can("QUALITY_RECORD");
  const allowed = can("FINISHED_GOODS_MANAGE") || can("QUALITY_VIEW");
  const q = useApi<Feedback[]>(allowed ? FEEDBACK : null, { status: "OPEN" }, { refetchInterval: 60_000 });
  const [item, setItem] = React.useState<Feedback | null>(null);
  if (!allowed || !q.data?.length) return null;
  return (
    <>
      <Card>
        <CardHeader title="Lab feedback for the mill" description="Results outside the specification that the mill has not yet acknowledged." />
        <ul className="grid gap-px px-5 pb-4">
          {q.data.map((f) => (
            <li key={f.id} className="flex flex-wrap items-center justify-between gap-3 border-t border-border py-2.5 first:border-t-0">
              <div className="min-w-0">
                <p className="text-[13.5px] text-ink">{f.message}</p>
                <p className="text-[12px] text-faint">{f.sampleNo} · {dateTime(f.createdAt)}</p>
              </div>
              {act ? <Button size="sm" variant="primary" onClick={() => setItem(f)}>Acknowledge</Button> : null}
            </li>
          ))}
        </ul>
      </Card>
      <AcknowledgeFeedback item={item} onClose={() => setItem(null)} />
    </>
  );
}
