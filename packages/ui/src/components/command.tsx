"use client";

import { Command as Cmdk } from "cmdk";
import { CornerDownLeft, Search } from "lucide-react";
import { Dialog as D } from "radix-ui";
import * as React from "react";
import { cn } from "../lib/cn";
import { LAYERS } from "../lib/layers";
import { Kbd } from "./primitives";

export type CommandItem = {
  id: string;
  group: string;
  label: string;
  hint?: string;
  icon?: React.ReactNode;
  keywords?: string[];
  onSelect: () => void;
};

/**
 * ⌘K. Finds pages, records (invoices, customers) and actions in one box. Records come from
 * {@code onSearch}, called as the person types.
 */
export function CommandPalette({ open, onOpenChange, items, onSearch, placeholder = "Search invoices, customers, pages and actions…" }: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  items: CommandItem[];
  onSearch?: (q: string) => Promise<CommandItem[]>;
  placeholder?: string;
}) {
  const [query, setQuery] = React.useState("");
  const [found, setFound] = React.useState<CommandItem[]>([]);

  React.useEffect(() => {
    if (!onSearch || query.trim().length < 2) {
      setFound([]);
      return;
    }
    const t = setTimeout(() => onSearch(query.trim()).then(setFound).catch(() => setFound([])), 180);
    return () => clearTimeout(t);
  }, [query, onSearch]);

  React.useEffect(() => {
    if (!open) setQuery("");
  }, [open]);

  const all = [...found, ...items];
  const groups = Array.from(new Set(all.map((i) => i.group)));

  return (
    <D.Root open={open} onOpenChange={onOpenChange}>
      <D.Portal>
        <D.Overlay style={{ zIndex: LAYERS.command }} className="fixed inset-0 z-[70] bg-[rgba(9,13,19,.45)] backdrop-blur-[3px] data-[state=open]:animate-in data-[state=open]:fade-in-0" />
        <D.Content style={{ zIndex: LAYERS.command }} className="fixed left-1/2 top-[14vh] z-[70] w-[calc(100vw-32px)] max-w-[640px] -translate-x-1/2 overflow-hidden rounded-2xl border border-border bg-surface shadow-pop outline-none data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=open]:zoom-in-[0.98]">
          <D.Title className="sr-only">Search and commands</D.Title>
          <D.Description className="sr-only">Type to find a page, a record or an action</D.Description>
          <Cmdk shouldFilter loop className="flex flex-col">
            <div className="flex items-center gap-3 border-b border-border px-4">
              <Search className="size-4 text-faint" />
              <Cmdk.Input value={query} onValueChange={setQuery} placeholder={placeholder}
                className="h-14 flex-1 bg-transparent text-[15px] text-fg outline-none placeholder:text-faint" />
              <Kbd>esc</Kbd>
            </div>
            <Cmdk.List className="max-h-[56vh] overflow-y-auto p-2 scrollbar-thin">
              <Cmdk.Empty className="px-3 py-10 text-center text-[13px] text-muted">Nothing matches “{query}”.</Cmdk.Empty>
              {groups.map((g) => (
                <Cmdk.Group key={g} heading={g}
                  className="[&_[cmdk-group-heading]]:px-2 [&_[cmdk-group-heading]]:pb-1 [&_[cmdk-group-heading]]:pt-3 [&_[cmdk-group-heading]]:text-[11px] [&_[cmdk-group-heading]]:font-semibold [&_[cmdk-group-heading]]:uppercase [&_[cmdk-group-heading]]:tracking-[0.1em] [&_[cmdk-group-heading]]:text-faint">
                  {all.filter((i) => i.group === g).map((i) => (
                    <Cmdk.Item key={i.id} value={`${i.label} ${i.hint ?? ""} ${(i.keywords ?? []).join(" ")} ${i.id}`}
                      onSelect={() => { onOpenChange(false); i.onSelect(); }}
                      className={cn("group flex cursor-default items-center gap-3 rounded-lg px-2.5 py-2 text-[13.5px] text-fg outline-none",
                        "data-[selected=true]:bg-accent-soft data-[selected=true]:text-accent-ink")}>
                      <span className="grid size-7 shrink-0 place-items-center rounded-md bg-surface-3 text-muted group-data-[selected=true]:bg-surface group-data-[selected=true]:text-accent [&_svg]:size-4">{i.icon}</span>
                      <span className="min-w-0 flex-1 truncate">{i.label}</span>
                      {i.hint ? <span className="truncate text-[12px] text-faint">{i.hint}</span> : null}
                      <CornerDownLeft className="size-3.5 text-faint opacity-0 group-data-[selected=true]:opacity-100" />
                    </Cmdk.Item>
                  ))}
                </Cmdk.Group>
              ))}
            </Cmdk.List>
            <div className="flex items-center gap-4 border-t border-border bg-surface-2 px-4 py-2 text-[11.5px] text-faint">
              <span className="flex items-center gap-1"><Kbd>↑</Kbd><Kbd>↓</Kbd> move</span>
              <span className="flex items-center gap-1"><Kbd>↵</Kbd> open</span>
              <span className="ml-auto">Golden Cement Ghana Ltd. · Finance</span>
            </div>
          </Cmdk>
        </D.Content>
      </D.Portal>
    </D.Root>
  );
}
