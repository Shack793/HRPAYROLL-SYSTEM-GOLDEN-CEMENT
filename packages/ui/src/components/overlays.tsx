"use client";

import { X } from "lucide-react";
import { Dialog as D, DropdownMenu as DM, Tooltip as T } from "radix-ui";
import * as React from "react";
import { cn } from "../lib/cn";
import { LAYERS } from "../lib/layers";

/* ------------------------------------------------------------------ Dialog */

export function Dialog({ open, onOpenChange, title, description, children, footer, className, bare = false }: {
  open: boolean; onOpenChange: (open: boolean) => void; title: React.ReactNode; description?: React.ReactNode;
  children: React.ReactNode; footer?: React.ReactNode; className?: string;
  /** Children draw the whole window, using DialogTitle, DialogDescription and DialogClose; title and footer are not drawn. */
  bare?: boolean;
}) {
  return (
    <D.Root open={open} onOpenChange={onOpenChange}>
      <D.Portal>
        <D.Overlay style={{ zIndex: LAYERS.modal }} className="fixed inset-0 z-50 bg-[rgba(9,13,19,.42)] backdrop-blur-[2px] data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0" />
        <D.Content style={{ zIndex: LAYERS.modal }}
          className={cn(
            "fixed left-1/2 top-[8vh] z-50 w-[calc(100vw-32px)] max-w-lg -translate-x-1/2 rounded-2xl border border-border bg-surface shadow-pop outline-none",
            "data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=open]:zoom-in-[0.97] data-[state=open]:slide-in-from-top-2 data-[state=closed]:animate-out data-[state=closed]:fade-out-0",
            className,
          )}
        >
          {bare ? children : <>
          <div className="flex items-start justify-between gap-4 border-b border-border px-6 py-4">
            <div>
              <D.Title className="text-[17px] font-semibold text-ink">{title}</D.Title>
              {description ? <D.Description className="mt-0.5 text-[13px] text-muted">{description}</D.Description> : <D.Description className="sr-only">{String(title)}</D.Description>}
            </div>
            <D.Close className="rounded-md p-1 text-faint hover:bg-surface-3 hover:text-fg" aria-label="Close"><X className="size-4" /></D.Close>
          </div>
          <div className="max-h-[70vh] overflow-y-auto px-6 py-5 scrollbar-thin">{children}</div>
          {footer ? <div className="flex justify-end gap-2 border-t border-border bg-surface-2 px-6 py-3 rounded-b-2xl">{footer}</div> : null}
          </>}
        </D.Content>
      </D.Portal>
    </D.Root>
  );
}

/** For a bare Dialog: its title, description and close button. */
export const DialogTitle = D.Title;
export const DialogDescription = D.Description;
export const DialogClose = D.Close;

/* ------------------------------------------------------------------ Sheet (side panel over the list) */

export function Sheet({ open, onOpenChange, title, subtitle, actions, children, width = "max-w-2xl", className, onCloseAutoFocus }: {
  open: boolean; onOpenChange: (open: boolean) => void; title: React.ReactNode; subtitle?: React.ReactNode;
  actions?: React.ReactNode; children: React.ReactNode; width?: string; className?: string;
  onCloseAutoFocus?: (event: Event) => void;
}) {
  return (
    <D.Root open={open} onOpenChange={onOpenChange}>
      <D.Portal>
        <D.Overlay style={{ zIndex: LAYERS.modal }} className="fixed inset-0 z-50 bg-[rgba(9,13,19,.32)] data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0" />
        <D.Content onCloseAutoFocus={onCloseAutoFocus} style={{ zIndex: LAYERS.modal }}
          className={cn(
            "fixed inset-y-0 right-0 z-50 flex w-full flex-col border-l border-border bg-bg shadow-pop outline-none",
            "data-[state=open]:animate-in data-[state=open]:slide-in-from-right data-[state=open]:duration-300 data-[state=closed]:animate-out data-[state=closed]:slide-out-to-right data-[state=closed]:duration-200",
            width,
            className,
          )}
        >
          <div className="flex items-start justify-between gap-4 border-b border-border bg-surface px-6 py-4">
            <div className="min-w-0">
              <D.Title className="truncate text-[18px] font-semibold text-ink">{title}</D.Title>
              <D.Description asChild><div className="mt-1 text-[13px] text-muted">{subtitle ?? ""}</div></D.Description>
            </div>
            <div className="flex shrink-0 items-center gap-2">
              {actions}
              <D.Close className="rounded-md p-1.5 text-faint hover:bg-surface-3 hover:text-fg" aria-label="Close"><X className="size-4" /></D.Close>
            </div>
          </div>
          <div className="flex-1 overflow-y-auto px-6 py-5 scrollbar-thin">{children}</div>
        </D.Content>
      </D.Portal>
    </D.Root>
  );
}

/* ------------------------------------------------------------------ Tooltip */

export function TooltipProvider({ children }: { children: React.ReactNode }) {
  return <T.Provider delayDuration={250}>{children}</T.Provider>;
}

export function Tooltip({ content, children, side = "top" }: { content: React.ReactNode; children: React.ReactNode; side?: "top" | "bottom" | "left" | "right" }) {
  return (
    <T.Root>
      <T.Trigger asChild>{children}</T.Trigger>
      <T.Portal>
        <T.Content side={side} sideOffset={6} collisionPadding={8} style={{ position: "relative", zIndex: LAYERS.tooltip }} className=" max-w-xs rounded-md bg-ink px-2.5 py-1.5 text-[12px] font-medium text-bg shadow-pop data-[state=delayed-open]:animate-in data-[state=delayed-open]:fade-in-0">
          {content}
        </T.Content>
      </T.Portal>
    </T.Root>
  );
}

/* ------------------------------------------------------------------ Menu */

export function Menu({ trigger, items, align = "end" }: {
  trigger: React.ReactNode;
  items: ({ label: React.ReactNode; onSelect: () => void; icon?: React.ReactNode; danger?: boolean; disabled?: boolean } | "separator")[];
  align?: "start" | "end";
}) {
  if (!items.some(item => item !== "separator")) return null;
  return (
    <DM.Root>
      <DM.Trigger asChild>{trigger}</DM.Trigger>
      <DM.Portal>
        <DM.Content align={align} sideOffset={8} collisionPadding={8} hideWhenDetached
          style={{ position: "relative", zIndex: LAYERS.popover, maxHeight: "var(--radix-dropdown-menu-content-available-height)", maxWidth: "calc(100vw - 16px)" }}
          className="overflow-y-auto min-w-48 rounded-xl border border-border bg-surface p-1 shadow-pop data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=open]:zoom-in-95">
          {items.map((it, i) =>
            it === "separator" ? (
              <DM.Separator key={i} className="my-1 h-px bg-border" />
            ) : (
              <DM.Item
                key={i}
                disabled={it.disabled}
                onSelect={it.onSelect}
                className={cn(
                  "flex cursor-default items-center gap-2 rounded-lg px-2.5 py-2 text-[13px] outline-none data-[disabled]:opacity-50 data-[highlighted]:bg-surface-3 [&_svg]:size-4",
                  it.danger ? "text-bad" : "text-fg",
                )}
              >
                {it.icon}
                {it.label}
              </DM.Item>
            ),
          )}
        </DM.Content>
      </DM.Portal>
    </DM.Root>
  );
}
