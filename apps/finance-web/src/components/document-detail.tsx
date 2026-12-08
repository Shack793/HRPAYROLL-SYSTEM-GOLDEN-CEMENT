"use client";

import { BookOpen } from "lucide-react";
import { money, StatusBadge } from "@pms/ui";
import { AccessLink } from "./access-link";

export function DocumentHeading({ kind, reference, status }: { kind: string; reference: string; status: string | undefined }) {
  return <span className="document-heading">
    <span className="document-kind">{kind} details</span>
    <span className="document-reference">{reference}<StatusBadge status={status} /></span>
  </span>;
}

export function DocumentJournals({ journals, label }: {
  journals: Record<string, string | number | null | undefined>[];
  label: string;
}) {
  return <ul className="document-journals grid gap-3" aria-label={label}>
    {journals.map(j => <li key={String(j.id)} className="flex items-start gap-3 rounded-xl border border-border bg-surface p-4">
      <span className="flex size-9 shrink-0 items-center justify-center rounded-lg border border-border bg-accent-soft text-accent" aria-hidden="true"><BookOpen className="size-4" /></span>
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-baseline justify-between gap-x-5 gap-y-2">
          <AccessLink textOnly href={`/finance/ledger/journals?open=${j.id}`} className="rounded-sm transition-colors hover:text-accent hover:underline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-accent">
            <span className="font-mono text-[12px] font-medium text-accent-ink">{j.entry_no}</span>
          </AccessLink>
          <span className="ml-auto whitespace-nowrap text-[14px] font-semibold text-ink tabular">{money(j.total)}</span>
        </div>
        <p className="mt-1.5 break-words text-[13px] leading-relaxed text-muted">{j.memo}</p>
      </div>
    </li>)}
  </ul>;
}
