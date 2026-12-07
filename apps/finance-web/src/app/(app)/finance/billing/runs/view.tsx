"use client";
import { Can } from "@/components/can";

import type { RunPreview, RunResult, RunSummary } from "@pms/api-client";
import {
  Badge, Button, cn, type ColumnDef, compactMoney, DataTable, date, dateTime, EmptyState, Field, humanize, Input, money, NativeSelect, PageHeader, Sheet,
  Skeleton, StatCard, StatGrid, StatusBadge, tonnes, toNumber, Segmented, number } from "@pms/ui";
import { ArrowLeft, ArrowRight, CircleCheck, CircleX, FileText, ListChecks, Plus, Send, X } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { useRouter } from "next/navigation";
import { useQueryState, parseAsString } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { MiniTable, Section, today, matchesQuery, SearchBox, Toolbar } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { parseAsFlag } from "@/lib/flags";
import { useCan } from "@/lib/me";

type RunDetail = {
  run: RunSummary;
  invoices: { id: string; invoice_no: string | null; status: string; total: string; group_key: string; customer_name: string; customer_code: string }[];
  exceptions: { itemId: string; sourceRef: string; customerName: string; code: string; message: string }[];
};
type Outcome = { invoiceId: string; issued: boolean; invoiceNo: string | null; error: string | null };

export default function RunsPage() {
  const can = useCan();
  const [wizard, setWizard] = useQueryState("new", parseAsFlag);
  const [open, setOpen] = useQueryState("open");
  const runs = useApi<RunSummary[]>("/api/v1/billing/runs");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [only, setOnly] = useQueryState("only", parseAsString.withDefault(""));
  const rows = (runs.data ?? []).filter((r) => matchesQuery(q, r.runNo, r.createdName, r.dateTo, r.dateFrom) && (only !== "exceptions" || (r.exceptionCount ?? 0) > 0));
  const router = useRouter();
  const waiting = useApi<{ unbilled: number; unbilled_value: string; price_errors: number; customers: number; unbilled_tonnes: string }>("/api/v1/billing/items/summary");
  const stats = useApi<{ drafts: number; drafts_value: string }>("/api/v1/billing/invoices/stats");
  const month = new Intl.DateTimeFormat("en-CA", { timeZone: "Africa/Accra", year: "numeric", month: "2-digit" }).format(new Date()).slice(0, 7);
  const thisMonth = (runs.data ?? []).filter((r) => String(r.createdAt ?? "").slice(0, 7) === month && r.status !== "CANCELLED");
  const withExceptions = (runs.data ?? []).filter((r) => (r.exceptionCount ?? 0) > 0);
  const w = waiting.data;

  const columns = React.useMemo<ColumnDef<RunSummary, unknown>[]>(() => [
    { accessorKey: "runNo", header: "Run", cell: ({ row: { original: r } }) => <span className="font-mono text-[12.5px] font-medium text-ink">{r.runNo}</span> },
    { id: "range", header: "Deliveries up to", cell: ({ row: { original: r } }) => <span className="text-muted">{r.dateFrom ? `${date(r.dateFrom)} – ` : ""}{date(r.dateTo)}</span> },
    { accessorKey: "draftsCreated", header: "Invoices", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="tabular">{r.draftsCreated}</span> },
    { accessorKey: "itemsBilled", header: "Deliveries", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="tabular">{r.itemsBilled}</span> },
    { accessorKey: "exceptionCount", header: "Exceptions", meta: { align: "right" }, cell: ({ row: { original: r } }) => r.exceptionCount ? <Badge tone="warn">{r.exceptionCount}</Badge> : <span className="text-faint">—</span> },
    { accessorKey: "createdName", header: "Run by", cell: ({ row: { original: r } }) => <div><p className="text-fg">{r.createdName}</p><p className="text-[11.5px] text-faint">{dateTime(r.createdAt)}</p></div> },
    { accessorKey: "status", header: "Status", cell: ({ row: { original: r } }) => <StatusBadge status={r.status} /> },
    { accessorKey: "total", header: "Total", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="font-semibold tabular">{money(r.total)}</span> },
  ], []);

  return (
    <>
      <PageHeader title="Billing runs"
        actions={can("BILLING_RUN") ? <Button variant="primary" onClick={() => setWizard(true)}><Plus />New billing run</Button> : null} />
      <StatGrid className="mb-5">
        <StatCard label="Waiting to be billed" value={w ? toNumber(w.unbilled_value) : null} money href="/finance/billing/unbilled" onNavigate={(h) => router.push(h)}
          sub={w ? (w.price_errors ? <span className="text-warn">{w.price_errors} deliver{w.price_errors === 1 ? "y needs" : "ies need"} a price first</span>
            : `${number(w.unbilled)} deliveries · ${tonnes(w.unbilled_tonnes)} · ${number(w.customers)} distributors`) : undefined} />
        <StatCard label="Drafts to issue" value={stats.data ? stats.data.drafts : null} tone={stats.data?.drafts ? "warn" : undefined}
          href="/finance/billing/invoices?status=DRAFT" onNavigate={(h) => router.push(h)}
          sub={stats.data ? (stats.data.drafts ? `${compactMoney(stats.data.drafts_value)} waiting to be issued` : "Every invoice is issued") : undefined} />
        <StatCard label="Billed by runs this month" value={runs.data ? thisMonth.reduce((n, r) => n + toNumber(r.total), 0) : null} money
          sub={`${thisMonth.length} run${thisMonth.length === 1 ? "" : "s"} · ${thisMonth.reduce((n, r) => n + (r.draftsCreated ?? 0), 0)} invoices`} />
        <StatCard label="Runs with exceptions" value={runs.data ? withExceptions.length : null} tone={withExceptions.length ? "warn" : undefined}
          onClick={() => setOnly(only === "exceptions" ? null : "exceptions")} active={only === "exceptions"}
          sub={withExceptions.length ? `${withExceptions.reduce((n, r) => n + (r.exceptionCount ?? 0), 0)} deliveries left out` : "Every delivery was billed"} />
      </StatGrid>
      <Toolbar>
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Run number, date or who ran it" />
        <Segmented value={only} onChange={(v) => setOnly(v || null)} options={[{ value: "", label: "All runs" }, { value: "exceptions", label: "With exceptions" }]} />
      </Toolbar>
      <DataTable columns={columns} data={rows} loading={runs.isLoading} onRowClick={(r) => setOpen(r.id!)} getRowId={(r) => r.id!}
        empty={<EmptyState icon={<ListChecks />} title="No billing runs yet" />} />
      <Can any={["BILLING_RUN"]}><RunWizard open={wizard && can("BILLING_RUN")} onClose={() => setWizard(null)} /></Can>
      <RunSheet id={open} onClose={() => setOpen(null)} />
    </>
  );
}

const POLICIES = ["PER_DELIVERY", "PER_ORDER", "ORDER_ELSE_DAILY", "DAILY", "WEEKLY", "MONTHLY"];
const STEPS = ["Scope", "Preview", "Issue"] as const;

function RunWizard({ open, onClose }: { open: boolean; onClose: () => void }) {
  const can = useCan();
  const [step, setStep] = React.useState(0);
  const [to, setTo] = React.useState(today());
  const [from, setFrom] = React.useState("");
  const [customers, setCustomers] = React.useState<PickedCustomer[]>([]);
  const [policy, setPolicy] = React.useState("");
  const [preview, setPreview] = React.useState<RunPreview | null>(null);
  const [result, setResult] = React.useState<RunResult | null>(null);
  const [outcomes, setOutcomes] = React.useState<Outcome[] | null>(null);

  const scope = { from: from || null, to, customerIds: customers.length ? customers.map((c) => c.id) : null, policyOverride: policy || null };
  const doPreview = useAction(() => api<RunPreview>("/api/v1/billing/runs/preview", { body: scope }), { invalidate: [], onSuccess: (p) => { setPreview(p); setStep(1); } });
  const doRun = useAction(() => api<RunResult>("/api/v1/billing/runs", { body: scope }), {
    success: (r) => `${r.runNo}: ${r.drafts} draft invoice${r.drafts === 1 ? "" : "s"} created`,
    invalidate: ["/api/v1/billing", "/api/v1/command-centre"], onSuccess: (r) => { setResult(r); setStep(2); },
  });
  const doIssue = useAction(() => api<Outcome[]>("/api/v1/billing/invoices/issue", { body: { invoiceIds: result?.invoiceIds ?? [] } }), {
    success: (o) => `${o.filter((x) => x.issued).length} invoices issued and posted`,
    invalidate: ["/api/v1/billing", "/api/v1/command-centre", "/api/v1/ledger"], onSuccess: setOutcomes,
  });

  const close = () => {
    onClose();
    setTimeout(() => { setStep(0); setPreview(null); setResult(null); setOutcomes(null); setCustomers([]); setPolicy(""); setFrom(""); setTo(today()); }, 250);
  };
  const p = preview;

  return (
    <Sheet open={open} onOpenChange={(o) => !o && close()} width="max-w-4xl" title="New billing run"
      subtitle={<Stepper step={step} />}>
      {step === 0 ? (
        <div className="grid max-w-xl gap-5">
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Deliveries up to and including"><Input type="date" value={to} max={today()} onChange={(e) => setTo(e.target.value)} /></Field>
            <Field label="From (optional)"><Input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
          </div>
          <Field label="Distributors (all by default)">
            <div className="grid gap-2">
              {customers.length ? (
                <div className="flex flex-wrap gap-1.5">
                  {customers.map((c) => (
                    <span key={c.id} className="inline-flex items-center gap-1.5 rounded-full border border-border bg-surface-2 py-1 pl-2.5 pr-1.5 text-[12.5px]">
                      {c.name}
                      <button type="button" aria-label={`Remove ${c.name}`} onClick={() => setCustomers((l) => l.filter((x) => x.id !== c.id))} className="rounded-full p-0.5 text-faint hover:bg-surface-3 hover:text-fg"><X className="size-3" /></button>
                    </span>
                  ))}
                </div>
              ) : null}
              <CustomerPicker value={null} onChange={(c) => c && setCustomers((l) => l.some((x) => x.id === c.id) ? l : [...l, c])} placeholder="Add a distributor…" />
            </div>
          </Field>
          <Field label="Group deliveries">
            <NativeSelect value={policy} onChange={(e) => setPolicy(e.target.value)}>
              <option value="">Use each distributor's policy</option>
              {POLICIES.map((x) => <option key={x} value={x}>{humanize(x)}</option>)}
            </NativeSelect>
          </Field>
          <div className="flex justify-end"><Button variant="primary" loading={doPreview.isPending} onClick={() => doPreview.mutate(undefined)}>Preview<ArrowRight /></Button></div>
        </div>
      ) : null}

      {step === 1 && p ? (
        <div className="grid gap-5">
          <div className="grid gap-3 sm:grid-cols-4">
            <Tile label="Invoices" value={String(p.groups?.length ?? 0)} />
            <Tile label="Deliveries" value={String(p.items ?? 0)} />
            <Tile label="Tonnes" value={tonnes(p.groups?.reduce((s, g) => s + toNumber(g.tonnes), 0))} />
            <Tile label="Total" value={money(p.total)} strong />
          </div>
          {p.exceptions?.length ? (
            <div className="rounded-xl border border-warn/30 bg-warn-soft p-4 text-[13px]">
              <p className="mb-2 font-semibold text-warn">{p.exceptions.length} deliver{p.exceptions.length === 1 ? "y" : "ies"} will be left out</p>
              <ul className="grid gap-1 text-fg">{p.exceptions.map((e) => <li key={e.itemId}><span className="font-mono text-[12px]">{e.sourceRef}</span> · {e.customerName}: {e.message}</li>)}</ul>
            </div>
          ) : null}
          <MiniTable rows={p.groups} empty="Nothing to bill in this scope." cols={[
            { h: "Customer", c: (g) => <div><p className="font-medium">{g.customerName}</p><p className="text-[11.5px] text-faint">{g.customerCode} · {humanize(g.policy)}</p></div> },
            { h: "Invoice covers", c: (g) => <span className="text-muted">{g.label}</span> },
            { h: "Deliveries", right: true, c: (g) => g.deliveries },
            { h: "Tonnes", right: true, c: (g) => tonnes(g.tonnes) },
            { h: "Net", right: true, c: (g) => money(g.net) },
            { h: "Tax", right: true, c: (g) => money(g.tax) },
            { h: "Total", right: true, c: (g) => <span className="font-semibold">{money(g.total)}</span> },
          ]} foot={["Total", "", String(p.items), tonnes(p.groups?.reduce((s, g) => s + toNumber(g.tonnes), 0)), money(p.groups?.reduce((s, g) => s + toNumber(g.net), 0)), money(p.groups?.reduce((s, g) => s + toNumber(g.tax), 0)), money(p.total)]} />
          <div className="flex justify-between">
            <Button onClick={() => setStep(0)}><ArrowLeft />Change scope</Button>
            <Button variant="primary" disabled={!p.groups?.length} loading={doRun.isPending} onClick={() => doRun.mutate(undefined)}>Create {p.groups?.length ?? 0} draft invoice{p.groups?.length === 1 ? "" : "s"}<ArrowRight /></Button>
          </div>
        </div>
      ) : null}

      {step === 2 && result ? (
        <div className="grid gap-5">
          <div className="flex items-center gap-4 rounded-xl border border-border bg-surface p-4">
            <span className="grid size-10 place-items-center rounded-full bg-good-soft text-good"><CircleCheck className="size-5" /></span>
            <div className="flex-1">
              <p className="font-semibold text-ink">{result.runNo}: {result.drafts} drafts created for {money(result.total)}</p>
              <p className="text-[13px] text-muted">Drafts can still be checked and discarded. Issuing numbers them, posts them to the ledger and sends them for GRA E-VAT signing.</p>
            </div>
          </div>
          {outcomes ? (
            <MiniTable rows={outcomes} cols={[
              { h: "Invoice", c: (o) => o.issued ? <Link textOnly href={`/finance/billing/invoices?open=${o.invoiceId}`} className="font-mono text-[12.5px] text-accent hover:underline">{o.invoiceNo}</Link> : <span className="text-muted">Draft</span> },
              { h: "Result", c: (o) => o.issued ? <span className="inline-flex items-center gap-1.5 text-good"><CircleCheck className="size-4" />Issued and posted</span> : <span className="inline-flex items-center gap-1.5 text-bad"><CircleX className="size-4" />{o.error}</span> },
            ]} />
          ) : null}
          <div className="flex justify-between">
            <Button asChild><Link href={`/finance/billing/invoices?status=DRAFT`} onClick={close}><FileText />Review drafts first</Link></Button>
            {outcomes ? <Button variant="primary" onClick={close}>Done</Button>
              : can("INVOICE_ISSUE") ? <Button variant="primary" loading={doIssue.isPending} onClick={() => doIssue.mutate(undefined)}><Send />Issue all {result.drafts}</Button> : null}
          </div>
        </div>
      ) : null}
    </Sheet>
  );
}

function Stepper({ step }: { step: number }) {
  return (
    <ol className="mt-1 flex items-center gap-2 text-[12.5px]">
      {STEPS.map((s, i) => (
        <li key={s} className="flex items-center gap-2">
          <span className={cn("grid size-5 place-items-center rounded-full text-[11px] font-semibold",
            i < step ? "bg-good text-good-fg" : i === step ? "bg-accent text-accent-fg" : "bg-surface-3 text-faint")}>{i < step ? "✓" : i + 1}</span>
          <span className={i === step ? "font-medium text-fg" : "text-muted"}>{s}</span>
          {i < STEPS.length - 1 ? <span className="h-px w-6 bg-border" /> : null}
        </li>
      ))}
    </ol>
  );
}

function Tile({ label, value, strong }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className="rounded-xl border border-border bg-surface p-3.5">
      <p className="text-[12px] text-muted">{label}</p>
      <p className={cn("mt-0.5 font-semibold tabular text-ink", strong ? "text-[20px]" : "text-[18px]")}>{value}</p>
    </div>
  );
}

function RunSheet({ id, onClose }: { id: string | null; onClose: () => void }) {
  const { data } = useApi<RunDetail>(id ? `/api/v1/billing/runs/${id}` : null);
  const r = data?.run;
  return (
    <Sheet open={!!id} onOpenChange={(o) => !o && onClose()} title={r?.runNo ?? "Billing run"}
      subtitle={r ? `Deliveries up to ${date(r.dateTo)} · run by ${r.createdName} ${dateTime(r.createdAt)}` : null}>
      {!data || !r ? <Skeleton className="h-48" /> : (
        <div className="grid gap-6">
          <div className="grid gap-3 sm:grid-cols-3">
            <Tile label="Invoices" value={String(r.draftsCreated)} />
            <Tile label="Deliveries" value={String(r.itemsBilled)} />
            <Tile label="Total" value={money(r.total)} strong />
          </div>
          <Section title="Invoices created">
            <MiniTable rows={data.invoices} cols={[
              { h: "Invoice", c: (i) => <Link textOnly href={`/finance/billing/invoices?open=${i.id}`} className="font-mono text-[12.5px] text-accent hover:underline">{i.invoice_no ?? "Draft"}</Link> },
              { h: "Customer", c: (i) => i.customer_name },
              { h: "Covers", c: (i) => <span className="text-muted">{i.group_key.replace(/^DAY:/, "Day ").replace(/^SO:/, "Order ").replace(/^WEEK:/, "Week ").replace(/^MONTH:/, "Month ").replace(/^DN:/, "Delivery ")}</span> },
              { h: "Status", c: (i) => <StatusBadge status={i.status} /> },
              { h: "Total", right: true, c: (i) => money(i.total) },
            ]} />
          </Section>
          {data.exceptions.length ? (
            <Section title="Left out">
              <MiniTable rows={data.exceptions} cols={[
                { h: "Delivery", c: (e) => <span className="font-mono text-[12px]">{e.sourceRef}</span> },
                { h: "Customer", c: (e) => e.customerName },
                { h: "Why", c: (e) => <span className="text-warn">{e.message}</span> },
              ]} />
            </Section>
          ) : null}
        </div>
      )}
    </Sheet>
  );
}
