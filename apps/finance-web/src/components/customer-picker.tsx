"use client";

import type { CustomerView } from "@pms/api-client";
import { Badge, cn, humanize, LAYERS } from "@pms/ui";
import { Check, ChevronsUpDown, Search } from "lucide-react";
import * as React from "react";
import { Popover } from "radix-ui";
import { useApi, type Paged } from "@/lib/api";

export type PickedCustomer = { id: string; name: string; code: string; accountType?: string };

/** Type a name, code or TIN; arrow keys and Enter pick. Shows the account type so a cash customer isn't billed on credit. */
export function CustomerPicker({ value, onChange, placeholder = "Search customers…", accountTypes, autoFocus }: {
  value: PickedCustomer | null;
  onChange: (c: PickedCustomer | null) => void;
  placeholder?: string;
  accountTypes?: string[];
  autoFocus?: boolean;
}) {
  const [open, setOpen] = React.useState(false);
  const [q, setQ] = React.useState("");
  const [cursor, setCursor] = React.useState(0);
  const deferred = React.useDeferredValue(q);
  const { data, isFetching } = useApi<Paged<CustomerView>>(open ? "/api/v1/customers" : null, { q: deferred, size: 8, status: "ACTIVE" }, { keepPrevious: true });
  const items = (data?.items ?? []).filter((c) => !accountTypes || accountTypes.includes(c.accountType ?? ""));
  const box = React.useRef<HTMLDivElement>(null);

  const listId = React.useId();

  React.useEffect(() => setCursor(0), [deferred]);

  const pick = (c: CustomerView) => {
    onChange({ id: c.id!, name: c.name!, code: c.code!, accountType: c.accountType });
    setOpen(false);
    setQ("");
  };

  return (
    <Popover.Root open={open} onOpenChange={setOpen}>
      <Popover.Anchor asChild>
        <div ref={box} className="relative">
      {value && !open ? (
        <button type="button" onClick={() => setOpen(true)}
          className="flex h-10 w-full items-center gap-2 rounded-lg border border-border bg-surface px-3 text-left text-[14px] shadow-[0_1px_1px_rgba(11,27,51,.03)] hover:border-border-strong">
          <span className="font-mono text-[12px] text-muted">{value.code}</span>
          <span className="min-w-0 flex-1 truncate font-medium text-fg">{value.name}</span>
          {value.accountType ? <Badge tone={value.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>{humanize(value.accountType)}</Badge> : null}
          <ChevronsUpDown className="size-4 text-faint" />
        </button>
      ) : (
        <div className="relative">
          <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-faint" />
          <input
            role="combobox" aria-expanded={open} aria-controls={listId} aria-autocomplete="list" aria-activedescendant={open && items[cursor] ? `${listId}-${items[cursor].id}` : undefined}
            autoFocus={autoFocus || open}
            value={q}
            onFocus={() => setOpen(true)}
            onChange={(e) => { setQ(e.target.value); setOpen(true); }}
            onKeyDown={(e) => {
              if (e.key === "ArrowDown" && items.length) { e.preventDefault(); setOpen(true); setCursor((c) => Math.min(items.length - 1, c + 1)); }
              else if (e.key === "ArrowUp") { e.preventDefault(); setCursor((c) => Math.max(0, c - 1)); }
              else if (e.key === "Enter" && items[cursor]) { e.preventDefault(); pick(items[cursor]); }
              else if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); setOpen(false); }
            }}
            placeholder={placeholder}
            className="h-10 w-full rounded-lg border border-border bg-surface pl-9 pr-3 text-[14px] text-fg outline-none placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-accent/15"
          />
        </div>
      )}
        </div>
      </Popover.Anchor>
      <Popover.Portal>
        <Popover.Content align="start" sideOffset={6} collisionPadding={8} hideWhenDetached
          onOpenAutoFocus={(event) => event.preventDefault()}
          onCloseAutoFocus={(event) => event.preventDefault()}
          onInteractOutside={(event) => { if (box.current?.contains(event.target as Node)) event.preventDefault(); }}
          onEscapeKeyDown={(event) => event.stopPropagation()}
          style={{ zIndex: LAYERS.popover, width: "var(--radix-popover-trigger-width)", maxWidth: "calc(100vw - 16px)", maxHeight: "min(320px, var(--radix-popover-content-available-height))" }}
          className="overflow-y-auto rounded-xl border border-border bg-surface p-1 shadow-pop outline-none animate-in fade-in-0 slide-in-from-top-1">
          <div id={listId} role="listbox" aria-label="Distributors">
          {items.length === 0 ? (
            <p className="px-3 py-6 text-center text-[13px] text-muted">{isFetching ? "Searching…" : "No active customer matches."}</p>
          ) : items.map((c, i) => (
            <button id={`${listId}-${c.id}`} key={c.id} role="option" aria-selected={i === cursor} type="button" onMouseEnter={() => setCursor(i)} onClick={() => pick(c)}
              className={cn("flex w-full items-center gap-3 rounded-lg px-2.5 py-2 text-left", i === cursor && "bg-surface-3")}>
              <span className="w-[76px] shrink-0 font-mono text-[12px] text-muted">{c.code}</span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-[13.5px] font-medium text-fg">{c.name}</span>
                <span className="block truncate text-[11.5px] text-faint">{humanize(c.segment)} · {c.region ?? "—"}</span>
              </span>
              <Badge tone={c.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>{humanize(c.accountType)}</Badge>
              {value?.id === c.id ? <Check className="size-4 text-accent" /> : null}
            </button>
          ))}
          </div>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}
