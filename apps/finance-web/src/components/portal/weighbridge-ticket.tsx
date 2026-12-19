"use client";

import { Button, cn, Skeleton, toast } from "@pms/ui";
import { Scale } from "lucide-react";
import * as React from "react";
import { Section } from "@/components/toolbar";
import { useApi } from "@/lib/api";
import type { SlipView } from "@/lib/sales";
import { type PortalWeighing, portalTicket, TicketAttachment, TicketPrint, TicketViewer } from "@/components/operations/ticket-document";

/**
 * A distributor's trucks' weighbridge tickets on the portal: the same Golden Cement document the weighbridge operator has,
 * with the same card, viewer, download and print. A truck shows its ticket once the weighbridge has weighed it.
 */

/** Has the weighbridge weighed this truck yet? */
export function hasWeighing(s: SlipView) {
  return s.status !== "CANCELLED" && (s.tareKg != null || s.grossKg != null || !!s.weighbridgeTicket);
}

function useWeighing(slipId: string | null, live = false) {
  return useApi<PortalWeighing>(slipId ? `/api/v1/portal/slips/${slipId}/weighing` : null, undefined, { refetchInterval: live ? 30000 : undefined });
}

/** Each weighed truck's ticket on the order page, as attachments. */
export function WeighbridgeTickets({ slips }: { slips: SlipView[] }) {
  const weighed = slips.filter(hasWeighing);
  if (!weighed.length) return null;
  return (
    <Section title={<span className="inline-flex items-center gap-1.5"><Scale className="size-3.5" />Weighbridge tickets</span>}>
      <div className={cn("grid gap-3", weighed.length > 1 && "xl:grid-cols-2")}>
        {weighed.map((s, i) => <TicketCard key={s.id} s={s} index={i} />)}
      </div>
    </Section>
  );
}

function TicketCard({ s, index }: { s: SlipView; index: number }) {
  const q = useWeighing(s.id, s.status !== "DISPATCHED");
  const [viewing, setViewing] = React.useState(false);
  const [printing, setPrinting] = React.useState(false);
  if (q.isLoading) return <Skeleton className="h-[184px] rounded-[18px]" />;
  const w = q.data?.ticket;
  if (!w) return null;
  const file = portalTicket(s.id, w);
  return (
    <>
      <TicketAttachment file={file} index={index} onView={() => setViewing(true)} onPrint={() => setPrinting(true)} printing={printing}
        title={<span className="flex min-w-0 items-baseline gap-2"><span className="font-mono tracking-wide">{s.vehicleReg ?? "Truck"}</span><span className="truncate font-mono text-[11.5px] font-normal text-faint">{s.slipNo}</span></span>} />
      <TicketViewer file={file} open={viewing} onClose={() => setViewing(false)} onPrint={() => setPrinting(true)} printing={printing} />
      {printing ? <TicketPrint file={file} onDone={() => setPrinting(false)} /> : null}
    </>
  );
}

/** The truck board's "Weighbridge ticket": opens the ticket straight in the viewer, with Download and Print. */
export function TicketButton({ s, icon = false, className }: { s: SlipView; icon?: boolean; className?: string }) {
  const [open, setOpen] = React.useState(false);
  const [printing, setPrinting] = React.useState(false);
  const q = useWeighing(open || printing ? s.id : null);
  const w = q.data?.ticket;
  React.useEffect(() => {
    if (!open) return;
    if (q.error) { toast.error("The ticket couldn't be opened. Try again in a moment."); setOpen(false); }
    else if (q.data && !q.data.ticket) { toast.info("This truck hasn't been weighed yet."); setOpen(false); }
  }, [open, q.data, q.error]);
  const label = `Weighbridge ticket for ${s.vehicleReg ?? s.slipNo}`;
  return (
    <>
      {icon ? (
        <Button size="sm" variant="ghost" className={cn("h-7 px-2", className)} loading={open && q.isLoading} onClick={() => setOpen(true)} aria-label={label} title="Weighbridge ticket"><Scale /></Button>
      ) : (
        <button type="button" onClick={() => setOpen(true)} className={cn("inline-flex items-center text-xs text-muted hover:text-ink", className)} aria-label={label}>
          <Scale className={cn("mr-1 inline size-3", open && q.isLoading && "animate-pulse")} />Weighbridge ticket
        </button>
      )}
      {w ? <TicketViewer file={portalTicket(s.id, w)} open={open} onClose={() => setOpen(false)} onPrint={() => setPrinting(true)} printing={printing} /> : null}
      {printing && w ? <TicketPrint file={portalTicket(s.id, w)} onDone={() => setPrinting(false)} /> : null}
    </>
  );
}
