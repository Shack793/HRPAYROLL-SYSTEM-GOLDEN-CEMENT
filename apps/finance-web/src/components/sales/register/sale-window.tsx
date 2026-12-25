"use client";

import { Badge, Button, cn, Dialog, DialogClose, DialogDescription, DialogTitle, dateTime, money, number, Skeleton, toNumber } from "@pms/ui";
import {
  ArrowLeft, ArrowRight, BadgeCheck, CircleDollarSign, ClipboardCheck, Download, Factory, FileText, PackageCheck, Receipt, Scale, ShoppingCart, Truck, X,
} from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { TruckPhoto } from "@/components/sales/truck-photo";
import { useApi } from "@/lib/api";
import { PAID_LABEL, PAID_TONE, PAY_LABEL, productLabel, type SaleDetail, TRANSPORT_LABEL } from "@/lib/sales-register";

type Step = { key: string; label: string; icon: React.ReactNode; at: string | null; note?: string | null; skipped?: boolean };

/** One sale, centred: the truck, the journey from order to payment, the lines and the documents. ← and → move between sales. */
export function SaleWindow({ id, onClose, onPrev, onNext }: {
  id: string | null; onClose: () => void; onPrev?: () => void; onNext?: () => void;
}) {
  const { data: s, isLoading } = useApi<SaleDetail>(id ? `/api/v1/sales/register/${id}` : null);
  React.useEffect(() => {
    if (!id) return;
    const key = (e: KeyboardEvent) => {
      if ((e.target as HTMLElement)?.closest("input, textarea, select")) return;
      if (e.key === "ArrowLeft" && onPrev) onPrev();
      if (e.key === "ArrowRight" && onNext) onNext();
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [id, onPrev, onNext]);

  const pdf = id ? `/api/bff/api/v1/sales/register/${id}/invoice.pdf` : "#";
  return (
    <Dialog bare open={!!id} onOpenChange={(o) => { if (!o) onClose(); }} className="order-modal sale-modal" title="Sale">
      <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
      {!s || isLoading ? (
        <div className="grid gap-4 p-6"><DialogTitle className="sr-only">Sale</DialogTitle><DialogDescription className="sr-only">Loading the sale</DialogDescription>
          <Skeleton className="h-28" /><Skeleton className="h-20" /><Skeleton className="h-40" /></div>
      ) : (
        <>
          <div className="sale-hero">
            <div className="sale-hero-text">
              <span className="order-review-eyebrow"><Receipt />Sale · {s.invoice_no}</span>
              <DialogTitle className="sale-hero-title">{s.customer_name}</DialogTitle>
              <DialogDescription className="sale-hero-sub">
                {dateTime(s.at)} · {productLabel(s.product)}{s.bags ? ` · ${number(s.bags)} bags` : ""} · {toNumber(s.tonnes).toLocaleString("en-GH", { maximumFractionDigits: 2 })} t
              </DialogDescription>
              <div className="sale-hero-money">
                <span className="sale-hero-total">{money(s.total)}</span>
                <Badge tone={PAID_TONE[s.paid_state]}>{PAID_LABEL[s.paid_state]}</Badge>
                {toNumber(s.owed) > 0 ? <span className="text-[12.5px] text-muted">{money(s.owed)} still owed</span> : null}
              </div>
            </div>
            <div className="sale-hero-truck" aria-hidden><TruckPhoto bulk={s.uom !== "BAG"} company={s.transport === "COMPANY"} registration={s.vehicle} /></div>
          </div>

          <div className="sale-body scrollbar-thin">
            <Journey s={s} />

            <dl className="sale-facts">
              <Fact label="Truck">{s.vehicle ? <span className="sale-plate">{s.vehicle}</span> : "—"}</Fact>
              <Fact label="Driver">{s.journey.truck?.driver_name ?? s.driver ?? "—"}{s.journey.truck?.driver_phone ? <span className="block text-[12px] text-faint">{s.journey.truck.driver_phone}</span> : null}</Fact>
              <Fact label="Transport"><Truck className={cn("mr-1 inline size-3.5", s.transport === "COMPANY" ? "text-accent" : "text-faint")} />{TRANSPORT_LABEL[s.transport]}</Fact>
              <Fact label="Payment">{PAY_LABEL[s.payment] ?? s.payment}</Fact>
              <Fact label="Distributor">{s.customer_code}{s.region ? <span className="block text-[12px] text-faint">{s.region}</span> : null}</Fact>
              <Fact label="Sales officer">{s.officer_name ?? "—"}</Fact>
              <Fact label="Order">{s.order_id ? <Link className="font-mono text-accent hover:underline" href={`/sales/orders/${s.order_id}`}>{s.order_no}</Link> : (s.order_no ?? "—")}</Fact>
              <Fact label="Weighed">{s.journey.truck?.net_kg ? `${number(toNumber(s.journey.truck.net_kg))} kg net` : "—"}{s.journey.truck?.weighbridge_ticket ? <span className="block text-[12px] text-faint">{s.journey.truck.weighbridge_ticket}</span> : null}</Fact>
            </dl>

            <div className="sale-lines">
              <table>
                <thead><tr><th>Item</th><th className="text-right">Quantity</th><th className="text-right">Price</th><th className="text-right">VAT and levies</th><th className="text-right">Total</th></tr></thead>
                <tbody>
                  {s.lines.map((l) => (
                    <tr key={l.line_no}>
                      <td>{l.description.split(" · ")[0]}</td>
                      <td className="text-right tabular">{number(toNumber(l.quantity))} {l.uom === "BAG" ? "bags" : l.uom === "TONNE" ? "t" : l.uom.toLowerCase()}</td>
                      <td className="text-right tabular">{money(l.unit_price)}</td>
                      <td className="text-right tabular">{money(l.tax_amount)}</td>
                      <td className="text-right font-semibold tabular">{money(l.line_total)}</td>
                    </tr>
                  ))}
                </tbody>
                <tfoot><tr><td colSpan={3}>Net {money(s.net)}</td><td className="text-right tabular">{money(s.tax)}</td><td className="text-right font-semibold tabular">{money(s.total)}</td></tr></tfoot>
              </table>
            </div>
          </div>

          <div className="order-modal-actions sale-actions">
            <div className="mr-auto flex items-center gap-1">
              <Button variant="ghost" size="sm" onClick={onPrev} disabled={!onPrev} aria-label="Newer sale"><ArrowLeft /></Button>
              <Button variant="ghost" size="sm" onClick={onNext} disabled={!onNext} aria-label="Older sale"><ArrowRight /></Button>
            </div>
            {s.slip_id ? <Button variant="secondary" asChild><a href={`/api/bff/api/v1/sales/slips/${s.slip_id}/pdf`} target="_blank" rel="noopener"><Truck />Loading slip</a></Button> : null}
            <Button variant="secondary" asChild><a href={`${pdf}?download=true`}><Download />Download</a></Button>
            <Button variant="primary" asChild><a href={pdf} target="_blank" rel="noopener"><FileText />Tax invoice</a></Button>
          </div>
        </>
      )}
    </Dialog>
  );
}

function Fact({ label, children }: { label: string; children: React.ReactNode }) {
  return <div><dt>{label}</dt><dd>{children}</dd></div>;
}

function Journey({ s }: { s: SaleDetail }) {
  const o = s.journey.order;
  const t = s.journey.truck;
  const company = s.transport === "COMPANY";
  const steps: Step[] = [
    { key: "ordered", label: "Ordered", icon: <ShoppingCart />, at: o?.submitted_at ?? o?.created_at ?? null, note: o ? (o.channel === "OFFICER" ? `By ${o.created_name ?? "sales"}` : "On the portal") : null, skipped: !o },
    { key: "approved", label: "Approved", icon: <ClipboardCheck />, at: o?.decided_at ?? null, note: o?.decided_name ?? null, skipped: !o?.decided_at },
    { key: "plant", label: "At the plant", icon: <Factory />, at: t?.entered_at ?? t?.weighed_in_at ?? null, skipped: !t?.entered_at && !t?.weighed_in_at },
    { key: "loaded", label: "Loaded", icon: <PackageCheck />, at: t?.loaded_at ?? null, note: t?.bags_loaded ? `${number(t.bags_loaded)} bags` : t?.loaded_by_name ?? null, skipped: !t?.loaded_at },
    { key: "left", label: "Left the plant", icon: <Scale />, at: t?.left_at ?? null, note: t?.net_kg ? `${number(toNumber(t.net_kg))} kg net` : null, skipped: !t?.left_at },
    ...(company ? [{ key: "delivered", label: "Delivered", icon: <BadgeCheck />, at: t?.delivery_confirmed_at ?? t?.driver_delivered_at ?? null, note: t?.delivery_auto_confirmed ? "Confirmed automatically" : t?.delivery_confirmed_at ? "Confirmed by the distributor" : null, skipped: !t?.delivery_confirmed_at && !t?.driver_delivered_at }] : []),
    { key: "invoiced", label: "Sold · invoiced", icon: <Receipt />, at: s.at,
      note: !t ? s.issued_name ?? null : company ? (t.delivery_auto_confirmed ? "Unconfirmed after 48 h" : "On delivery confirmation") : "As it left the gate" },
    { key: "paid", label: s.paid_state === "PAID" ? "Paid" : s.paid_state === "PART_PAID" ? "Part paid" : "Payment", icon: <CircleDollarSign />, at: s.journey.paidAt,
      note: s.paid_state === "PAID" ? null : toNumber(s.owed) > 0 ? `${money(s.owed, { decimals: false })} owed` : null, skipped: s.paid_state === "OWED" },
  ];
  const last = steps.reduce((n, st, i) => (!st.skipped && st.at ? i : n), 0);
  return (
    <ol className="sale-journey" aria-label="The sale's journey">
      {steps.map((st, i) => (
        <li key={st.key} className={cn("sale-step", st.skipped ? "is-skipped" : i <= last ? "is-done" : "is-next")} style={{ animationDelay: `${i * 55}ms` }}>
          <span className="sale-step-dot">{st.icon}</span>
          <span className="sale-step-label">{st.label}</span>
          <span className="sale-step-at">{st.at && !st.skipped ? dateTime(st.at) : st.skipped && st.key !== "paid" ? "No record" : st.note ?? "—"}</span>
          {st.at && !st.skipped && st.note ? <span className="sale-step-note">{st.note}</span> : null}
        </li>
      ))}
    </ol>
  );
}
