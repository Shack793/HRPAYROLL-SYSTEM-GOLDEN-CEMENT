"use client";
import "@/components/payables/presentation.css";
import { Can } from "@/components/can";

import type { PolicyView, RequestView } from "@pms/api-client";
import {
  Badge, Button, Card, cn, dateTime, Dialog, EmptyState, Field, humanize, Input, money, NativeSelect, PageHeader, relative, Segmented,
  Skeleton, StatusBadge, Textarea, toNumber, Pagination, usePaged,
} from "@pms/ui";
import { ArrowRight, BookOpen, CalendarCheck, Check, ClipboardCheck, FileText, Fingerprint, HandCoins, Inbox, Landmark, LockOpen, PackageSearch, PiggyBank, Receipt, RotateCcw, ScrollText, ShieldCheck, Tags, TrendingUp, Undo2, UserCog, UserPlus, X } from "lucide-react";
import { AccessLink as Link } from "@/components/access-link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { MoneyInput, matchesQuery, SearchBox } from "@/components/toolbar";
import { api, type Paged, stepUp, useAction, useApi } from "@/lib/api";
import { canAccessPage, canReviewApprovals, canRequestApprovals, canReviewRequest } from "@/lib/access";
import { useCan, useMe } from "@/lib/me";
import { useVoucherWindow, VoucherList, type VoucherRow } from "@/components/payables/vouchers";

const TYPE: Record<string, { label: string; icon: React.ReactNode; href?: (r: RequestView, p: Record<string, string>) => string | null }> = {
  CREDIT_NOTE: { label: "Credit note", icon: <Undo2 />, href: (_, p) => (p.invoiceId ? `/finance/billing/invoices?open=${p.invoiceId}` : "/finance/billing/corrections") },
  WRITE_OFF: { label: "Write-off", icon: <RotateCcw />, href: (_, p) => (p.invoiceId ? `/finance/billing/invoices?open=${p.invoiceId}` : "/finance/billing/corrections?tab=write-offs") },
  REFUND: { label: "Refund", icon: <HandCoins />, href: (_, p) => (p.customerId ? `/finance/customers/${p.customerId}` : "/finance/billing/corrections?tab=refunds") },
  CREDIT_OVERRIDE: { label: "Credit override", icon: <ShieldCheck />, href: (_, p) => (p.customerId ? `/finance/customers/${p.customerId}` : "/finance/credit") },
  CREDIT_LIMIT_CHANGE: { label: "Credit limit", icon: <TrendingUp />, href: (r) => `/finance/customers/${r.subjectId}` },
  CREDIT_HOLD_RELEASE: { label: "Hold release", icon: <LockOpen />, href: (_, p) => (p.customerId ? `/finance/customers/${p.customerId}` : "/finance/credit") },
  BANK_RECONCILIATION: { label: "Bank statement", icon: <Landmark />, href: () => "/finance/banking?status=STATEMENTS" },
  MANUAL_JOURNAL: { label: "Manual journal", icon: <BookOpen />, href: () => "/finance/ledger/journals?tab=manual" },
  SUPPLIER_BILL: { label: "Supplier bill", icon: <ScrollText />, href: (r) => `/finance/payables/bills?open=${r.subjectId}` },
  PAYMENT_RUN: { label: "Payment run", icon: <ClipboardCheck />, href: (r) => `/finance/payables/runs?open=${r.subjectId}` },
  SUPPLIER_ADVANCE: { label: "Supplier advance", icon: <HandCoins />, href: (r) => `/finance/payables/advances?open=${r.subjectId}` },
  SUPPLIER_BANK_CHANGE: { label: "Supplier bank details", icon: <Landmark />, href: (_, p) => (p.supplierId ? `/finance/payables/suppliers?open=${p.supplierId}` : "/finance/payables/suppliers") },
  SUPPLIER_DEBIT_NOTE: { label: "Supplier credit note", icon: <Undo2 />, href: (r) => `/finance/payables/advances?tab=credits&open=${r.subjectId}` },
  PRICE_LIST: { label: "Price change", icon: <Tags />, href: () => "/finance/pricing" },
  BUDGET: { label: "Budget", icon: <PiggyBank />, href: () => "/finance/budgets" },
  RECEIPT_REVERSAL: { label: "Receipt reversal", icon: <Receipt />, href: (r) => `/finance/receivables/receipts?open=${r.subjectId}` },
  CREDIT_UNAPPLY: { label: "Undo credit applied", icon: <Undo2 />, href: () => "/finance/receivables/allocation?tab=history" },
  PERIOD_REOPEN: { label: "Reopen month", icon: <CalendarCheck />, href: () => "/finance/ledger/close" },
  STAFF_ROLE_GRANT: { label: "Staff role", icon: <UserCog />, href: () => "/finance/staff" },
  CUSTOMER_ACTIVATION: { label: "New customer", icon: <UserPlus />, href: (r) => `/finance/customers/${r.subjectId}` },
  DISTRIBUTOR_ACTIVATION: { label: "New distributor", icon: <UserPlus />, href: (r) => `/finance/customers/${r.subjectId}` },
  SPECIAL_PRICE: { label: "Special price", icon: <Tags />, href: (r, p) => `/sales/orders/${p.orderId ?? r.subjectId}` },
  SPECIAL_PRICE_BY_MANAGER: { label: "Special price", icon: <Tags />, href: (r, p) => `/sales/orders/${p.orderId ?? r.subjectId}` },
  STOCK_ADJUSTMENT: { label: "Stock adjustment", icon: <PackageSearch />, href: () => "/operations/warehouse?tab=adjustments" },
  STOCK_COUNT: { label: "Stock count", icon: <PackageSearch />, href: () => "/operations/warehouse?tab=counts" },
  RAW_MATERIAL_DUMPING: { label: "Raw material dumping", icon: <PackageSearch />, href: () => "/operations/warehouse?tab=dumping" },
};
/** Server summaries carry plain amounts ("GHS 38400.00", "Refund 5000.00 to"); show them as money. */
const pretty = (s?: string | null) => (s ?? "").replace(/(?:GHS\s?)?\b(\d{1,3}(?:,\d{3})+\.\d{2}|\d{3,}\.\d{2})\b/g, (_, n: string) => money(n.replace(/,/g, "")));
const typeOf = (t?: string) => TYPE[t ?? ""] ?? { label: humanize(t), icon: <FileText /> };
const ROLE: Record<string, string> = { credit_controller: "Credit controller", finance_supervisor: "Finance supervisor", finance_manager: "Finance manager", general_manager: "General manager" };
/** Who signs: "Finance manager or general manager" when a second role may give the final signature, else the rank and above. */
const signer = (role?: string | null, alt?: string | null) => {
  const name = ROLE[role ?? ""] ?? humanize(role);
  return alt ? `${name} or ${(ROLE[alt] ?? humanize(alt)).toLowerCase()}` : `${name} or above`;
};
/** Who may add a second signature besides the approvers. */
const CO_SIGNER: Record<string, string> = { executive: "Executive", finance_manager: "Finance manager", general_manager: "General manager", sales_manager: "Sales manager", credit_controller: "Credit controller" };

export default function ApprovalsPage() {
  const can = useCan();
  const me = useMe();
  const review = canReviewApprovals(me);
  const request = canRequestApprovals(me);
  const availableTabs = [
    ...(review ? ["waiting"] : []), ...(request ? ["mine"] : []),
    ...(review ? ["all"] : []), ...(can("APPROVAL_POLICIES_EDIT") ? ["policies"] : []),
  ];
  const [requestedTab, setTab] = useQueryState("tab", parseAsString.withDefault(availableTabs[0] ?? "mine"));
  const tab = availableTabs.includes(requestedTab) ? requestedTab : availableTabs[0];
  const [selected, setSelected] = useQueryState("open");
  const [q, setQ] = useQueryState("q", parseAsString.withDefault(""));
  const [kind, setKind] = useQueryState("kind", parseAsString.withDefault(""));
  const counts = useApi<{ mine: number; awaitingMe: number; pending: number }>("/api/v1/approvals/counts");
  const query = tab === "waiting" ? { awaitingMe: true, size: 100 } : tab === "mine" ? { mine: true, size: 100 } : { size: 100 };
  const list = useApi<Paged<RequestView>>(tab === "policies" ? null : "/api/v1/approvals", query);
  const items = (list.data?.items ?? []).filter(item => item.requestedBy === me.id || item.requestedBy === me.username || canReviewRequest(me, item.requiredRole, item.coSignerRole, item.altRole))
    .filter((item) => (!kind || item.actionType === kind) && matchesQuery(q, item.requestNo, item.summary, item.subjectRef, item.requestedName));
  const paged = usePaged(items, 8);
  const current = items.find((r) => r.id === selected) ?? (tab !== "policies" ? paged.rows[0] : undefined);

  return (
    <div className="ap-workspace">
      <PageHeader title="Approvals" eyebrow="Finance / Review desk" description="Every decision, backed by a clear record. Review the details, then add your signature." />
      <div className="ap-toolbar">
        <Segmented value={tab} onChange={(v) => { setTab(v); setSelected(null); }} options={[
          ...(review ? [{ value: "waiting", label: "Waiting for me", count: counts.data?.awaitingMe }, { value: "all", label: "Everything" }] : []),
          ...(request ? [{ value: "mine", label: "I asked for", count: counts.data?.mine }] : []), ...(can("APPROVAL_POLICIES_EDIT") ? [{ value: "policies", label: "Rules" }] : []),
        ]} />
        {tab !== "policies" ? <>
          <SearchBox value={q} onChange={(v) => { setQ(v || null); setSelected(null); }} placeholder="Request number, subject or who asked" />
          <NativeSelect value={kind} onChange={(e) => { setKind(e.target.value || null); setSelected(null); }} className="h-9 w-48" aria-label="Request type">
            <option value="">Every type</option>
            {Object.entries(TYPE).map(([value, t]) => <option key={value} value={value}>{t.label}</option>)}
          </NativeSelect>
        </> : null}
      </div>
      {tab === "policies" ? <Policies /> : (
        <div className="grid gap-4 lg:grid-cols-[minmax(0,370px)_minmax(0,1fr)]">
          <Card className="h-fit overflow-hidden rounded-[18px]">
            {list.isLoading ? <div className="grid gap-2 p-3">{[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-16" />)}</div> : null}
            {!list.isLoading && !items.length ? <EmptyState icon={<Inbox />} title={tab === "waiting" ? "Nothing is waiting for you" : "No requests"} /> : null}
            <ul className="divide-y divide-border">
              {paged.rows.map((r) => {
                const t = typeOf(r.actionType);
                const active = current?.id === r.id;
                return (
                  <li key={r.id}>
                    <button type="button" onClick={() => setSelected(r.id!)} className={cn("flex w-full items-start gap-3 px-4 py-3 text-left transition-colors", active ? "bg-accent-soft/60" : "hover:bg-surface-2")}>
                      <span className={cn("mt-0.5 grid size-8 shrink-0 place-items-center rounded-lg [&_svg]:size-4", active ? "bg-accent text-accent-fg" : "bg-surface-3 text-muted")}>{t.icon}</span>
                      <span className="min-w-0 flex-1">
                        <span className="flex items-center justify-between gap-2"><span className="text-[12px] font-medium text-muted">{t.label}</span><span className="text-[11.5px] text-faint">{relative(r.requestedAt)}</span></span>
                        <span className="line-clamp-2 text-[13.5px] text-fg">{pretty(r.summary)}</span>
                        <span className="mt-1 flex items-center gap-2 text-[12px] text-faint">
                          {r.requestedName}{r.status !== "PENDING" ? <StatusBadge status={r.status} /> : null}{r.requireStepUp ? <Fingerprint className="size-3.5 text-violet" aria-label="Needs second factor" /> : null}
                          {toNumber(r.amount) > 0 ? <span className="ml-auto font-semibold text-ink tabular">{money(r.amount)}</span> : null}
                        </span>
                      </span>
                    </button>
                  </li>
                );
              })}
            </ul>
            <Pagination {...paged.pager} sizes={[8, 15, 25]} />
          </Card>
          {current ? <Detail key={current.id} r={current} /> : null}
        </div>
      )}
    </div>
  );
}

function Detail({ r }: { r: RequestView }) {
  const me = useMe();
  const [note, setNote] = React.useState("");
  const t = typeOf(r.actionType);
  const payload = React.useMemo<Record<string, string>>(() => { try { return JSON.parse(r.payload ?? "{}"); } catch { return {}; } }, [r.payload]);
  const before = React.useMemo<Record<string, unknown> | null>(() => { try { return r.beforeState ? JSON.parse(r.beforeState) : null; } catch { return null; } }, [r.beforeState]);
  const after = React.useMemo<Record<string, unknown> | null>(() => { try { return r.afterState ? JSON.parse(r.afterState) : null; } catch { return null; } }, [r.afterState]);
  const own = r.requestedBy === me.id || r.requestedBy === me.username;
  const allowed = canReviewRequest(me, r.requiredRole, r.coSignerRole, r.altRole);
  const signatures = r.approvalsRequired ?? 1;
  const signed = r.signatureCount ?? 0;
  const needsStepUp = r.requireStepUp && Number(me.acr ?? 0) < 2;

  const decide = useAction((approve: boolean) => api<RequestView>(`/api/v1/approvals/${r.id}/${approve ? "approve" : "reject"}`, { body: { note: note || null } }), {
    success: (out, approve) => (approve ? out.status === "PENDING" ? `Signature recorded for ${out.requestNo}; waiting for remaining signatures` : `Approved ${out.requestNo}` : `Rejected ${out.requestNo}`), invalidate: ["/api/v1"],
  });
  const withdraw = useAction(() => api(`/api/v1/approvals/${r.id}/withdraw`, { body: { reason: note || null } }), { success: "Request withdrawn", invalidate: ["/api/v1/approvals"] });
  const candidateLink = t.href?.(r, payload);
  const link = candidateLink && canAccessPage(me, candidateLink) ? candidateLink : null;
  // What the signature authorises: the voucher for a payment run or an advance, in its current state.
  const runVouchers = useApi<VoucherRow[]>(r.actionType === "PAYMENT_RUN" && r.subjectId ? `/api/v1/payables/runs/${r.subjectId}/vouchers` : null);
  const advanceVoucher = useApi<VoucherRow>(r.actionType === "SUPPLIER_ADVANCE" && r.subjectId ? `/api/v1/payables/advances/${r.subjectId}/voucher` : null);
  const vouchers = runVouchers.data ?? (advanceVoucher.data ? [advanceVoucher.data] : []);
  const win = useVoucherWindow(vouchers.map((v) => `voucher:${v.id}`));

  return (
    <Card className="ap-approval-detail h-fit overflow-hidden">
      <div className="border-b border-border p-5">
        <div className="flex flex-wrap items-center gap-2 text-[12.5px] text-muted">
          <span className="font-mono">{r.requestNo}</span><span>·</span><span>{t.label}</span><StatusBadge status={r.status} />
          {r.requireStepUp ? <Badge tone="violet" dot={false}><Fingerprint className="size-3" />Second factor</Badge> : null}
        </div>
        <h2 className="mt-2 text-[19px] font-semibold leading-snug">{pretty(r.summary)}</h2>
        {toNumber(r.amount) > 0 ? <p className="mt-2 text-[28px] font-semibold tracking-[-0.02em] text-ink tabular">{money(r.amount)}</p> : null}
      </div>
      <div className="grid gap-5 p-5">
        <dl className="grid gap-x-6 gap-y-3 text-[13.5px] sm:grid-cols-3">
          <div><dt className="text-[12px] text-muted">Asked by</dt><dd className="font-medium">{r.requestedName}</dd><dd className="text-[12px] text-faint">{dateTime(r.requestedAt)}</dd></div>
          <div><dt className="text-[12px] text-muted">Needs</dt><dd className="font-medium">{signer(r.requiredRole, r.altRole)}</dd>
            {signatures > 1 ? <dd className="text-[12px] text-faint">{signatures} signatures{r.coSignerRole ? `, the ${(CO_SIGNER[r.coSignerRole] ?? humanize(r.coSignerRole)).toLowerCase()} ${r.altRole ? "reviews" : "may co-sign"}` : ""}</dd> : null}</div>
          <div><dt className="text-[12px] text-muted">Subject</dt><dd className="font-medium">{link ? <Link textOnly href={link} className="inline-flex items-center gap-1 text-accent hover:underline">{r.subjectRef ?? "Open"}<ArrowRight className="size-3.5" /></Link> : r.subjectRef}</dd></div>
        </dl>
        {before || after ? (
          <div className="grid gap-2 sm:grid-cols-2">
            <Diff title="Now" data={before} />
            <Diff title="After approval" data={after} highlight />
          </div>
        ) : null}
        {payload.reason && r.actionType === "SUPPLIER_BANK_CHANGE" ? <div className="rounded-xl bg-surface-2 px-4 py-3 text-[13.5px]"><p className="text-[12px] text-muted">Why it's changing</p><p className="font-medium">{payload.reason}</p><p className="mt-1.5 text-[12px] text-faint">Check it with the supplier on a number you already hold, not one given with the request.</p></div> : null}
        {vouchers.length ? <div className="grid gap-2"><p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-muted">Payment voucher{vouchers.length === 1 ? "" : "s"}</p><VoucherList rows={vouchers} onDetails={win.open} /></div> : null}
        {signatures > 1 ? <div className="ap-signatures" role="group" aria-label="Approval signatures">
          <div className="flex items-center justify-between gap-3"><span className="inline-flex items-center gap-2 text-[12px] font-semibold text-ink"><ShieldCheck className="size-4 text-accent" />Signature progress</span><span className="font-mono text-[12px] text-muted">{signed} / {signatures}</span></div>
          <div className="ap-signatures-track" aria-hidden>{Array.from({ length: signatures }, (_, i) => <span key={i} data-signed={i < signed} />)}</div>
          <p className="text-[12px] leading-relaxed text-muted">{r.signedBy ? `Signed by ${r.signedBy}` : "No signatures yet"}{r.coSignerRole ? ` · ${CO_SIGNER[r.coSignerRole] ?? humanize(r.coSignerRole)} co-signature required` : ""}</p>
        </div> : null}
        {r.status !== "PENDING" ? (
          <div className={cn("rounded-xl px-4 py-3 text-[13.5px]", r.status === "APPROVED" ? "bg-good-soft text-good" : "bg-bad-soft text-bad")}>
            {humanize(r.status)} by {r.decidedName ?? "—"} {dateTime(r.decidedAt)}{r.decisionNote ? <span className="block text-fg">“{r.decisionNote}”</span> : null}
          </div>
        ) : own ? (
          <div className="grid gap-3">
            <p className="rounded-lg bg-surface-2 px-3 py-2.5 text-[13px] text-muted">You asked for this, so someone else must decide it.</p>
            <Field label="Reason for withdrawing"><Input value={note} onChange={(e) => setNote(e.target.value)} /></Field>
            <Button className="justify-self-start" loading={withdraw.isPending} onClick={() => withdraw.mutate(undefined)}>Withdraw request</Button>
          </div>
        ) : !allowed ? null : (
          <div className="grid gap-3">
            <Field label="Note (required to reject)"><Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Checked against the weighing" /></Field>
            {needsStepUp ? (
              <div className="flex flex-wrap items-center gap-3 rounded-xl border border-violet/30 bg-violet-soft px-4 py-3 text-[13px] text-fg">
                <Fingerprint className="size-5 text-violet" /><span className="flex-1">Approving this needs a fresh sign-in with your authenticator.</span>
                <Button size="sm" onClick={stepUp}>Confirm it&apos;s me</Button>
              </div>
            ) : null}
            <div className="flex gap-2">
              <Button variant="primary" disabled={needsStepUp} loading={decide.isPending && decide.variables === true} onClick={() => decide.mutate(true)}><Check />{signatures > 1 && signed + 1 < signatures ? "Sign" : "Approve"}</Button>
              <Button variant="danger" disabled={note.trim().length < 3} loading={decide.isPending && decide.variables === false} onClick={() => decide.mutate(false)}><X />Reject</Button>
            </div>
          </div>
        )}
      </div>
      {win.element}
    </Card>
  );
}

function Diff({ title, data, highlight }: { title: string; data: Record<string, unknown> | null; highlight?: boolean }) {
  return (
    <div className={cn("rounded-xl border p-3.5", highlight ? "border-accent/30 bg-accent-soft/40" : "border-border bg-surface-2")}>
      <p className="mb-2 text-[11.5px] font-semibold uppercase tracking-[0.08em] text-muted">{title}</p>
      {data ? Object.entries(data).map(([k, v]) => (
        <div key={k} className="flex justify-between gap-3 text-[13px]"><span className="text-muted">{humanize(k)}</span><span className="font-medium tabular text-fg">{/^-?\d+(\.\d+)?$/.test(String(v)) && String(v).includes(".") ? money(String(v)) : String(v)}</span></div>
      )) : <p className="text-[13px] text-faint">—</p>}
    </div>
  );
}

function Policies() {
  const { data } = useApi<PolicyView[]>("/api/v1/approvals/policies");
  const [edit, setEdit] = React.useState<PolicyView | null>(null);
  const groups = new Map<string, PolicyView[]>();
  for (const p of data ?? []) groups.set(p.actionType!, [...(groups.get(p.actionType!) ?? []), p]);
  return (
    <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
      {[...groups.entries()].map(([type, ps]) => (
        <Card key={type} className="p-4">
          <p className="mb-2 flex items-center gap-2 text-[14px] font-semibold text-ink"><span className="text-muted [&_svg]:size-4">{typeOf(type).icon}</span>{typeOf(type).label}</p>
          <div className="grid gap-1">
            {ps.sort((a, b) => toNumber(a.minAmount) - toNumber(b.minAmount)).map((p) => (
              <button key={p.id} type="button" onClick={() => setEdit(p)} className={cn("flex items-center gap-3 rounded-lg px-2 py-2 text-left text-[13px] hover:bg-surface-2", !p.active && "opacity-50")}>
                <span className="w-40 tabular text-muted">{toNumber(p.minAmount) ? `from ${money(p.minAmount, { decimals: false })}` : "any amount"}{p.maxAmount ? ` to ${money(p.maxAmount, { decimals: false })}` : ""}</span>
                <span className="flex-1 font-medium text-fg">{p.altRole ? signer(p.requiredRole, p.altRole) : ROLE[p.requiredRole ?? ""] ?? p.requiredRole}{(p.approvalsRequired ?? 1) > 1 ? <span className="block text-[12px] font-normal text-muted">{p.approvalsRequired} signatures{p.coSignerRole ? `, ${(CO_SIGNER[p.coSignerRole] ?? p.coSignerRole).toLowerCase()} co-signs` : ""}</span> : null}</span>
                {p.requireStepUp ? <Fingerprint className="size-4 text-violet" aria-label="Second factor" /> : null}
              </button>
            ))}
          </div>
        </Card>
      ))}
      <Can any={["APPROVAL_POLICIES_EDIT"]}><PolicyDialog p={edit} onClose={() => setEdit(null)} /></Can>
    </div>
  );
}

function PolicyDialog({ p, onClose }: { p: PolicyView | null; onClose: () => void }) {
  const [f, setF] = React.useState<PolicyView | null>(null);
  React.useEffect(() => setF(p ? { ...p, minAmount: p.minAmount, maxAmount: p.maxAmount } : null), [p]);
  const m = useAction(() => api(`/api/v1/approvals/policies/${p?.id}`, { method: "PUT", body: f }), { success: "Approval rule saved", invalidate: ["/api/v1/approvals/policies"], onSuccess: onClose });
  if (!f) return null;
  return (
    <Dialog className="ap-modal max-w-xl" open={!!p} onOpenChange={(o) => !o && onClose()} title={`${typeOf(f.actionType).label} approval`} description={f.description}
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" loading={m.isPending} onClick={() => m.mutate(undefined)}>Save rule</Button></>}>
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="From amount"><MoneyInput id="p-min" value={String(f.minAmount ?? "")} onChange={(v) => setF({ ...f, minAmount: v as unknown as number })} /></Field>
        <Field label="Up to (optional)"><MoneyInput id="p-max" value={String(f.maxAmount ?? "")} onChange={(v) => setF({ ...f, maxAmount: (v || null) as unknown as number })} /></Field>
        <Field label="Approved by"><NativeSelect value={f.requiredRole} onChange={(e) => setF({ ...f, requiredRole: e.target.value })}>{Object.entries(ROLE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
        <Field label="Signatures"><NativeSelect value={String(f.approvalsRequired ?? 1)} onChange={(e) => setF({ ...f, approvalsRequired: Number(e.target.value) })}>
          <option value="1">One</option><option value="2">Two</option><option value="3">Three</option>
        </NativeSelect></Field>
        {(f.approvalsRequired ?? 1) > 1 ? <Field label="Co-signer besides approvers"><NativeSelect value={f.coSignerRole ?? ""} onChange={(e) => setF({ ...f, coSignerRole: e.target.value || undefined })}>
          <option value="">Approvers only</option>{Object.entries(CO_SIGNER).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
        </NativeSelect></Field> : null}
        <div className="grid content-end gap-2">
          <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={!!f.requireStepUp} onChange={(e) => setF({ ...f, requireStepUp: e.target.checked })} className="size-4 accent-[var(--accent)]" />Needs second factor</label>
          <label className="flex items-center gap-2 text-[13.5px]"><input type="checkbox" checked={!!f.active} onChange={(e) => setF({ ...f, active: e.target.checked })} className="size-4 accent-[var(--accent)]" />Active</label>
        </div>
      </div>
    </Dialog>
  );
}
