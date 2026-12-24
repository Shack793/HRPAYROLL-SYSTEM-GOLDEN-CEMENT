"use client";

import { Button, cn, Dialog, DialogClose, DialogDescription, DialogTitle, money, number, toNumber } from "@pms/ui";
import {
  ArrowRight, Banknote, CalendarDays, Check, ChevronDown, ClipboardCheck, CreditCard, Factory, Landmark, MapPin, NotebookPen, PackageOpen,
  Pencil, Send, ShieldCheck, Smartphone, Truck, Wallet, X, type LucideIcon,
} from "lucide-react";
import * as React from "react";
import { TruckPhoto } from "@/components/sales/truck-photo";
import { type Priced, qty, shortProduct, truckCount } from "@/lib/sales";

/** A part of the order form the windows can send the distributor back to. */
export type OrderSection = "what" | "where" | "when" | "pay";

/** One truck as the review shows it: what it carries, when, where and in which vehicle. */
export type ReviewTruck = {
  key: string; n: number; sku: string; product: string; load: string; tonnes: number; bulk: boolean;
  day: string; place: string; atPlant: boolean; vehicle: string; registration: string | null; company: boolean;
};

const PAY_ICON: Record<string, LucideIcon> = { CREDIT: CreditCard, WALLET: Wallet, BANK_TRANSFER: Landmark, MOMO: Smartphone, CASH: Banknote };

function reducedMotion() {
  return typeof window !== "undefined" && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
}

/** Counts up to the amount when the window opens; straight to it when motion is reduced. */
function useCountUp(target: number, running: boolean, ms = 750) {
  const [value, setValue] = React.useState(target);
  React.useEffect(() => {
    if (!running || reducedMotion()) { setValue(target); return; }
    let frame = 0;
    const start = performance.now();
    const step = (now: number) => {
      const t = Math.min(1, (now - start) / ms);
      setValue(target * (1 - Math.pow(1 - t, 3)));
      if (t < 1) frame = requestAnimationFrame(step);
    };
    setValue(0);
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [target, running, ms]);
  return value;
}

/* ================================================================ "Your order is ready" */

export type ReadyStep = { id: OrderSection; label: string; detail: string; icon: LucideIcon };

export function OrderReadyDialog({ open, steps, total, summary, onView, onKeepEditing, onJump }: {
  open: boolean; steps: ReadyStep[]; total: string | null; summary: string;
  onView: () => void; onKeepEditing: () => void; onJump: (section: OrderSection) => void;
}) {
  return (
    <Dialog bare open={open} onOpenChange={(o) => { if (!o) onKeepEditing(); }} className="order-modal order-ready-modal" title="Your order is ready">
      <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
      <div className="order-ready-body">
        <div className="order-ready-seal" aria-hidden>
          <svg viewBox="0 0 64 64"><circle className="ring" cx="32" cy="32" r="28" /><path className="tick" d="M20 33.5l8 8 16-17" /></svg>
        </div>
        <DialogTitle className="order-ready-title">Your order is ready</DialogTitle>
        <DialogDescription className="order-ready-sub">Take a moment to check everything before sending it for approval.</DialogDescription>
        <ul className="order-ready-steps" aria-label="What's ready">
          {steps.map((s, i) => (
            <li key={s.id} style={{ "--i": i } as React.CSSProperties}>
              <button type="button" onClick={() => onJump(s.id)} aria-label={`${s.label}: ${s.detail}. Change`}>
                <span className="order-ready-step-icon"><s.icon /></span>
                <span className="min-w-0 flex-1 text-left"><span className="order-ready-step-label">{s.label}</span><span className="order-ready-step-detail">{s.detail}</span></span>
                <span className="order-ready-step-done"><Check /></span>
                <span className="order-ready-step-edit"><Pencil />Change</span>
              </button>
            </li>
          ))}
        </ul>
        {total ? <p className="order-ready-total"><span>{summary}</span><strong className="tabular">{total}</strong></p>
          : <p className="order-ready-total"><span>{summary}</span></p>}
      </div>
      <div className="order-modal-actions">
        <Button variant="ghost" onClick={onKeepEditing}>Keep editing</Button>
        <Button variant="primary" onClick={onView} autoFocus>View order<ArrowRight /></Button>
      </div>
    </Dialog>
  );
}

/* ================================================================ "Review your order" */

export function OrderReviewDialog({
  open, onOpenChange, onKeepEditing, onJump, sendsTo, quote, priced, trucks, transport, payment, paymentLabel, notes, shortBy,
  canSend, sending, onSend,
}: {
  open: boolean; onOpenChange: (open: boolean) => void; onKeepEditing: () => void; onJump: (section: OrderSection) => void;
  sendsTo: string; quote: Priced | undefined; priced: boolean; trucks: ReviewTruck[]; transport: string;
  /** The payment method's code (CREDIT, WALLET…) and its words; a retailer's order shows who pays instead. */
  payment: { code: string | null; label: string }; paymentLabel: string; notes: string; shortBy: number;
  canSend: boolean; sending: boolean; onSend: () => void;
}) {
  const [hovered, setHovered] = React.useState<string | null>(null);
  const [allTrucks, setAllTrucks] = React.useState(false);
  React.useEffect(() => { if (!open) { setHovered(null); setAllTrucks(false); } }, [open]);
  const total = quote ? toNumber(quote.total) : 0;
  const counted = useCountUp(total, open && !!quote);
  const products = (quote?.lines ?? []).filter((l) => l.kind !== "DELIVERY");
  const delivery = (quote?.lines ?? []).filter((l) => l.kind === "DELIVERY");
  const days = [...new Set(trucks.map((t) => t.day))];
  const places = [...new Set(trucks.map((t) => t.place))];
  const shown = allTrucks ? trucks : trucks.slice(0, 4);
  const PayIcon = (payment.code && PAY_ICON[payment.code]) || Wallet;

  return (
    <Dialog bare open={open} onOpenChange={onOpenChange} className="order-modal order-review-modal" title="Review your order">
      <header className="order-review-hero">
        <DialogClose className="order-modal-close" aria-label="Close"><X /></DialogClose>
        <p className="order-review-eyebrow"><ClipboardCheck />Order review</p>
        <DialogTitle className="order-review-title">Review your order</DialogTitle>
        <DialogDescription className="order-review-sub">{sendsTo}</DialogDescription>
        <dl className="order-review-figures">
          {priced ? <div className="is-total"><dt>Total incl. tax</dt><dd className="tabular" aria-label={quote ? money(quote.total) : undefined}>{quote ? money(counted) : "…"}</dd></div> : null}
          <div><dt>Load</dt><dd className="tabular">{quote ? `${number(quote.tonnes)} t` : "…"}</dd></div>
          <div><dt>Trucks</dt><dd className="tabular">{trucks.length}</dd></div>
          <div><dt>{days.length > 1 ? "Days" : trucks[0]?.atPlant ? "Collection" : "Delivery"}</dt><dd>{days.length > 1 ? `${days.length} days` : days[0] ?? "—"}</dd></div>
        </dl>
      </header>

      <div className="order-review-scroll scrollbar-thin">
        {shortBy > 0 ? (
          <p className="order-review-warning" role="note">
            This order is {money(shortBy)} over your available balance. After approval, payment or a credit decision from finance is required.
          </p>
        ) : null}

        <Section n={0} icon={PackageOpen} title="Cement" onChange={() => onJump("what")}>
          <ul className="order-review-products">
            {products.map((l) => {
              const bulk = l.uom === "TONNE";
              const carried = trucks.filter((t) => t.sku === l.sku).length;
              return (
                <li key={l.sku} data-active={hovered === l.sku} onMouseEnter={() => setHovered(l.sku)} onMouseLeave={() => setHovered(null)}>
                  <span className="order-review-product-icon" data-bulk={bulk} aria-hidden>{bulk ? <Truck /> : <PackageOpen />}</span>
                  <span className="min-w-0 flex-1">
                    <strong>{l.description}</strong>
                    <small>{qty(l.quantity, l.uom)} · {number(l.tonnes)} t · {truckCount(carried)}</small>
                  </span>
                  {priced ? <span className="order-review-amount"><strong className="tabular">{money(l.net)}</strong><small className="tabular">{money(l.unitPrice)} {bulk ? "a tonne" : "a bag"}</small></span> : null}
                </li>
              );
            })}
            {delivery.map((l) => (
              <li key={l.sku} className="is-service">
                <span className="order-review-product-icon" aria-hidden><MapPin /></span>
                <span className="min-w-0 flex-1"><strong>{l.description}</strong><small>{qty(l.quantity, "TONNE")} delivered</small></span>
                {priced ? <span className="order-review-amount"><strong className="tabular">{money(l.net)}</strong></span> : null}
              </li>
            ))}
          </ul>
        </Section>

        <Section n={1} icon={Truck} title="Trucks and schedule" aside={transport} onChange={() => onJump(trucks.some((t) => !t.atPlant) && places.length > 1 ? "where" : "when")}>
          <ul className="order-review-trucks">
            {shown.map((t) => (
              <li key={t.key} data-related={hovered === t.sku} data-dim={!!hovered && hovered !== t.sku}
                onMouseEnter={() => setHovered(t.sku)} onMouseLeave={() => setHovered(null)}>
                <div className="order-review-truck-art"><TruckPhoto bulk={t.bulk} company={t.company} registration={t.registration} /></div>
                <div className="order-review-truck-body">
                  <p className="order-review-truck-head"><span>Truck {t.n}</span><em>{t.load}</em></p>
                  <p className="order-review-truck-product" title={t.product}>{shortProduct(t.product)}</p>
                  <p className="order-review-chip"><CalendarDays />{t.day}</p>
                  <p className="order-review-chip">{t.atPlant ? <Factory /> : <MapPin />}{t.place}</p>
                  <p className="order-review-chip" data-tone={t.registration || t.company ? "set" : "later"}><Truck />{t.vehicle}</p>
                </div>
              </li>
            ))}
          </ul>
          {trucks.length > 4 ? (
            <button type="button" className="order-review-more" aria-expanded={allTrucks} onClick={() => setAllTrucks((v) => !v)}>
              {allTrucks ? "Show fewer trucks" : `Show all ${trucks.length} trucks`}<ChevronDown />
            </button>
          ) : null}
        </Section>

        <Section n={2} icon={PayIcon} title={paymentLabel} onChange={() => onJump("pay")}>
          <div className="order-review-pay">
            <p className="order-review-pay-method">{payment.label}</p>
            {priced && quote ? (
              <dl className="order-review-pricing">
                <div><dt>Before tax</dt><dd className="tabular">{money(quote.net)}</dd></div>
                <div><dt>VAT and levies</dt><dd className="tabular">{money(quote.tax)}</dd></div>
                <div className="is-total"><dt>Total including tax</dt><dd className="tabular">{money(quote.total)}</dd></div>
              </dl>
            ) : null}
          </div>
        </Section>

        {notes ? (
          <Section n={3} icon={NotebookPen} title="Notes for the plant" onChange={() => onJump("pay")}>
            <p className="order-review-notes">{notes}</p>
          </Section>
        ) : null}
      </div>

      <footer className="order-modal-actions order-review-actions">
        <p><ShieldCheck />Nothing is sent until you confirm.</p>
        <div>
          <Button variant="ghost" onClick={onKeepEditing}>Keep editing</Button>
          <Button variant="primary" disabled={!canSend} loading={sending} onClick={onSend}><Send />Confirm and send</Button>
        </div>
      </footer>
    </Dialog>
  );
}

function Section({ n, icon: Icon, title, aside, onChange, children }: {
  n: number; icon: LucideIcon; title: string; aside?: string; onChange: () => void; children: React.ReactNode;
}) {
  return (
    <section className="order-review-section" style={{ "--i": n } as React.CSSProperties} aria-label={title}>
      <div className="order-review-section-head">
        <span className="order-review-section-icon" aria-hidden><Icon /></span>
        <h3>{title}</h3>
        {aside ? <span className="order-review-aside">{aside}</span> : null}
        <button type="button" className="order-review-change" onClick={onChange} aria-label={`Change ${title.toLowerCase()}`}><Pencil />Change</button>
      </div>
      {children}
    </section>
  );
}
