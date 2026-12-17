"use client";

import type { AuditEntry } from "@pms/api-client";
import { Badge, Button, cn, type ColumnDef, DataTable, dateTime, EmptyState, humanize, PageHeader, Sheet, toast } from "@pms/ui";
import { ChevronLeft, ChevronRight, CircleCheck, Copy, ShieldCheck, TriangleExclamationPoint } from "lucide-react";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, SearchBox, Toolbar } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";
import { auditAction, auditLabel } from "@/lib/audit";
import { AuditDetail } from "./detail";

type Verify = { rows: number; intact: boolean; firstBrokenId?: number };
const ENTITIES = ["user", "invoice", "receipt", "customer", "credit_note", "write_off", "refund", "approval_request", "journal_entry", "period", "setting", "bill", "payment_run", "price_list", "budget", "statement_line", "billing_run"];

export default function AuditPage() {
  const [entity, setEntity] = useQueryState("entity", parseAsString.withDefault(""));
  const [actor, setActor] = useQueryState("actor", parseAsString.withDefault(""));
  const [action, setAction] = useQueryState("action", parseAsString.withDefault(""));
  const [from, setFrom] = useQueryState("from", parseAsString.withDefault(""));
  const [to, setTo] = useQueryState("to", parseAsString.withDefault(""));
  const [page, setPage] = useQueryState("page", parseAsInteger.withDefault(0));
  const [size, setSize] = useQueryState("size", parseAsInteger.withDefault(25));
  const [open, setOpen] = React.useState<AuditEntry | null>(null);
  const list = useApi<Paged<AuditEntry>>("/api/v1/audit", { entityType: entity, actor, action, from, to, page, size }, { keepPrevious: true });
  const [verify, setVerify] = React.useState<Verify | null>(null);
  const check = useAction(() => api<Verify>("/api/v1/audit/verify"), { invalidate: [], onSuccess: setVerify });
  React.useEffect(() => { check.mutate(undefined); /* once on open */ // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  const entries = list.data?.items;
  const position = entries?.findIndex((entry) => entry.id === open?.id) ?? -1;
  const previous = position > 0 ? entries?.[position - 1] : undefined;
  const next = position >= 0 ? entries?.[position + 1] : undefined;
  React.useEffect(() => {
    if (!open) return;
    const move = (event: KeyboardEvent) => {
      if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey
        || (event.target instanceof HTMLElement && event.target.closest("input,textarea,select,[contenteditable=true]"))) return;
      if (event.key === "ArrowLeft" && previous) { event.preventDefault(); setOpen(previous); }
      if (event.key === "ArrowRight" && next) { event.preventDefault(); setOpen(next); }
    };
    window.addEventListener("keydown", move);
    return () => window.removeEventListener("keydown", move);
  }, [open, previous, next]);

  const columns = React.useMemo<ColumnDef<AuditEntry, unknown>[]>(() => [
    { accessorKey: "id", header: "#", cell: ({ row: { original: a } }) => <span className="font-mono text-[12px] text-faint">{a.id}</span> },
    { accessorKey: "at", header: "When", cell: ({ row: { original: a } }) => <span className="whitespace-nowrap text-muted">{dateTime(a.at)}</span> },
    { accessorKey: "actorName", header: "Who", cell: ({ row: { original: a } }) => <div><p className="text-fg">{a.actorName || "Name not recorded"}</p><p className="text-[11.5px] text-faint">{a.actorId === "system" ? "Automatic update" : a.roles?.split(",").map((role) => auditLabel(role.trim())).join(", ") || "System service"}</p></div> },
    { accessorKey: "action", header: "What", cell: ({ row: { original: a } }) => <Badge tone={a.action?.includes("approve") ? "good" : a.action?.includes("reject") || a.action?.includes("revers") ? "bad" : "neutral"} dot={false}>{auditAction(a.action)}</Badge> },
    { accessorKey: "entityType", header: "Record", cell: ({ row: { original: a } }) => <span className="text-fg">{auditLabel(a.entityType)}</span> },
    { accessorKey: "ip", header: "From", cell: ({ row: { original: a } }) => <span className="text-[12px] text-muted">{a.ip === "internal" ? "Internal system" : a.ip || "Not recorded"}</span> },
  ], []);

  return (
    <>
      <PageHeader title="Audit trail"
        actions={<Button loading={check.isPending} onClick={() => check.mutate(undefined)}><ShieldCheck />Verify chain</Button>} />
      {verify ? (
        <div className={cn("mb-5 flex items-center gap-3 rounded-xl border px-4 py-3 text-[13.5px] animate-in fade-in-0", verify.intact ? "border-good/30 bg-good-soft text-good" : "border-bad/30 bg-bad-soft text-bad")}>
          {verify.intact ? <CircleCheck className="size-5" /> : <TriangleExclamationPoint className="size-5" />}
          {verify.intact ? `Integrity check passed: ${verify.rows.toLocaleString("en-GH")} entries checked. No changes or removals detected.` : `Integrity check failed${verify.firstBrokenId != null ? ` at entry #${verify.firstBrokenId}` : ""}. Report this to the finance manager and IT security.`}
        </div>
      ) : null}
      <Toolbar>
        <SearchBox value={actor} onChange={(v) => { setActor(v || null); setPage(0); }} placeholder="Who (name or ID)" className="sm:w-56" />
        <SearchBox value={action} onChange={(v) => { setAction(v || null); setPage(0); }} placeholder="Activity, e.g. invoice issued" className="sm:w-56" />
        <select value={entity} onChange={(e) => { setEntity(e.target.value || null); setPage(0); }} aria-label="Record type" className="h-9 rounded-lg border border-border bg-surface px-3 text-[13px]">
          <option value="">Every record type</option>{ENTITIES.map((e) => <option key={e} value={e}>{humanize(e)}</option>)}
        </select>
        <div className="ml-auto"><DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(0); }} /></div>
      </Toolbar>
      <DataTable columns={columns} data={list.data?.items} loading={list.isLoading} onRowClick={setOpen} getRowId={(a) => String(a.id)} dense
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage} empty={<EmptyState icon={<ShieldCheck />} title="No entries match" />} />
      <Sheet open={!!open} onOpenChange={(o) => !o && setOpen(null)} width="max-w-3xl"
        title={open ? <span className="inline-flex items-center gap-2"><ShieldCheck className="size-4 text-faint" /><span>Entry <span className="font-mono">#{open.id}</span></span></span> : "Audit entry"}
        subtitle={open ? `${auditLabel(open.entityType)} · ${dateTime(open.at)}` : null}
        actions={open ? <div className="flex items-center gap-2">
          <span className="hidden sm:inline-flex"><Badge tone="neutral" dot={false}>Recorded</Badge></span>
          <button type="button" aria-label="Copy audit entry number" title="Copy entry number" className="grid size-7 place-items-center rounded-md text-faint hover:bg-surface-3 hover:text-ink"
            onClick={async () => { try { await navigator.clipboard.writeText(String(open.id)); toast.success("Entry number copied"); } catch { toast.error("Could not copy the entry number"); } }}><Copy className="size-3.5" /></button>
          {entries && entries.length > 1 && position >= 0 ? <span className="flex items-center rounded-lg border border-border">
            <button type="button" aria-label="Previous audit entry" title="Previous entry (left arrow)" disabled={!previous} onClick={() => previous && setOpen(previous)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30"><ChevronLeft className="size-4" /></button>
            <span className="hidden px-1 text-[11px] tabular text-faint sm:inline">{position + 1}/{entries.length}</span>
            <button type="button" aria-label="Next audit entry" title="Next entry (right arrow)" disabled={!next} onClick={() => next && setOpen(next)} className="grid size-7 place-items-center text-muted hover:text-ink disabled:opacity-30"><ChevronRight className="size-4" /></button>
          </span> : null}
        </div> : null}>
        {open ? <AuditDetail entry={open} /> : null}
      </Sheet>
    </>
  );
}
