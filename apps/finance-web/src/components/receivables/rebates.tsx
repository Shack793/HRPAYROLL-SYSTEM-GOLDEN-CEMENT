"use client";

import {
  Badge, Button, Card, CardHeader, date, Dialog, EmptyState, Field, Input, money, NativeSelect, PageHeader, relative, Segmented, Textarea,
  toNumber,
} from "@pms/ui";
import { BadgePercent, Calculator, Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { HistoryFold } from "@/components/history-fold";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type Tier = { minTonnes: string; ratePerTonne: string };
type Agreement = {
  id: string; customer_id: string; customer_name: string; customer_code?: string; period: "MONTH" | "QUARTER"; valid_from: string;
  valid_to: string | null; tiers: Tier[]; notes: string | null; created_name: string; created_at: string; state: "ACTIVE" | "ENDED" | "UPCOMING";
};
type Rebate = {
  id: string; customer_id: string; customer_name: string; periodLabel: string; tonnes: string; tier_min: string; rate: string; net: string;
  tax: string; total: string; status: "DUE" | "REQUESTED" | "CREDITED" | "REJECTED"; cn_no?: string | null; worked_out_at: string;
};

const R = "/api/v1/receivables";
const lastMonth = () => { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() - 1); return d.toISOString().slice(0, 7); };
const STATUS: Record<Rebate["status"], { label: string; tone: "warn" | "accent" | "good" | "bad" }> = {
  DUE: { label: "Due", tone: "warn" }, REQUESTED: { label: "Awaiting approval", tone: "accent" },
  CREDITED: { label: "Credited", tone: "good" }, REJECTED: { label: "Not approved", tone: "bad" },
};

/**
 * Volume rebates (item 13): tonnage tiers agreed with a distributor, worked out after each month or quarter, and paid as a
 * credit note to the distributor's account once the sales manager and finance manager approve it.
 */
export function RebatesView() {
  const can = useCan();
  const manage = can("REBATES_MANAGE");
  const raise = can("CREDIT_NOTE_REQUEST");
  const [status, setStatus] = React.useState("DUE");
  const agreements = useApi<Agreement[]>(`${R}/rebate-agreements`);
  const rebates = useApi<Rebate[]>(`${R}/rebates`, { status: status || undefined });
  const [adding, setAdding] = React.useState(false);
  const [month, setMonth] = React.useState(lastMonth());
  const invalidate = [R, "/api/v1/approvals"];
  const workOut = useAction(() => api<{ due: number }>(`${R}/rebates/work-out`, { body: { month } }), {
    success: (o) => (o.due ? `${o.due} rebate${o.due === 1 ? "" : "s"} worked out` : "Nothing new to work out"), invalidate,
  });
  const raiseOne = useAction((r: Rebate) => api(`${R}/rebates/${r.id}/raise`, { method: "POST" }), {
    success: "Credit note sent to the sales manager and finance manager", invalidate,
  });
  const end = useAction((a: Agreement) => api(`${R}/rebate-agreements/${a.id}/end`, { method: "POST" }), { success: "Agreement ended", invalidate });
  const live = (agreements.data ?? []).filter((a) => a.state !== "ENDED");
  const ended = (agreements.data ?? []).filter((a) => a.state === "ENDED");

  return (
    <>
      <PageHeader title="Volume rebates" actions={manage ? <Button variant="primary" onClick={() => setAdding(true)}><Plus />New agreement</Button> : null} />

      <Card className="mb-5">
        <CardHeader title="Rebates" actions={(manage || raise) ? (
          <div className="flex items-center gap-2">
            <Input type="month" value={month} max={lastMonth()} onChange={(e) => setMonth(e.target.value)} className="h-8 w-[150px]" aria-label="Month" />
            <Button size="sm" loading={workOut.isPending} disabled={!month} onClick={() => workOut.mutate(undefined)}><Calculator />Work out</Button>
          </div>
        ) : null} />
        <div className="px-4 pb-2"><Segmented value={status} onChange={setStatus} options={[
          { value: "DUE", label: "Due" }, { value: "REQUESTED", label: "Awaiting approval" }, { value: "CREDITED", label: "Credited" }, { value: "", label: "All" },
        ]} /></div>
        <ul className="divide-y divide-border">
          {[...(rebates.data ?? [])].sort((a, b) => b.worked_out_at.localeCompare(a.worked_out_at)).map((r) => (
            <li key={r.id} className="flex flex-wrap items-center gap-3 px-4 py-3">
              <div className="min-w-0 flex-1">
                <p className="text-[13.5px] font-medium text-fg">{r.customer_name} · {r.periodLabel}</p>
                <p className="text-[12px] text-muted">{toNumber(r.tonnes).toLocaleString("en-GH")} t · {toNumber(r.tier_min).toLocaleString("en-GH")} t tier at {money(r.rate)}/t
                  {r.cn_no ? ` · ${r.cn_no}` : ""}</p>
              </div>
              <Badge tone={STATUS[r.status].tone} dot={false}>{STATUS[r.status].label}</Badge>
              <div className="w-28 text-right"><p className="font-semibold tabular">{money(r.total)}</p><p className="text-[11.5px] text-faint tabular">tax {money(r.tax)}</p></div>
              {raise && (r.status === "DUE" || r.status === "REJECTED") ? (
                <Button size="sm" variant="primary" loading={raiseOne.isPending && raiseOne.variables?.id === r.id} onClick={() => raiseOne.mutate(r)}>Raise credit note</Button>
              ) : null}
            </li>
          ))}
          {!rebates.isLoading && !rebates.data?.length ? <li><EmptyState icon={<BadgePercent />} title="No rebates here" /></li> : null}
        </ul>
      </Card>

      <Card>
        <CardHeader title="Agreements" />
        <ul className="divide-y divide-border">
          {live.map((a) => <AgreementRow key={a.id} a={a} onEnd={manage ? () => end.mutate(a) : undefined} />)}
          {!agreements.isLoading && !live.length ? <li><EmptyState icon={<BadgePercent />} title="No agreements" /></li> : null}
        </ul>
        {ended.length ? <div className="px-4 pb-4"><HistoryFold title="Ended agreements" count={ended.length} noun="agreement" variant="bare">
          <ul className="divide-y divide-border">{ended.map((a) => <AgreementRow key={a.id} a={a} />)}</ul>
        </HistoryFold></div> : null}
      </Card>

      <AgreementDialog open={adding} onClose={() => setAdding(false)} />
    </>
  );
}

function AgreementRow({ a, onEnd }: { a: Agreement; onEnd?: () => void }) {
  return (
    <li className="flex flex-wrap items-center gap-3 px-4 py-3">
      <div className="min-w-0 flex-1">
        <p className="text-[13.5px] font-medium text-fg">{a.customer_name} · {a.period === "MONTH" ? "Monthly" : "Quarterly"}
          {a.state === "UPCOMING" ? <Badge tone="accent" dot={false} className="ml-2">Starts {date(a.valid_from)}</Badge> : null}</p>
        <p className="text-[12px] text-muted">
          {a.tiers.map((t) => `${toNumber(t.minTonnes).toLocaleString("en-GH")} t+ → ${money(t.ratePerTonne)}/t`).join(" · ")}
        </p>
        <p className="text-[11.5px] text-faint">From {date(a.valid_from)}{a.valid_to ? ` to ${date(a.valid_to)}` : ""} · set by {a.created_name} {relative(a.created_at)}{a.notes ? ` · ${a.notes}` : ""}</p>
      </div>
      {onEnd ? <Button size="sm" variant="ghost" onClick={onEnd}>End</Button> : null}
    </li>
  );
}

function AgreementDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [customer, setCustomer] = React.useState<PickedCustomer | null>(null);
  const [period, setPeriod] = React.useState<"MONTH" | "QUARTER">("MONTH");
  const [from, setFrom] = React.useState("");
  const [to, setTo] = React.useState("");
  const [tiers, setTiers] = React.useState<Tier[]>([{ minTonnes: "", ratePerTonne: "" }]);
  const [notes, setNotes] = React.useState("");
  React.useEffect(() => {
    if (open) { setCustomer(null); setPeriod("MONTH"); setFrom(new Date().toISOString().slice(0, 8) + "01"); setTo(""); setTiers([{ minTonnes: "", ratePerTonne: "" }]); setNotes(""); }
  }, [open]);
  const set = (i: number, k: keyof Tier, v: string) => setTiers((t) => t.map((x, j) => (j === i ? { ...x, [k]: v.replace(/[^0-9.]/g, "") } : x)));
  const ok = !!customer && !!from && tiers.length > 0 && tiers.every((t, i) => toNumber(t.minTonnes) > 0 && toNumber(t.ratePerTonne) > 0
    && (i === 0 || toNumber(t.minTonnes) > toNumber(tiers[i - 1].minTonnes)));
  const m = useAction(() => api(`${R}/rebate-agreements`, { body: {
    customerId: customer?.id, period, validFrom: from, validTo: to || null, tiers, notes: notes || null,
  } }), { success: "Agreement saved", invalidate: [R], onSuccess: onClose });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()} title="New rebate agreement"
      description="The highest tier reached in the period sets the rate for all its tonnes, before tax."
      footer={<><Button onClick={onClose}>Cancel</Button><Button variant="primary" disabled={!ok} loading={m.isPending} onClick={() => m.mutate(undefined)}>Save</Button></>}>
      <div className="grid gap-4">
        <Field label="Distributor"><CustomerPicker value={customer} onChange={setCustomer} autoFocus /></Field>
        <div className="grid gap-4 sm:grid-cols-3">
          <Field label="Worked out"><NativeSelect value={period} onChange={(e) => setPeriod(e.target.value as "MONTH" | "QUARTER")}>
            <option value="MONTH">Monthly</option><option value="QUARTER">Quarterly</option>
          </NativeSelect></Field>
          <Field label="From"><Input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
          <Field label="To (optional)"><Input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></Field>
        </div>
        <div className="grid gap-2">
          <p className="text-[12.5px] font-medium text-fg">Tiers</p>
          {tiers.map((t, i) => (
            <div key={i} className="flex items-center gap-2">
              <Input inputMode="decimal" value={t.minTonnes} onChange={(e) => set(i, "minTonnes", e.target.value)} placeholder="From tonnes" className="tabular" aria-label={`Tier ${i + 1} from tonnes`} />
              <Input inputMode="decimal" value={t.ratePerTonne} onChange={(e) => set(i, "ratePerTonne", e.target.value)} placeholder="GHS per tonne" className="tabular" aria-label={`Tier ${i + 1} rate`} />
              <Button size="icon-sm" variant="ghost" aria-label={`Remove tier ${i + 1}`} disabled={tiers.length === 1} onClick={() => setTiers((x) => x.filter((_, j) => j !== i))}><Trash2 /></Button>
            </div>
          ))}
          {tiers.length < 6 ? <Button size="sm" variant="ghost" className="justify-self-start" onClick={() => setTiers((x) => [...x, { minTonnes: "", ratePerTonne: "" }])}><Plus />Add a tier</Button> : null}
        </div>
        <Field label="Notes (optional)"><Textarea value={notes} onChange={(e) => setNotes(e.target.value)} rows={2} /></Field>
      </div>
    </Dialog>
  );
}
