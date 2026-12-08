"use client";

import { cn, compactMoney } from "@pms/ui";
import * as React from "react";
import { OTHER, cents, sourceKey, type Flow, type Invoice, type Source } from "./plan";

/** Receipt colours in a fixed order (never cycled); receipts past the fourth and unexplained credit are neutral. */
const COLOURS = ["var(--chart-1)", "var(--chart-4)", "var(--chart-5)", "var(--chart-3)"];
export const sourceColour = (index: number) => COLOURS[index] ?? "var(--faint)";

const W = 680;
const NODE_W = 180;
const GAP = 8;
const MIN = 40;
const LEFT_X = 0;
const RIGHT_X = W - NODE_W;

type Node = { key: string; y: number; h: number };

/**
 * Where the money goes: each receipt's credit on the left, the invoices it pays on the right, a band for every
 * amount. Hover a receipt or an invoice to trace it; drag a receipt onto an invoice to pay that invoice from it
 * (or click a receipt, then click invoices).
 */
export function AllocationMap({ sources, invoices, flows, armed, onArm, onAssign, more }: {
  sources: Source[];
  invoices: Invoice[];
  flows: Flow[];
  armed: string | null;
  onArm: (key: string | null) => void;
  onAssign: (source: string, invoiceId: string) => void;
  more: number;
}) {
  const svg = React.useRef<SVGSVGElement>(null);
  const [hover, setHover] = React.useState<{ kind: "source" | "invoice"; key: string } | null>(null);
  const [drag, setDrag] = React.useState<{ source: string; x: number; y: number; moved: boolean } | null>(null);

  const totalLeft = sources.reduce((s, x) => s + cents(x.amount), 0);
  const inflow = (id: string) => flows.filter((f) => f.invoiceId === id).reduce((s, f) => s + f.cents, 0);
  const totalRight = invoices.reduce((s, i) => s + inflow(i.id), 0);
  const scale = 200 / Math.max(totalLeft, totalRight, 1);

  const left: Node[] = [];
  let y = 0;
  for (const s of sources) {
    const h = Math.max(MIN, cents(s.amount) * scale);
    left.push({ key: sourceKey(s), y, h });
    y += h + GAP;
  }
  const right: Node[] = [];
  let ry = 0;
  for (const i of invoices) {
    const h = Math.max(MIN, inflow(i.id) * scale);
    right.push({ key: i.id, y: ry, h });
    ry += h + GAP;
  }
  const H = Math.max(y, ry, 120) - GAP + 2;

  // Each band takes the next slice of its receipt (top-down) and of its invoice.
  const takenL = new Map<string, number>();
  const takenR = new Map<string, number>();
  const bands = flows.filter((f) => !f.source.startsWith(OTHER + ":short")).map((f) => {
    const l = left.find((n) => n.key === f.source);
    const r = right.find((n) => n.key === f.invoiceId);
    if (!l || !r) return null;
    const t = Math.max(1.5, f.cents * scale);
    const ly = l.y + (takenL.get(f.source) ?? 0);
    const ryy = r.y + (takenR.get(f.invoiceId) ?? 0);
    takenL.set(f.source, (takenL.get(f.source) ?? 0) + t);
    takenR.set(f.invoiceId, (takenR.get(f.invoiceId) ?? 0) + t);
    const x1 = LEFT_X + NODE_W;
    const x2 = RIGHT_X;
    const mx = (x1 + x2) / 2;
    const d = `M${x1},${ly} C${mx},${ly} ${mx},${ryy} ${x2},${ryy} L${x2},${ryy + t} C${mx},${ryy + t} ${mx},${ly + t} ${x1},${ly + t} Z`;
    return { f, d };
  }).filter(Boolean) as { f: Flow; d: string }[];

  const lit = (f: Flow) => !hover || (hover.kind === "source" ? f.source === hover.key : f.invoiceId === hover.key);
  const colourOf = (key: string) => {
    const i = sources.findIndex((s) => sourceKey(s) === key);
    return key === OTHER || i < 0 ? "var(--faint)" : sourceColour(i);
  };

  const toSvg = (e: React.PointerEvent) => {
    const m = svg.current?.getScreenCTM();
    if (!m) return { x: 0, y: 0 };
    const p = new DOMPoint(e.clientX, e.clientY).matrixTransform(m.inverse());
    return { x: p.x, y: p.y };
  };
  const invoiceAt = (p: { x: number; y: number }) => (p.x > RIGHT_X - 40 ? right.find((n) => p.y >= n.y - GAP / 2 && p.y <= n.y + n.h + GAP / 2)?.key : undefined);

  const onUp = (e: React.PointerEvent) => {
    if (!drag) return;
    const p = toSvg(e);
    const target = invoiceAt(p);
    if (drag.moved && target) onAssign(drag.source, target);
    else if (!drag.moved) onArm(armed === drag.source ? null : drag.source);
    setDrag(null);
  };

  const ghost = drag?.moved ? (() => {
    const l = left.find((n) => n.key === drag.source);
    if (!l) return null;
    const x1 = LEFT_X + NODE_W;
    const y1 = l.y + l.h / 2;
    const mx = (x1 + drag.x) / 2;
    return `M${x1},${y1} C${mx},${y1} ${mx},${drag.y} ${drag.x},${drag.y}`;
  })() : null;
  const dropTarget = drag?.moved ? invoiceAt({ x: drag.x, y: drag.y }) : undefined;

  return (
    <div className="relative">
      <svg ref={svg} viewBox={`0 0 ${W} ${H}`} className="w-full select-none" role="img"
        aria-label="Which receipt's credit pays which invoice"
        onPointerMove={(e) => { if (drag) { const p = toSvg(e); setDrag({ ...drag, x: p.x, y: p.y, moved: drag.moved || Math.abs(p.x - (LEFT_X + NODE_W / 2)) > 24 }); } }}
        onPointerUp={onUp} onPointerLeave={() => setDrag(null)}>
        {bands.map(({ f, d }) => (
          <path key={`${f.source}-${f.invoiceId}`} d={d} fill={colourOf(f.source)}
            className="transition-[fill-opacity] duration-200" fillOpacity={lit(f) ? 0.38 : 0.08}
            onPointerEnter={() => setHover({ kind: "invoice", key: f.invoiceId })} onPointerLeave={() => setHover(null)}>
            <title>{`${compactMoney(f.cents / 100)} → ${invoices.find((i) => i.id === f.invoiceId)?.invoiceNo ?? ""}`}</title>
          </path>
        ))}
        {ghost ? <path d={ghost} fill="none" stroke={colourOf(drag!.source)} strokeWidth={2} strokeDasharray="5 4" /> : null}

        {sources.map((s, idx) => {
          const n = left[idx];
          const key = sourceKey(s);
          const on = armed === key;
          const used = flows.filter((f) => f.source === key).reduce((a, f) => a + f.cents, 0);
          const rest = cents(s.amount) - used;
          return (
            <g key={key} transform={`translate(${LEFT_X},${n.y})`} className={cn(s.receiptId ? "cursor-grab" : "cursor-default", drag?.source === key && "cursor-grabbing")}
              onPointerDown={(e) => { if (!s.receiptId) return; (e.target as Element).setPointerCapture?.(e.pointerId); const p = toSvg(e); setDrag({ source: key, x: p.x, y: p.y, moved: false }); }}
              onPointerEnter={() => setHover({ kind: "source", key })} onPointerLeave={() => setHover(null)}>
              <rect width={NODE_W} height={n.h} rx={8} fill="var(--surface)" stroke={on ? colourOf(key) : "var(--border)"} strokeWidth={on ? 2 : 1} />
              <rect width={NODE_W} height={n.h} rx={8} fill={colourOf(key)} fillOpacity={0.07} />
              <rect width={NODE_W * Math.min(1, used / Math.max(1, cents(s.amount)))} height={n.h} rx={8} fill={colourOf(key)} fillOpacity={0.1} className="transition-[width] duration-300" />
              <rect width={4} height={n.h - 8} x={5} y={4} rx={2} fill={colourOf(key)} />
              <text x={16} y={17} className="fill-[var(--ink)] font-mono text-[12px]">{s.receiptNo ?? "Other credit"}</text>
              <text x={16} y={32} className="fill-[var(--muted)] text-[11.5px]">
                {compactMoney(cents(s.amount) / 100)}{used > 0 ? ` · ${rest > 0 ? `${compactMoney(rest / 100)} left` : "all used"}` : ""}
              </text>
            </g>
          );
        })}

        {invoices.map((i, idx) => {
          const n = right[idx];
          const paid = inflow(i.id);
          const bal = cents(i.balance);
          const pct = bal > 0 ? Math.min(1, paid / bal) : 0;
          const target = dropTarget === i.id || (armed && hover?.kind === "invoice" && hover.key === i.id);
          return (
            <g key={i.id} transform={`translate(${RIGHT_X},${n.y})`} className={armed ? "cursor-copy" : undefined}
              onPointerEnter={() => setHover({ kind: "invoice", key: i.id })} onPointerLeave={() => setHover(null)}
              onClick={() => { if (armed) onAssign(armed, i.id); }}>
              <rect width={NODE_W} height={n.h} rx={8} fill="var(--surface)" stroke={target ? "var(--accent)" : "var(--border)"} strokeWidth={target ? 2 : 1} />
              <rect x={8} y={n.h - 7} width={NODE_W - 16} height={3} rx={1.5} fill="var(--surface-3)" />
              <rect x={8} y={n.h - 7} width={(NODE_W - 16) * pct} height={3} rx={1.5} fill={pct >= 1 ? "var(--good)" : "var(--accent)"} className="transition-[width] duration-300" />
              <text x={10} y={17} className="fill-[var(--ink)] font-mono text-[12px]">{i.invoiceNo}</text>
              <text x={NODE_W - 10} y={17} textAnchor="end" className={cn("text-[11px]", i.daysOverdue > 0 ? "fill-[var(--bad)]" : "fill-[var(--faint)]")}>
                {i.claimNo ? "claim" : i.daysOverdue > 0 ? `${i.daysOverdue}d late` : "current"}
              </text>
              <text x={10} y={31} className="fill-[var(--muted)] text-[11.5px]">
                {paid > 0 ? `${compactMoney(paid / 100)} of ${compactMoney(bal / 100)}` : `${compactMoney(bal / 100)} open`}
              </text>
            </g>
          );
        })}
      </svg>
      {more > 0 ? <p className="mt-1 text-right text-[11.5px] text-faint">{more} more invoice{more === 1 ? "" : "s"} in the list below</p> : null}
    </div>
  );
}
