"use client";

import { Badge, cn, dateTime, LAYERS, time } from "@pms/ui";
import { Ban, CircleCheck, DoorOpen, Loader2, LogOut, PackageCheck, ScanLine, Search, Truck } from "lucide-react";
import { Popover } from "radix-ui";
import * as React from "react";
import { useApi } from "@/lib/api";
import { kg, OPS, qty, type SlipMatch } from "@/lib/operations";
import { SLIP_META } from "@/lib/sales";

const OPEN = ["ISSUED", "WEIGHED_IN", "LOADED", "HELD"];

/** Whether sales has cleared the load. The weighbridge and the gate see no money, only yes or no. */
const CLEARED = {
  yes: { label: "Cleared", className: "bg-good-soft text-good", icon: <CircleCheck className="size-3" /> },
  no: { label: "Not cleared", className: "bg-bad-soft text-bad", icon: <Ban className="size-3" /> },
};

/** The desk searching: the weighbridge loads trucks on their slip; the gate lets them in on it and out again. */
type Kind = "weighbridge" | "gate";
/** Where a slip stands for that desk. Only the gate sees trucks "inside": a slip with a gate pass is used there, in or out. */
type Stage = "open" | "inside" | "gone" | "cancelled";

function stageOf(m: SlipMatch, kind: Kind): Stage {
  if (kind === "gate" && m.pass) return m.pass.status === "ON_SITE" ? "inside" : "gone";
  if (OPEN.includes(m.slip.status)) return "open";
  return m.slip.status === "DISPATCHED" ? "gone" : "cancelled";
}

/** What the box is for: a loading slip, or (arrival clearance) the truck itself, one row per truck and picked by its plate. */
type By = "slip" | "vehicle";
const plateKey = (reg: string) => reg.replace(/[\s-]/g, "").toUpperCase();

const TITLES: Record<Kind, Record<Stage, string>> = {
  weighbridge: { open: "To load", inside: "Inside now", gone: "Already dispatched", cancelled: "Cancelled" },
  gate: { open: "To come in", inside: "Inside now", gone: "Already in and out", cancelled: "Cancelled" },
};

/**
 * The loading slip, searched as the operator types: part of the slip or order number, the truck, the customer or the driver.
 * Slips still to use come first, with whether they may go ahead now and whether sales cleared them; the gate then sees trucks
 * already inside on their pass, and both see slips already used, with when the truck left. Arrow keys and Enter pick.
 *
 * Enter picks the row the operator moved to with the arrow keys, or else the top match once the list answers what is in the box.
 * A scanner types the whole QR and presses Enter at once, never an arrow: with {@code onEnter} that scan is taken as typed,
 * never an older match still on screen.
 *
 * {@code by="vehicle"}: one row per truck, under where it stands now (inside, else with a slip to come in on, else gone), the
 * plate leading, and picking a row puts its plate in the box.
 */
export function SlipSearch({
  id, value, onChange, onPick, onEnter, onBlur, onOpenChange, invalid, kind = "weighbridge", by = "slip", inputRef, autoFocus, disabled,
  openOnFocus = true, maxLength, placeholder, className,
}: {
  id: string; value: string; onChange: (v: string) => void; onPick: (m: SlipMatch) => void; by?: By;
  /** Enter with no fresh match to pick: take the text as typed (a scanned QR, a full slip number). */
  onEnter?: (v: string) => void;
  onBlur?: () => void; onOpenChange?: (open: boolean) => void; invalid?: boolean; kind?: Kind;
  inputRef?: React.Ref<HTMLInputElement>; autoFocus?: boolean; disabled?: boolean;
  /** Open the list as soon as the box takes focus. Off where the box is focused on arrival, so the list waits for the operator. */
  openOnFocus?: boolean;
  maxLength?: number; placeholder?: string; className?: string;
}) {
  const [open, setOpen] = React.useState(false);
  const [cursor, setCursor] = React.useState(0);
  const [q, setQ] = React.useState(value.trim());
  React.useEffect(() => {
    const t = setTimeout(() => setQ(value.trim()), 180);
    return () => clearTimeout(t);
  }, [value]);
  React.useEffect(() => { if (disabled) setOpen(false); }, [disabled]);
  React.useEffect(() => { onOpenChange?.(open); }, [open, onOpenChange]);
  const res = useApi<SlipMatch[]>(open ? `${OPS}/${kind === "gate" ? "gate" : "weighbridge"}/slips` : null, { q }, { keepPrevious: true });
  const all = res.data ?? [];
  const vehicles = by === "vehicle";
  // By vehicle, a truck is listed once, where it stands now: inside, else with a slip to come in on, else gone.
  const best = new Map<string, SlipMatch>();
  if (vehicles) {
    const rank: Record<Stage, number> = { inside: 0, open: 1, gone: 2, cancelled: 3 };
    for (const m of all) {
      const key = m.slip.vehicleReg ? plateKey(m.slip.vehicleReg) : "";
      const held = best.get(key);
      if (key && (!held || rank[stageOf(m, kind)] < rank[stageOf(held, kind)])) best.set(key, m);
    }
  }
  const listed = (m: SlipMatch) => !vehicles || (!!m.slip.vehicleReg && best.get(plateKey(m.slip.vehicleReg)) === m);
  const stages = (["open", "inside", "gone", "cancelled"] as const).map((stage) => ({ stage, rows: all.filter((m) => stageOf(m, kind) === stage && listed(m)) }));
  const items = stages.flatMap((s) => s.rows);
  /** The list on screen answers what is in the box now, not an earlier search kept while the new one loads. */
  const fresh = !!res.data && !res.isPlaceholderData && q === value.trim();
  // By vehicle, a whole plate typed that is exactly one listed truck needs no list: the check beside the box answers. Closed once
  // per plate, so a click on the box opens the list again.
  const closedFor = React.useRef("");
  const whole = vehicles && fresh && items.length === 1 && !!items[0].slip.vehicleReg && plateKey(items[0].slip.vehicleReg) === plateKey(value);
  React.useEffect(() => {
    if (!whole) return;
    const key = plateKey(value);
    if (open && closedFor.current !== key) { closedFor.current = key; setOpen(false); }
  }, [whole, open, value]);
  /** The operator moved through the rows with the arrow keys since the last keystroke: Enter takes the row they are on. */
  const steered = React.useRef(false);
  /**
   * Where the mouse last really moved. A list opening under a resting mouse gets hover events with no movement; those must not
   * take the highlight from the keyboard, or Enter would pick the row under the mouse.
   */
  const pointer = React.useRef<{ x: number; y: number } | null>(null);
  const hover = (at: number) => (e: React.MouseEvent) => {
    const was = pointer.current;
    pointer.current = { x: e.clientX, y: e.clientY };
    const still = (e.movementX === 0 && e.movementY === 0) || (!!was && was.x === e.clientX && was.y === e.clientY);
    if (!still) setCursor(at);
  };
  const box = React.useRef<HTMLDivElement>(null);
  const listId = React.useId();
  React.useEffect(() => setCursor(0), [q]);

  const pick = (m: SlipMatch) => {
    onChange(vehicles && m.slip.vehicleReg ? m.slip.vehicleReg : m.slip.slipNo);
    onPick(m);
    setOpen(false);
  };
  const optionId = (m: SlipMatch) => `${listId}-${m.slip.id}`;
  const searching = res.isFetching && (!res.data || q !== value.trim());
  const title = (stage: Stage) => stage === "open" && !q ? (kind === "gate" ? "Expected at the gate" : "Released for loading") : TITLES[kind][stage];

  let offset = 0;
  const groups = stages.map(({ stage, rows }) => {
    const start = offset;
    offset += rows.length;
    return rows.length ? (
      <div key={stage} role="group" aria-label={title(stage)}>
        <p className="sticky top-0 z-[1] flex items-center justify-between bg-surface/95 px-2.5 pb-1 pt-2 text-[10.5px] font-semibold uppercase tracking-[0.08em] text-faint backdrop-blur">
          <span>{title(stage)}</span><span className="tabular">{rows.length}</span>
        </p>
        {rows.map((m, i) => <Option key={m.slip.id} id={optionId(m)} m={m} q={q} kind={kind} by={by} active={start + i === cursor} onHover={hover(start + i)} onPick={() => pick(m)} />)}
      </div>
    ) : null;
  });

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Anchor asChild>
        <div ref={box} className="relative">
          {vehicles ? <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
            : <ScanLine className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />}
          <input
            id={id} ref={inputRef} role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-invalid={invalid || undefined}
            aria-activedescendant={open && items[cursor] ? optionId(items[cursor]) : undefined}
            value={value} placeholder={placeholder ?? (vehicles ? "Vehicle number" : "Slip, order, truck or customer")} autoComplete="off" spellCheck={false}
            autoFocus={autoFocus} disabled={disabled} maxLength={maxLength}
            onFocus={() => { if (openOnFocus) setOpen(true); }}
            onClick={() => setOpen(true)}
            onBlur={onBlur}
            onChange={(e) => { steered.current = false; onChange(e.target.value); setOpen(true); }}
            onKeyDown={(e) => {
              if (e.key === "ArrowDown") { e.preventDefault(); steered.current = open; setOpen(true); setCursor((c) => Math.min(Math.max(0, items.length - 1), c + 1)); }
              else if (e.key === "ArrowUp") { e.preventDefault(); steered.current = open; setCursor((c) => Math.max(0, c - 1)); }
              else if (e.key === "Enter" && !e.metaKey && !e.ctrlKey) {
                if (open && (fresh || steered.current) && items[cursor]) { e.preventDefault(); pick(items[cursor]); }
                else if (onEnter) { e.preventDefault(); setOpen(false); onEnter(value); }
                else if (open && !fresh) e.preventDefault(); // the list is still catching up with the typing: never take an older match
              }
              else if (e.key === "Escape" && open) { e.preventDefault(); e.stopPropagation(); setOpen(false); }
              else if (e.key === "Tab") setOpen(false);
            }}
            className={cn("h-10 w-full rounded-lg border bg-surface pl-9 pr-9 font-mono text-[14px] text-fg shadow-[0_1px_1px_rgba(11,27,51,.04)] outline-none transition-[border,box-shadow] placeholder:font-sans placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-[var(--glow)] disabled:cursor-not-allowed disabled:opacity-60",
              invalid ? "border-bad" : "border-border-strong", className)}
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
          style={{ zIndex: LAYERS.popover, width: "var(--radix-popover-trigger-width)", minWidth: "min(440px, calc(100vw - 16px))", maxWidth: "calc(100vw - 16px)", maxHeight: "min(420px, var(--radix-popover-content-available-height))" }}
          className="slip-search-pop overflow-y-auto rounded-xl border border-border bg-surface p-1 shadow-pop outline-none">
          <div id={listId} role="listbox" aria-label={vehicles ? "Trucks" : "Loading slips"} aria-busy={!fresh || undefined}>
            {res.error && !res.data ? (
              <p className="px-3 py-6 text-center text-[13px] text-muted">
                {vehicles ? "The truck list could not load. Type the full vehicle number." : `The slip list could not load. ${kind === "gate" ? "Scan the QR or type the full slip number." : "Type the full slip number."}`}
              </p>
            ) : !res.data ? (
              <p className="flex items-center justify-center gap-2 px-3 py-6 text-[13px] text-muted"><Loader2 className="size-4 animate-spin" />Searching…</p>
            ) : !items.length ? (
              <p className="px-3 py-6 text-center text-[13px] text-muted">{q ? <>No {vehicles ? "truck" : "loading slip"} matches <span className="font-mono text-fg">{q}</span>.</> : kind === "gate" ? "No trucks expected." : "No trucks released for loading."}</p>
            ) : groups}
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

function Option({ id, m, q, kind, by, active, onHover, onPick }: {
  id: string; m: SlipMatch; q: string; kind: Kind; by: By; active: boolean; onHover: (e: React.MouseEvent) => void; onPick: () => void;
}) {
  const s = m.slip;
  const meta = SLIP_META[s.status as keyof typeof SLIP_META];
  const stage = stageOf(m, kind);
  const pass = m.pass ?? null;
  const pay = m.cleared == null || stage !== "open" ? null : CLEARED[m.cleared ? "yes" : "no"];
  const tile = {
    open: m.ready ? "bg-accent-soft text-accent-ink" : "bg-bad-soft text-bad", inside: "bg-accent-soft text-accent-ink",
    gone: "bg-good-soft text-good", cancelled: "bg-surface-3 text-faint",
  }[stage];
  return (
    <button id={id} type="button" role="option" aria-selected={active} onMouseMove={onHover} onMouseDown={(e) => e.preventDefault()} onClick={onPick}
      className={cn("slip-option grid w-full gap-1 rounded-lg px-2.5 py-2 text-left transition-colors", active ? "bg-surface-3" : "hover:bg-surface-2", stage === "cancelled" && "opacity-60")}>
      <span className="flex items-center gap-2">
        <span className={cn("grid size-6 shrink-0 place-items-center rounded-md [&_svg]:size-3.5", tile)}>
          {stage === "inside" ? <DoorOpen /> : stage === "gone" ? (pass ? <LogOut /> : <PackageCheck />) : <Truck />}
        </span>
        {by === "vehicle" ? <>
          <span className="font-mono text-[13px] font-semibold text-ink"><Mark text={s.vehicleReg ?? "No truck named"} q={q} reg /></span>
          <span className="min-w-0 flex-1 truncate font-mono text-[12px] text-muted"><Mark text={s.slipNo} q={q} /></span>
        </> : <>
          <span className="font-mono text-[13px] font-semibold text-ink"><Mark text={s.slipNo} q={q} /></span>
          <span className="min-w-0 flex-1 truncate font-mono text-[12px] text-muted"><Mark text={s.vehicleReg ?? "No truck named"} q={q} reg /></span>
        </>}
        {pay ? <span className={cn("inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold", pay.className)}>{pay.icon}{pay.label}</span> : null}
        {stage === "inside" ? <Badge tone="accent" dot={false}>Inside</Badge> : <Badge tone={meta?.tone ?? "neutral"} dot={false}>{meta?.label ?? s.status}</Badge>}
      </span>
      <span className="truncate pl-8 text-[12px] text-muted">
        <Mark text={s.customerName} q={q} /> · {qty(s.bagsLoaded && stage === "gone" ? s.bagsLoaded : s.quantity, s.uom)} · <Mark text={s.orderNo} q={q} />
      </span>
      {stage === "inside" && pass ? (
        <span className="truncate pl-8 text-[11.5px]">
          <span className="text-accent-ink">In at {time(pass.enteredAt)} on {pass.passNo}</span>
          <span className={pass.mayExit ? "text-good" : "text-muted"}> · {pass.mayExit ? "May leave" : pass.exitReason}</span>
        </span>
      ) : stage === "gone" && pass ? (
        <span className="truncate pl-8 text-[11.5px] text-good">
          Left {pass.exitedAt ? dateTime(pass.exitedAt) : "the plant"}{pass.exitRef ? ` · ${pass.exitRef}` : ""}
        </span>
      ) : stage === "gone" ? (
        <span className="truncate pl-8 text-[11.5px] text-good">
          Left {s.dispatchedAt ? dateTime(s.dispatchedAt) : "the plant"}{s.weighbridgeTicket ? ` · ${s.weighbridgeTicket}` : ""}{s.netKg ? ` · ${kg(s.netKg)} net` : ""}{s.invoiceNo ? ` · ${s.invoiceNo}` : ""}
        </span>
      ) : stage === "open" ? (
        <span className={cn("pl-8 text-[11.5px]", m.ready ? "truncate text-good" : "line-clamp-2 text-bad")}>
          {m.ready
            ? kind === "gate" ? m.late ? "Weighed in before the gate recorded it: record its entry" : "Ready to come in" : s.status === "ISSUED" ? "Ready to load" : `${meta?.label ?? "At the plant"}: ready for its next weight`
            : m.problem}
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
