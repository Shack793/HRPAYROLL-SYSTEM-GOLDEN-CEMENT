"use client";

import { Button, LAYERS, Menu, Skeleton } from "@pms/ui";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, MessageSquare, X } from "lucide-react";
import { Dialog as D } from "radix-ui";
import * as React from "react";
import { api, ApiError } from "@/lib/api";
import { type ChatTarget, type Conversation, CONVERSATIONS } from "@/lib/chat";
import { ChatThread } from "./thread";

/**
 * The conversation about one truck or order, beside the page it was opened from: with the gate, the weighbridge, the
 * loading bay, Sales, or the distributor. Nothing is started until the first message is sent.
 */
export function ChatDrawer({ open, onOpenChange, target, portal = false }: {
  open: boolean; onOpenChange: (open: boolean) => void; target: ChatTarget; portal?: boolean;
}) {
  const qc = useQueryClient();
  const key = React.useMemo(() => [CONVERSATIONS, "open", target] as const, [target]);
  const conversation = useQuery<Conversation, ApiError>({
    queryKey: key,
    queryFn: () => api<Conversation>(CONVERSATIONS, { method: "POST", body: target }),
    enabled: open,
    retry: false,
  });
  return (
    <D.Root open={open} onOpenChange={onOpenChange}>
      <D.Portal>
        <D.Overlay style={{ zIndex: LAYERS.modal }} className="fixed inset-0 bg-[rgba(9,13,19,.32)] data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0" />
        <D.Content style={{ zIndex: LAYERS.modal }} aria-describedby={undefined}
          className="fixed inset-y-0 right-0 flex w-full max-w-[440px] flex-col border-l border-border bg-bg shadow-pop outline-none data-[state=open]:animate-in data-[state=open]:slide-in-from-right data-[state=open]:duration-300 data-[state=closed]:animate-out data-[state=closed]:slide-out-to-right data-[state=closed]:duration-200">
          <D.Title className="sr-only">Live Chat</D.Title>
          {conversation.data ? (
            <ChatThread conversation={conversation.data} target={target} portal={portal}
              onStarted={(c) => qc.setQueryData(key, c)}
              actions={<D.Close className="rounded-md p-1.5 text-faint hover:bg-surface-3 hover:text-fg" aria-label="Close"><X className="size-4" /></D.Close>} />
          ) : (
            <div className="flex h-full flex-col">
              <div className="flex items-center justify-between border-b border-border bg-surface px-4 py-3">
                <Skeleton className="h-10 w-48" />
                <D.Close className="rounded-md p-1.5 text-faint hover:bg-surface-3 hover:text-fg" aria-label="Close"><X className="size-4" /></D.Close>
              </div>
              <div className="grid flex-1 place-items-center p-6 text-center text-sm text-muted">
                {conversation.error ? conversation.error.message : <Skeleton className="h-24 w-full" />}
              </div>
            </div>
          )}
        </D.Content>
      </D.Portal>
    </D.Root>
  );
}

/** "Message the gate": opens the conversation about this truck or order in a side panel. */
export function MessageButton({ target, label, portal = false, variant = "secondary", size = "sm", className, compact = false }: {
  target: ChatTarget; label: string; portal?: boolean; variant?: "primary" | "secondary" | "ghost"; size?: "sm" | "md"; className?: string;
  /** Just the icon, with the label read out and shown on hover: for rows in a table. */
  compact?: boolean;
}) {
  const [open, setOpen] = React.useState(false);
  return (
    <>
      <Button type="button" variant={variant} size={size} className={className} aria-label={compact ? label : undefined} title={compact ? label : undefined}
        onClick={(e) => { e.stopPropagation(); e.preventDefault(); setOpen(true); }}>
        <MessageSquare />{compact ? null : label}
      </Button>
      {open ? <ChatDrawer open={open} onOpenChange={setOpen} target={target} portal={portal} /> : null}
    </>
  );
}

/** "Message" with a choice of who: the gate, the weighbridge, the loading bay, Sales, the distributor. */
export function MessageMenu({ options, label = "Message", portal = false, size = "sm", className, compact = false }: {
  options: { label: string; target: ChatTarget }[]; label?: string; portal?: boolean; size?: "sm" | "md"; className?: string;
  /** Just the icon and the arrow, with the label read out and shown on hover: for rows in a table. */
  compact?: boolean;
}) {
  const [target, setTarget] = React.useState<ChatTarget | null>(null);
  if (!options.length) return null;
  if (options.length === 1) return <MessageButton target={options[0].target} label={options[0].label} portal={portal} size={size} className={className} compact={compact} />;
  return (
    <>
      <Menu trigger={<Button type="button" size={size} className={className} aria-label={compact ? label : undefined} title={compact ? label : undefined}
        onClick={(e) => e.stopPropagation()}><MessageSquare />{compact ? null : label}<ChevronDown className="opacity-60" /></Button>}
        items={options.map((o) => ({ label: o.label, icon: <MessageSquare />, onSelect: () => setTarget(o.target) }))} />
      {target ? <ChatDrawer open onOpenChange={(o) => { if (!o) setTarget(null); }} target={target} portal={portal} /> : null}
    </>
  );
}
