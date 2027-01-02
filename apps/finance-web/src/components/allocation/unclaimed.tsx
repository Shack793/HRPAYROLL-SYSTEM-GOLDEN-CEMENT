"use client";

import { Badge, Button, Card, cn, compactMoney, date, Dialog, EmptyState, money, relative, Skeleton, toast } from "@pms/ui";
import { ArrowRight, BadgeCheck, CircleHelp, Landmark, Smartphone, UserRoundSearch } from "lucide-react";
import * as React from "react";
import { AccessLink as Link } from "@/components/access-link";
import { CustomerPicker, type PickedCustomer } from "@/components/customer-picker";
import { api, useAction, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";

type BankLine = {
  id: string; line_date: string; description: string | null; reference: string | null; amount: string; status: string; confidence: number | null;
  match_reason: string | null; suggested_customer_id: string | null; suggested_customer_name: string | null; suggested_customer_code: string | null;
};
type Notice = {
  id: string; amount: string; method: string | null; reference: string | null; paid_on: string | null; created_at: string; raised_name: string | null;
  order_no: string | null; customer_id: string | null; customer_name: string | null; customer_code: string | null;
};
export type Unclaimed = {
  bankLines: number; bankAmount: string; bankOldest: string | null; notices: number; noticesAmount: string; noticesOldest: string | null;
  lines: BankLine[]; noticeRows?: Notice[];
};

const METHOD: Record<string, string> = {
  BANK_TRANSFER: "Bank transfer", BANK: "Bank transfer", MTN_MOMO: "MTN MoMo", MOMO: "Mobile money", MOBILE_MONEY: "Mobile money", TELECEL_CASH: "Telecel Cash",
  AT_MONEY: "AT Money", CHEQUE: "Cheque", CASH: "Cash", WALLET: "Wallet",
};
const method = (m: string | null) => {
  if (!m) return "Payment";
  const k = m.toUpperCase();
  return METHOD[k] ?? k.charAt(0) + k.slice(1).replace(/_/g, " ").toLowerCase();
};

/**
 * Money with no known owner yet: bank credits not matched to a distributor, and payment notices distributors sent
 * that nobody has checked. Confirming a bank line makes the receipt; its money then shows on the To apply tab.
 */
export function UnmatchedMoney({ onOpenCustomer }: { onOpenCustomer: (id: string) => void }) {
  const { data, isLoading } = useApi<Unclaimed>("/api/v1/allocation/unclaimed", undefined, { refetchInterval: 60_000 });
  const can = useCan();
  const reconcile = can("BANK_RECONCILE");
  const [choosing, setChoosing] = React.useState<BankLine | null>(null);

  const confirm = useAction((v: { line: BankLine; customerId: string; name: string }) => api(`/api/v1/banking/lines/${v.line.id}/confirm`, { body: { customerId: v.customerId } }), {
    invalidate: ["/api/v1/allocation", "/api/v1/banking", "/api/v1/receivables"],
    onSuccess: (_, v) => {
      setChoosing(null);
      toast.success(`Receipted ${money(v.line.amount)} to ${v.name}`, { description: "It's now money to apply.", action: { label: "Apply it", onClick: () => onOpenCustomer(v.customerId) } });
    },
  });

  if (isLoading || !data) return <div className="grid gap-3">{[0, 1, 2].map((i) => <Skeleton key={i} className="h-28" />)}</div>;
  const suggested = data.lines.filter((l) => l.suggested_customer_id);
  const orphan = data.lines.filter((l) => !l.suggested_customer_id);
  const notices = data.noticeRows ?? [];
  if (!data.bankLines && !data.notices) {
    return <Card><EmptyState icon={<BadgeCheck />} title="Every payment has an owner" description="Bank credits and payment notices all have a distributor." /></Card>;
  }

  return (
    <div className="alloc-pane grid gap-5">
      <div className="grid gap-3 sm:grid-cols-2">
        <Summary icon={<Landmark />} tone="warn" amount={data.bankAmount} text={`${data.bankLines} bank credit${data.bankLines === 1 ? "" : "s"} with no distributor`}
          sub={data.bankOldest ? `Oldest ${date(data.bankOldest)}` : undefined} href="/finance/banking" link="Banking" />
        <Summary icon={<Smartphone />} tone="accent" amount={data.noticesAmount} text={`${data.notices} payment notice${data.notices === 1 ? "" : "s"} to check`}
          sub={data.noticesOldest ? `Oldest ${relative(data.noticesOldest)}` : undefined} href="/finance/receivables/notices" link="Payment notices" />
      </div>

      {suggested.length ? (
        <section>
          <Heading title="Looks like" count={suggested.length} />
          <div className="grid gap-3 md:grid-cols-2">
            {suggested.map((l) => (
              <Card key={l.id} className="grid gap-3 p-4 transition-shadow hover:shadow-pop">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <p className="text-[11.5px] text-faint">{date(l.line_date)}{l.reference ? <> · <span className="font-mono">{l.reference}</span></> : null}</p>
                    <p className="mt-0.5 line-clamp-2 text-[13px] text-fg">{l.description ?? "Bank credit"}</p>
                  </div>
                  <p className="shrink-0 text-[17px] font-semibold tabular text-ink">{money(l.amount)}</p>
                </div>
                <div className="flex items-center gap-3 rounded-xl bg-surface-2/80 px-3 py-2.5">
                  <span className="grid size-9 shrink-0 place-items-center rounded-full bg-accent-soft text-[12px] font-semibold text-accent-ink">{initials(l.suggested_customer_name)}</span>
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-[13px] font-semibold text-fg">{l.suggested_customer_name} <span className="font-mono text-[11px] font-normal text-faint">{l.suggested_customer_code}</span></p>
                    <p className="truncate text-[11.5px] text-muted">{l.match_reason ?? "Suggested match"}</p>
                  </div>
                  {l.confidence ? <Sure value={l.confidence} /> : null}
                </div>
                <div className="flex flex-wrap gap-2">
                  {reconcile ? (
                    <>
                      <Button size="sm" variant="primary" loading={confirm.isPending && confirm.variables?.line.id === l.id}
                        onClick={() => confirm.mutate({ line: l, customerId: l.suggested_customer_id!, name: l.suggested_customer_name ?? "the distributor" })}>
                        <BadgeCheck />Yes, {l.suggested_customer_code}
                      </Button>
                      <Button size="sm" variant="ghost" onClick={() => setChoosing(l)}>Someone else</Button>
                    </>
                  ) : <Link href="/finance/banking" className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border px-3 text-[12.5px] font-medium hover:border-border-strong">Match in Banking<ArrowRight className="size-3.5" /></Link>}
                </div>
              </Card>
            ))}
          </div>
        </section>
      ) : null}

      {orphan.length ? (
        <section>
          <Heading title="No owner found" count={orphan.length} />
          <Card className="divide-y divide-border overflow-hidden">
            {orphan.map((l) => (
              <div key={l.id} className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-2 px-4 py-3 sm:grid-cols-[92px_minmax(0,1fr)_130px_auto]">
                <span className="hidden text-[12.5px] text-muted sm:block">{date(l.line_date)}</span>
                <span className="min-w-0">
                  <span className="block truncate text-[13px] text-fg">{l.description ?? "Bank credit"}</span>
                  <span className="block truncate text-[11.5px] text-faint">{l.reference ?? <span className="sm:hidden">{date(l.line_date)}</span>}</span>
                </span>
                <span className="text-right text-[13.5px] font-semibold tabular text-ink">{money(l.amount)}</span>
                <span className="col-span-2 flex justify-end sm:col-span-1">
                  {reconcile
                    ? <Button size="sm" variant="secondary" onClick={() => setChoosing(l)}><UserRoundSearch />Whose is it?</Button>
                    : <Link href="/finance/banking" className="inline-flex h-8 items-center rounded-lg border border-border px-3 text-[12.5px] font-medium hover:border-border-strong">Match in Banking</Link>}
                </span>
              </div>
            ))}
          </Card>
        </section>
      ) : null}

      {notices.length ? (
        <section>
          <Heading title="Payment notices to check" count={notices.length} />
          <Card className="divide-y divide-border overflow-hidden">
            {notices.map((n) => (
              <div key={n.id} className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-2 px-4 py-3 sm:grid-cols-[minmax(0,1fr)_150px_130px_auto]">
                <span className="min-w-0">
                  <span className="block truncate text-[13px] font-medium text-fg">{n.customer_name ?? "Distributor"} <span className="font-mono text-[11px] font-normal text-faint">{n.customer_code}</span></span>
                  <span className="block truncate text-[11.5px] text-faint">{n.order_no ? `${n.order_no} · ` : ""}{n.raised_name ? `sent by ${n.raised_name} · ` : ""}{relative(n.created_at)}</span>
                </span>
                <span className="hidden min-w-0 text-[12px] text-muted sm:block">
                  <span className="block">{method(n.method)}</span>
                  {n.reference ? <span className="block truncate font-mono text-[11px] text-faint">{n.reference}</span> : null}
                </span>
                <span className="text-right text-[13.5px] font-semibold tabular text-ink">{money(n.amount)}</span>
                <span className="col-span-2 flex justify-end sm:col-span-1">
                  <Link href="/finance/receivables/notices" className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-border px-3 text-[12.5px] font-medium hover:border-border-strong">Check it<ArrowRight className="size-3.5" /></Link>
                </span>
              </div>
            ))}
          </Card>
        </section>
      ) : null}

      {choosing ? (
        <ChooseOwner line={choosing} busy={confirm.isPending} onClose={() => setChoosing(null)}
          onPick={(c) => confirm.mutate({ line: choosing, customerId: c.id, name: c.name })} />
      ) : null}
    </div>
  );
}

function ChooseOwner({ line, busy, onClose, onPick }: { line: BankLine; busy: boolean; onClose: () => void; onPick: (c: PickedCustomer) => void }) {
  const [picked, setPicked] = React.useState<PickedCustomer | null>(null);
  return (
    <Dialog open onOpenChange={(v) => { if (!v) onClose(); }} title="Whose money is this?"
      description={`${money(line.amount)} · ${date(line.line_date)}${line.description ? ` · ${line.description}` : ""}`}
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button variant="primary" loading={busy} disabled={!picked} onClick={() => picked && onPick(picked)}>Receipt to {picked?.name ?? "…"}</Button></>}>
      <CustomerPicker value={picked} onChange={setPicked} autoFocus />
      <p className="mt-2 flex items-center gap-1.5 text-[12px] text-muted"><CircleHelp className="size-3.5" />The receipt goes on their account as money to apply.</p>
    </Dialog>
  );
}

function Summary({ icon, tone, amount, text, sub, href, link }: { icon: React.ReactNode; tone: "warn" | "accent"; amount: string; text: string; sub?: string; href: string; link: string }) {
  return (
    <Card className="flex items-center gap-4 p-4">
      <span className={cn("grid size-11 shrink-0 place-items-center rounded-xl [&_svg]:size-5", tone === "warn" ? "bg-warn-soft text-warn" : "bg-accent-soft text-accent-ink")}>{icon}</span>
      <div className="min-w-0 flex-1">
        <p className="text-[20px] font-semibold leading-tight tracking-[-0.02em] tabular text-ink">{compactMoney(amount)}</p>
        <p className="truncate text-[12.5px] text-muted">{text}{sub ? <span className="text-faint"> · {sub}</span> : null}</p>
      </div>
      <Link href={href} className="hidden shrink-0 text-[12.5px] font-semibold text-accent hover:underline sm:inline">{link} →</Link>
    </Card>
  );
}

function Heading({ title, count }: { title: string; count: number }) {
  return (
    <div className="mb-2.5 flex items-center gap-2">
      <h3 className="text-[12px] font-semibold uppercase tracking-[0.08em] text-faint">{title}</h3>
      <Badge tone="neutral" dot={false}>{count}</Badge>
    </div>
  );
}

function Sure({ value }: { value: number }) {
  const tone = value >= 80 ? "text-good" : value >= 50 ? "text-accent-ink" : "text-warn";
  return (
    <span className={cn("shrink-0 text-right text-[11px] font-semibold tabular", tone)} title="How sure the match is">
      {value}%<span className="block text-[10px] font-normal text-faint">sure</span>
    </span>
  );
}

const initials = (name: string | null) => (name ?? "?").split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]?.toUpperCase()).join("");
