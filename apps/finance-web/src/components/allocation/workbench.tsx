"use client";

import NumberFlow from "@number-flow/react";
import {
  Badge, Button, Card, cn, compactMoney, date, Dialog, EmptyState, Field, Input, Kbd, money, NativeSelect, Skeleton, Textarea, toast, Tooltip, number } from "@pms/ui";
import { ArrowRight, Check, FileText, HandCoins, Keyboard, MoonStar, MousePointerClick, ShieldAlert, Sparkles, Undo2, X } from "lucide-react";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { api, download, useAction, useApi } from "@/lib/api";
import { canAccessPage } from "@/lib/access";
import { useCan, useMe } from "@/lib/me";
import { AllocationMap, sourceColour } from "./map";
import {
  attribute, cedis, cents, OTHER, outcome, preview, sourceKey, STRATEGIES, suggest, type Batch, type Invoice, type Split, type Strategy, type Workbench as WB,
} from "./plan";

const INVALIDATE = ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing", "/api/v1/credit", "/api/v1/customers", "/api/v1/sales"];
const fmt = (c: number) => money(c / 100);

type Applied = { batchId: string; batchNo: string; applied: string; invoices: number; creditLeft: string; heldOrders: { id: string; orderNo: string }[] };

export function Workbench({ customerId }: { customerId: string }) {
  const { data, isLoading } = useApi<WB>(`/api/v1/allocation/customers/${customerId}`);
  if (isLoading || !data) return <Card className="p-5"><Skeleton className="mb-4 h-16" /><Skeleton className="mb-4 h-10" /><Skeleton className="h-72" /></Card>;
  return <Bench key={customerId} wb={data} />;
}

function Bench({ wb }: { wb: WB }) {
  const can = useCan();
  const me = useMe();
  const mayApply = can("ALLOCATE");
  const available = cents(wb.available);
  const [strategy, setStrategy] = React.useState<Strategy>("OLDEST");
  const [split, setSplit] = React.useState<Split>(() => (available > 0 ? suggest("OLDEST", wb.invoices, wb.sources, available) : {}));
  const [armed, setArmed] = React.useState<string | null>(null);
  const [focus, setFocus] = React.useState(0);
  const [anchor, setAnchor] = React.useState<number | null>(null);
  const [help, setHelp] = React.useState(false);
  const [cert, setCert] = React.useState<Invoice | null>(null);
  const list = React.useRef<HTMLDivElement>(null);

  // A certificate or a payment elsewhere can lower a balance: never ask for more than an invoice owes now.
  React.useEffect(() => {
    setSplit((s) => {
      let changed = false;
      const next: Split = {};
      for (const [id, l] of Object.entries(s)) {
        const inv = wb.invoices.find((i) => i.id === id);
        if (!inv) { changed = true; continue; }
        const c = Math.min(l.cents, cents(inv.balance));
        if (c !== l.cents) changed = true;
        if (c > 0) next[id] = { ...l, cents: c };
      }
      return changed ? next : s;
    });
  }, [wb.invoices]);

  const used = Object.values(split).reduce((s, l) => s + l.cents, 0);
  const left = available - used;
  const { flows, short } = attribute(split, wb.sources);
  const o = outcome(wb, split);
  const over = left < 0;
  const tolerance = cents(wb.tolerance);

  const choose = (s: Strategy) => {
    setStrategy(s);
    setArmed(null);
    setSplit(s === "MANUAL" ? {} : suggest(s, wb.invoices, wb.sources, available));
  };
  const edit = (fn: (s: Split) => Split) => { setStrategy("MANUAL"); setSplit(fn); };
  const full = (i: Invoice, s: Split, room: number, source: string | null = null): Split => {
    const cur = s[i.id]?.cents ?? 0;
    const take = Math.min(cents(i.balance), room + cur);
    const next = { ...s };
    if (take > 0) next[i.id] = { cents: take, source: source ?? s[i.id]?.source ?? null }; else delete next[i.id];
    return next;
  };
  const toggle = (idx: number, shift: boolean) => {
    const i = wb.invoices[idx];
    if (!i) return;
    if (armed) { assign(armed, i.id); return; }
    if (shift && anchor !== null) {
      const [a, b] = anchor < idx ? [anchor, idx] : [idx, anchor];
      edit((s) => {
        let next = { ...s };
        let room = available - Object.values(next).reduce((n, l) => n + l.cents, 0);
        for (let k = a; k <= b; k++) {
          const inv = wb.invoices[k];
          if (inv.claimNo || next[inv.id]) continue;
          next = full(inv, next, room);
          room = available - Object.values(next).reduce((n, l) => n + l.cents, 0);
        }
        return next;
      });
    } else {
      edit((s) => {
        if (s[i.id]) { const next = { ...s }; delete next[i.id]; return next; }
        return full(i, s, available - Object.values(s).reduce((n, l) => n + l.cents, 0));
      });
    }
    setAnchor(idx);
    setFocus(idx);
  };
  const assign = (source: string, invoiceId: string) => {
    const inv = wb.invoices.find((i) => i.id === invoiceId);
    const src = wb.sources.find((s) => sourceKey(s) === source);
    if (!inv || !src) return;
    edit((s) => {
      const rest = { ...s };
      delete rest[invoiceId];
      const fromSource = attribute(rest, wb.sources).used[source] ?? 0;
      const room = Math.min(cents(src.amount) - fromSource, available - Object.values(rest).reduce((n, l) => n + l.cents, 0));
      const take = Math.min(cents(inv.balance), Math.max(0, room));
      if (take <= 0) { toast.info(`${src.receiptNo ?? "That credit"} has nothing left to give`); return s; }
      return { ...rest, [invoiceId]: { cents: take, source: source === OTHER ? null : source } };
    });
  };

  const apply = useAction(() => api<Applied>(`/api/v1/allocation/customers/${wb.customer.id}/apply`, {
    body: {
      strategy,
      lines: Object.entries(split).filter(([, l]) => l.cents > 0).map(([invoiceId, l]) => ({ invoiceId, amount: cedis(l.cents), sourceReceiptId: l.source })),
    },
  }), {
    invalidate: INVALIDATE,
    onSuccess: (r) => {
      setSplit({});
      setStrategy("MANUAL");
      const released = o.releases.length ? ` · ${o.releases.map((h) => h.orderNo).join(", ")} re-checked for release` : "";
      toast.success(`Applied ${money(r.applied)} to ${number(r.invoices)} invoice${r.invoices === 1 ? "" : "s"}`, {
        description: `${r.batchNo} · ${money(r.creditLeft)} still on account${released}. The distributor gets the payment advice.`,
        duration: 30_000,
        action: { label: "Undo", onClick: () => undo.mutate(r.batchId) },
        cancel: { label: "Advice PDF", onClick: () => download(`/api/v1/allocation/batches/${r.batchId}/pdf`) },
      });
    },
  });
  const undo = useAction((batchId: string) => api<{ status: string; batchNo: string }>(`/api/v1/allocation/batches/${batchId}/undo`, {
    body: { reason: "Undone straight after applying" },
  }), { invalidate: INVALIDATE, success: (r) => `${r.batchNo} undone: the credit is back on account` });
  const auto = useAction((enabled: boolean) => api(`/api/v1/allocation/customers/${wb.customer.id}/auto-apply`, { method: "PUT", body: { enabled } }), {
    invalidate: ["/api/v1/allocation"], success: (_, on) => (on ? "New credit will be applied every night at 02:00" : "Nightly auto-apply is off"),
  });

  const canApply = mayApply && used > 0 && !over && !short.length && !apply.isPending;

  const onKey = (e: React.KeyboardEvent) => {
    if ((e.target as HTMLElement).closest("input,textarea,select")) return;
    const n = wb.invoices.length;
    if (e.key === "ArrowDown") { e.preventDefault(); setFocus((f) => Math.min(n - 1, f + 1)); }
    else if (e.key === "ArrowUp") { e.preventDefault(); setFocus((f) => Math.max(0, f - 1)); }
    else if (e.key === " ") { e.preventDefault(); toggle(focus, e.shiftKey); }
    else if (e.key === "a" || e.key === "A") { e.preventDefault(); choose(strategy === "MANUAL" ? "OLDEST" : strategy); }
    else if (e.key === "Enter") { if (canApply) { e.preventDefault(); apply.mutate(undefined); } }
    else if (e.key === "Escape") { if (armed) setArmed(null); else edit(() => ({})); }
    else if (e.key === "?") setHelp((h) => !h);
  };
  React.useEffect(() => {
    list.current?.querySelector<HTMLElement>(`[data-row="${focus}"]`)?.scrollIntoView({ block: "nearest" });
  }, [focus]);

  const shownOnMap = (() => {
    const paid = wb.invoices.filter((i) => split[i.id]);
    const rest = wb.invoices.filter((i) => !split[i.id] && !i.claimNo).slice(0, Math.max(0, 8 - paid.length));
    const ids = new Set([...paid, ...rest].map((i) => i.id));
    return wb.invoices.filter((i) => ids.has(i.id));
  })();

  type Difference = { inv: Invoice; rest: number; kind: "small" | "withholding" };
  const differences = wb.invoices.flatMap((i): Difference[] => {
    const pay = split[i.id]?.cents ?? 0;
    const rest = cents(i.balance) - pay;
    if (pay <= 0 || rest <= 0) return [];
    if (rest <= tolerance) return [{ inv: i, rest, kind: "small" }];
    const agent = wb.customer.whtAgent || wb.customer.vatWithholdingAgent;
    // Settings hold percentages (3.00 = 3%); withholding is on the price before VAT, so the invoice total is a safe ceiling.
    const rate = ((wb.customer.whtAgent ? Number(wb.whtRate) : 0) + (wb.customer.vatWithholdingAgent ? Number(wb.vatWithholdingRate) : 0)) / 100;
    if (agent && rest <= cents(i.total) * rate * 1.05) return [{ inv: i, rest, kind: "withholding" }];
    return [];
  });

  return (
    <div className="grid gap-4" onKeyDown={onKey}>
      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-start justify-between gap-4 border-b border-border p-5">
          <div className="min-w-0">
            <p className="font-mono text-[12px] text-faint">{wb.customer.code}</p>
            {canAccessPage(me, `/finance/customers/${wb.customer.id}`)
              ? <Link href={`/finance/customers/${wb.customer.id}`} className="block truncate text-[18px] font-semibold text-ink hover:underline">{wb.customer.name}</Link>
              : <p className="truncate text-[18px] font-semibold text-ink">{wb.customer.name}</p>}
            <div className="mt-1.5 flex flex-wrap gap-1.5">
              <Badge tone={wb.customer.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>
                {wb.customer.accountType === "ACCOUNT" ? `On credit · ${wb.customer.termsDays} days` : wb.customer.accountType.toLowerCase()}
              </Badge>
              {wb.position.onHold ? <Badge tone="bad">On credit hold</Badge> : null}
              {wb.customer.whtAgent ? <Badge tone="neutral" dot={false}>Withholds tax</Badge> : null}
              {wb.customer.vatWithholdingAgent ? <Badge tone="neutral" dot={false}>Withholds VAT</Badge> : null}
            </div>
          </div>
          <div className="grid w-full grid-cols-3 gap-3 sm:w-auto sm:gap-5 sm:text-right">
            <Figure label="On account" value={cents(wb.credit)} />
            <Figure label="Held for loading" value={cents(wb.held)} muted={cents(wb.held) === 0}
              hint="Kept for trucks being loaded against held orders. The desk never spends it." />
            <Figure label="Free to apply" value={available} tone="violet" />
          </div>
        </div>

        {available <= 0 ? (
          <EmptyState icon={<HandCoins />} title={cents(wb.credit) > 0 ? "All of this credit is held for trucks being loaded" : "No credit on account"}
            description={cents(wb.credit) > 0 ? "It becomes free once those orders are invoiced or released." : "Credit appears here when a payment is more than what is owed."} />
        ) : !wb.invoices.length ? (
          <EmptyState icon={<Check />} title="Nothing open to pay" description="The credit stays on account for the next invoice." />
        ) : (
          <>
            <div className="flex flex-wrap gap-2 border-b border-border px-5 py-3.5">
              {STRATEGIES.map((s) => {
                const p = s.key === "MANUAL" ? null : preview(wb, suggest(s.key, wb.invoices, wb.sources, available));
                const on = strategy === s.key;
                const empty = p && p.count === 0;
                return (
                  <Tooltip key={s.key} content={s.hint}>
                    <button type="button" onClick={() => choose(s.key)} disabled={!!empty}
                      className={cn("group rounded-xl border px-3 py-2 text-left transition-all",
                        on ? "border-accent bg-accent-soft shadow-[0_0_0_3px_var(--accent-soft)]" : "border-border bg-surface hover:border-border-strong",
                        empty && "cursor-not-allowed opacity-45")}>
                      <span className={cn("flex items-center gap-1.5 text-[13px] font-semibold", on ? "text-accent-ink" : "text-fg")}>
                        {s.key === "OLDEST" ? <Sparkles className="size-3.5" /> : null}{s.label}
                      </span>
                      <span className="block text-[11.5px] text-muted tabular">
                        {p ? (p.count ? `${p.count} inv · ${p.closes} in full${p.overdueCleared ? ` · ${compactMoney(p.overdueCleared / 100)} overdue` : ""}` : "No match") : "Click or drag"}
                      </span>
                    </button>
                  </Tooltip>
                );
              })}
            </div>

            <div className="hidden border-b border-border px-5 pb-4 pt-3 sm:block">
              <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Where the money goes</p>
                <p className="flex items-center gap-1.5 text-[12px] text-muted">
                  <MousePointerClick className="size-3.5" />
                  {armed ? <>Paying from <span className="font-mono text-fg">{wb.sources.find((s) => sourceKey(s) === armed)?.receiptNo}</span>: click invoices. <button type="button" className="font-semibold text-accent" onClick={() => setArmed(null)}>Done</button></> : "Drag a receipt onto an invoice, or click a receipt then invoices"}
                </p>
              </div>
              <AllocationMap sources={wb.sources} invoices={shownOnMap} flows={flows} armed={armed} onArm={setArmed} onAssign={assign}
                more={wb.invoices.length - shownOnMap.length} />
            </div>
            {short.length ? <p className="border-b border-border px-5 py-2 text-[12.5px] text-bad">A receipt is asked for more than it has left. Lower the amounts or let the oldest receipts pay.</p> : null}

            <div ref={list} tabIndex={0} aria-label="Open invoices. Arrow keys move, Space pays in full, Shift+Space a range, Enter applies."
              className="max-h-[440px] overflow-y-auto outline-none scrollbar-thin focus-visible:ring-2 focus-visible:ring-accent/30">
              {wb.invoices.map((i, idx) => (
                <Row key={i.id} idx={idx} inv={i} line={split[i.id]} focused={focus === idx} armed={!!armed}
                  sources={flows.filter((f) => f.invoiceId === i.id).map((f) => ({ key: f.source, no: wb.sources.find((s) => sourceKey(s) === f.source)?.receiptNo ?? "Other credit", index: wb.sources.findIndex((s) => sourceKey(s) === f.source) }))}
                  onToggle={(shift) => toggle(idx, shift)}
                  onAmount={(c) => edit((s) => { const next = { ...s }; if (c > 0) next[i.id] = { cents: Math.min(c, cents(i.balance)), source: s[i.id]?.source ?? null }; else delete next[i.id]; return next; })}
                  onFull={() => edit((s) => full(i, s, available - Object.values(s).reduce((n, l) => n + l.cents, 0)))} />
              ))}
            </div>

            {differences.length ? (
              <div className="grid gap-2 border-t border-border bg-surface-2/60 px-5 py-3">
                {differences.map((d) => (
                  <div key={d.inv.id} className="flex flex-wrap items-center gap-2 text-[12.5px]">
                    <ShieldAlert className="size-4 text-warn" />
                    <span className="text-muted">
                      <span className="font-mono text-fg">{d.inv.invoiceNo}</span> would still owe <span className="font-semibold text-fg tabular">{fmt(d.rest)}</span>
                      {d.kind === "small" ? " — within the small-difference tolerance." : " — about what a withholding agent keeps back."}
                    </span>
                    {d.kind === "small" && can("WRITE_OFF_REQUEST") ? <WriteOffButton inv={d.inv} amount={d.rest} /> : null}
                    {d.kind === "withholding" && can("RECEIPTS_RECORD") ? (
                      <Button size="sm" variant="soft" onClick={() => setCert(d.inv)}><FileText />Record certificate</Button>
                    ) : null}
                  </div>
                ))}
              </div>
            ) : null}

            <div className="sticky bottom-0 flex flex-wrap items-center justify-between gap-3 border-t border-border bg-surface/95 px-5 py-3.5 backdrop-blur">
              <p className={cn("text-[13px]", over ? "text-bad" : "text-muted")}>
                Applying <span className="font-semibold text-fg tabular">{fmt(used)}</span> to {number(o.count)} invoice{o.count === 1 ? "" : "s"} ·{" "}
                {over ? `${fmt(-left)} more than is free` : `${fmt(left)} stays on account`}
              </p>
              <div className="flex items-center gap-2">
                <Button size="sm" variant="ghost" onClick={() => setHelp(true)} aria-label="Keyboard shortcuts"><Keyboard /></Button>
                {used > 0 ? <Button size="sm" variant="ghost" onClick={() => edit(() => ({}))}><X />Clear</Button> : null}
                <Button variant="primary" disabled={!canApply} loading={apply.isPending} onClick={() => apply.mutate(undefined)}>
                  Apply {fmt(used)}<Kbd className="ml-1 hidden border-white/30 bg-white/15 text-current sm:inline-flex">↵</Kbd>
                </Button>
              </div>
            </div>
          </>
        )}
      </Card>

      {available > 0 && wb.invoices.length ? <BeforeAfter wb={wb} o={o} left={left} /> : null}

      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <span className="grid size-9 place-items-center rounded-lg bg-violet-soft text-violet"><MoonStar className="size-4" /></span>
            <div>
              <p className="text-[13.5px] font-semibold text-fg">Apply new credit every night</p>
              <p className="text-[12px] text-muted">At 02:00, free credit pays the oldest invoices (skipping any under a claim). Never money held for loading.</p>
            </div>
          </div>
          <button type="button" role="switch" aria-checked={wb.autoApply} disabled={!mayApply || auto.isPending} onClick={() => auto.mutate(!wb.autoApply)}
            className={cn("relative h-6 w-11 shrink-0 rounded-full transition-colors disabled:opacity-50", wb.autoApply ? "bg-accent" : "bg-surface-3")}>
            <span className={cn("absolute top-0.5 size-5 rounded-full bg-white shadow transition-transform", wb.autoApply ? "translate-x-[22px]" : "translate-x-0.5")} />
          </button>
        </div>
        {wb.recent.length ? (
          <div className="mt-4 border-t border-border pt-3">
            <p className="mb-2 text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Applied for this distributor</p>
            <div className="grid gap-1">{wb.recent.map((b) => <BatchLine key={b.id} b={b} />)}</div>
          </div>
        ) : null}
      </Card>

      <Dialog open={help} onOpenChange={setHelp} title="Keyboard" description="With the invoice list focused">
        <div className="grid gap-2 text-[13px]">
          {[["↑ ↓", "Move between invoices"], ["Space", "Pay the invoice in full, or take it out"], ["Shift + Space / click", "Pay a range of invoices"], ["A", "Fill with the chosen way (oldest first when manual)"], ["Enter", "Apply"], ["Esc", "Stop paying from a receipt, or clear"], ["?", "This list"]].map(([k, v]) => (
            <div key={k} className="flex items-center justify-between gap-4"><span className="text-muted">{v}</span><Kbd>{k}</Kbd></div>
          ))}
        </div>
      </Dialog>
      {cert ? <CertificateDialog wb={wb} inv={cert} amount={cents(cert.balance) - (split[cert.id]?.cents ?? 0)} onClose={() => setCert(null)} /> : null}
    </div>
  );
}

function Figure({ label, value, tone, muted, hint }: { label: string; value: number; tone?: "violet" | "bad"; muted?: boolean; hint?: string }) {
  const body = (
    <div>
      <p className="text-[11.5px] text-muted">{label}</p>
      <p className={cn("text-[14px] font-semibold tabular sm:text-[17px]", tone === "violet" ? "text-violet" : tone === "bad" ? "text-bad" : muted ? "text-faint" : "text-ink")}>
        <NumberFlow value={value / 100} prefix="GH₵ " format={{ minimumFractionDigits: 2, maximumFractionDigits: 2 }} />
      </p>
    </div>
  );
  return hint ? <Tooltip content={hint}>{body}</Tooltip> : body;
}

function Row({ idx, inv, line, focused, armed, sources, onToggle, onAmount, onFull }: {
  idx: number; inv: Invoice; line?: { cents: number; source: string | null }; focused: boolean; armed: boolean;
  sources: { key: string; no: string; index: number }[];
  onToggle: (shift: boolean) => void; onAmount: (c: number) => void; onFull: () => void;
}) {
  const bal = cents(inv.balance);
  const total = cents(inv.total);
  const pay = line?.cents ?? 0;
  const settledPct = total > 0 ? ((total - bal) / total) * 100 : 0;
  const payPct = total > 0 ? (pay / total) * 100 : 0;
  const [text, setText] = React.useState<string | null>(null);
  const isFull = pay > 0 && pay === bal;
  return (
    <div data-row={idx} onClick={(e) => { if ((e.target as HTMLElement).closest("input,button")) return; onToggle(e.shiftKey); }}
      className={cn("relative grid cursor-pointer grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-1 border-b border-border px-5 py-2.5 text-[13px] last:border-0 sm:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)_110px_168px]",
        focused && "bg-surface-2", pay > 0 && "bg-accent-soft/30", armed && "hover:bg-accent-soft/50", inv.claimNo && "opacity-70")}>
      <div className="pointer-events-none absolute inset-x-0 bottom-0 h-[3px] bg-surface-3/70">
        <div className="absolute inset-y-0 left-0 bg-good/60" style={{ width: `${settledPct}%` }} />
        <div className="absolute inset-y-0 bg-accent transition-[width] duration-300" style={{ left: `${settledPct}%`, width: `${payPct}%` }} />
      </div>
      <div className="min-w-0">
        <div className="flex items-center gap-2">
          <span className={cn("grid size-4 shrink-0 place-items-center rounded border", pay > 0 ? "border-accent bg-accent text-white" : "border-border-strong")}>
            {pay > 0 ? <Check className="size-3" strokeWidth={3} /> : null}
          </span>
          <span className="font-mono text-[12.5px] text-ink">{inv.invoiceNo}</span>
          {inv.claimNo ? <Badge tone="warn" dot={false}>Claim {inv.claimNo}</Badge> : null}
        </div>
        {inv.orders.length ? <p className="ml-6 truncate text-[11.5px] text-faint">{inv.orders.join(", ")}</p> : null}
      </div>
      <div className="hidden min-w-0 sm:block">
        <p className={cn("text-[12.5px]", inv.daysOverdue > 0 ? "text-bad" : "text-muted")}>
          due {date(inv.dueDate)}{inv.daysOverdue > 0 ? ` · ${inv.daysOverdue} day${inv.daysOverdue === 1 ? "" : "s"} late` : ""}
        </p>
        {sources.length ? (
          <p className="flex flex-wrap items-center gap-x-2 text-[11.5px] text-faint">
            {sources.map((s) => (
              <span key={s.key} className="inline-flex items-center gap-1"><span className="size-2 rounded-full" style={{ background: s.key === OTHER || s.index < 0 ? "var(--faint)" : sourceColour(s.index) }} /><span className="font-mono">{s.no}</span></span>
            ))}
          </p>
        ) : null}
      </div>
      <div className="text-right">
        <p className="tabular text-fg">{money(inv.balance)}</p>
        {bal !== total ? <p className="text-[11px] text-faint tabular">of {money(inv.total)}</p> : null}
      </div>
      <div className="col-span-2 flex items-center gap-1.5 sm:col-span-1">
        <input value={text ?? (pay ? cedis(pay) : "")} inputMode="decimal" placeholder="0.00" aria-label={`Apply to ${inv.invoiceNo}`}
          onFocus={() => setText(pay ? cedis(pay) : "")} onChange={(e) => setText(e.target.value.replace(/[^0-9.]/g, ""))}
          onBlur={() => { if (text !== null) onAmount(cents(text)); setText(null); }}
          onKeyDown={(e) => { if (e.key === "Enter") (e.target as HTMLInputElement).blur(); }}
          className="h-8 w-full rounded-md border border-border bg-surface px-2 text-right tabular outline-none focus:border-accent" />
        <button type="button" title="Pay the full balance" onClick={onFull}
          className={cn("h-8 rounded-md px-2 text-[11.5px] font-semibold", isFull ? "bg-good-soft text-good" : "bg-surface-3 text-muted hover:text-fg")}>Full</button>
      </div>
    </div>
  );
}

function BeforeAfter({ wb, o, left }: { wb: WB; o: ReturnType<typeof outcome>; left: number }) {
  const me = useMe();
  const max = Math.max(1, ...o.buckets.map((b) => b.before));
  const pct = (v: number) => (o.limit > 0 ? Math.min(100, Math.max(0, (v / o.limit) * 100)) : 0);
  const prepaid = wb.heldOrders.filter((h) => h.prepayment);
  return (
    <Card className="p-5">
      <div className="mb-4 flex items-center justify-between">
        <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Before → after</p>
        {o.applying > 0 ? <Badge tone="accent" dot={false}>{fmt(o.applying)} applied</Badge> : <span className="text-[12px] text-muted">Choose invoices to see the effect</span>}
      </div>
      <div className="grid gap-5 lg:grid-cols-2">
        <div className="grid gap-3">
          <Change label="Owed on open invoices" before={o.owedBefore} after={o.owedAfter} />
          <Change label="Overdue" before={o.overdueBefore} after={o.overdueAfter} bad />
          <div className="flex items-baseline justify-between text-[13px]">
            <span className="text-muted">Oldest overdue</span>
            <span className="tabular">
              <span className="text-faint">{o.oldestBefore} day{o.oldestBefore === 1 ? "" : "s"}</span>
              <ArrowRight className="mx-1.5 inline size-3.5 text-faint" />
              <span className={cn("font-semibold", o.oldestAfter > 0 ? "text-bad" : "text-good")}><NumberFlow value={o.oldestAfter} /> day{o.oldestAfter === 1 ? "" : "s"}</span>
            </span>
          </div>
          {o.account && o.limit > 0 ? (
            <div>
              <div className="mb-1 flex items-baseline justify-between text-[13px]">
                <span className="text-muted">Credit limit used</span>
                <span className="tabular"><span className="text-faint">{Math.round(pct(o.exposureBefore))}%</span><ArrowRight className="mx-1.5 inline size-3.5 text-faint" /><span className="font-semibold text-fg"><NumberFlow value={Math.round(pct(o.exposureAfter))} />%</span></span>
              </div>
              <div className="relative h-2 overflow-hidden rounded-full bg-surface-3">
                <div className="absolute inset-y-0 left-0 rounded-full bg-border-strong/60" style={{ width: `${pct(o.exposureBefore)}%` }} />
                <div className={cn("absolute inset-y-0 left-0 rounded-full transition-[width] duration-500", pct(o.exposureAfter) > 90 ? "bg-bad" : "bg-accent")} style={{ width: `${pct(o.exposureAfter)}%` }} />
              </div>
            </div>
          ) : null}
          <Change label="Credit left on account" before={cents(wb.available)} after={Math.max(0, left)} violet />
        </div>
        <div className="grid content-start gap-2.5">
          <p className="text-[12px] text-muted">Owed by age</p>
          {o.buckets.map((b, k) => (
            <div key={b.key} className="grid grid-cols-[92px_minmax(0,1fr)_88px] items-center gap-3 text-[12.5px]">
              <span className="text-muted">{b.label}</span>
              <div className="relative h-3 rounded-full bg-surface-2">
                <div className="absolute inset-y-0 left-0 rounded-full opacity-30" style={{ width: `${(b.before / max) * 100}%`, background: k === 0 ? "var(--accent)" : `var(--age-${k})` }} />
                <div className="absolute inset-y-0 left-0 rounded-full transition-[width] duration-500" style={{ width: `${(b.after / max) * 100}%`, background: k === 0 ? "var(--accent)" : `var(--age-${k})` }} />
              </div>
              <span className="text-right tabular text-fg">{compactMoney(b.after / 100)}</span>
            </div>
          ))}
          {wb.heldOrders.length ? (
            <div className="mt-2 grid gap-1.5 border-t border-border pt-3">
              <p className="text-[12px] text-muted">Orders on hold</p>
              {wb.heldOrders.map((h) => {
                const freed = o.releases.some((r) => r.id === h.id);
                const inner = (
                  <>
                    <span className="font-mono text-fg">{h.orderNo}</span>
                    <span className="ml-auto text-muted tabular">{money(h.total)}</span>
                    {freed ? <Badge tone="good">Released</Badge> : h.prepayment ? <Badge tone="violet" dot={false}>Waits for payment</Badge> : <Badge tone="neutral" dot={false}>Stays held</Badge>}
                  </>
                );
                const cls = "flex items-center gap-3 rounded-lg px-2 py-1.5 text-[12.5px]";
                return canAccessPage(me, `/sales/orders/${h.id}`)
                  ? <Link key={h.id} href={`/sales/orders/${h.id}`} className={cn(cls, "hover:bg-surface-2")}>{inner}</Link>
                  : <div key={h.id} className={cls}>{inner}</div>;
              })}
              {prepaid.length ? <p className="text-[11.5px] text-faint">A prepaid order is waiting: this credit could pay it instead of old invoices.</p> : null}
            </div>
          ) : null}
        </div>
      </div>
    </Card>
  );
}

function Change({ label, before, after, bad, violet }: { label: string; before: number; after: number; bad?: boolean; violet?: boolean }) {
  const moved = before !== after;
  return (
    <div className="flex items-baseline justify-between gap-3 text-[13px]">
      <span className="whitespace-nowrap text-muted">{label}</span>
      <span className="whitespace-nowrap tabular">
        {moved ? <><span className="text-faint line-through decoration-faint/50">{compactMoney(before / 100)}</span><ArrowRight className="mx-1.5 inline size-3.5 text-faint" /></> : null}
        <span className={cn("font-semibold", violet ? "text-violet" : bad && after > 0 ? "text-bad" : moved ? "text-good" : "text-fg")}>
          <NumberFlow value={after / 100} prefix="GH₵ "
            format={Math.abs(after) >= 100_000_000 ? { notation: "compact", maximumFractionDigits: 2 } : { minimumFractionDigits: 2, maximumFractionDigits: 2 }} />
        </span>
      </span>
    </div>
  );
}

function WriteOffButton({ inv, amount }: { inv: Invoice; amount: number }) {
  const w = useAction(() => api(`/api/v1/receivables/write-offs`, {
    body: { invoiceId: inv.id, amount: cedis(amount), reason: `Small difference left after applying credit (${inv.invoiceNo})` },
  }), { invalidate: ["/api/v1/receivables", "/api/v1/approvals"], success: `Write-off of ${fmt(amount)} sent to Approvals` });
  return <Button size="sm" variant="soft" loading={w.isPending} disabled={w.isSuccess} onClick={() => w.mutate(undefined)}>{w.isSuccess ? "Requested" : `Request write-off of ${fmt(amount)}`}</Button>;
}

function CertificateDialog({ wb, inv, amount, onClose }: { wb: WB; inv: Invoice; amount: number; onClose: () => void }) {
  const kinds = [wb.customer.whtAgent ? "WHT" : null, wb.customer.vatWithholdingAgent ? "VAT" : null].filter(Boolean) as ("WHT" | "VAT")[];
  const [kind, setKind] = React.useState<"WHT" | "VAT">(kinds[0] ?? "WHT");
  const [no, setNo] = React.useState("");
  const [value, setValue] = React.useState(cedis(Math.max(0, amount)));
  const save = useAction(() => api(`/api/v1/receivables/receipts`, {
    body: {
      customerId: wb.customer.id, method: "WITHHOLDING", amount: "0.00",
      whtAmount: kind === "WHT" ? value : null, whtCertificateNo: kind === "WHT" ? no.trim() : null,
      vatWithheldAmount: kind === "VAT" ? value : null, vatWithholdingCertificateNo: kind === "VAT" ? no.trim() : null,
      reference: `${kind === "WHT" ? "WHT" : "VWH"}-${no.trim()}`, receivedAt: new Date().toISOString(),
      allocations: [{ invoiceId: inv.id, amount: value }],
    },
  }), { invalidate: INVALIDATE, success: `Certificate recorded against ${inv.invoiceNo}`, onSuccess: onClose });
  return (
    <Dialog open onOpenChange={(v) => { if (!v) onClose(); }} title="Record a withholding certificate"
      description={`${inv.invoiceNo} · ${wb.customer.name} kept back tax and sent a certificate instead of money.`}
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button variant="primary" loading={save.isPending} disabled={!no.trim() || cents(value) <= 0 || cents(value) > cents(inv.balance)} onClick={() => save.mutate(undefined)}>Record {money(value)}</Button></>}>
      <div className="grid gap-4">
        {kinds.length > 1 ? (
          <Field label="Certificate for"><NativeSelect value={kind} onChange={(e) => setKind(e.target.value as "WHT" | "VAT")}><option value="WHT">Withholding tax</option><option value="VAT">Withheld VAT</option></NativeSelect></Field>
        ) : null}
        <Field label="Certificate number"><Input value={no} onChange={(e) => setNo(e.target.value)} autoFocus placeholder="As printed on the certificate" /></Field>
        <Field label="Amount withheld" hint={`At most ${money(inv.balance)}, what ${inv.invoiceNo} still owes.`}>
          <Input value={value} inputMode="decimal" onChange={(e) => setValue(e.target.value.replace(/[^0-9.]/g, ""))} className="text-right tabular" />
        </Field>
      </div>
    </Dialog>
  );
}

/** One application in a list: what, when, by whom, the advice, and undo (at once today, through Approvals after). */
export function BatchLine({ b, showCustomer }: { b: Batch; showCustomer?: boolean }) {
  const can = useCan();
  const [open, setOpen] = React.useState(false);
  const undone = !!b.undone_at;
  return (
    <div className={cn("grid grid-cols-[minmax(0,1fr)_auto] items-center gap-3 rounded-lg px-2 py-2 text-[12.5px] hover:bg-surface-2", undone && "opacity-60")}>
      <div className="min-w-0">
        <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
          <span className={cn("font-mono text-fg", undone && "line-through")}>{b.batch_no}</span>
          {showCustomer ? <Link href={`/finance/receivables/allocation?customer=${b.customer_id}`} className="truncate font-medium text-fg hover:underline">{b.customer_name}</Link> : null}
          {b.auto ? <Badge tone="violet" dot={false}>Overnight</Badge> : null}
          {undone ? <Badge tone="bad" dot={false}>Undone</Badge> : null}
          {b.undo_request_no ? <Badge tone="warn" dot={false}>Undo waiting · {b.undo_request_no}</Badge> : null}
        </p>
        <p className="truncate text-faint">
          {date(b.created_at)} · {b.auto ? "Nightly auto-apply" : b.created_name} · {b.lines.map((l) => l.invoice_no).join(", ")}
          {undone && b.undo_reason ? ` · undone: ${b.undo_reason}` : ""}
        </p>
      </div>
      <div className="flex items-center gap-1.5">
        <span className="font-semibold tabular text-fg">{money(b.amount)}</span>
        <Button size="icon-sm" variant="ghost" aria-label="Payment advice PDF" onClick={() => download(`/api/v1/allocation/batches/${b.id}/pdf`)}><FileText /></Button>
        {!undone && !b.undo_request_no && can("ALLOCATE") ? (
          <Button size="icon-sm" variant="ghost" aria-label={b.today ? "Undo" : "Ask to undo"} onClick={() => setOpen(true)}><Undo2 /></Button>
        ) : null}
      </div>
      {open ? <UndoDialog b={b} onClose={() => setOpen(false)} /> : null}
    </div>
  );
}

function UndoDialog({ b, onClose }: { b: Batch; onClose: () => void }) {
  const [reason, setReason] = React.useState("");
  const undo = useAction(() => api<{ status: string; batchNo: string; requestNo?: string }>(`/api/v1/allocation/batches/${b.id}/undo`, { body: { reason } }), {
    invalidate: [...INVALIDATE, "/api/v1/approvals"],
    success: (r) => (r.status === "UNDONE" ? `${r.batchNo} undone: the credit is back on account` : `Undo of ${r.batchNo} sent to Approvals (${r.requestNo})`),
    onSuccess: onClose,
  });
  return (
    <Dialog open onOpenChange={(v) => { if (!v) onClose(); }} title={b.today ? `Undo ${b.batch_no}` : `Ask to undo ${b.batch_no}`}
      description={b.today ? `${money(b.amount)} goes back on ${b.customer_name}'s account and the invoices open again. The distributor is told.`
        : `Applied on ${date(b.created_at)}: a finance supervisor approves undoing it, as that day's books may already be checked.`}
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button variant="danger" loading={undo.isPending} disabled={reason.trim().length < 3} onClick={() => undo.mutate(undefined)}>{b.today ? "Undo" : "Send for approval"}</Button></>}>
      <Field label="Why"><Textarea value={reason} onChange={(e) => setReason(e.target.value)} autoFocus rows={3} placeholder="For example: applied to the wrong distributor" /></Field>
    </Dialog>
  );
}
