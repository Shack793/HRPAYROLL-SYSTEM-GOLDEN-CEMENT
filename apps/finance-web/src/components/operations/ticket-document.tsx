"use client";

import { Badge, Button, cn, dateTime, Dialog, Skeleton, toast } from "@pms/ui";
import { Ban, Download, ExternalLink, FileText, Lock, Paperclip, Printer, ShieldCheck, TriangleAlert } from "lucide-react";
import * as React from "react";
import { createPortal } from "react-dom";
import { url } from "@/lib/api";
import { OPS, type Ticket, type TicketDocument } from "@/lib/operations";

/**
 * One weighbridge ticket's document, wherever it is served from: the weighbridge's own routes, or a distributor's portal for
 * their own truck. {@code key} changes whenever what the page shows can have changed, so a new picture is fetched.
 */
export type TicketFile = { ticketNo: string; base: string; key: string; doc?: TicketDocument; voided?: boolean };

/** A truck's weighing on the distributor's portal: null until the truck is weighed. */
export type PortalWeighing = { ticket: { id: string; ticketNo: string; key: string; document: TicketDocument } | null };

/** What can change the drawn ticket: a weight, the outcome, a void, matching, or it becoming final. */
export function ticketDocumentKey(t: Ticket, doc?: TicketDocument) {
  return [t.version, t.outcome, t.voidedAt ?? "", t.slipId ?? "", t.supplierId ?? "", t.reviewStatus ?? "", doc?.standing ?? ""].join("-");
}

/** The ticket as the weighbridge sees it. */
export function operatorTicket(t: Ticket, doc?: TicketDocument): TicketFile {
  return { ticketNo: t.ticketNo, base: `${OPS}/weighbridge/tickets/${t.id}`, key: ticketDocumentKey(t, doc), doc, voided: !!t.voidedAt };
}

/** The same ticket, as the distributor whose truck it is sees it on the portal. */
export function portalTicket(slipId: string, w: NonNullable<PortalWeighing["ticket"]>): TicketFile {
  return { ticketNo: w.ticketNo, base: `/api/v1/portal/slips/${slipId}/weighing`, key: w.key, doc: w.document };
}

/** The ticket's file, as a PDF or as a picture of its page. */
const pdfUrl = (f: TicketFile, download = false) => url(`${f.base}/ticket.pdf`, download ? { download: "true" } : undefined);
const pageUrl = (f: TicketFile, dpi: number) => url(`${f.base}/ticket.png`, { dpi, v: f.key });

/**
 * The weighing's ticket document, as an attachment: a picture of its page, where it stands (issued, provisional and why,
 * or void), and View, Download and Print. The ticket is the company's own A4 document; it is issued, with a check code,
 * the first time it is opened once the weighing is complete, and every copy after is the same file.
 */
export function TicketAttachment({ file, onView, onPrint, printing, title = "Attachment", index = 4 }: {
  file: TicketFile; onView: () => void; onPrint: () => void; printing: boolean; title?: React.ReactNode; index?: number;
}) {
  const { doc } = file;
  const [loaded, setLoaded] = React.useState(false);
  const [failed, setFailed] = React.useState(false);
  React.useEffect(() => { setLoaded(false); setFailed(false); }, [file.base, file.key]);
  const standing = doc?.standing ?? (file.voided ? "VOID" : "PROVISIONAL");
  return (
    <section style={{ "--i": index } as React.CSSProperties} className="tk-rise tk-card p-4 sm:p-5" aria-label={`Weighbridge ticket ${file.ticketNo}`}>
      <h3 className="mb-3 flex items-center gap-2 text-[13px] font-semibold text-ink"><Paperclip className="size-4 shrink-0 text-accent" />{title}</h3>
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center">
        <button type="button" onClick={onView} aria-label={`View the weighbridge ticket for ${file.ticketNo}`}
          className="group relative h-[132px] w-[104px] shrink-0 overflow-hidden rounded-lg border border-border bg-white shadow-sm transition-[transform,box-shadow] duration-200 hover:-translate-y-0.5 hover:shadow-pop focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent">
          {!loaded && !failed ? <Skeleton className="absolute inset-0 rounded-none" /> : null}
          {failed ? <span className="absolute inset-0 grid place-items-center text-faint"><FileText className="size-7" /></span> : (
            // eslint-disable-next-line @next/next/no-img-element
            <img src={pageUrl(file, 60)} alt="" onLoad={() => setLoaded(true)} onError={() => setFailed(true)}
              className={cn("absolute inset-x-0 top-0 w-full transition-opacity duration-300", loaded ? "opacity-100" : "opacity-0")} />
          )}
          <span className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/55 to-transparent px-2 pb-1.5 pt-5 text-left text-[10.5px] font-semibold text-white opacity-0 transition-opacity group-hover:opacity-100">View</span>
          {standing !== "FINAL" ? (
            <span className={cn("absolute right-1.5 top-1.5 rounded px-1.5 py-0.5 text-[9.5px] font-semibold uppercase tracking-wide",
              standing === "VOID" ? "bg-bad text-white" : "bg-warn text-white")}>{standing === "VOID" ? "Void" : "Provisional"}</span>
          ) : null}
        </button>
        <div className="min-w-0 flex-1">
          <p className="flex flex-wrap items-center gap-2">
            <span className="truncate text-[13.5px] font-medium text-ink">{doc?.fileName ?? `Weighbridge ticket ${file.ticketNo}.pdf`}</span>
            {standing === "FINAL" ? <Badge tone="good">Final</Badge> : standing === "VOID" ? <Badge tone="bad">Void</Badge> : <Badge tone="warn">Provisional</Badge>}
          </p>
          <p className={cn("mt-1 flex items-start gap-1.5 text-[12.5px]", standing === "FINAL" ? "text-muted" : standing === "VOID" ? "text-bad" : "text-warn")}>
            {standing === "FINAL" ? <ShieldCheck className="mt-px size-3.5 shrink-0 text-good" /> : standing === "VOID" ? <Ban className="mt-px size-3.5 shrink-0" /> : <TriangleAlert className="mt-px size-3.5 shrink-0" />}
            <span>{standing === "FINAL"
              ? doc?.issuedAt ? `Issued ${dateTime(doc.issuedAt)}, with its check code. Every copy is the same file.` : "Complete. Issued with its check code when first opened."
              : standing === "VOID" ? `${doc?.note ?? "Voided"}. Shown for the record.`
                : `${doc?.note ?? "Not complete yet"}. Final once the weighing is complete.`}</span>
          </p>
          <p className="mt-0.5 text-[11.5px] text-faint">PDF · A4 · Golden Cement</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <Button size="sm" variant="primary" onClick={onView}><FileText />View</Button>
            <Button size="sm" asChild><a href={pdfUrl(file, true)} download={doc?.fileName}><Download />Download</a></Button>
            <Button size="sm" onClick={onPrint} loading={printing}><Printer />Print</Button>
          </div>
        </div>
      </div>
    </section>
  );
}

/** The ticket's page, large, with Open, Download and Print. */
export function TicketViewer({ file, open, onClose, onPrint, printing }: {
  file: TicketFile; open: boolean; onClose: () => void; onPrint: () => void; printing: boolean;
}) {
  const { doc } = file;
  const [loaded, setLoaded] = React.useState(false);
  const [zoom, setZoom] = React.useState(false);
  React.useEffect(() => { if (open) { setLoaded(false); setZoom(false); } }, [open, file.base, file.key]);
  const standing = doc?.standing ?? "PROVISIONAL";
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} className="max-w-3xl"
      title={<span className="inline-flex items-center gap-2">Weighbridge ticket <span className="font-mono">{file.ticketNo}</span></span>}
      description={standing === "FINAL" ? (doc?.issuedAt ? `Issued ${dateTime(doc.issuedAt)}` : "Issued now, with its check code")
        : standing === "VOID" ? `${doc?.note ?? "Voided"}. Shown for the record.` : `Provisional: ${(doc?.note ?? "not complete yet").toLowerCase()}`}
      footer={<>
        <Button variant="ghost" onClick={() => window.open(pdfUrl(file), "_blank", "noopener")}><ExternalLink />Open PDF</Button>
        <Button asChild><a href={pdfUrl(file, true)} download={doc?.fileName}><Download />Download</a></Button>
        <Button variant="primary" onClick={onPrint} loading={printing}><Printer />Print</Button>
      </>}>
      <div className={cn("relative max-h-[68vh] overflow-auto rounded-xl border border-border bg-surface-3 p-3 sm:p-4", zoom ? "cursor-zoom-out" : "cursor-zoom-in")}>
        {!loaded ? <Skeleton className="mx-auto aspect-[210/297] w-full max-w-[560px] rounded-md" /> : null}
        {open ? (
          // eslint-disable-next-line @next/next/no-img-element
          <img src={pageUrl(file, 144)} alt={`Weighbridge ticket ${file.ticketNo}`} onLoad={() => setLoaded(true)}
            onError={() => { setLoaded(true); toast.error("The ticket couldn't be drawn. Open the PDF instead."); }}
            onClick={() => setZoom((z) => !z)}
            className={cn("mx-auto block rounded-md bg-white shadow-pop transition-[max-width] duration-300", zoom ? "max-w-[1100px]" : "max-w-[560px]",
              "w-full", loaded ? "" : "hidden")} />
        ) : null}
      </div>
      {standing === "FINAL" ? (
        <p className="mt-3 flex items-center gap-1.5 text-[12px] text-faint"><Lock className="size-3.5" />Recorded weights never change: a correction is a new ticket.</p>
      ) : null}
    </Dialog>
  );
}

/**
 * Prints the ticket's page on its own, A4 edge to edge: a sharp picture of the PDF's page, so the printout is the company's
 * document exactly. Calls {@code onDone} once the print dialog closes (or the picture couldn't be drawn).
 */
export function TicketPrint({ file, onDone }: { file: TicketFile; onDone: () => void }) {
  const done = React.useRef(onDone);
  done.current = onDone;
  React.useEffect(() => {
    const after = () => done.current();
    window.addEventListener("afterprint", after);
    return () => window.removeEventListener("afterprint", after);
  }, []);
  return createPortal(
    <div className="print-document" aria-hidden>
      {/* eslint-disable-next-line @next/next/no-img-element */}
      <img src={pageUrl(file, 200)} alt=""
        onLoad={() => setTimeout(() => window.print(), 30)}
        onError={() => { toast.error("The ticket couldn't be printed. Open the PDF and print it from there."); done.current(); }} />
    </div>,
    document.body,
  );
}
