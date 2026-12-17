import type { AuditEntry } from "@pms/api-client";
import { Badge, cn, dateTime } from "@pms/ui";
import { ArrowRight, Bot, ChevronDown, Clock3, FileText, MessageSquareText, ShieldCheck, UserRound } from "lucide-react";
import type { CSSProperties, ReactNode } from "react";
import { auditAction, auditChanges, auditLabel, type AuditChange } from "@/lib/audit";

export function AuditDetail({ entry }: { entry: AuditEntry }) {
  const { fields, unavailable } = auditChanges(entry.beforeState, entry.afterState);
  const visible = fields.filter((field) => !field.technical);
  const references = fields.filter((field) => field.technical);
  const automatic = entry.actorId === "system" || (!entry.roles && entry.ip === "internal");
  const changed = visible.filter((field) => field.changed);
  const unchanged = visible.filter((field) => !field.changed);
  const status = changed.find((field) => /(^|\.)status$/.test(field.key));
  const notes = changed.filter((field) => /(^|\.)(reason|note|message|description)$/.test(field.key) && field.before === "Not recorded" && field.after !== "Not recorded");
  const remaining = changed.filter((field) => field !== status && !notes.includes(field));
  const stage = (i: number) => ({ "--i": i } as CSSProperties);

  return <div key={entry.id} className="grid gap-4">
    <section style={stage(0)} className="tk-rise tk-card overflow-hidden" aria-label="Activity summary">
      <div className="p-4 sm:p-5">
        <div className="flex items-start justify-between gap-3">
          <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-accent-soft text-accent-ink"><ShieldCheck className="size-5" /></span>
          <Badge tone="neutral" dot={false}>{automatic ? <Bot className="size-3.5" /> : <UserRound className="size-3.5" />}{automatic ? "Automatic update" : "User activity"}</Badge>
        </div>
        <p className="mt-4 text-[10.5px] font-semibold uppercase tracking-[.14em] text-faint">{auditLabel(entry.entityType)}</p>
        <h2 className="mt-1.5 text-[23px] font-semibold leading-tight tracking-tight text-ink">{auditAction(entry.action)}</h2>
        <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-[12.5px] text-muted">
          <span className="inline-flex items-center gap-1.5"><UserRound className="size-3.5 text-faint" />{entry.actorName || "Name not recorded"}</span>
          <span className="inline-flex items-center gap-1.5"><Clock3 className="size-3.5 text-faint" />{dateTime(entry.at)}</span>
        </div>
      </div>
      <div className="flex items-center gap-2 border-t border-border bg-surface-2 px-4 py-3 text-[12px] text-muted sm:px-5">
        <FileText className="size-3.5 shrink-0 text-faint" />{changed.length ? `${changed.length} ${changed.length === 1 ? "field updated" : "fields updated"}` : "Activity recorded"}
        {unchanged.length ? <span className="ml-auto text-faint">{unchanged.length} unchanged</span> : null}
      </div>
    </section>

    <section style={stage(1)} className="tk-rise tk-card p-4 sm:p-5" aria-label="Entry details">
      <dl className="grid grid-cols-2 gap-x-5 gap-y-4 sm:grid-cols-3">
        <Fact label="Performed by" value={entry.actorName || "Name not recorded"} />
        <Fact label="How" value={automatic ? "Automatic system update" : "Signed-in user"} />
        <Fact label="Record" value={auditLabel(entry.entityType)} />
      </dl>
    </section>

    {status ? <section style={stage(2)} className="tk-rise tk-card p-4 sm:p-5" aria-label="Status change">
      <SectionTitle icon={<ArrowRight />} title="Status change" />
      <div className="mt-4 grid grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)] items-center gap-2 sm:gap-4">
        <div className="min-w-0 rounded-xl border border-border bg-surface-2 p-3.5"><p className="text-[11px] text-muted">Before</p><p className="mt-1 break-words text-[17px] font-semibold text-muted">{status.before}</p></div>
        <ArrowRight className="size-4 text-faint" aria-hidden />
        <div className="min-w-0 rounded-xl border border-accent/25 bg-accent-soft/60 p-3.5"><p className="text-[11px] text-accent-ink">After</p><p className="mt-1 break-words text-[17px] font-semibold text-ink">{status.after}</p></div>
      </div>
    </section> : null}

    {notes.map((field) => <section key={field.key} style={stage(3)} className="tk-rise rounded-2xl border border-accent/20 bg-accent-soft/40 p-4 sm:p-5" aria-label={field.label}>
      <SectionTitle icon={<MessageSquareText />} title={field.label} />
      <p className="mt-2 whitespace-pre-wrap break-words text-[13.5px] leading-relaxed text-ink [overflow-wrap:anywhere]">{field.after}</p>
    </section>)}

    {remaining.length ? <section style={stage(4)} className="tk-rise tk-card overflow-hidden" aria-label="What changed">
      <div className="border-b border-border p-4 sm:px-5"><SectionTitle icon={<FileText />} title="What changed" /></div>
      <ChangeList fields={remaining} />
    </section> : null}
    {!visible.length ? <p className="rounded-xl bg-surface-2 px-4 py-3 text-[13px] text-muted">No additional business details were recorded for this activity.</p> : null}
    {unavailable ? <p className="rounded-xl bg-surface-2 px-4 py-3 text-[13px] text-muted">Some details could not be displayed. Ask the system administrator to check this entry.</p> : null}

    {unchanged.length ? <Fold title="Unchanged details" count={unchanged.length}><ChangeList fields={unchanged} unchanged /></Fold> : null}
    <Fold title="Technical details">
      <dl className="grid grid-cols-1 gap-4 p-4 sm:grid-cols-2 sm:p-5">
        {[["Audit entry", String(entry.id)], ["Record reference", entry.entityId], ["User reference", entry.actorId],
          ["Access roles", entry.roles ? entry.roles.split(",").map((role) => auditLabel(role.trim())).join(", ") : "System service"],
          ["Application", entry.clientId], ["Network address", entry.ip === "internal" ? "Internal system" : entry.ip],
          ["Request reference", entry.requestId], ["Activity code", entry.action], ["Integrity fingerprint", entry.hash]]
          .map(([label, value]) => <Fact key={label} label={label!} value={value || "Not recorded"} />)}
      </dl>
      {references.length ? <ChangeList fields={references} /> : null}
    </Fold>
  </div>;
}

function SectionTitle({ icon, title }: { icon: ReactNode; title: string }) {
  return <h3 className="flex items-center gap-2 text-[13px] font-semibold text-ink"><span className="text-faint [&>svg]:size-4">{icon}</span>{title}</h3>;
}

function Fact({ label, value }: { label: string; value: string }) {
  return <div className="min-w-0"><dt className="text-[11.5px] text-muted">{label}</dt><dd className="mt-0.5 break-words text-[13.5px] font-medium text-ink [overflow-wrap:anywhere]">{value}</dd></div>;
}

function Fold({ title, count, children }: { title: string; count?: number; children: ReactNode }) {
  return <details className="group tk-card overflow-hidden">
    <summary className="flex cursor-pointer list-none items-center gap-2 px-4 py-3.5 text-[12.5px] font-medium text-muted sm:px-5 [&::-webkit-details-marker]:hidden">
      {title}{count ? <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[11px] tabular">{count}</span> : null}<ChevronDown className="ml-auto size-4 transition-transform group-open:rotate-180" />
    </summary>
    <div className="border-t border-border">{children}</div>
  </details>;
}

function ChangeList({ fields, unchanged = false }: { fields: AuditChange[]; unchanged?: boolean }) {
  return <div>
    {!unchanged ? <div className="hidden grid-cols-[minmax(0,1fr)_minmax(0,1fr)_minmax(0,1fr)] gap-4 border-b border-border bg-surface-2 px-5 py-2 text-[10.5px] font-semibold uppercase tracking-[.08em] text-faint sm:grid"><span>Field</span><span>Before</span><span>After</span></div> : null}
    {fields.map((field) => <div key={field.key} className={cn("grid gap-2 border-b border-border p-4 last:border-b-0 sm:gap-4 sm:px-5", unchanged ? "sm:grid-cols-2" : "sm:grid-cols-3")}>
      <p className="text-[12.5px] font-medium text-ink">{field.label}</p>
      {!unchanged ? <div className="min-w-0"><p className="mb-1 text-[10.5px] text-faint sm:hidden">Before</p><p className="whitespace-pre-wrap break-words text-[13px] text-muted [overflow-wrap:anywhere]">{field.before}</p></div> : null}
      <div className="min-w-0"><p className="mb-1 text-[10.5px] text-faint sm:hidden">{unchanged ? "Recorded value" : "After"}</p><p className="whitespace-pre-wrap break-words text-[13px] font-medium text-ink [overflow-wrap:anywhere]">{field.after}</p></div>
    </div>)}
  </div>;
}
