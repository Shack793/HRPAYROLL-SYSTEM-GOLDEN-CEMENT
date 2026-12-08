"use client";

import { Badge, Button, relative, Segmented } from "@pms/ui";
import { ArrowUpRight, Hourglass, PackageCheck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { type CompanyOrder, tonnes } from "@/lib/company-stock";
import { shortDay, STATUS_META, type OrderStatus } from "@/lib/sales";
import { qty } from "@/lib/stock";

const SHOWN = 6;

/**
 * The orders against the plant's stock. Paid ones hold their cement until it loads, the next to load first. Orders not
 * paid yet are shown, newest first, but hold nothing: whoever pays first gets the cement.
 */
export function PlantOrders({ paid, unpaid, show, onShow }: {
  paid: CompanyOrder[]; unpaid: CompanyOrder[]; show: "paid" | "unpaid"; onShow: (s: "paid" | "unpaid") => void;
}) {
  const [all, setAll] = React.useState(false);
  React.useEffect(() => setAll(false), [show]);
  const list = show === "paid" ? paid : unpaid;
  const visible = all ? list : list.slice(0, SHOWN);
  if (!paid.length && !unpaid.length) return null;
  return (
    <section id="stock-orders" className="portal-panel scroll-mt-24" aria-label="Orders against the stock">
      <div className="portal-section-head">
        <div>
          <p className="portal-eyebrow">Orders against the stock</p>
          <h2>{show === "paid" ? "Set aside for paid orders" : "Ordered, not paid yet"}</h2>
          <p>{show === "paid" ? "These orders are paid (or approved on credit), so their cement is kept for them until it loads. The next to load is first."
            : "These orders take nothing from the stock until they are paid. Whoever pays first gets the cement."}</p>
        </div>
        <Segmented value={show} onChange={onShow}
          options={[{ value: "paid", label: "Paid", count: paid.length }, { value: "unpaid", label: "Not paid yet", count: unpaid.length }]} />
      </div>
      {list.length ? (
        <ul className="grid gap-3">
          {visible.map((o) => <OrderRow key={o.id} o={o} paid={show === "paid"} />)}
        </ul>
      ) : <p className="rounded-2xl bg-surface-2 px-4 py-6 text-center text-[13px] text-muted">{show === "paid" ? "No paid order is waiting to load." : "Every open order is paid."}</p>}
      {list.length > SHOWN ? (
        <div className="mt-3 flex justify-center">
          <Button size="sm" variant="ghost" onClick={() => setAll((a) => !a)}>{all ? "Show fewer" : `Show all ${list.length}`}</Button>
        </div>
      ) : null}
    </section>
  );
}

function OrderRow({ o, paid }: { o: CompanyOrder; paid: boolean }) {
  const meta = STATUS_META[o.status as OrderStatus];
  const when = paid
    ? o.scheduled_date ? `loads ${shortDay(o.scheduled_date)}` : o.requested_date ? `wanted ${shortDay(o.requested_date)}` : null
    : o.submitted_at ? `sent ${relative(o.submitted_at)}` : null;
  const review = o.status === "SUBMITTED";
  return (
    <li className="stock-arrival">
      <span className="stock-arrival-truck" aria-hidden>{paid ? <PackageCheck /> : <Hourglass />}</span>
      <div className="min-w-0 flex-1 basis-[220px]">
        <p className="text-[13.5px] font-semibold text-ink">{o.lines.map((l) => `${qty(l.quantity, l.uom)} ${l.name}`).join(" · ")}</p>
        <p className="flex flex-wrap items-center gap-x-1.5 gap-y-0.5 text-[12px] text-muted">
          <Link href={`/sales/orders/${o.id}`} className="font-mono text-fg hover:underline">{o.order_no}</Link>
          <span aria-hidden>·</span><span className="min-w-0 truncate">{o.customer_name}</span>
          {when ? <><span aria-hidden>·</span><span>{when}</span></> : null}
          {paid && o.trucks_left ? <><span aria-hidden>·</span><span>{o.trucks_left} truck{o.trucks_left === 1 ? "" : "s"} to load</span></> : null}
        </p>
      </div>
      <div className="ml-auto flex shrink-0 items-center gap-2.5">
        <span className="text-[12px] font-medium tabular text-muted">{tonnes(o.tonnes)}</span>
        {meta ? <Badge tone={meta.tone}>{meta.label}</Badge> : null}
        <Button size="sm" variant="ghost" asChild>
          <Link href={review ? `/sales/approvals?order=${o.id}` : `/sales/orders/${o.id}`}>{review ? "Review" : "Open"}<ArrowUpRight /></Link>
        </Button>
      </div>
    </li>
  );
}
