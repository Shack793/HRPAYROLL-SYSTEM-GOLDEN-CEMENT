"use client";
import { Can } from "@/components/can";

import {
  Badge, Button, type ColumnDef, compactMoney, DataTable, dateTime, Dialog, EmptyState, Field, humanize, Input, Meter, money, PageHeader,
  relative, Segmented, StatCard, StatusBadge, Textarea, toNumber, number } from "@pms/ui";
import { Ban, CircleCheck, Gauge, LockOpen, ShieldCheck } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { MoneyInput, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, useAction, useApi } from "@/lib/api";
import { useCan, useMe } from "@/lib/me";

type Desk = {
  id: string; code: string; name: string; segment: string; account_type: string; credit_limit: string; status: string; terms_days: number;
  open_balance: string; overdue: string; oldest_overdue_days: number; unbilled: string; reserved: string; deposits: string;
  hold_reasons: string | null; exposure: string; available: string; utilisation: string | null;
};
type Hold = { id: string; customer_id: string; customer_name: string; customer_code: string; reason: string; note: string | null; active: boolean; placed_name: string; placed_at: string; released_name: string | null; released_at: string | null ; release_request_no?: string | null };
type Override = { id: string; customer_id: string; customer_name: string; order_ref: string | null; amount: string; reason: string; status: string; valid_until: string | null; requested_name: string; created_at: string; decided_name: string | null; used_at: string | null };
type Check = { id: string; customer_id: string; customer_name: string; order_ref: string | null; amount: string; decision: string; reasons: string; available: string; requested_by: string; created_at: string };
type Decision = { decision: string; customerName: string; requested: string; creditLimit: string; exposure: string; available: string; reasons: string[]; message: string };

const REASON: Record<string, string> = {
  OVERDUE: "Overdue", OVER_LIMIT: "Over limit", OVER_CREDIT_LIMIT: "Over limit", ON_HOLD: "On hold", MANUAL: "Held by credit control",
  BLOCKED: "Account blocked", ACCOUNT_BLOCKED: "Account blocked", PAYMENT_REQUIRED: "Needs payment first", OVERRIDE_APPLIED: "Override used",
  CUSTOMER_NOT_ACTIVE: "Not active",
};
/** Why dispatch would hold a credit load now: active holds, plus a full limit (which the check refuses even without a hold). */
const blockers = (r: Desk) => {
  const list = (r.hold_reasons ?? "").split(",").map((x) => x.trim()).filter(Boolean);
  if (r.account_type === "ACCOUNT" && toNumber(r.available) < 0 && !list.includes("OVER_LIMIT")) list.push("OVER_LIMIT");
  return list;
};
const reasonLabel = (r: string) => REASON[r.trim().toUpperCase().replace(/ /g, "_")] ?? humanize(r.trim());

export default function CreditPage() {
  const can = useCan();
  const [tab, setTab] = useQueryState("tab", parseAsString.withDefault("desk"));
  const [issues, setIssues] = React.useState(false);
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [decision, setDecision] = useQueryState("decision", parseAsString.withDefault(""));
  const desk = useApi<Desk[]>("/api/v1/credit/desk");
  const holds = useApi<Hold[]>("/api/v1/credit/holds", { active: true });
  const overrides = useApi<Override[]>("/api/v1/credit/overrides");
  const checks = useApi<Check[]>(tab === "decisions" ? "/api/v1/credit/checks" : null);
  const [dialog, setDialog] = React.useState<null | "hold" | "override" | "test">(null);
  const [release, setRelease] = React.useState<Hold | null>(null);

  const d = desk.data ?? [];
  const account = d.filter((r) => r.account_type === "ACCOUNT");
  const over = account.filter((r) => toNumber(r.available) < 0);
  const heldToday = (checks.data ?? []).filter((c) => c.decision === "HOLD" && new Date(c.created_at).toDateString() === new Date().toDateString()).length;
  const exposure = account.reduce((s, r) => s + toNumber(r.exposure), 0);
  const limits = account.reduce((s, r) => s + toNumber(r.credit_limit), 0);

  const deskCols = React.useMemo<ColumnDef<Desk, unknown>[]>(() => [
    { accessorKey: "name", header: "Distributor", cell: ({ row: { original: r } }) => (
      <div className="min-w-0"><Link textOnly href={`/finance/customers/${r.id}`} className="block truncate font-medium text-fg hover:text-accent">{r.name}</Link><p className="text-[11.5px] text-faint">{r.code} · {humanize(r.account_type)}</p></div>
    ) },
    { accessorKey: "open_balance", header: "Owes", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <div className="text-right"><p className="tabular">{money(r.open_balance)}</p>{toNumber(r.overdue) > 0 ? <p className="text-[11.5px] text-bad tabular">{money(r.overdue)} · {r.oldest_overdue_days}d</p> : null}</div>
    ), sortingFn: (a, b) => toNumber(a.original.open_balance) - toNumber(b.original.open_balance) },
    { accessorKey: "unbilled", header: "Not yet billed", meta: { align: "right" }, cell: ({ row: { original: r } }) => <span className="tabular text-muted">{money(r.unbilled)}</span> },
    { accessorKey: "exposure", header: "Exposure", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <div className="text-right"><p className="font-semibold tabular">{money(r.exposure)}</p>{toNumber(r.reserved) > 0 ? <p className="text-[11.5px] text-violet tabular">{money(r.reserved)} loading now</p> : null}</div>
    ), sortingFn: (a, b) => toNumber(a.original.exposure) - toNumber(b.original.exposure) },
    { id: "use", header: "Of limit", cell: ({ row: { original: r } }) => r.account_type === "ACCOUNT"
      ? <div className="w-32"><Meter value={r.utilisation == null ? null : toNumber(r.utilisation)} showLabel /><p className="text-[11.5px] text-faint tabular">{money(r.credit_limit, { decimals: false })}</p></div>
      : <span className="text-[12.5px] text-violet tabular">{money(r.deposits)} in wallet</span>, sortingFn: (a, b) => toNumber(a.original.utilisation) - toNumber(b.original.utilisation) },
    { accessorKey: "available", header: "Available", meta: { align: "right" }, cell: ({ row: { original: r } }) => (
      <span className={`font-semibold tabular ${toNumber(r.available) < 0 ? "text-bad" : "text-good"}`}>{money(r.available)}</span>
    ), sortingFn: (a, b) => toNumber(a.original.available) - toNumber(b.original.available) },
    { id: "state", header: "Loading", cell: ({ row: { original: r } }) => {
      const reasons = blockers(r);
      return reasons.length
        ? <div className="flex flex-wrap gap-1">{reasons.map((x) => <Badge key={x} tone="bad">{reasonLabel(x)}</Badge>)}</div>
        : <Badge tone="good">Clear</Badge>;
    } },
  ], []);

  return (
    <>
      <PageHeader title="Credit control"
        actions={<div className="flex gap-2">
          <Button onClick={() => setDialog("test")}><Gauge />Test a load</Button>
          {can("CREDIT_CONTROL") ? <Button onClick={() => setDialog("override")}><ShieldCheck />Request override</Button> : null}
          {can("CREDIT_CONTROL") ? <Button variant="primary" onClick={() => setDialog("hold")}><Ban />Place hold</Button> : null}
        </div>} />

      <div className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard label="Credit exposure" money value={exposure} sub={`${(limits ? Math.round((exposure / limits) * 100) : 0).toLocaleString("en-GH")}% of ${compactMoney(limits)} in limits`} />
        <StatCard label="Over their limit" value={over.length} sub={over.length ? over.slice(0, 2).map((r) => r.name).join(", ") + (over.length > 2 ? "…" : "") : "Everyone is within limit"} />
        <StatCard label="On hold" value={holds.data?.length ?? 0} sub="Credit loads refused at dispatch" href="#" onNavigate={() => setTab("holds")} />
        <StatCard label="Overrides waiting" value={(overrides.data ?? []).filter((o) => o.status === "REQUESTED").length} sub="One-off approvals for a load" href="#" onNavigate={() => setTab("overrides")} />
      </div>

      <div className="mb-4 flex flex-wrap items-center gap-2.5">
        <SearchBox value={q} onChange={(v) => setQ(v || null)} placeholder="Distributor, code or order" />
        <Segmented value={tab} onChange={setTab} options={[
          { value: "desk", label: "Desk" }, { value: "holds", label: "Holds", count: holds.data?.length },
          { value: "overrides", label: "Overrides" }, { value: "decisions", label: "Dispatch decisions" },
        ]} />
        {tab === "desk" ? (
          <button type="button" onClick={() => setIssues(!issues)} className={`h-9 rounded-lg border px-3 text-[13px] font-medium ${issues ? "border-warn/40 bg-warn-soft text-warn" : "border-border bg-surface text-muted hover:text-fg"}`}>Only problems</button>
        ) : null}
        {tab === "decisions" ? <Segmented value={decision} onChange={(v) => setDecision(v || null)} options={[{ value: "", label: "All decisions" }, { value: "APPROVED", label: "Allowed" }, { value: "HOLD", label: "Held" }]} /> : null}
        {tab === "decisions" && heldToday ? <span className="ml-auto text-[12.5px] text-muted">{number(heldToday)} loads held today</span> : null}
      </div>

      {tab === "desk" ? (
        <DataTable columns={deskCols} data={d.filter((r) => (!issues || blockers(r).length > 0) && matchesQuery(q, r.name, r.code, r.segment))} loading={desk.isLoading} getRowId={(r) => r.id}
          rowClassName={(r) => (blockers(r).length ? "bg-bad-soft/25" : undefined)} />
      ) : null}

      {tab === "holds" ? (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {(holds.data ?? []).filter((h) => matchesQuery(q, h.customer_name, h.customer_code, h.reason, h.note)).map((h) => (
            <div key={h.id} className="grid gap-2 rounded-xl border border-border bg-surface p-4 shadow-card">
              <div className="flex items-start justify-between gap-3">
                <div><Link textOnly href={`/finance/customers/${h.customer_id}`} className="font-semibold text-ink hover:text-accent">{h.customer_name}</Link><p className="text-[12px] text-faint">{h.customer_code}</p></div>
                <Badge tone="bad">{reasonLabel(h.reason)}</Badge>
              </div>
              <p className="text-[13.5px] text-fg">{h.note}</p>
              <p className="text-[12px] text-muted">{h.placed_name} · {relative(h.placed_at)}</p>
              {h.release_request_no ? <Badge tone="warn" className="mt-1 justify-self-start">Release asked · {h.release_request_no}</Badge>
                : can("CREDIT_CONTROL") ? <Button size="sm" className="mt-1 justify-self-start" onClick={() => setRelease(h)}><LockOpen />Release</Button> : null}
            </div>
          ))}
          {!holds.data?.length ? <div className="md:col-span-2 xl:col-span-3"><EmptyState icon={<CircleCheck />} title="No one is on hold" /></div> : null}
        </div>
      ) : null}

      {tab === "overrides" ? (
        <DataTable data={(overrides.data ?? []).filter((o) => matchesQuery(q, o.customer_name, o.order_ref, o.reason, o.requested_name))} loading={overrides.isLoading} getRowId={(r) => r.id} columns={[
          { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: o } }) => <Link textOnly href={`/finance/customers/${o.customer_id}`} className="font-medium text-fg hover:text-accent">{o.customer_name}</Link> },
          { accessorKey: "order_ref", header: "Order", cell: ({ row: { original: o } }) => <span className="font-mono text-[12.5px]">{o.order_ref ?? "Any load"}</span> },
          { accessorKey: "reason", header: "Reason", cell: ({ row: { original: o } }) => <p className="max-w-[360px] truncate text-muted" title={o.reason}>{o.reason}</p> },
          { id: "by", header: "Requested", cell: ({ row: { original: o } }) => <div><p>{o.requested_name}</p><p className="text-[11.5px] text-faint">{dateTime(o.created_at)}</p></div> },
          { accessorKey: "status", header: "Status", cell: ({ row: { original: o } }) => <div className="flex items-center gap-1.5"><StatusBadge status={o.status} />{o.used_at ? <Badge dot={false}>Used</Badge> : null}</div> },
          { accessorKey: "amount", header: "Amount", meta: { align: "right" }, cell: ({ row: { original: o } }) => <span className="font-semibold tabular">{money(o.amount)}</span> },
        ] as ColumnDef<Override, unknown>[]} empty={<EmptyState icon={<ShieldCheck />} title="No overrides" />} />
      ) : null}

      {tab === "decisions" ? (
        <DataTable data={(checks.data ?? []).filter((c) => (!decision || c.decision === decision) && matchesQuery(q, c.customer_name, c.order_ref, c.requested_by, c.reasons))} loading={checks.isLoading} getRowId={(r) => r.id} columns={[
          { accessorKey: "created_at", header: "When", cell: ({ row: { original: c } }) => <span className="text-muted">{dateTime(c.created_at)}</span> },
          { accessorKey: "customer_name", header: "Distributor", cell: ({ row: { original: c } }) => <Link textOnly href={`/finance/customers/${c.customer_id}`} className="font-medium text-fg hover:text-accent">{c.customer_name}</Link> },
          { accessorKey: "order_ref", header: "Load", cell: ({ row: { original: c } }) => <span className="font-mono text-[12.5px]">{c.order_ref ?? "—"}</span> },
          { accessorKey: "decision", header: "Decision", cell: ({ row: { original: c } }) => (
            <div className="flex flex-wrap gap-1">{c.decision === "APPROVED" ? <Badge tone="good">Load</Badge> : <Badge tone="bad">Held</Badge>}
              {c.reasons ? c.reasons.split(",").filter(Boolean).map((x) => <Badge key={x} tone="neutral" dot={false}>{reasonLabel(x)}</Badge>) : null}</div>
          ) },
          { accessorKey: "requested_by", header: "Asked by", cell: ({ row: { original: c } }) => <span className="text-muted">{c.requested_by}</span> },
          { accessorKey: "available", header: "Available then", meta: { align: "right" }, cell: ({ row: { original: c } }) => <span className="tabular text-muted">{money(c.available)}</span> },
          { accessorKey: "amount", header: "Load value", meta: { align: "right" }, cell: ({ row: { original: c } }) => <span className="font-semibold tabular">{money(c.amount)}</span> },
        ] as ColumnDef<Check, unknown>[]} />
      ) : null}

      <Can any={["CREDIT_CONTROL"]}><HoldDialog open={dialog === "hold"} onClose={() => setDialog(null)} /></Can>
      <Can any={["CREDIT_CONTROL"]}><OverrideDialog open={dialog === "override"} onClose={() => setDialog(null)} /></Can>
      <TestDialog open={dialog === "test"} onClose={() => setDialog(null)} />
      <Can any={["CREDIT_CONTROL"]}><ReleaseDialog hold={release} onClose={() => setRelease(null)} /></Can>
    </>
  );
}

function HoldDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [c, setC] = React.useState<PickedCustomer | null>(null);
  const [note, setNote] = React.useState("");
  const m = useAction(() => api("/api/v1/credit/holds", { body: { customerId: c?.id, note } }), {
    success: () => `${c?.name} is on hold`, invalidate: ["/api/v1/credit", "/api/v1/customers", "/api/v1/command-centre"], onSuccess: () => { onClose(); setC(null); setNote(""); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Place a credit hold" description="Blocks new credit loads until released."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="danger" disabled={!c || note.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Place hold</Button></>}>
      <div className="grid gap-4">
        <Field label="Distributor"><CustomerPicker value={c} onChange={setC} accountTypes={["ACCOUNT"]} autoFocus /></Field>
        <Field label="Why"><Textarea value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Cheque CHQ-00921 returned unpaid" /></Field>
      </div>
    </Dialog>
  );
}

function ReleaseDialog({ hold, onClose }: { hold: Hold | null; onClose: () => void }) {
  const me = useMe();
  const [note, setNote] = React.useState("");
  // The finance manager or general manager releases at once; anyone else asks them.
  const direct = !!me.roles?.some((r) => r === "finance_manager" || r === "general_manager");
  const m = useAction(() => api<{ released: boolean; requestNo: string | null }>(`/api/v1/credit/holds/${hold?.id}/release`, { body: { note } }), {
    success: (r) => r.released ? `${hold?.customer_name} can load again` : `Sent to the finance manager · ${r.requestNo}`,
    invalidate: ["/api/v1/credit", "/api/v1/customers", "/api/v1/command-centre", "/api/v1/approvals"], onSuccess: () => { onClose(); setNote(""); },
  });
  return (
    <Dialog open={!!hold} onOpenChange={(o) => !o && onClose()} title={`${direct ? "Release" : "Ask to release"} ${hold?.customer_name ?? ""}?`}
      description={direct ? (hold?.reason === "OVERDUE" ? "Overdue accounts may be held again tonight." : "Resumes credit loads within the limit.")
        : "The finance manager or general manager approves it."}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={note.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>{direct ? "Release hold" : "Send for approval"}</Button></>}>
      <Field label="Reason"><Textarea autoFocus value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Paid GH₵ 60,000 at the branch; balance within terms" /></Field>
    </Dialog>
  );
}

function OverrideDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [c, setC] = React.useState<PickedCustomer | null>(null);
  const [order, setOrder] = React.useState("");
  const [amount, setAmount] = React.useState("");
  const [hours, setHours] = React.useState("12");
  const [reason, setReason] = React.useState("");
  const m = useAction(() => api("/api/v1/credit/overrides", { body: { customerId: c?.id, orderRef: order || null, amount, reason, validHours: Number(hours) } }), {
    success: "Override sent for approval", invalidate: ["/api/v1/credit", "/api/v1/approvals"], onSuccess: () => { onClose(); setC(null); setOrder(""); setAmount(""); setReason(""); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Request a one-off override" 
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!c || toNumber(amount) <= 0 || reason.trim().length < 5} loading={m.isPending} onClick={() => m.mutate(undefined)}>Send for approval</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Distributor" className="sm:col-span-2"><CustomerPicker value={c} onChange={setC} accountTypes={["ACCOUNT"]} autoFocus /></Field>
        <Field label="Sales order (optional)"><Input value={order} onChange={(e) => setOrder(e.target.value)} className="font-mono" placeholder="SO-2026-…" /></Field>
        <Field label="Load value"><MoneyInput id="ov-amt" value={amount} onChange={setAmount} /></Field>
        <Field label="Valid for"><select value={hours} onChange={(e) => setHours(e.target.value)} className="h-10 w-full rounded-lg border border-border bg-surface px-3 text-[14px]">
          {["4", "12", "24", "48"].map((h) => <option key={h} value={h}>{h} hours after approval</option>)}
        </select></Field>
        <Field label="Reason" className="sm:col-span-2"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Distributor paid GH₵ 60,000 at the branch today; receipt follows" /></Field>
      </div>
    </Dialog>
  );
}

function TestDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [c, setC] = React.useState<PickedCustomer | null>(null);
  const [amount, setAmount] = React.useState("");
  const [result, setResult] = React.useState<Decision | null>(null);
  const m = useAction(() => api<Decision>("/api/v1/credit/checks", { body: { customerRef: c?.id, amount, reserve: false } }), { invalidate: [], onSuccess: setResult });
  React.useEffect(() => { if (!open) { setResult(null); setAmount(""); } }, [open]);
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="Would this load be allowed?"
      footer={<><Button onClick={onClose}>Close</Button><Button variant="primary" disabled={!c || toNumber(amount) <= 0} loading={m.isPending} onClick={() => m.mutate(undefined)}>Check</Button></>}>
      <div className="grid gap-4">
        <Field label="Distributor"><CustomerPicker value={c} onChange={(v) => { setC(v); setResult(null); }} autoFocus /></Field>
        <Field label="Load value"><MoneyInput id="t-amt" value={amount} onChange={(v) => { setAmount(v); setResult(null); }} /></Field>
        {result ? (
          <div className={`grid gap-1.5 rounded-xl border p-4 animate-in fade-in-0 ${result.decision === "APPROVED" ? "border-good/30 bg-good-soft" : "border-bad/30 bg-bad-soft"}`}>
            <p className={`flex items-center gap-2 text-[15px] font-semibold ${result.decision === "APPROVED" ? "text-good" : "text-bad"}`}>
              {result.decision === "APPROVED" ? <CircleCheck className="size-5" /> : <Ban className="size-5" />}{result.decision === "APPROVED" ? "Load allowed" : "Load held"}
            </p>
            <p className="text-[13.5px] text-fg">{result.message}</p>
            <p className="text-[12.5px] text-muted tabular">Limit {money(result.creditLimit)} · exposure {money(result.exposure)} · available {money(result.available)}</p>
          </div>
        ) : null}
      </div>
    </Dialog>
  );
}
