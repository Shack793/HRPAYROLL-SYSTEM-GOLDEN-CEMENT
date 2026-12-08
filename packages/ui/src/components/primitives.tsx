"use client";

import { cva, type VariantProps } from "class-variance-authority";
import { Slot } from "radix-ui";
import * as React from "react";
import { cn } from "../lib/cn";

/* ------------------------------------------------------------------ Button */

const buttonStyles = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-lg text-sm font-medium transition-[background,color,border,box-shadow,transform] duration-150 select-none disabled:pointer-events-none disabled:opacity-50 active:translate-y-px [&_svg]:size-4 [&_svg]:shrink-0",
  {
    variants: {
      variant: {
        primary: "bg-accent text-accent-fg shadow-[0_1px_0_rgba(255,255,255,.18)_inset,0_1px_2px_rgba(11,27,51,.2)] hover:bg-accent-hover",
        secondary: "bg-surface text-fg border border-border-strong shadow-[0_1px_2px_rgba(11,27,51,.05)] hover:bg-surface-3",
        ghost: "text-muted hover:text-fg hover:bg-surface-3",
        danger: "bg-bad text-bad-fg hover:opacity-90",
        soft: "bg-accent-soft text-accent-ink hover:brightness-95",
        link: "text-accent underline-offset-4 hover:underline px-0 h-auto",
      },
      size: {
        sm: "h-8 px-3 text-[13px]",
        md: "h-9 px-3.5",
        lg: "h-11 px-5 text-[15px]",
        icon: "size-9",
        "icon-sm": "size-8",
      },
    },
    defaultVariants: { variant: "secondary", size: "md" },
  },
);

export interface ButtonProps extends React.ButtonHTMLAttributes<HTMLButtonElement>, VariantProps<typeof buttonStyles> {
  asChild?: boolean;
  loading?: boolean;
}

export const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(
  ({ className, variant, size, asChild, loading, children, disabled, ...props }, ref) => {
    // A slotted button (a link styled as a button) takes its single child as is: Slot needs exactly one element.
    if (asChild) {
      return <Slot.Root ref={ref} className={cn(buttonStyles({ variant, size }), className)} {...props}>{children}</Slot.Root>;
    }
    return (
      <button ref={ref} className={cn(buttonStyles({ variant, size }), className)} disabled={disabled || loading} {...props}>
        {loading ? <Spinner /> : null}
        {children}
      </button>
    );
  },
);
Button.displayName = "Button";

export function Spinner({ className }: { className?: string }) {
  return (
    <svg className={cn("size-4 animate-spin", className)} viewBox="0 0 24 24" fill="none" aria-hidden>
      <circle cx="12" cy="12" r="9" stroke="currentColor" strokeOpacity=".25" strokeWidth="3" />
      <path d="M21 12a9 9 0 0 0-9-9" stroke="currentColor" strokeWidth="3" strokeLinecap="round" />
    </svg>
  );
}

/* ------------------------------------------------------------------ Card */

export function Card({ className, ...props }: React.HTMLAttributes<HTMLDivElement>) {
  return <div className={cn("premium-card rounded-xl border border-border bg-surface shadow-card", className)} {...props} />;
}

export function CardHeader({ title, description, actions, className }: {
  title: React.ReactNode; description?: React.ReactNode; actions?: React.ReactNode; className?: string;
}) {
  return (
    <div className={cn("flex items-start justify-between gap-4 px-5 pt-4 pb-3", className)}>
      <div className="min-w-0">
        <h3 className="text-[15px] font-semibold leading-tight">{title}</h3>
        {description ? <p className="mt-0.5 text-[13px] text-muted">{description}</p> : null}
      </div>
      {actions ? <div className="flex shrink-0 items-center gap-2">{actions}</div> : null}
    </div>
  );
}

/* ------------------------------------------------------------------ Badge and status */

export type Tone = "neutral" | "accent" | "good" | "warn" | "bad" | "violet";

const toneStyles: Record<Tone, string> = {
  neutral: "bg-surface-3 text-muted",
  accent: "bg-accent-soft text-accent-ink",
  good: "bg-good-soft text-good",
  warn: "bg-warn-soft text-warn",
  bad: "bg-bad-soft text-bad",
  violet: "bg-violet-soft text-violet",
};

export function Badge({ tone = "neutral", dot = true, className, children }: {
  tone?: Tone; dot?: boolean; className?: string; children: React.ReactNode;
}) {
  return (
    <span className={cn("inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-2 py-0.5 text-[11.5px] font-semibold leading-5", toneStyles[tone], className)}>
      {dot ? <span className="size-1.5 rounded-full bg-current" aria-hidden /> : null}
      {children}
    </span>
  );
}

const STATUS: Record<string, [string, Tone]> = {
  DRAFT: ["Draft", "neutral"], ISSUED: ["Issued", "accent"], PART_PAID: ["Part paid", "warn"], PAID: ["Paid", "good"],
  CREDITED: ["Credited", "violet"], WRITTEN_OFF: ["Written off", "neutral"], VOID: ["Void", "bad"], DISCARDED: ["Discarded", "neutral"],
  OPEN: ["Open", "accent"], CANCELLED: ["Cancelled", "neutral"], EXPIRED: ["Expired", "neutral"],
  PENDING: ["Pending", "warn"], APPROVED: ["Approved", "good"], REJECTED: ["Rejected", "bad"], REQUESTED: ["Requested", "warn"],
  POSTED: ["Posted", "good"], REVERSED: ["Reversed", "bad"], UNBILLED: ["Unbilled", "warn"], ON_DRAFT: ["On draft", "neutral"],
  INVOICED: ["Invoiced", "good"], MATCHED: ["Matched", "good"], SUGGESTED: ["Suggested", "accent"], UNMATCHED: ["Unmatched", "warn"],
  IGNORED: ["Ignored", "neutral"], ACTIVE: ["Active", "good"], BLOCKED: ["Blocked", "bad"], CLOSED: ["Closed", "neutral"],
  SOFT_CLOSED: ["Closing", "warn"], HOLD: ["On hold", "warn"], PENDING_APPROVAL: ["Awaiting approval", "warn"],
  PART_PAID_SUPPLIER: ["Part paid", "warn"], COMPLETED: ["Completed", "good"], PROCESSING: ["Paying", "accent"],
  KEPT: ["Kept", "good"], BROKEN: ["Broken", "bad"], SENT: ["Sent", "good"], FAILED: ["Failed", "bad"],
  SIGNED: ["Signed", "good"], NOT_REQUIRED: ["Not required", "neutral"], VARIANCE: ["Variance", "warn"],
  NOT_REQUIRED_MATCH: ["No match needed", "neutral"], USED: ["Used", "neutral"], CONSUMED: ["Consumed", "neutral"], RELEASED: ["Released", "neutral"],
};

export function StatusBadge({ status, className }: { status: string | null | undefined; className?: string }) {
  if (!status) return null;
  const [label, tone] = STATUS[status] ?? [status.replace(/_/g, " ").toLowerCase().replace(/^./, (c) => c.toUpperCase()), "neutral" as Tone];
  return <Badge tone={tone} className={className}>{label}</Badge>;
}

/* ------------------------------------------------------------------ Form controls */

export const Input = React.forwardRef<HTMLInputElement, React.InputHTMLAttributes<HTMLInputElement>>(
  ({ className, ...props }, ref) => (
    <input
      ref={ref}
      className={cn(
        "h-9 w-full rounded-lg border border-border-strong bg-surface px-3 text-sm text-fg shadow-[0_1px_1px_rgba(11,27,51,.04)] outline-none transition-[border,box-shadow] placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-[var(--glow)] disabled:opacity-60",
        className,
      )}
      {...props}
    />
  ),
);
Input.displayName = "Input";

export const Textarea = React.forwardRef<HTMLTextAreaElement, React.TextareaHTMLAttributes<HTMLTextAreaElement>>(
  ({ className, ...props }, ref) => (
    <textarea
      ref={ref}
      className={cn(
        "min-h-20 w-full rounded-lg border border-border-strong bg-surface px-3 py-2 text-sm text-fg outline-none transition-[border,box-shadow] placeholder:text-faint focus:border-accent focus:ring-3 focus:ring-[var(--glow)]",
        className,
      )}
      {...props}
    />
  ),
);
Textarea.displayName = "Textarea";

export const NativeSelect = React.forwardRef<HTMLSelectElement, React.SelectHTMLAttributes<HTMLSelectElement>>(
  ({ className, children, ...props }, ref) => (
    <select
      ref={ref}
      className={cn(
        "h-9 w-full appearance-none rounded-lg border border-border-strong bg-surface bg-[length:16px] bg-[right_10px_center] bg-no-repeat pl-3 pr-8 text-sm text-fg outline-none focus:border-accent focus:ring-3 focus:ring-[var(--glow)]",
        "bg-[url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%238792a2' stroke-width='2'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E\")]",
        className,
      )}
      {...props}
    >
      {children}
    </select>
  ),
);
NativeSelect.displayName = "NativeSelect";

export function Field({ label, hint, error, children, className, htmlFor }: {
  label: React.ReactNode; hint?: React.ReactNode; error?: string; children: React.ReactNode; className?: string; htmlFor?: string;
}) {
  // Tie the label to a single native control so screen readers (and clicks on the label) reach it.
  const auto = React.useId();
  const el = React.isValidElement<{ id?: string }>(children) ? children : null;
  const native = !!el && (["input", "select", "textarea"].includes(String(el.type)) || [Input, Textarea, NativeSelect].includes(el.type as never));
  const id = htmlFor ?? (native ? el!.props.id ?? auto : undefined);
  const control = native && !htmlFor && !el!.props.id ? React.cloneElement(el!, { id }) : children;
  return (
    <div className={cn("grid gap-1.5", className)}>
      <label htmlFor={id} className="text-[13px] font-medium text-fg">{label}</label>
      {control}
      {error ? <p className="text-[12.5px] text-bad">{error}</p> : hint ? <p className="text-[12.5px] text-muted">{hint}</p> : null}
    </div>
  );
}

/* ------------------------------------------------------------------ Small pieces */

export function Kbd({ children, className }: { children: React.ReactNode; className?: string }) {
  return (
    <kbd className={cn("inline-flex h-5 min-w-5 items-center justify-center rounded border border-border-strong bg-surface-2 px-1 font-mono text-[10.5px] text-muted", className)}>
      {children}
    </kbd>
  );
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("skeleton rounded-md", className)} aria-hidden />;
}

export function LiveDot({ live = true, className }: { live?: boolean; className?: string }) {
  return (
    <span className={cn("relative inline-flex size-2", className)} aria-hidden>
      {live ? <span className="absolute inset-0 rounded-full bg-good animate-ping-soft" /> : null}
      <span className={cn("relative inline-flex size-2 rounded-full", live ? "bg-good" : "bg-faint")} />
    </span>
  );
}

export function EmptyState({ icon, title, description, action, className }: {
  icon?: React.ReactNode; title: string; description?: React.ReactNode; action?: React.ReactNode; className?: string;
}) {
  return (
    <div className={cn("flex flex-col items-center justify-center gap-2 px-6 py-14 text-center", className)}>
      {icon ? <div className="mb-1 grid size-11 place-items-center rounded-xl bg-surface-3 text-muted [&_svg]:size-5">{icon}</div> : null}
      <p className="text-[15px] font-semibold text-ink">{title}</p>
      {description ? <p className="max-w-sm text-[13px] text-muted">{description}</p> : null}
      {action ? <div className="mt-2">{action}</div> : null}
    </div>
  );
}

export function PageHeader({ title, description, actions, eyebrow }: {
  title: React.ReactNode; description?: React.ReactNode; actions?: React.ReactNode; eyebrow?: React.ReactNode;
}) {
  return (
    <div className="premium-page-header flex flex-wrap items-end justify-between gap-4 pb-6">
      <div className="min-w-0">
        {eyebrow ? <p className="mb-1 text-[11.5px] font-semibold uppercase tracking-[0.12em] text-faint">{eyebrow}</p> : null}
        <h1 className="text-[26px] font-semibold leading-tight">{title}</h1>
        {description ? <p className="mt-1 max-w-2xl text-[14px] text-muted">{description}</p> : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  );
}

export function KeyValue({ label, children, className }: { label: React.ReactNode; children: React.ReactNode; className?: string }) {
  return (
    <div className={cn("grid gap-0.5", className)}>
      <dt className="text-[12px] text-muted">{label}</dt>
      <dd className="text-[14px] font-medium text-fg">{children}</dd>
    </div>
  );
}

export function Segmented<T extends string>({ value, onChange, options, className }: {
  value: T; onChange: (v: T) => void; options: { value: T; label: React.ReactNode; count?: number }[]; className?: string;
}) {
  return (
    <div className={cn("inline-flex rounded-lg border border-border bg-surface-2 p-0.5", className)} role="tablist">
      {options.map((o) => (
        <button
          key={o.value}
          type="button"
          role="tab"
          aria-selected={o.value === value}
          onClick={() => onChange(o.value)}
          className={cn(
            "inline-flex h-7 items-center gap-1.5 rounded-md px-3 text-[13px] font-medium text-muted transition-colors",
            o.value === value ? "bg-surface text-ink shadow-[0_1px_2px_rgba(11,27,51,.08)]" : "hover:text-fg",
          )}
        >
          {o.label}
          {o.count !== undefined ? (
            <span className={cn("rounded-full px-1.5 text-[11px] tabular", o.value === value ? "bg-accent-soft text-accent-ink" : "bg-surface-3")}>{o.count}</span>
          ) : null}
        </button>
      ))}
    </div>
  );
}
