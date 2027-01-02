"use client";

import type { CSSProperties, ReactNode } from "react";
import { Check, CircleArrowRight, Copy, type LucideIcon } from "lucide-react";
import { cn, PageHeader, toast } from "@pms/ui";
import "./presentation.css";

export function PayablesHeader({ title, description, icon: Icon, actions, eyebrow = "Finance / Payables" }: { title: string; description?: string; icon: LucideIcon; actions?: ReactNode; eyebrow?: string }) {
  return <header className="ap-header"><div className="ap-header-mark" aria-hidden><Icon /></div><div className="min-w-0 flex-1"><p className="ap-eyebrow">{eyebrow}</p><PageHeader title={title} actions={actions} />{description ? <p className="ap-description">{description}</p> : null}</div></header>;
}

export function PayablesPanel({ title, description, icon: Icon, actions, children, className }: { title: string; description?: string; icon?: LucideIcon; actions?: ReactNode; children: ReactNode; className?: string }) {
  return <section className={cn("ap-panel", className)}><div className="ap-panel-heading"><div className="flex min-w-0 items-center gap-3">{Icon ? <span className="ap-panel-icon"><Icon /></span> : null}<div><h2>{title}</h2>{description ? <p>{description}</p> : null}</div></div>{actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}</div><div className="ap-panel-body">{children}</div></section>;
}

export function FormSection({ number, title, description, children }: { number?: string; title: string; description?: string; children: ReactNode }) {
  return <section className="ap-form-section"><div className="ap-form-heading">{number ? <span>{number}</span> : null}<div><h3>{title}</h3>{description ? <p>{description}</p> : null}</div></div><div className="ap-form-fields">{children}</div></section>;
}

export function ContextNote({ title, children, icon: Icon = CircleArrowRight, tone = "accent", action }: { title: string; children?: ReactNode; icon?: LucideIcon; tone?: "accent" | "good" | "warn" | "bad" | "neutral"; action?: ReactNode }) {
  return <div className={cn("ap-context", `ap-context-${tone}`)}><span className="ap-context-icon"><Icon /></span><div className="min-w-0 flex-1"><p className="ap-context-title">{title}</p>{children ? <div className="ap-context-copy">{children}</div> : null}</div>{action}</div>;
}

export function AmountHero({ label, amount, caption, icon: Icon, stats, progress, progressLabel }: { label: string; amount: ReactNode; caption?: ReactNode; icon: LucideIcon; stats?: { label: string; value: ReactNode }[]; progress?: number; progressLabel?: string }) {
  const pct = Math.max(0, Math.min(100, progress ?? 0));
  return <section className="ap-amount tk-rise"><div className="ap-amount-top"><div className="min-w-0"><p className="ap-eyebrow">{label}</p><p className="ap-amount-value">{amount}</p>{caption ? <div className="ap-amount-caption">{caption}</div> : null}</div>{progress !== undefined ? <div className="ap-ring" style={{ "--ap-progress": `${pct}%` } as CSSProperties} role="img" aria-label={`${Math.round(pct)}% ${progressLabel ?? "settled"}`}><div><strong>{Math.round(pct)}<small>%</small></strong><span>{progressLabel ?? "settled"}</span></div></div> : <span className="ap-amount-icon"><Icon /></span>}</div>{stats?.length ? <dl className="ap-amount-stats">{stats.map(s => <div key={s.label}><dt>{s.label}</dt><dd>{s.value}</dd></div>)}</dl> : null}</section>;
}

export function FinanceJourney({ steps, current, held = false }: { steps: string[]; current: number; held?: boolean }) {
  return <ol className="ap-journey" aria-label="Record progress">{steps.map((label, i) => <li key={label} data-state={i < current ? "done" : i === current ? held ? "held" : "current" : "next"} aria-current={i === current ? "step" : undefined}><span>{i < current ? <Check /> : String(i + 1).padStart(2, "0")}</span><p>{label}</p></li>)}</ol>;
}

export function ReferenceTitle({ kind, reference }: { kind: string; reference: string }) {
  return <span className="ap-reference-title"><span className="ap-eyebrow">{kind}</span><span className="ap-reference-value">{reference}<button type="button" aria-label={`Copy ${reference}`} onClick={() => void navigator.clipboard?.writeText(reference).then(() => toast.success("Reference copied"), () => toast.error("Copy is unavailable"))}><Copy /></button></span></span>;
}
