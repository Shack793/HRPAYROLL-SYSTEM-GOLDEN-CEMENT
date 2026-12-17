import type { AuditEntry } from "@pms/api-client";
import { cn, dateTime } from "@pms/ui";
import { ChevronDown } from "lucide-react";
import { auditChanges, auditLabel, type AuditChange } from "@/lib/audit";

export function AuditDetail({ entry }: { entry: AuditEntry }) {
  const { fields, unavailable } = auditChanges(entry.beforeState, entry.afterState);
  const visible = fields.filter((field) => !field.technical);
  const references = fields.filter((field) => field.technical);
  const automatic = entry.actorId === "system" || (!entry.roles && entry.ip === "internal");
  return <div className="grid gap-5">
    <dl className="grid gap-4 rounded-xl border border-border bg-surface p-4 text-[13px] sm:grid-cols-2">
      <Fact label="Performed by" value={entry.actorName || "Name not recorded"} />
      <Fact label="How" value={automatic ? "Automatic system update" : "Signed-in user"} />
      <Fact label="When" value={dateTime(entry.at)} />
      <Fact label="Record" value={auditLabel(entry.entityType)} />
    </dl>
    <section aria-label="What changed">
      <h3 className="mb-3 text-[14px] font-semibold text-fg">What changed</h3>
      {visible.length ? <ChangeList fields={visible} /> : <p className="text-[13px] text-muted">No additional business details were recorded for this activity.</p>}
      {unavailable ? <p className="mt-3 text-[13px] text-muted">Some details could not be displayed. Ask the system administrator to check this entry.</p> : null}
    </section>
    <details className="group rounded-xl border border-border bg-surface">
      <summary className="flex cursor-pointer list-none items-center justify-between gap-3 px-4 py-3 text-[13px] font-medium text-muted [&::-webkit-details-marker]:hidden">
        Technical details<ChevronDown className="size-4 transition-transform group-open:rotate-180" />
      </summary>
      <div className="grid gap-4 border-t border-border p-4">
        <dl className="grid gap-3 text-[12px] sm:grid-cols-2">
          {[["Audit entry", String(entry.id)], ["Record reference", entry.entityId], ["User reference", entry.actorId],
            ["Access roles", entry.roles ? entry.roles.split(",").map((role) => auditLabel(role.trim())).join(", ") : "System service"],
            ["Application", entry.clientId], ["Network address", entry.ip === "internal" ? "Internal system" : entry.ip],
            ["Request reference", entry.requestId], ["Activity code", entry.action], ["Integrity fingerprint", entry.hash]]
            .map(([label, value]) => <Fact key={label} label={label!} value={value || "Not recorded"} />)}
        </dl>
        {references.length ? <ChangeList fields={references} /> : null}
      </div>
    </details>
  </div>;
}

function Fact({ label, value }: { label: string; value: string }) {
  return <div className="min-w-0"><dt className="text-[12px] text-muted">{label}</dt><dd className="mt-0.5 break-words text-fg [overflow-wrap:anywhere]">{value}</dd></div>;
}

function ChangeList({ fields }: { fields: AuditChange[] }) {
  return <div className="overflow-hidden rounded-xl border border-border">
    {fields.map((field) => <div key={field.key} className="border-b border-border p-3.5 last:border-b-0">
      <p className="mb-2 text-[13px] font-medium text-fg">{field.label}</p>
      <dl className="grid grid-cols-1 gap-3 text-[13px] sm:grid-cols-2">
        <div className="min-w-0"><dt className="mb-1 text-[11.5px] text-muted">Before</dt><dd className="whitespace-pre-wrap break-words text-muted [overflow-wrap:anywhere]">{field.before}</dd></div>
        <div className={cn("min-w-0 rounded-lg p-2.5", field.changed ? "bg-accent-soft/60" : "bg-surface-2")}>
          <dt className="mb-1 text-[11.5px] text-muted">After</dt><dd className="whitespace-pre-wrap break-words text-fg [overflow-wrap:anywhere]">{field.after}</dd>
        </div>
      </dl>
    </div>)}
  </div>;
}
