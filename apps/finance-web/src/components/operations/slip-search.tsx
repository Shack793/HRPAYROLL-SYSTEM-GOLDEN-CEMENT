"use client";

import { Badge, cn, dateTime, LAYERS } from "@pms/ui";
import { Ban, CircleCheck, CreditCard, Loader2, PackageCheck, ScanLine, ShieldAlert, Truck } from "lucide-react";
import { Popover } from "radix-ui";
import * as React from "react";
import { useApi } from "@/lib/api";
import { kg, OPS, qty, type SlipMatch } from "@/lib/operations";
import { SLIP_META } from "@/lib/sales";

const OPEN = ["ISSUED", "WEIGHED_IN", "LOADED", "HELD"];

const PAY: Record<string, { label: string; className: string; icon: React.ReactNode }> = {
  PAID: { label: "Paid", className: "bg-good-soft text-good", icon: <CircleCheck className="size-3" /> },
  ON_CREDIT: { label: "On credit", className: "bg-accent-soft text-accent-ink", icon: <CreditCard className="size-3" /> },
  NOT_PAID: { label: "Not paid", className: "bg-bad-soft text-bad", icon: <Ban className="size-3" /> },
  ON_HOLD: { label: "On hold", className: "bg-bad-soft text-bad", icon: <ShieldAlert className="size-3" /> },
};

/**
 * The loading slip, searched as the operator types: part of the slip or order number, the truck, the customer or the driver.
 * Slips still to load come first, with whether they may load now and their payment; slips already dispatched follow, with
 * when they left and on which ticket. Arrow keys and Enter pick; a picked slip fills the truck and driver if they are blank.
 */
export function SlipSearch({ id, value, onChange, onPick, onBlur, invalid }: {
  id: string; value: string; onChange: (v: string) => void; onPick: (m: SlipMatch) => void; onBlur?: () => void; invalid?: boolean;
}) {
  const [open, setOpen] = React.useState(false);
  const [cursor, setCursor] = React.useState(0);
  const [q, setQ] = React.useState(value.trim());
  React.useEffect(() => {
    const t = setTimeout(() => setQ(value.trim()), 180);
    return () => clearTimeout(t);
  }, [value]);
  const res = useApi<SlipMatch[]>(open ? `${OPS}/weighbridge/slips` : null, { q }, { keepPrevious: true });
  const all = res.data ?? [];
  const toLoad = all.filter((m) => OPEN.includes(m.slip.status));
  const gone = all.filter((m) => m.slip.status === "DISPATCHED");
  const cancelled = all.filter((m) => m.slip.status === "CANCELLED");
  const items = [...toLoad, ...gone, ...cancelled];
  const box = React.useRef<HTMLDivElement>(null);
  const listId = React.useId();
  React.useEffect(() => setCursor(0), [q]);

  const pick = (m: SlipMatch) => {
    onChange(m.slip.slipNo);
    onPick(m);
    setOpen(false);
  };
  const optionId = (m: SlipMatch) => `${listId}-${m.slip.id}`;
  const searching = res.isFetching && (!res.data || q !== value.trim());

  const group = (title: string, rows: SlipMatch[], offset: number) => rows.length ? (
    <div role="group" aria-label={title}>
      <p className="sticky top-0 z-[1] flex items-center justify-between bg-surface/95 px-2.5 pb-1 pt-2 text-[10.5px] font-semibold uppercase tracking-[0.08em] text-faint backdrop-blur">
        <span>{title}</span><span className="tabular">{rows.length}</span>
      </p>
      {rows.map((m, i) => <Option key={m.slip.id} id={optionId(m)} m={m} q={q} active={offset + i === cursor} onHover={() => setCursor(offset + i)} onPick={() => pick(m)} />)}
    </div>
  ) : null;

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Anchor asChild>
        <div ref={box} className="relative">
          <ScanLine className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
          <input
            id={id} role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-invalid={invalid || undefined}
            aria-activedescendant={open && items[cursor] ? optionId(items[cursor]) : undefined}
            value={value} placeholder="Slip, order, truck or customer" autoComplete="off" spellCheck={false}
            onFocus={() => setOpen(true)}
            onClick={() => setOpen(true)}
            onBlur={onBlur}
            onChange={(e) => { onChange(e.target.value); setOpen(true); }}
            onKeyDown={(e) => {
              if (e.key === "ArrowDown") { e.preventDefault(); setOpen(true); setCursor((c) => Math.min(Math.max(0, items.length - 1), c + 1)); }
              else if (e.key === "ArrowUp") { e.preventDefault(); setCursor((c) => Math.max(0, c - 1)); }
              else if (e.key === "Enter" && open && items[cursor] && !e.metaKey && !e.ctrlKey) { e.preventDefault(); pick(items[cursor]); }
              else if (e.key === "Escape" && open) { e.preventDefault(); e.stopPropagation(); setOpen(false); }
              else if (e.key === "Tab") setOpen(false);
            }}
            className={cn("h-10 w-full rounded-lg border bg-surface pl-9 pr-9 font-mono text-[14px] text-fg shadow-[0_1px_1px_rgba(11,27,51,.04)] outline-none transition-[border,box-shadow] placeholder:font-sans placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-[var(--glow)]",
              invalid ? "border-bad" : "border-border-strong")}
          />
          {searching ? <Loader2 className="absolute right-3 top-1/2 size-4 -translate-y-1/2 animate-spin text-faint" aria-hidden="true" /> : null}
        </div>
      </Popover.Anchor>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} collisionPadding={8} hideWhenDetached
          onOpenAutoFocus={(e) => e.preventDefault()}
          onCloseAutoFocus={(e) => e.preventDefault()}
          onInteractOutside={(e) => { if (box.current?.contains(e.target as Node)) e.preventDefault(); }}
          onEscapeKeyDown={(e) => e.stopPropagation()}
          style={{ zIndex: LAYERS.popover, width: "var(--radix-popover-trigger-width)", maxWidth: "calc(100vw - 16px)", maxHeight: "min(420px, var(--radix-popover-content-available-height))" }}
          className="slip-search-pop overflow-y-auto rounded-xl border border-border bg-surface p-1 shadow-pop outline-none">
          <div id={listId} role="listbox" aria-label="Loading slips">
            {!res.data ? (
              <p className="flex items-center justify-center gap-2 px-3 py-6 text-[13px] text-muted"><Loader2 className="size-4 animate-spin" />Searching…</p>
            ) : !items.length ? (
              <p className="px-3 py-6 text-center text-[13px] text-muted">{q ? <>No loading slip matches <span className="font-mono text-fg">{q}</span>.</> : "No trucks released for loading."}</p>
            ) : (
              <>
                {group(q ? "To load" : "Released for loading", toLoad, 0)}
                {group("Already dispatched", gone, toLoad.length)}
                {group("Cancelled", cancelled, toLoad.length + gone.length)}
              </>
            )}
          </div>
          {items.length ? (
            <p className="flex items-center gap-3 border-t border-border px-2.5 pb-1 pt-2 text-[11px] text-faint">
              <span><kbd className="font-sans">↑↓</kbd> move</span><span><kbd className="font-sans">↵</kbd> choose</span><span><kbd className="font-sans">Esc</kbd> close</span>
            </p>
          ) : null}
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

function Option({ id, m, q, active, onHover, onPick }: { id: string; m: SlipMatch; q: string; active: boolean; onHover: () => void; onPick: () => void }) {
  const s = m.slip;
  const meta = SLIP_META[s.status as keyof typeof SLIP_META];
  const gone = s.status === "DISPATCHED";
  const open = OPEN.includes(s.status);
  const pay = m.payment ? PAY[m.payment] : null;
  return (
    <button id={id} type="button" role="option" aria-selected={active} onMouseEnter={onHover} onMouseDown={(e) => e.preventDefault()} onClick={onPick}
      className={cn("slip-option grid w-full gap-1 rounded-lg px-2.5 py-2 text-left transition-colors", active ? "bg-surface-3" : "hover:bg-surface-2", !open && !gone && "opacity-60")}>
      <span className="flex items-center gap-2">
        <span className={cn("grid size-6 shrink-0 place-items-center rounded-md [&_svg]:size-3.5",
          gone ? "bg-good-soft text-good" : open ? (m.ready ? "bg-accent-soft text-accent-ink" : "bg-bad-soft text-bad") : "bg-surface-3 text-faint")}>
          {gone ? <PackageCheck /> : <Truck />}
        </span>
        <span className="font-mono text-[13px] font-semibold text-ink"><Mark text={s.slipNo} q={q} /></span>
        <span className="min-w-0 flex-1 truncate font-mono text-[12px] text-muted"><Mark text={s.vehicleReg ?? "No truck named"} q={q} reg /></span>
        {pay && open ? <span className={cn("inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold", pay.className)}>{pay.icon}{pay.label}</span> : null}
        <Badge tone={meta?.tone ?? "neutral"} dot={false}>{meta?.label ?? s.status}</Badge>
      </span>
      <span className="truncate pl-8 text-[12px] text-muted">
        <Mark text={s.customerName} q={q} /> · {qty(s.bagsLoaded && gone ? s.bagsLoaded : s.quantity, s.uom)} · <Mark text={s.orderNo} q={q} />
      </span>
      {gone ? (
        <span className="truncate pl-8 text-[11.5px] text-good">
          Left {s.dispatchedAt ? dateTime(s.dispatchedAt) : "the plant"}{s.weighbridgeTicket ? ` · ${s.weighbridgeTicket}` : ""}{s.netKg ? ` · ${kg(s.netKg)} net` : ""}{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}
        </span>
      ) : open ? (
        <span className={cn("truncate pl-8 text-[11.5px]", m.ready ? "text-good" : "text-bad")}>
          {m.ready ? (s.status === "ISSUED" ? "Ready to load" : `${meta?.label ?? "At the plant"}: ready for its next weight`) : m.problem}
        </span>
      ) : null}
    </button>
  );
}

/** The part of a value that matches what was typed, picked out. Registrations match without their spaces and dashes. */
function Mark({ text, q, reg }: { text: string; q: string; reg?: boolean }) {
  if (!q) return <>{text}</>;
  const norm = (v: string) => (reg ? v.replace(/[\s-]/g, "") : v).toLowerCase();
  const needle = norm(q);
  if (!needle) return <>{text}</>;
  if (!reg) {
    const at = text.toLowerCase().indexOf(needle);
    if (at < 0) return <>{text}</>;
    return <>{text.slice(0, at)}<mark className="rounded-[3px] bg-accent-soft px-0.5 text-accent-ink">{text.slice(at, at + needle.length)}</mark>{text.slice(at + needle.length)}</>;
  }
  // Map the match in the squeezed registration back onto the characters shown.
  const kept: number[] = [];
  for (let i = 0; i < text.length; i++) if (!/[\s-]/.test(text[i])) kept.push(i);
  const at = norm(text).indexOf(needle);
  if (at < 0) return <>{text}</>;
  const from = kept[at], to = kept[at + needle.length - 1] + 1;
  return <>{text.slice(0, from)}<mark className="rounded-[3px] bg-accent-soft px-0.5 text-accent-ink">{text.slice(from, to)}</mark>{text.slice(to)}</>;
}
