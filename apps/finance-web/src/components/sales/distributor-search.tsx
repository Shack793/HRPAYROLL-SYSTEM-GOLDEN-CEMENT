"use client";

import { Badge, cn, humanize, LAYERS } from "@pms/ui";
import { Check, ChevronsUpDown, Search } from "lucide-react";
import { Popover } from "radix-ui";
import * as React from "react";

export type DistributorOption = { id: string; name: string; code: string; accountType?: string | null };

const plain = (s: string) => s.toLowerCase().replace(/[^a-z0-9]/g, "");
const digits = (s: string) => s.replace(/\D/g, "").replace(/^0+/, "");

/**
 * Best matches first: the distributor ID (CUS-00012, "cus12" or just "12"), then names that start with the text,
 * then names that contain it anywhere.
 */
export function matchDistributors(list: DistributorOption[], query: string, limit = 50): DistributorOption[] {
  const q = query.trim();
  if (!q) return list.slice(0, limit);
  const p = plain(q), n = /^(cus)?[-\s]?\d+$/i.test(q) ? digits(q) : "";
  const scored = list.flatMap((d) => {
    const code = plain(d.code), name = d.name.toLowerCase();
    let score = -1;
    if (n && digits(d.code) === n) score = 0;
    else if (code === p) score = 0;
    else if (name.startsWith(q.toLowerCase())) score = 1;
    else if (name.split(/\s+/).some((w) => w.startsWith(q.toLowerCase()))) score = 2;
    else if (plain(d.name).includes(p)) score = 3;
    else if (p.length >= 3 && code.includes(p)) score = 4;
    return score < 0 ? [] : [{ d, score }];
  });
  return scored.sort((a, b) => a.score - b.score || a.d.name.localeCompare(b.d.name)).slice(0, limit).map((x) => x.d);
}

/** Staff pick a distributor by typing the name or the ID the system gave them; arrow keys and Enter pick. */
export function DistributorSearch({ options, value, onChange, autoFocus }: {
  options: DistributorOption[];
  value: string | null;
  onChange: (id: string) => void;
  autoFocus?: boolean;
}) {
  const [open, setOpen] = React.useState(false);
  const [q, setQ] = React.useState("");
  const [cursor, setCursor] = React.useState(0);
  const box = React.useRef<HTMLDivElement>(null);
  const listId = React.useId();
  const current = options.find((o) => o.id === value) ?? null;
  const items = React.useMemo(() => matchDistributors(options, q), [options, q]);
  React.useEffect(() => setCursor(0), [q]);

  const pick = (d: DistributorOption) => { onChange(d.id); setOpen(false); setQ(""); };

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Anchor asChild>
        <div ref={box} className="relative">
          {current && !open ? (
            <button type="button" onClick={() => setOpen(true)} aria-label={`Distributor: ${current.name}, ${current.code}. Change`}
              className="flex h-11 w-full items-center gap-2.5 rounded-lg border border-border bg-surface px-3 text-left text-[14px] shadow-[0_1px_1px_rgba(11,27,51,.03)] hover:border-border-strong">
              <span className="rounded-md bg-surface-3 px-1.5 py-0.5 font-mono text-[12px] text-muted">{current.code}</span>
              <span className="min-w-0 flex-1 truncate font-medium text-fg">{current.name}</span>
              {current.accountType ? <Badge tone={current.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>{humanize(current.accountType)}</Badge> : null}
              <ChevronsUpDown className="size-4 text-faint" />
            </button>
          ) : (
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
              <input
                role="combobox" aria-label="Distributor" aria-expanded={open} aria-controls={listId} aria-autocomplete="list"
                aria-activedescendant={open && items[cursor] ? `${listId}-${items[cursor].id}` : undefined}
                autoFocus={autoFocus || open} value={q} autoComplete="off"
                onFocus={() => setOpen(true)}
                onChange={(e) => { setQ(e.target.value); setOpen(true); }}
                onKeyDown={(e) => {
                  if (e.key === "ArrowDown" && items.length) { e.preventDefault(); setOpen(true); setCursor((c) => Math.min(items.length - 1, c + 1)); }
                  else if (e.key === "ArrowUp") { e.preventDefault(); setCursor((c) => Math.max(0, c - 1)); }
                  else if (e.key === "Enter" && items[cursor]) { e.preventDefault(); pick(items[cursor]); }
                  else if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); setOpen(false); }
                }}
                placeholder="Distributor name or ID, e.g. CUS-00012"
                className="h-11 w-full rounded-lg border border-border bg-surface pl-9 pr-3 text-[14px] text-fg outline-none placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-accent/15"
              />
            </div>
          )}
        </div>
      </Popover.Anchor>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} collisionPadding={8} hideWhenDetached
          onOpenAutoFocus={(e) => e.preventDefault()} onCloseAutoFocus={(e) => e.preventDefault()}
          onInteractOutside={(e) => { if (box.current?.contains(e.target as Node)) e.preventDefault(); }}
          onEscapeKeyDown={(e) => e.stopPropagation()}
          style={{ zIndex: LAYERS.popover, width: "var(--radix-popover-trigger-width)", maxWidth: "calc(100vw - 16px)", maxHeight: "min(340px, var(--radix-popover-content-available-height))" }}
          className="overflow-y-auto rounded-xl border border-border bg-surface p-1 shadow-pop outline-none animate-in fade-in-0 slide-in-from-top-1">
          <div id={listId} role="listbox" aria-label="Distributors">
            {items.length === 0 ? (
              <p className="px-3 py-6 text-center text-[13px] text-muted">No distributor matches “{q}”.</p>
            ) : items.map((d, i) => (
              <button id={`${listId}-${d.id}`} key={d.id} role="option" aria-selected={i === cursor} type="button"
                onMouseEnter={() => setCursor(i)} onClick={() => pick(d)}
                className={cn("flex w-full items-center gap-3 rounded-lg px-2.5 py-2 text-left", i === cursor && "bg-surface-3")}>
                <span className="w-[84px] shrink-0 font-mono text-[12px] text-muted">{d.code}</span>
                <span className="min-w-0 flex-1 truncate text-[13.5px] font-medium text-fg">{d.name}</span>
                {d.accountType ? <Badge tone={d.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>{humanize(d.accountType)}</Badge> : null}
                {value === d.id ? <Check className="size-4 text-accent" /> : null}
              </button>
            ))}
          </div>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}
