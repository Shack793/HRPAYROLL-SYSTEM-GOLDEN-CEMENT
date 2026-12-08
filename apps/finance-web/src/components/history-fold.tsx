"use client";

import { cn, number, relative } from "@pms/ui";
import { ChevronDown, History } from "lucide-react";
import * as React from "react";

const plural = (noun: string, n: number) => (n === 1 ? noun : noun.endsWith("y") ? `${noun.slice(0, -1)}ies` : `${noun}s`);

/**
 * A record's history (what happened to it, its audit trail), folded away until someone opens it so the page stays short.
 * Closed, it still says how much is there and what happened last.
 */
export function HistoryFold({
  title = "What happened", count, noun = "update", latest, icon, actions, children, className, style, variant = "card", open: controlled, onOpenChange, id, empty,
}: {
  title?: React.ReactNode;
  count: number;
  /** What one entry is called in the summary: "update", "change", "event", "entry". */
  noun?: string;
  /** The newest entry, shown in the summary while folded. */
  latest?: { text: string; at?: string | null } | null;
  icon?: React.ReactNode;
  /** Shown beside the toggle, folded or not (for example "Log a call"). */
  actions?: React.ReactNode;
  children: React.ReactNode;
  className?: string;
  style?: React.CSSProperties;
  /** "card" draws its own box; "bare" sits inside a card that already has one. */
  variant?: "card" | "bare";
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
  id?: string;
  /** The summary while there is nothing yet. */
  empty?: string;
}) {
  const [own, setOwn] = React.useState(false);
  const open = controlled ?? own;
  const set = (o: boolean) => { if (controlled === undefined) setOwn(o); onOpenChange?.(o); };
  const bodyId = React.useId();
  const summary = !count ? empty ?? "Nothing recorded yet"
    : `${number(count)} ${plural(noun, count)}${latest?.text ? ` · latest: ${latest.text}${latest.at ? `, ${relative(latest.at)}` : ""}` : ""}`;
  return (
    <section id={id} style={style} className={cn("fold", variant === "bare" && "is-bare", open && count > 0 && "is-open", className)}
      aria-label={typeof title === "string" ? title : undefined}>
      <div className="fold-head">
        <button type="button" className="fold-toggle" aria-expanded={open && count > 0} aria-controls={bodyId} onClick={() => set(!open)} disabled={!count}>
          <span className="fold-icon" aria-hidden>{icon ?? <History />}</span>
          <span className="min-w-0 flex-1">
            <b>{title}</b>
            <small>{summary}</small>
          </span>
          {count ? <span className="fold-cue">{open ? "Hide" : "Show"}<ChevronDown /></span> : null}
        </button>
        {actions ? <div className="fold-actions">{actions}</div> : null}
      </div>
      {open && count ? <div id={bodyId} className="fold-body">{children}</div> : null}
    </section>
  );
}
