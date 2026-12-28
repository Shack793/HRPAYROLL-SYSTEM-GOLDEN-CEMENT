"use client";

import { Button, dateTime, Dialog, Field, Input, Skeleton } from "@pms/ui";
import { Download, FileText, Lock, Printer } from "lucide-react";
import * as React from "react";
import { api, url, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import { OPS, type Ticket, type WaybillState } from "@/lib/operations";

/**
 * A weighed truck's waybill: whether it can be printed, and the seals (bulk) and driver's licence that go on it before
 * its first print. {@code fill} saves them; after the first print the waybill is stored and they can't change.
 */
function useWaybill(ticketId: string | null) {
  const can = useCan();
  const path = `${OPS}/weighbridge/tickets/${ticketId}/waybill`;
  const state = useApi<WaybillState>(ticketId ? path : null);
  const w = state.data;
  const [seals, setSeals] = React.useState("");
  const [licence, setLicence] = React.useState("");
  React.useEffect(() => {
    if (w) { setSeals(w.sealNos ?? ""); setLicence(w.driverLicence ?? ""); }
  }, [w]);
  const mayEdit = !!w && !w.printed && (can("WEIGHBRIDGE_RECORD") || can("RAW_MATERIALS_MANAGE"));
  const save = useAction((body: { sealNos: string | null; driverLicence: string | null }) => api<WaybillState>(path, { method: "PUT", body }),
    { invalidate: [`${OPS}/weighbridge`] });
  const fill = async () => {
    if (mayEdit) await save.mutateAsync({ sealNos: w!.bulk ? seals.trim() || null : null, driverLicence: licence.trim() || null });
  };
  return { path, pdf: url(`${path}.pdf`), state, w, seals, setSeals, licence, setLicence, mayEdit, save, fill };
}

/** The seal numbers (bulk only) and the driver's licence, before the first print. */
function WaybillFields({ wb, driverName, idPrefix }: { wb: ReturnType<typeof useWaybill>; driverName?: string | null; idPrefix: string }) {
  const w = wb.w!;
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      {w.bulk ? (
        <Field label="Seal numbers" htmlFor={`${idPrefix}-seals`} hint="Separate them with commas or spaces.">
          <Input id={`${idPrefix}-seals`} value={wb.seals} onChange={(e) => wb.setSeals(e.target.value)} placeholder="GC-7781, GC-7782" maxLength={200}
            autoComplete="off" spellCheck={false} disabled={!wb.mayEdit} className="font-mono" />
        </Field>
      ) : null}
      <Field label="Driver's licence" htmlFor={`${idPrefix}-licence`} hint={driverName ? `${driverName}'s licence number.` : undefined}
        className={w.bulk ? undefined : "sm:col-span-2"}>
        <Input id={`${idPrefix}-licence`} value={wb.licence} onChange={(e) => wb.setLicence(e.target.value)} placeholder="G 0123 4567" maxLength={40}
          autoComplete="off" spellCheck={false} disabled={!wb.mayEdit} className="font-mono" />
      </Field>
    </div>
  );
}

/** Saves the PDF the browser fetches from our own address. */
function downloadPdf(href: string, name: string) {
  const a = document.createElement("a");
  a.href = href;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

/** Opens the print dialog on the PDF without leaving the page; a browser that can't print a framed PDF opens it instead. */
function printPdf(href: string) {
  const frame = document.createElement("iframe");
  frame.setAttribute("aria-hidden", "true");
  frame.style.cssText = "position:fixed;right:0;bottom:0;width:0;height:0;border:0;visibility:hidden";
  frame.onload = () => {
    try {
      frame.contentWindow?.focus();
      frame.contentWindow?.print();
    } catch {
      window.open(href, "_blank");
    }
    window.setTimeout(() => frame.remove(), 60_000);
  };
  frame.src = href;
  document.body.appendChild(frame);
}

/**
 * The waybill a dispatched truck takes on the road, at the gate: download it or print it as the truck is let out. Its seals
 * and the driver's licence are filled in here if the weighbridge hasn't printed it yet.
 */
export function WaybillPanel({ ticketId, number, driverName }: { ticketId: string; number: string | null; driverName?: string | null }) {
  const wb = useWaybill(ticketId);
  const w = wb.w;
  const [busy, setBusy] = React.useState<"download" | "print" | null>(null);
  const run = async (how: "download" | "print") => {
    setBusy(how);
    try {
      await wb.fill();
      if (how === "download") downloadPdf(wb.pdf, `${number ?? "waybill"}.pdf`);
      else printPdf(wb.pdf);
      window.setTimeout(() => void wb.state.refetch(), 1_500); // the first print stores it
    } catch {
      /* the save shows its own error */
    } finally {
      setBusy(null);
    }
  };
  return (
    <section className="gt-waybill" aria-label="Waybill">
      <div className="gt-waybill-head">
        <span className="gt-waybill-icon" aria-hidden><FileText /></span>
        <div className="min-w-0">
          <p className="gt-waybill-title">Waybill{number ? <span className="font-mono">{number}</span> : null}</p>
          <p className="gt-waybill-sub">
            {!w ? "Loading…" : !w.ready ? "Ready once the truck is weighed out and cleared."
              : w.printed ? <><Lock aria-hidden />Printed {w.printedAt ? dateTime(w.printedAt) : ""} · the same document every time</>
              : "For the driver: customer, driver, gate and office copies."}
          </p>
        </div>
      </div>
      {w?.ready && !w.printed && wb.mayEdit ? <WaybillFields wb={wb} driverName={driverName} idPrefix={`gate-waybill-${ticketId}`} /> : null}
      <div className="gt-waybill-actions">
        <Button variant="secondary" disabled={!w?.ready || !!busy} loading={busy === "download"} onClick={() => run("download")}><Download />Download</Button>
        <Button variant="secondary" disabled={!w?.ready || !!busy} loading={busy === "print"} onClick={() => run("print")}><Printer />Print</Button>
      </div>
    </section>
  );
}

/**
 * Prints a weighed truck's waybill: four copies in one PDF. The seals on a bulk load and the driver's licence go on it
 * first; once printed it is stored, and printing again gives the same document. Left blank, they are written in by hand.
 */
export function WaybillDialog({ ticket, open, onClose }: { ticket: Ticket; open: boolean; onClose: () => void }) {
  const wb = useWaybill(open ? ticket.id : null);
  const { w, save } = wb;
  const copies = ticket.operation === "DISPATCH" ? "customer, driver, gate and office" : "supplier, driver, stores and office";

  const print = async () => {
    // Opened on the click itself, so the browser doesn't block it while the details are saved.
    const tab = window.open("", "_blank");
    try {
      await wb.fill();
      if (tab) tab.location.href = wb.pdf;
      else window.location.assign(wb.pdf);
      onClose();
    } catch {
      tab?.close();
    }
  };

  return (
    <Dialog open={open} onOpenChange={(o) => !o && !save.isPending && onClose()} title={`Waybill for ${ticket.vehicleReg}`}
      description={`Four copies: ${copies}.`}
      footer={<>
        <Button variant="ghost" onClick={onClose} disabled={save.isPending}>Back</Button>
        <Button variant="primary" disabled={!w?.ready} loading={save.isPending} onClick={print}><FileText />{w?.printed ? "Print again" : "Print waybill"}</Button>
      </>}>
      {!w ? <Skeleton className="h-24" /> : w.printed ? (
        <div className="grid gap-3">
          <p className="flex items-center gap-2 rounded-lg bg-surface-2 px-3 py-2.5 text-[13px] text-muted">
            <Lock className="size-4 shrink-0 text-faint" />Printed {w.printedAt ? dateTime(w.printedAt) : ""}. Every print is the same document.
          </p>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-1.5 text-[13px]">
            <dt className="text-muted">Driver&apos;s licence</dt><dd className="font-mono text-ink">{w.driverLicence ?? "Written by hand"}</dd>
            {w.bulk || w.sealNos ? <><dt className="text-muted">Seal numbers</dt><dd className="font-mono text-ink">{w.sealNos ?? "Written by hand"}</dd></> : null}
          </dl>
        </div>
      ) : <WaybillFields wb={wb} driverName={ticket.driverName} idPrefix="waybill" />}
    </Dialog>
  );
}
