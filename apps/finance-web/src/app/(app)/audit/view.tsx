"use client";

import type { AuditEntry } from "@pms/api-client";
import { Badge, Button, cn, type ColumnDef, DataTable, dateTime, EmptyState, humanize, PageHeader, Sheet } from "@pms/ui";
import { CircleCheck, Link2, ShieldCheck, TriangleExclamationPoint } from "lucide-react";
import { parseAsInteger, parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { DateRange, SearchBox, Toolbar } from "@/components/toolbar";
import { api, type Paged, useAction, useApi } from "@/lib/api";

type Verify = { rows: number; intact: boolean; brokenAt?: number };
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

  const columns = React.useMemo<ColumnDef<AuditEntry, unknown>[]>(() => [
    { accessorKey: "id", header: "#", cell: ({ row: { original: a } }) => <span className="font-mono text-[12px] text-faint">{a.id}</span> },
    { accessorKey: "at", header: "When", cell: ({ row: { original: a } }) => <span className="whitespace-nowrap text-muted">{dateTime(a.at)}</span> },
    { accessorKey: "actorName", header: "Who", cell: ({ row: { original: a } }) => <div><p className="text-fg">{a.actorName}</p><p className="text-[11.5px] text-faint">{a.roles || a.clientId}</p></div> },
    { accessorKey: "action", header: "What", cell: ({ row: { original: a } }) => <Badge tone={a.action?.includes("approve") ? "good" : a.action?.includes("reject") || a.action?.includes("revers") ? "bad" : "neutral"} dot={false}>{a.action}</Badge> },
    { accessorKey: "entityType", header: "Record", cell: ({ row: { original: a } }) => <div><p className="text-fg">{humanize(a.entityType)}</p><p className="font-mono text-[11px] text-faint">{a.entityId?.slice(0, 18)}</p></div> },
    { accessorKey: "ip", header: "From", cell: ({ row: { original: a } }) => <span className="font-mono text-[11.5px] text-faint">{a.ip}</span> },
  ], []);

  return (
    <>
      <PageHeader title="Audit trail"
        actions={<Button loading={check.isPending} onClick={() => check.mutate(undefined)}><ShieldCheck />Verify chain</Button>} />
      {verify ? (
        <div className={cn("mb-5 flex items-center gap-3 rounded-xl border px-4 py-3 text-[13.5px] animate-in fade-in-0", verify.intact ? "border-good/30 bg-good-soft text-good" : "border-bad/30 bg-bad-soft text-bad")}>
          {verify.intact ? <CircleCheck className="size-5" /> : <TriangleExclamationPoint className="size-5" />}
          {verify.intact ? `Chain intact: all ${verify.rows.toLocaleString("en-GH")} rows verified, none altered or removed.` : `Chain broken at row ${verify.brokenAt}. Report this to the finance manager and IT security.`}
        </div>
      ) : null}
      <Toolbar>
        <SearchBox value={actor} onChange={(v) => { setActor(v || null); setPage(0); }} placeholder="Who (name or ID)" className="sm:w-56" />
        <SearchBox value={action} onChange={(v) => { setAction(v || null); setPage(0); }} placeholder="Action, e.g. invoice.issued" className="sm:w-56" />
        <select value={entity} onChange={(e) => { setEntity(e.target.value || null); setPage(0); }} aria-label="Record type" className="h-9 rounded-lg border border-border bg-surface px-3 text-[13px]">
          <option value="">Every record type</option>{ENTITIES.map((e) => <option key={e} value={e}>{humanize(e)}</option>)}
        </select>
        <div className="ml-auto"><DateRange from={from} to={to} onChange={(f, t) => { setFrom(f || null); setTo(t || null); setPage(0); }} /></div>
      </Toolbar>
      <DataTable columns={columns} data={list.data?.items} loading={list.isLoading} onRowClick={setOpen} getRowId={(a) => String(a.id)} dense
        page={page} pageSize={size} onPageSizeChange={(s) => { setSize(s === 25 ? null : s); setPage(0); }} total={list.data?.total} onPageChange={setPage} empty={<EmptyState icon={<ShieldCheck />} title="No entries match" />} />
      <Sheet open={!!open} onOpenChange={(o) => !o && setOpen(null)} title={open?.action ?? ""} subtitle={open ? `#${open.id} · ${open.actorName} · ${dateTime(open.at)}` : null}>
        {open ? (
          <div className="grid gap-5">
            <dl className="grid gap-3 rounded-xl border border-border bg-surface p-4 text-[13px] sm:grid-cols-2">
              {[["Record", `${humanize(open.entityType)} ${open.entityId}`], ["Signed in as", `${open.actorId} (${open.roles || "service"})`], ["Client", open.clientId], ["IP", open.ip], ["Request", open.requestId ?? "—"]].map(([k, v]) => (
                <div key={k}><dt className="text-[12px] text-muted">{k}</dt><dd className="break-all font-mono text-[12px] text-fg">{v}</dd></div>
              ))}
            </dl>
            <div className="grid gap-3 sm:grid-cols-2">
              <Json title="Before" text={open.beforeState} />
              <Json title="After" text={open.afterState} highlight />
            </div>
            <p className="flex items-start gap-2 break-all font-mono text-[11.5px] text-faint"><Link2 className="mt-0.5 size-3.5 shrink-0" />{open.hash}</p>
          </div>
        ) : null}
      </Sheet>
    </>
  );
}

function Json({ title, text, highlight }: { title: string; text?: string | null; highlight?: boolean }) {
  let pretty = "—";
  try { pretty = text ? JSON.stringify(JSON.parse(text), null, 2) : "—"; } catch { pretty = text ?? "—"; }
  return (
    <div className={cn("rounded-xl border p-3", highlight ? "border-accent/30 bg-accent-soft/40" : "border-border bg-surface-2")}>
      <p className="mb-1.5 text-[11.5px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</p>
      <pre className="max-h-80 overflow-auto whitespace-pre-wrap font-mono text-[12px] leading-relaxed text-fg scrollbar-thin">{pretty}</pre>
    </div>
  );
}
