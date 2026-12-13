"use client";

import { Badge, cn, dateTime, toNumber } from "@pms/ui";
import { Scale } from "lucide-react";
import * as React from "react";
import { MiniTable, Section } from "@/components/toolbar";
import { qty, type SlipView } from "@/lib/sales";

type Weighable = Pick<SlipView, "tareKg" | "grossKg" | "netKg">;

/** A weight in kilograms, e.g. "34,980 kg". */
export function kg(v: string | number | null | undefined): string {
  return `${toNumber(v ?? 0).toLocaleString("en-GH", { maximumFractionDigits: 0 })} kg`;
}

/** Kilograms read as tonnes, e.g. "34.98 t". */
export function tonnesOfKg(v: string | number | null | undefined): string {
  return `${(toNumber(v ?? 0) / 1000).toLocaleString("en-GH", { minimumFractionDigits: 2, maximumFractionDigits: 2 })} t`;
}

/** Tonnes as written on an order, e.g. "35 t" or "3.75 t". */
function tonnes(v: number): string {
  return `${v.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t`;
}

/** The weighbridge weighed this truck empty and full, so its cement weight is measured, not the slip's plan. */
export function weighedFull(s: Weighable): boolean {
  return s.grossKg != null && s.tareKg != null && s.netKg != null;
}

/** A truck that left without the weighbridge: what the system holds is the slip's planned weight. */
export function leftUnweighed(s: Weighable & Pick<SlipView, "status">): boolean {
  return !weighedFull(s) && (s.status === "DISPATCHED" || s.netKg != null);
}

/** Every truck of an order with its weighbridge weights: empty, full and the cement between them. */
export function WeighbridgeSection({ slips, className }: { slips: SlipView[]; className?: string }) {
  const trucks = slips.filter((s) => s.status !== "CANCELLED");
  if (!trucks.some((s) => s.weighedInAt || s.tareKg != null || s.status === "DISPATCHED")) return null;
  const ordered = trucks.reduce((sum, s) => sum + toNumber(s.tonnes), 0);
  const done = trucks.filter(weighedFull);
  const weighed = done.reduce((sum, s) => sum + toNumber(s.netKg) / 1000, 0);
  const plannedForDone = done.reduce((sum, s) => sum + toNumber(s.tonnes), 0);
  const diff = Math.round((weighed - plannedForDone) * 100) / 100;
  const unweighed = trucks.filter(leftUnweighed).length;
  const all = done.length === trucks.length;
  return (
    <Section title={<span className="inline-flex items-center gap-1.5"><Scale className="size-3.5" />Weighbridge</span>} className={className}>
      <div className="grid grid-cols-3 overflow-hidden rounded-xl border border-border bg-surface">
        <Fact label="Ordered" value={tonnes(ordered)} sub={`${trucks.length} ${trucks.length === 1 ? "truck" : "trucks"}`} />
        <Fact label={all ? "Weighed" : "Weighed so far"} value={done.length ? tonnes(weighed) : "—"}
          sub={`${done.length} of ${trucks.length} ${trucks.length === 1 ? "truck" : "trucks"}${unweighed ? ` · ${unweighed} not weighed` : ""}`} />
        <Fact label="Difference" value={!done.length ? "—" : diff === 0 ? "Exact" : `${diff > 0 ? "+" : "−"}${tonnes(Math.abs(diff))}`}
          sub={!done.length ? "After the first truck" : diff === 0 ? "Same as ordered" : diff > 0 ? "More than ordered" : "Less than ordered"}
          tone={done.length && Math.abs(diff) >= 0.5 ? "warn" : undefined} />
      </div>
      <MiniTable rows={trucks} pageSize={20} cols={[
        { h: "Truck", c: (s) => <div><p className="font-mono text-[12.5px] font-semibold text-ink">{s.vehicleReg ?? "—"}</p><p className="text-[11.5px] text-faint">{s.slipNo} · {qty(s.bagsLoaded && s.uom === "BAG" ? s.bagsLoaded : s.quantity, s.uom)}</p></div> },
        { h: "Weighing", c: (s) => s.weighbridgeTicket ? <span className="font-mono text-[12px]">{s.weighbridgeTicket}</span> : <span className="text-faint">—</span> },
        { h: "Empty", right: true, c: (s) => s.tareKg != null ? kg(s.tareKg) : <span className="text-faint">—</span> },
        { h: "Full", right: true, c: (s) => s.grossKg != null ? kg(s.grossKg) : s.status === "WEIGHED_IN" || s.status === "LOADED" ? <span className="text-accent-ink">Loading</span> : <span className="text-faint">—</span> },
        { h: "Cement (net)", right: true, c: (s) => <CementWeight s={s} /> },
        { h: "Left the plant", c: (s) => s.dispatchedAt ? <span className="whitespace-nowrap text-[12.5px]">{dateTime(s.dispatchedAt)}</span>
          : s.status === "HELD" ? <Badge tone="bad">Held</Badge> : s.weighedInAt ? <span className="text-[12.5px] text-muted">At the plant</span> : <span className="text-[12.5px] text-faint">Not yet</span> },
      ]} />
    </Section>
  );
}

/** The cement on one truck: the weighbridge's net weight, or plainly "Not weighed" with the slip's plan. */
export function CementWeight({ s }: { s: SlipView }) {
  if (weighedFull(s)) {
    return <div><p className="font-semibold text-ink">{kg(s.netKg)}</p><p className="text-[11.5px] text-faint">{tonnesOfKg(s.netKg)}</p></div>;
  }
  if (leftUnweighed(s)) {
    return <div className="grid justify-items-end gap-0.5"><Badge tone="warn">Not weighed</Badge><p className="text-[11.5px] text-faint">planned {tonnes(toNumber(s.tonnes))}</p></div>;
  }
  return <span className="text-faint">—</span>;
}

function Fact({ label, value, sub, tone }: { label: string; value: React.ReactNode; sub: string; tone?: "warn" }) {
  return (
    <div className="grid gap-0.5 border-r border-border px-4 py-3 last:border-r-0">
      <p className="text-[11.5px] font-semibold uppercase tracking-[0.06em] text-faint">{label}</p>
      <p className={cn("text-[19px] font-semibold leading-tight tabular", tone === "warn" ? "text-warn" : "text-ink")}>{value}</p>
      <p className="text-[11.5px] text-muted">{sub}</p>
    </div>
  );
}

/** A billed invoice line as the API sends it, with what billing kept from the weighbridge. */
type BilledLine = { tonnes?: unknown; truck?: unknown; vehicle?: unknown; weighbridge_ticket?: unknown; net_kg?: unknown };

/** Under a billed cement line: the cement the weighbridge weighed on that truck, its ticket and truck, or "Not weighed". */
export function BilledWeight({ line }: { line: BilledLine }) {
  if (!line.truck || line.tonnes == null) return null;
  const truck = line.vehicle ? ` · truck ${String(line.vehicle)}` : "";
  return line.net_kg != null ? (
    <p className="mt-0.5 inline-flex flex-wrap items-center gap-x-1 text-[11.5px] text-muted">
      <Scale className="size-3 text-accent" /><span className="font-semibold tabular text-fg">{kg(line.net_kg as string)}</span> weighed
      {line.weighbridge_ticket ? <span>· weighing <span className="font-mono">{String(line.weighbridge_ticket)}</span></span> : null}<span>{truck}</span>
    </p>
  ) : <p className="mt-0.5 text-[11.5px] text-warn">Not weighed{truck}</p>;
}
