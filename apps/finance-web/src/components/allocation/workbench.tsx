"use client";

import NumberFlow from "@number-flow/react";
import {
  Badge, Button, Card, cn, compactMoney, date, Dialog, EmptyState, Field, Input, Kbd, Menu, money, NativeSelect, Skeleton, Textarea, toast, Tooltip, number } from "@pms/ui";
import {
  ArrowRight, Check, ChevronDown, CircleCheck, Ellipsis, ExternalLink, FileText, HandCoins, Keyboard, ListRestart, Lock, MoonStar, MousePointerClick,
  ShieldAlert, Sparkles, Undo2, X,
} from "lucide-react";
import { useRouter } from "next/navigation";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { HistoryFold } from "@/components/history-fold";
import { api, download, useAction, useApi } from "@/lib/api";
import { canAccessPage } from "@/lib/access";
import { setChatDock } from "@/lib/chat";
import { useCan, useMe } from "@/lib/me";
import {
  attribute, cedis, cents, OTHER, outcome, preview, sourceKey, STRATEGIES, suggest, type Batch, type Invoice, type Split, type Strategy, type Workbench as WB,
} from "./plan";

const INVALIDATE = ["/api/v1/allocation", "/api/v1/receivables", "/api/v1/billing", "/api/v1/credit", "/api/v1/customers", "/api/v1/sales"];
const fmt = (c: number) => money(c / 100);

/** Receipt colours in a fixed order (never cycled); receipts past the fourth and unexplained credit are neutral. */
const COLOURS = ["var(--chart-1)", "var(--chart-4)", "var(--chart-5)", "var(--chart-3)"];
const sourceColour = (index: number) => COLOURS[index] ?? "var(--faint)";

/** The ways to split shown as buttons; the rest sit under "More". */
const MAIN: Strategy[] = ["OLDEST", "OVERDUE", "EXACT"];
const MORE: Strategy[] = ["REFERENCE", "MOST"];
/** Receipts shown before "+N more". */
const RECEIPTS_SHOWN = 4;

type Applied = { batchId: string; batchNo: string; applied: string; invoices: number; creditLeft: string; heldOrders: { id: string; orderNo: string }[] };
type Done = Applied & { freed: string[] };

export function Workbench({ customerId, next, onNext, dockChat }: {
  customerId: string; next?: { id: string; name: string } | null; onNext?: () => void;
  /** Put the Live Chat button in the Apply bar (desktop), so it doesn't float over the invoices. */
  dockChat?: boolean;
}) {
  const { data, isLoading } = useApi<WB>(`/api/v1/allocation/customers/${customerId}`);
  if (isLoading || !data) return <Card className="p-5"><Skeleton className="mb-4 h-16" /><Skeleton className="mb-4 h-10" /><Skeleton className="h-72" /></Card>;
  return <Bench key={customerId} wb={data} next={next ?? null} onNext={onNext} dockChat={!!dockChat} />;
}

function Bench({ wb, next, onNext, dockChat }: { wb: WB; next: { id: string; name: string } | null; onNext?: () => void; dockChat: boolean }) {
  const can = useCan();
  const me = useMe();
  const router = useRouter();
  const mayApply = can("ALLOCATE");
  const available = cents(wb.available);
  const [strategy, setStrategy] = React.useState<Strategy>("OLDEST");
  const [split, setSplit] = React.useState<Split>(() => (available > 0 ? suggest("OLDEST", wb.invoices, wb.sources, available) : {}));
  const [armed, setArmed] = React.useState<string | null>(null);
  const [lit, setLit] = React.useState<string | null>(null);
  const [allReceipts, setAllReceipts] = React.useState(false);
  const [focus, setFocus] = React.useState(0);
  const [anchor, setAnchor] = React.useState<number | null>(null);
  const [help, setHelp] = React.useState(false);
  const [details, setDetails] = React.useState(false);
  const [cert, setCert] = React.useState<Invoice | null>(null);
  const [done, setDone] = React.useState<Done | null>(null);
  const list = React.useRef<HTMLDivElement>(null);

  // A certificate or a payment elsewhere can lower a balance: never ask for more than an invoice owes now.
  React.useEffect(() => {
    setSplit((s) => {
      let changed = false;
      const out: Split = {};
      for (const [id, l] of Object.entries(s)) {
        const inv = wb.invoices.find((i) => i.id === id);
        if (!inv) { changed = true; continue; }
        const c = Math.min(l.cents, cents(inv.balance));
        if (c !== l.cents) changed = true;
        if (c > 0) out[id] = { ...l, cents: c };
      }
      return changed ? out : s;
    });
  }, [wb.invoices]);

  const used = Object.values(split).reduce((s, l) => s + l.cents, 0);
  const left = available - used;
  const { flows, short, used: usedBySource } = attribute(split, wb.sources);
  const o = outcome(wb, split);
  const over = left < 0;
  const tolerance = cents(wb.tolerance);
  const sourceIndex = (key: string) => wb.sources.findIndex((s) => sourceKey(s) === key);

  const choose = (s: Strategy) => {
    setStrategy(s);
    setArmed(null);
    setSplit(s === "MANUAL" ? {} : suggest(s, wb.invoices, wb.sources, available));
  };
  const edit = (fn: (s: Split) => Split) => { setStrategy("MANUAL"); setSplit(fn); };
  const full = (i: Invoice, s: Split, room: number, source: string | null = null): Split => {
    const cur = s[i.id]?.cents ?? 0;
    const take = Math.min(cents(i.balance), room + cur);
    const out = { ...s };
    if (take > 0) out[i.id] = { cents: take, source: source ?? s[i.id]?.source ?? null }; else delete out[i.id];
    return out;
  };
  const room = (s: Split) => available - Object.values(s).reduce((n, l) => n + l.cents, 0);
  const toggle = (idx: number, shift: boolean) => {
    const i = wb.invoices[idx];
    if (!i || i.claimNo) return;
    if (armed) { assign(armed, i.id); return; }
    if (shift && anchor !== null) {
      const [a, b] = anchor < idx ? [anchor, idx] : [idx, anchor];
      edit((s) => {
        let out = { ...s };
        for (let k = a; k <= b; k++) {
          const inv = wb.invoices[k];
          if (inv.claimNo || out[inv.id]) continue;
          out = full(inv, out, room(out));
        }
        return out;
      });
    } else {
      edit((s) => {
        if (s[i.id]) { const out = { ...s }; delete out[i.id]; return out; }
        return full(i, s, room(s));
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
      const space = Math.min(cents(src.amount) - fromSource, room(rest));
      const take = Math.min(cents(inv.balance), Math.max(0, space));
      if (take <= 0) { toast.info(`${src.receiptNo ?? "That money"} has nothing left to give`); return s; }
      return { ...rest, [invoiceId]: { cents: take, source: source === OTHER ? null : source } };
    });
  };

  const undo = useAction((batchId: string) => api<{ status: string; batchNo: string }>(`/api/v1/allocation/batches/${batchId}/undo`, {
    body: { reason: "Undone straight after applying" },
  }), {
    invalidate: INVALIDATE,
    success: (r) => `${r.batchNo} undone: the money is back on account`,
    onSuccess: () => setDone(null),
  });
  const apply = useAction(() => api<Applied>(`/api/v1/allocation/customers/${wb.customer.id}/apply`, {
    body: {
      strategy,
      lines: Object.entries(split).filter(([, l]) => l.cents > 0).map(([invoiceId, l]) => ({ invoiceId, amount: cedis(l.cents), sourceReceiptId: l.source })),
    },
  }), {
    invalidate: INVALIDATE,
    onSuccess: (r) => {
      setDone({ ...r, freed: o.releases.map((h) => h.orderNo) });
      setSplit({});
      setStrategy("MANUAL");
    },
  });
  const auto = useAction((enabled: boolean) => api(`/api/v1/allocation/customers/${wb.customer.id}/auto-apply`, { method: "PUT", body: { enabled } }), {
    invalidate: ["/api/v1/allocation"], success: (_, on) => (on ? "New money will be applied every night at 02:00" : "Nightly apply is off"),
  });

  const canApply = mayApply && used > 0 && !over && !short.length && !apply.isPending;

  const onKey = (e: React.KeyboardEvent) => {
    // Keys pressed in a window opened from here (details, certificate, menus) bubble through React: not ours.
    if (!e.currentTarget.contains(e.target as Node)) return;
    if ((e.target as HTMLElement).closest("input,textarea,select,[role=menu],[role=dialog]")) return;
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

  type Difference = { inv: Invoice; rest: number; kind: "small" | "withholding" };
  const agent = wb.customer.whtAgent || wb.customer.vatWithholdingAgent;
  const differences = wb.invoices.flatMap((i): Difference[] => {
    const pay = split[i.id]?.cents ?? 0;
    const rest = cents(i.balance) - pay;
    if (pay <= 0 || rest <= 0) return [];
    if (rest <= tolerance) return [{ inv: i, rest, kind: "small" }];
    // Settings hold percentages (3.00 = 3%); withholding is on the price before VAT, so the invoice total is a safe ceiling.
    const rate = ((wb.customer.whtAgent ? Number(wb.whtRate) : 0) + (wb.customer.vatWithholdingAgent ? Number(wb.vatWithholdingRate) : 0)) / 100;
    if (agent && rest <= cents(i.total) * rate * 1.05) return [{ inv: i, rest, kind: "withholding" }];
    return [];
  });
  const armedSource = armed ? wb.sources.find((s) => sourceKey(s) === armed) : null;

  return (
    <div className="grid gap-4" onKeyDown={onKey}>
      <Card className="overflow-clip">
        {/* Who, and the nightly switch */}
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-border px-5 pb-4 pt-5">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-1.5 text-[11.5px]">
              <span className="font-mono text-faint">{wb.customer.code}</span>
              <Badge tone={wb.customer.accountType === "ACCOUNT" ? "accent" : "violet"} dot={false}>
                {wb.customer.accountType === "ACCOUNT" ? `On credit · ${wb.customer.termsDays} days` : wb.customer.accountType.toLowerCase()}
              </Badge>
              {wb.position.onHold ? <Badge tone="bad">On credit hold</Badge> : null}
              {wb.customer.whtAgent ? <Badge tone="neutral" dot={false}>Withholds tax</Badge> : null}
              {wb.customer.vatWithholdingAgent ? <Badge tone="neutral" dot={false}>Withholds VAT</Badge> : null}
            </div>
            {canAccessPage(me, `/finance/customers/${wb.customer.id}`)
              ? <Link href={`/finance/customers/${wb.customer.id}`} className="mt-1 block truncate text-[19px] font-semibold tracking-[-0.01em] text-ink hover:underline">{wb.customer.name}</Link>
              : <p className="mt-1 truncate text-[19px] font-semibold tracking-[-0.01em] text-ink">{wb.customer.name}</p>}
          </div>
          <label className={cn("flex cursor-pointer items-center gap-2.5 rounded-full border border-border bg-surface-2/60 py-1 pl-3 pr-1 text-[12.5px] text-muted transition-colors hover:border-border-strong", (!mayApply || auto.isPending) && "cursor-not-allowed opacity-60")}>
            <MoonStar className={cn("size-3.5", wb.autoApply ? "text-violet" : "text-faint")} />
            <span>Apply nightly</span>
            <button type="button" role="switch" aria-checked={wb.autoApply} aria-label="Apply new money every night at 02:00" disabled={!mayApply || auto.isPending} onClick={() => auto.mutate(!wb.autoApply)}
              className={cn("relative h-5 w-9 shrink-0 rounded-full transition-colors", wb.autoApply ? "bg-violet" : "bg-surface-3")}>
              <span className={cn("absolute top-0.5 size-4 rounded-full bg-white shadow transition-transform", wb.autoApply ? "translate-x-[18px]" : "translate-x-0.5")} />
            </button>
          </label>
        </div>

        {done ? (
          <AppliedPanel done={done} name={wb.customer.name} next={next} onNext={onNext} undoing={undo.isPending}
            onUndo={() => undo.mutate(done.batchId)} onStay={() => setDone(null)} mayUndo={mayApply} />
        ) : (
          <>
            <MoneyBar wb={wb} used={Math.min(used, available)} left={Math.max(0, left)} />

            {available <= 0 ? (
              <EmptyState icon={<HandCoins />} title={cents(wb.credit) > 0 ? "All of this money is held for trucks being loaded" : "No money on account"}
                description={cents(wb.credit) > 0 ? "It frees up once those orders are invoiced or released." : undefined} />
            ) : !wb.invoices.length ? (
              <EmptyState icon={<Check />} title="Nothing open to pay" />
            ) : (
              <>
                {wb.sources.length ? (
                  <div className="flex flex-wrap items-center gap-1.5 border-b border-border px-5 py-3">
                    <span className="mr-1 text-[11.5px] font-medium text-faint">Paid in</span>
                    {wb.sources.map((s, k) => {
                      const key = sourceKey(s);
                      // Many receipts would push the invoices off the screen: the first few show, the rest behind "+N more".
                      if (!allReceipts && k >= RECEIPTS_SHOWN && armed !== key) return null;
                      const total = cents(s.amount);
                      const u = usedBySource[key] ?? 0;
                      const on = armed === key;
                      return (
                        <Tooltip key={key} content={on ? "Click invoices to pay them from this receipt" : `Pay chosen invoices from ${s.receiptNo ?? "this money"}`}>
                          <button type="button" onClick={() => setArmed(on ? null : key)} onMouseEnter={() => setLit(key)} onMouseLeave={() => setLit(null)}
                            className={cn("inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[11.5px] transition-all",
                              on ? "border-accent bg-accent-soft text-accent-ink shadow-[0_0_0_3px_var(--accent-soft)]" : "border-border bg-surface hover:border-border-strong")}>
                            <span className="size-2 rounded-full" style={{ background: s.receiptId ? sourceColour(k) : "var(--faint)" }} />
                            <span className="font-mono text-fg">{s.receiptNo ? s.receiptNo.replace(/^.*-(\d+)$/, "…$1") : "Other money"}</span>
                            <span className="tabular text-muted">{compactMoney(total / 100)}</span>
                            {u > 0 ? <span className={cn("rounded-full px-1.5 text-[10.5px] font-semibold tabular", u >= total ? "bg-good-soft text-good" : "bg-accent-soft text-accent-ink")}>{u >= total ? "all used" : `${Math.round((u / total) * 100)}%`}</span> : null}
                          </button>
                        </Tooltip>
                      );
                    })}
                    {wb.sources.length > RECEIPTS_SHOWN ? (
                      <button type="button" onClick={() => setAllReceipts((v) => !v)} aria-expanded={allReceipts}
                        className="inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11.5px] font-semibold text-accent transition-colors hover:bg-accent-soft">
                        {allReceipts ? "Show fewer" : <>+{wb.sources.length - RECEIPTS_SHOWN} more <span className="font-normal tabular text-muted">{compactMoney(wb.sources.slice(RECEIPTS_SHOWN).reduce((n, x) => n + cents(x.amount), 0) / 100)}</span></>}
                        <ChevronDown className={cn("size-3.5 transition-transform", allReceipts && "rotate-180")} />
                      </button>
                    ) : null}
                    {armedSource ? (
                      <span className="ml-auto inline-flex items-center gap-1.5 text-[12px] text-accent-ink">
                        <MousePointerClick className="size-3.5" />Click invoices to pay from {armedSource.receiptNo ?? "it"}
                        <button type="button" className="font-semibold underline-offset-2 hover:underline" onClick={() => setArmed(null)}>Done</button>
                      </span>
                    ) : null}
                  </div>
                ) : null}

                {/* How to split */}
                <div className="flex flex-wrap items-center gap-2 border-b border-border px-5 py-3">
                  <span className="mr-1 text-[11.5px] font-medium text-faint">Suggest</span>
                  {MAIN.map((k) => <StrategyButton key={k} k={k} wb={wb} available={available} on={strategy === k} onClick={() => choose(k)} />)}
                  <Menu align="start"
                    trigger={
                      <button type="button" className={cn("inline-flex h-8 items-center gap-1 rounded-full border px-3 text-[12.5px] font-medium transition-colors",
                        MORE.includes(strategy) ? "border-accent bg-accent-soft text-accent-ink" : "border-border bg-surface text-muted hover:border-border-strong hover:text-fg")}>
                        {MORE.includes(strategy) ? STRATEGIES.find((s) => s.key === strategy)?.label : "More"}<ChevronDown className="size-3.5" />
                      </button>
                    }
                    items={MORE.map((k) => {
                      const meta = STRATEGIES.find((s) => s.key === k)!;
                      const p = preview(wb, suggest(k, wb.invoices, wb.sources, available));
                      return {
                        label: <span className="grid"><span>{meta.label}</span><span className="text-[11px] text-faint">{p.count ? `${p.count} invoice${p.count === 1 ? "" : "s"} · ${p.closes} in full` : "No match"}</span></span>,
                        onSelect: () => choose(k), disabled: p.count === 0,
                      };
                    })} />
                  {strategy === "MANUAL" && used > 0 ? (
                    <span className="ml-auto inline-flex items-center gap-2">
                      <Badge tone="violet" dot={false}>Your own split</Badge>
                      <button type="button" onClick={() => choose("OLDEST")} className="inline-flex items-center gap-1 text-[12px] font-semibold text-accent hover:underline"><ListRestart className="size-3.5" />Reset</button>
                    </span>
                  ) : null}
                </div>
                {short.length ? <p className="border-b border-border bg-bad-soft/40 px-5 py-2 text-[12.5px] text-bad">A receipt is asked for more than it has. Lower the amounts.</p> : null}

                <div ref={list} tabIndex={0} aria-label="Open invoices. Arrow keys move, Space pays in full, Shift+Space a range, Enter applies."
                  className="outline-none scrollbar-thin focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-accent/30 lg:max-h-[min(460px,55vh)] lg:overflow-y-auto">
                  {wb.invoices.map((i, idx) => {
                    const paidBy = flows.filter((f) => f.invoiceId === i.id).map((f) => ({ key: f.source, no: wb.sources.find((s) => sourceKey(s) === f.source)?.receiptNo ?? "Other money", index: sourceIndex(f.source) }));
                    return (
                      <Row key={i.id} idx={idx} inv={i} line={split[i.id]} focused={focus === idx} armed={!!armed} sources={paidBy}
                        lit={!!lit && paidBy.some((p) => p.key === lit)}
                        onToggle={(shift) => toggle(idx, shift)}
                        onAmount={(c) => edit((s) => { const out = { ...s }; if (c > 0) out[i.id] = { cents: Math.min(c, cents(i.balance)), source: s[i.id]?.source ?? null }; else delete out[i.id]; return out; })}
                        onFull={() => edit((s) => full(i, s, room(s)))}
                        onClear={() => edit((s) => { const out = { ...s }; delete out[i.id]; return out; })}
                        onCertificate={agent && can("RECEIPTS_RECORD") ? () => setCert(i) : undefined}
                        onOpen={canAccessPage(me, "/finance/billing/invoices") ? () => router.push(`/finance/billing/invoices?open=${i.id}`) : undefined} />
                    );
                  })}
                </div>

                {differences.length ? (
                  <div className="grid gap-2 border-t border-border bg-surface-2/60 px-5 py-3">
                    {differences.map((d) => (
                      <div key={d.inv.id} className="flex flex-wrap items-center gap-2 text-[12.5px]">
                        <ShieldAlert className="size-4 text-warn" />
                        <span className="text-muted">
                          <span className="font-mono text-fg">{d.inv.invoiceNo}</span> would still owe <span className="font-semibold tabular text-fg">{fmt(d.rest)}</span>
                          {d.kind === "small" ? ": a small difference." : ": about what a withholding agent keeps back."}
                        </span>
                        {d.kind === "small" && can("WRITE_OFF_REQUEST") ? <WriteOffButton inv={d.inv} amount={d.rest} /> : null}
                        {d.kind === "withholding" && can("RECEIPTS_RECORD") ? <Button size="sm" variant="soft" onClick={() => setCert(d.inv)}><FileText />Record certificate</Button> : null}
                      </div>
                    ))}
                  </div>
                ) : null}

                {/* What changes, and apply */}
                <div className="sticky bottom-0 z-[1] border-t border-border bg-surface/95 px-5 pb-3.5 pt-3 backdrop-blur">
                  <Effect o={o} wb={wb} onDetails={() => setDetails(true)} />
                  <div className="mt-2.5 flex flex-wrap items-center justify-between gap-3">
                    {dockChat ? <ChatDock /> : null}
                    <p className={cn("mr-auto text-[13px]", over ? "text-bad" : "text-muted")}>
                      <span className="font-semibold tabular text-fg">{fmt(used)}</span> to {number(o.count)} invoice{o.count === 1 ? "" : "s"} ·{" "}
                      {over ? <span className="font-medium">{fmt(-left)} more than is free</span> : <>{fmt(left)} left</>}
                    </p>
                    <div className="flex items-center gap-1.5">
                      <Button size="icon-sm" variant="ghost" onClick={() => setHelp(true)} aria-label="Keyboard shortcuts"><Keyboard /></Button>
                      {used > 0 ? <Button size="sm" variant="ghost" onClick={() => edit(() => ({}))}><X />Clear</Button> : null}
                      <Button variant="primary" disabled={!canApply} loading={apply.isPending} onClick={() => apply.mutate(undefined)} className="min-w-[150px]">
                        Apply {fmt(used)}<Kbd className="ml-1 hidden border-white/30 bg-white/15 text-current sm:inline-flex">↵</Kbd>
                      </Button>
                    </div>
                  </div>
                </div>
              </>
            )}
          </>
        )}
      </Card>

      {wb.recent.length ? (
        <HistoryFold title="Applied for this distributor" count={wb.recent.length} noun="application"
          latest={{ text: `${wb.recent[0].batch_no} · ${money(wb.recent[0].amount)}`, at: wb.recent[0].created_at }}>
          <div className="grid gap-0.5">{wb.recent.map((b) => <BatchLine key={b.id} b={b} />)}</div>
        </HistoryFold>
      ) : null}

      <Dialog open={details} onOpenChange={setDetails} title="What changes" description={`${wb.customer.name} · ${o.applying > 0 ? `${fmt(o.applying)} applied` : "nothing chosen yet"}`} className="max-w-2xl">
        <BeforeAfter wb={wb} o={o} left={Math.max(0, left)} />
      </Dialog>
      <Dialog open={help} onOpenChange={setHelp} title="Keyboard" description="With the invoice list focused">
        <div className="grid gap-2 text-[13px]">
          {[["↑ ↓", "Move between invoices"], ["Space", "Pay the invoice in full, or take it out"], ["Shift + Space / click", "Pay a range of invoices"], ["A", "Fill with the chosen way (oldest first when your own)"], ["Enter", "Apply"], ["Esc", "Stop paying from a receipt, or clear"], ["?", "This list"]].map(([k, v]) => (
            <div key={k} className="flex items-center justify-between gap-4"><span className="text-muted">{v}</span><Kbd>{k}</Kbd></div>
          ))}
        </div>
      </Dialog>
      {cert ? <CertificateDialog wb={wb} inv={cert} amount={cents(cert.balance) - (split[cert.id]?.cents ?? 0)} onClose={() => setCert(null)} /> : null}
    </div>
  );
}

function StrategyButton({ k, wb, available, on, onClick }: { k: Strategy; wb: WB; available: number; on: boolean; onClick: () => void }) {
  const meta = STRATEGIES.find((s) => s.key === k)!;
  const p = preview(wb, suggest(k, wb.invoices, wb.sources, available));
  const empty = p.count === 0;
  return (
    <Tooltip content={empty ? `${meta.hint}. Nothing matches here.` : `${meta.hint}: ${p.count} invoice${p.count === 1 ? "" : "s"}, ${p.closes} in full${p.overdueCleared ? `, ${compactMoney(p.overdueCleared / 100)} overdue cleared` : ""}`}>
      <button type="button" onClick={onClick} disabled={empty} aria-pressed={on}
        className={cn("inline-flex h-8 items-center gap-1.5 rounded-full border px-3 text-[12.5px] font-medium transition-all",
          on ? "border-accent bg-accent text-white shadow-[0_2px_10px_-2px_var(--accent)]" : "border-border bg-surface text-fg hover:border-border-strong",
          empty && "cursor-not-allowed opacity-45")}>
        {k === "OLDEST" ? <Sparkles className="size-3.5" /> : null}
        {meta.label}
        {!empty ? <span className={cn("rounded-full px-1.5 text-[10.5px] font-semibold tabular", on ? "bg-white/20" : "bg-surface-3 text-muted")}>{p.count}</span> : null}
      </button>
    </Tooltip>
  );
}

/** The money on account as one bar: what this split uses, what's left, and what loading keeps (never used here). */
function MoneyBar({ wb, used, left }: { wb: WB; used: number; left: number }) {
  const held = cents(wb.held);
  const total = Math.max(1, used + left + held);
  const pct = (v: number) => `${(v / total) * 100}%`;
  const amount = (v: number) => <NumberFlow value={v / 100} prefix="GH₵ " format={{ minimumFractionDigits: 2, maximumFractionDigits: 2 }} />;
  return (
    <div className="border-b border-border px-5 py-4">
      <div className="mb-2 flex flex-wrap items-end justify-between gap-x-6 gap-y-1">
        <div>
          <p className="text-[11.5px] font-medium text-muted">Money on account</p>
          <p className="text-[22px] font-semibold leading-tight tracking-[-0.02em] tabular text-ink">{amount(cents(wb.credit))}</p>
        </div>
        <div className="text-right">
          <p className="text-[11.5px] font-medium text-muted">Left after this</p>
          <p className="text-[16px] font-semibold tabular text-violet">{amount(left)}</p>
        </div>
      </div>
      <div className="flex h-3 gap-[2px] overflow-hidden rounded-full bg-surface-3" role="img"
        aria-label={`Using ${fmt(used)}, ${fmt(left)} left${held ? `, ${fmt(held)} held for loading` : ""}`}>
        {used > 0 ? <div className="h-full rounded-full bg-accent transition-[width] duration-500 ease-out" style={{ width: pct(used) }} /> : null}
        {left > 0 ? <div className="h-full rounded-full bg-violet/35 transition-[width] duration-500 ease-out" style={{ width: pct(left) }} /> : null}
        {held > 0 ? <div className="alloc-held h-full rounded-full transition-[width] duration-500 ease-out" style={{ width: pct(held) }} /> : null}
      </div>
      <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-[11.5px] text-muted">
        <span className="inline-flex items-center gap-1.5"><span className="size-2 rounded-full bg-accent" />Using <span className="font-semibold tabular text-fg">{fmt(used)}</span></span>
        <span className="inline-flex items-center gap-1.5"><span className="size-2 rounded-full bg-violet/50" />Left <span className="font-semibold tabular text-fg">{fmt(left)}</span></span>
        {held > 0 ? (
          <Tooltip content="Kept for trucks being loaded. Never used here.">
            <span className="inline-flex items-center gap-1.5"><Lock className="size-3 text-faint" />Held for loading <span className="font-semibold tabular text-fg">{fmt(held)}</span></span>
          </Tooltip>
        ) : null}
      </div>
    </div>
  );
}

/** One line on what the split changes, next to the Apply button. */
function Effect({ o, wb, onDetails }: { o: ReturnType<typeof outcome>; wb: WB; onDetails: () => void }) {
  const bits: React.ReactNode[] = [];
  if (o.overdueBefore > 0) {
    bits.push(<span key="od">Overdue <Move before={compactMoney(o.overdueBefore / 100)} after={compactMoney(o.overdueAfter / 100)} good={o.overdueAfter < o.overdueBefore} /></span>);
  }
  if (o.oldestBefore > 0 && o.oldestAfter !== o.oldestBefore) {
    bits.push(<span key="old">Oldest late <Move before={`${o.oldestBefore}d`} after={`${o.oldestAfter}d`} good={o.oldestAfter < o.oldestBefore} /></span>);
  }
  if (o.account && o.limit > 0) {
    const p = (v: number) => Math.round(Math.min(100, Math.max(0, (v / o.limit) * 100)));
    bits.push(<span key="lim">Limit used <Move before={`${p(o.exposureBefore)}%`} after={`${p(o.exposureAfter)}%`} good={o.exposureAfter < o.exposureBefore} /></span>);
  }
  if (wb.heldOrders.length) {
    bits.push(o.releases.length
      ? <span key="rel" className="font-semibold text-good">Frees {o.releases.map((r) => r.orderNo).join(", ")}</span>
      : <span key="rel">Frees no held order</span>);
  }
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[12px] text-muted">
      {bits.length ? bits : <span>Choose invoices to see what changes</span>}
      <button type="button" onClick={onDetails} className="ml-auto inline-flex items-center gap-1 font-semibold text-accent hover:underline">Details<ArrowRight className="size-3" /></button>
    </div>
  );
}

function Move({ before, after, good }: { before: string; after: string; good: boolean }) {
  if (before === after) return <span className="font-semibold tabular text-fg">{after}</span>;
  return (
    <span className="tabular">
      <span className="text-faint line-through decoration-faint/50">{before}</span>
      <ArrowRight className="mx-1 inline size-3 text-faint" />
      <span className={cn("font-semibold", good ? "text-good" : "text-fg")}>{after}</span>
    </span>
  );
}

/** After Apply: what happened, the advice, undo, and the next distributor (which opens by itself unless you stay). */
/** The Live Chat button's spot in the Apply bar; it goes back to the corner when the bar leaves the screen. */
function ChatDock() {
  const ref = React.useCallback((el: HTMLSpanElement | null) => { setChatDock(el); }, []);
  React.useEffect(() => () => setChatDock(null), []);
  return <span ref={ref} className="-my-1 flex shrink-0 items-center" />;
}

function AppliedPanel({ done, name, next, onNext, onUndo, onStay, undoing, mayUndo }: {
  done: Done; name: string; next: { id: string; name: string } | null; onNext?: () => void; onUndo: () => void; onStay: () => void; undoing: boolean; mayUndo: boolean;
}) {
  const [auto, setAuto] = React.useState(!!next && !!onNext);
  React.useEffect(() => {
    if (!auto || !onNext) return;
    const t = setTimeout(onNext, 8000);
    return () => clearTimeout(t);
  }, [auto, onNext]);
  const hold = () => setAuto(false);
  return (
    <div className="alloc-done grid justify-items-center gap-4 px-5 py-10 text-center" onPointerEnter={hold} onFocusCapture={hold}>
      <span className="alloc-done-mark grid size-16 place-items-center rounded-full bg-good-soft text-good"><CircleCheck className="size-9" strokeWidth={1.75} /></span>
      <div>
        <p className="text-[24px] font-semibold tracking-[-0.02em] tabular text-ink">{money(done.applied)} applied</p>
        <p className="mt-1 text-[13px] text-muted">
          {name} · {number(done.invoices)} invoice{done.invoices === 1 ? "" : "s"} · <span className="font-mono">{done.batchNo}</span> · {money(done.creditLeft)} left on account
        </p>
        {done.freed.length ? <p className="mt-1 text-[13px] font-medium text-good">{done.freed.join(", ")} checked again for release</p> : null}
        <p className="mt-1 text-[12px] text-faint">The distributor gets the payment advice.</p>
      </div>
      <div className="flex flex-wrap justify-center gap-2">
        <Button variant="secondary" onClick={() => download(`/api/v1/allocation/batches/${done.batchId}/pdf`)}><FileText />Payment advice</Button>
        {mayUndo ? <Button variant="ghost" loading={undoing} onClick={onUndo}><Undo2 />Undo</Button> : null}
        {next && onNext ? (
          <Button variant="primary" onClick={onNext} className="relative overflow-hidden">
            {auto ? <span className="alloc-countdown absolute inset-y-0 left-0 bg-white/15" aria-hidden /> : null}
            <span className="relative inline-flex items-center gap-1.5">Next: {next.name}<ArrowRight /></span>
          </Button>
        ) : null}
      </div>
      <button type="button" onClick={onStay} className="text-[12.5px] font-medium text-muted hover:text-fg">{next ? "Stay on this distributor" : "Back to this distributor"}</button>
    </div>
  );
}

function Row({ idx, inv, line, focused, armed, lit, sources, onToggle, onAmount, onFull, onClear, onCertificate, onOpen }: {
  idx: number; inv: Invoice; line?: { cents: number; source: string | null }; focused: boolean; armed: boolean; lit: boolean;
  sources: { key: string; no: string; index: number }[];
  onToggle: (shift: boolean) => void; onAmount: (c: number) => void; onFull: () => void; onClear: () => void;
  onCertificate?: () => void; onOpen?: () => void;
}) {
  const bal = cents(inv.balance);
  const total = cents(inv.total);
  const pay = line?.cents ?? 0;
  const settledPct = total > 0 ? ((total - bal) / total) * 100 : 0;
  const payPct = total > 0 ? (pay / total) * 100 : 0;
  const [text, setText] = React.useState<string | null>(null);
  const isFull = pay > 0 && pay === bal;
  const claimed = !!inv.claimNo;
  const menu: ({ label: React.ReactNode; onSelect: () => void; icon?: React.ReactNode } | "separator")[] = [
    ...(!claimed && !isFull ? [{ label: "Pay in full", icon: <Check />, onSelect: onFull }] : []),
    ...(pay > 0 ? [{ label: "Leave out", icon: <X />, onSelect: onClear }] : []),
    ...(onCertificate ? [{ label: "Record withholding certificate", icon: <FileText />, onSelect: onCertificate }] : []),
    ...(onOpen ? ["separator" as const, { label: "Open invoice", icon: <ExternalLink />, onSelect: onOpen }] : []),
  ];
  return (
    <div data-row={idx} onClick={(e) => { if ((e.target as HTMLElement).closest("input,button,[role=menu]")) return; onToggle(e.shiftKey); }}
      className={cn("relative grid items-center gap-x-4 gap-y-1.5 border-b border-border px-5 py-3 text-[13px] transition-colors last:border-0",
        "grid-cols-[minmax(0,1fr)_auto] sm:grid-cols-[minmax(172px,1.7fr)_minmax(0,0.9fr)_118px_188px]",
        claimed ? "cursor-not-allowed opacity-60" : "cursor-pointer",
        focused && "bg-surface-2", pay > 0 && "bg-accent-soft/35", armed && !claimed && "hover:bg-accent-soft/60", lit && "bg-accent-soft/70")}>
      <div className="pointer-events-none absolute inset-x-5 bottom-0 h-[3px] overflow-hidden rounded-full bg-surface-3/70">
        <div className="absolute inset-y-0 left-0 bg-good/50" style={{ width: `${settledPct}%` }} />
        <div className="absolute inset-y-0 bg-accent transition-[width,left] duration-300 ease-out" style={{ left: `${settledPct}%`, width: `${payPct}%` }} />
      </div>
      <div className="min-w-0">
        <div className="flex items-center gap-2.5">
          <span className={cn("grid size-[18px] shrink-0 place-items-center rounded-md border transition-colors", pay > 0 ? "border-accent bg-accent text-white" : "border-border-strong bg-surface")}>
            {pay > 0 ? <Check className="size-3" strokeWidth={3} /> : null}
          </span>
          <span className="truncate font-mono text-[12.5px] text-ink">{inv.invoiceNo}</span>
          {claimed ? <Badge tone="warn" dot={false}>Claim {inv.claimNo}</Badge> : null}
        </div>
        <p className="ml-[28px] flex flex-wrap items-center gap-x-2 truncate text-[11.5px] text-faint">
          {inv.orders.length ? <span className="truncate">{inv.orders.join(", ")}</span> : null}
          {sources.slice(0, 2).map((s) => (
            <span key={s.key} className="inline-flex items-center gap-1" title={s.no}>
              <span className="size-2 rounded-full" style={{ background: s.key.startsWith(OTHER) || s.index < 0 ? "var(--faint)" : sourceColour(s.index) }} />
              <span className="font-mono">{s.no.replace(/^.*-(\d+)$/, "…$1")}</span>
            </span>
          ))}
          {sources.length > 2 ? <span className="font-medium" title={sources.slice(2).map((s) => s.no).join(", ")}>+{sources.length - 2} more</span> : null}
        </p>
      </div>
      <div className="hidden min-w-0 sm:block">
        {inv.daysOverdue > 0
          ? <span className="inline-flex items-center rounded-full bg-bad-soft px-2 py-0.5 text-[11.5px] font-medium text-bad">{inv.daysOverdue} day{inv.daysOverdue === 1 ? "" : "s"} late</span>
          : <span className="text-[12px] text-muted">due {date(inv.dueDate)}</span>}
      </div>
      <div className="text-right">
        <p className="tabular text-fg">{money(inv.balance)}</p>
        {bal !== total ? <p className="text-[11px] text-faint tabular">of {money(inv.total)}</p> : <p className="text-[11px] text-faint sm:hidden">{inv.daysOverdue > 0 ? `${inv.daysOverdue}d late` : `due ${date(inv.dueDate)}`}</p>}
      </div>
      <div className="col-span-2 flex items-center gap-1.5 sm:col-span-1">
        <input value={text ?? (pay ? cedis(pay) : "")} inputMode="decimal" placeholder="0.00" aria-label={`Apply to ${inv.invoiceNo}`} disabled={claimed}
          onFocus={() => setText(pay ? cedis(pay) : "")} onChange={(e) => setText(e.target.value.replace(/[^0-9.]/g, ""))}
          onBlur={() => { if (text !== null) onAmount(cents(text)); setText(null); }}
          onKeyDown={(e) => { if (e.key === "Enter") (e.target as HTMLInputElement).blur(); }}
          className="h-8 w-full min-w-0 rounded-lg border border-border bg-surface px-2.5 text-right tabular outline-none transition-colors focus:border-accent disabled:opacity-50" />
        <button type="button" title="Pay the full balance" onClick={onFull} disabled={claimed}
          className={cn("h-8 shrink-0 rounded-lg px-2.5 text-[11.5px] font-semibold transition-colors disabled:opacity-50", isFull ? "bg-good-soft text-good" : "bg-surface-3 text-muted hover:text-fg")}>Full</button>
        {menu.length ? (
          <Menu trigger={<button type="button" aria-label={`More for ${inv.invoiceNo}`} className="grid size-8 shrink-0 place-items-center rounded-lg text-faint hover:bg-surface-3 hover:text-fg"><Ellipsis className="size-4" /></button>}
            items={menu} />
        ) : null}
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
    <div>
      <div className="grid gap-6">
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
          <Change label="Left on account" before={cents(wb.available)} after={Math.max(0, left)} violet />
        </div>
        <div className="grid content-start gap-2.5 border-t border-border pt-4">
          <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Owed by age</p>
          {o.buckets.map((b, k) => (
            <div key={b.key} className="grid grid-cols-[96px_minmax(0,1fr)_112px] items-center gap-3 text-[12.5px]">
              <span className="text-muted">{b.label}</span>
              <div className="relative h-3 rounded-full bg-surface-2">
                <div className="absolute inset-y-0 left-0 rounded-full opacity-30" style={{ width: `${(b.before / max) * 100}%`, background: k === 0 ? "var(--accent)" : `var(--age-${k})` }} />
                <div className="absolute inset-y-0 left-0 rounded-full transition-[width] duration-500" style={{ width: `${(b.after / max) * 100}%`, background: k === 0 ? "var(--accent)" : `var(--age-${k})` }} />
              </div>
              <span className="text-right tabular text-fg">{b.before !== b.after ? <span className="mr-1.5 text-faint line-through decoration-faint/50">{compactMoney(b.before / 100)}</span> : null}{compactMoney(b.after / 100)}</span>
            </div>
          ))}
          {wb.heldOrders.length ? (
            <div className="mt-2 grid gap-1.5 border-t border-border pt-3">
              <p className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">Orders on hold</p>
              {wb.heldOrders.map((h) => {
                const freed = o.releases.some((r) => r.id === h.id);
                const inner = (
                  <>
                    <span className="whitespace-nowrap font-mono text-fg">{h.orderNo}</span>
                    <span className="ml-auto text-muted tabular">{money(h.total)}</span>
                    {freed ? <Badge tone="good">Released</Badge> : h.prepayment ? <Badge tone="violet" dot={false}>Waits for payment</Badge> : <Badge tone="neutral" dot={false}>Stays held</Badge>}
                  </>
                );
                const cls = "flex items-center gap-3 rounded-lg px-2 py-1.5 text-[12.5px]";
                return canAccessPage(me, `/sales/orders/${h.id}`)
                  ? <Link key={h.id} href={`/sales/orders/${h.id}`} className={cn(cls, "hover:bg-surface-2")}>{inner}</Link>
                  : <div key={h.id} className={cls}>{inner}</div>;
              })}
              {prepaid.length ? <p className="text-[11.5px] text-faint">A prepaid order is waiting on this credit.</p> : null}
            </div>
          ) : null}
        </div>
      </div>
    </div>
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
