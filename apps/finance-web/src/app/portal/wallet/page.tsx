"use client";

import NumberFlow from "@number-flow/react";
import { Button, cn, date, dateTime, EmptyState, money, PageHeader, relative, Skeleton, toNumber } from "@pms/ui";
import {
  ArrowDownLeft, ArrowRight, ArrowUpRight, CircleAlert, CircleDollarSign, Clock3, HandCoins, LockKeyhole, LockKeyholeOpen, PackagePlus, Plus, ShieldCheck, Undo2,
  Wallet as WalletIcon,
} from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { HistoryFold } from "@/components/history-fold";
import { SentFiles } from "@/components/sent-files";
import { PayFromWalletDialog, type WalletPayment } from "@/components/portal/wallet-pay";
import { TopUpDialog } from "@/components/portal/wallet-top-up";
import { OrderBadge } from "@/components/sales/bits";
import { url, useApi } from "@/lib/api";
import { useRetailer } from "@/lib/me";
import { type OrderStatus, PAYMENT_LABEL, type Wallet, type WalletHold, type WalletMove, type WalletTopUp, type WalletWaiting } from "@/lib/sales";

/**
 * The distributor's wallet: money they have paid Golden Cement that no invoice has used yet. It pays their next orders;
 * what an approved order is waiting to collect is held for it, and comes back here when the order is cancelled or its
 * collection time runs out. The same figure finance sees in Distributor wallets.
 */
export default function PortalWallet() {
  const router = useRouter();
  const retailer = useRetailer();
  React.useEffect(() => { if (retailer) router.replace("/portal/retailer"); }, [retailer, router]);
  const q = useApi<Wallet>(retailer ? null : "/api/v1/portal/wallet", undefined, { refetchInterval: 30_000 });
  const [pay, setPay] = React.useState<WalletPayment | null>(null);
  const [topUp, setTopUp] = React.useState(false);
  const d = q.data;

  return (
    <div className="portal-lounge">
      <PageHeader eyebrow="Account" title="Wallet"
        actions={<Button variant="primary" asChild><Link href="/portal/order"><PackagePlus />Place an order</Link></Button>} />

      {q.error ? (
        <EmptyState icon={<LockKeyhole />} title="The wallet is for the account's owner"
          description="Ask your account owner if you need to see or spend the account's money." />
      ) : !d ? (
        <div className="grid gap-5"><Skeleton className="h-[260px] rounded-[26px]" /><Skeleton className="h-40 rounded-[22px]" /></div>
      ) : (
        <>
          <WalletHero d={d} onTopUp={() => setTopUp(true)} />
          {d.waiting.length ? <WaitingPanel rows={d.waiting} available={toNumber(d.available)} onPay={setPay} /> : null}
          <HeldPanel holds={d.holds} />
          {d.topUps?.length ? <TopUps rows={d.topUps} /> : null}
          <HowItWorks />
          <WalletHistory moves={d.history} />
        </>
      )}

      <PayFromWalletDialog payment={pay} onClose={() => setPay(null)} />
      <TopUpDialog open={topUp} onClose={() => setTopUp(false)} payTo={d?.payTo} />
    </div>
  );
}

/* ------------------------------------------------------------------ the money */

function WalletHero({ d, onTopUp }: { d: Wallet; onTopUp: () => void }) {
  const balance = Math.max(0, toNumber(d.balance));
  const setAside = Math.min(balance, toNumber(d.held));
  const ready = Math.max(0, toNumber(d.available));
  const checking = toNumber(d.checking);
  const orders = d.holds.length;
  const forOrders = orders === 1 ? "1 order" : `${orders} orders`;
  const readyPct = balance > 0 ? (ready / balance) * 100 : 0;
  return (
    <section className="wallet-hero" aria-label="Your wallet">
      <div className="wallet-hero-grid">
        <div className="wallet-hero-main">
          <p className="wallet-eyebrow"><WalletIcon aria-hidden />Money in your wallet</p>
          <p className="wallet-amount" aria-live="polite">
            <span className="wallet-currency">GH₵</span>
            <NumberFlow value={balance} format={{ minimumFractionDigits: 2, maximumFractionDigits: 2 }} locales="en-GH" className="tabular" />
          </p>
          {balance > 0 ? (
            <div className="wallet-bar" role="img" aria-label={`${money(setAside)} set aside for your orders and ${money(ready)} ready for a new order`}>
              {setAside > 0 ? <span className="is-held" style={{ width: `${100 - readyPct}%` }} /> : null}
              {ready > 0 ? <span className="is-free" style={{ width: `${readyPct}%` }} /> : null}
            </div>
          ) : null}
          {checking > 0 ? (
            <p className="wallet-checking"><Clock3 aria-hidden />{money(checking)} you told us you paid is being checked by the cashier. It's added here once they confirm it.</p>
          ) : null}
          <div className="wallet-hero-actions">
            <Button variant="primary" onClick={onTopUp}><Plus />Top up wallet</Button>
            <span>By bank or mobile money</span>
          </div>
        </div>
        <div className="wallet-parts">
          <div className="wallet-part is-held">
            <span className="wallet-part-icon" aria-hidden><LockKeyhole /></span>
            <div className="min-w-0">
              <p className="wallet-part-label">Set aside for your orders</p>
              <p className="wallet-part-amount tabular">{money(setAside)}</p>
              <p className="wallet-part-note">{orders ? `Kept for ${forOrders} you haven't collected yet. It pays for the cement when it's loaded.` : "Nothing is set aside: no order is waiting to be collected."}</p>
            </div>
          </div>
          <div className="wallet-part is-free">
            <span className="wallet-part-icon" aria-hidden><CircleDollarSign /></span>
            <div className="min-w-0">
              <p className="wallet-part-label">Ready for a new order</p>
              <p className="wallet-part-amount tabular">{money(ready)}</p>
              <p className="wallet-part-note">{ready > 0 ? "Place an order and this pays for it as soon as Golden Cement approves it." : "Top up your wallet, or pay for your next order as usual by bank or mobile money."}</p>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
}

/* ------------------------------------------------------------------ orders it can pay */

function WaitingPanel({ rows, available, onPay }: { rows: WalletWaiting[]; available: number; onPay: (p: WalletPayment) => void }) {
  return (
    <section className="portal-panel wallet-section" aria-labelledby="wallet-waiting">
      <header className="wallet-section-head">
        <span className="wallet-section-icon is-warn" aria-hidden><HandCoins /></span>
        <div><h2 id="wallet-waiting">Waiting for payment</h2><p>Approved orders that load as soon as they're paid.</p></div>
      </header>
      <ul className="wallet-rows">
        {rows.map((w) => {
          const due = toNumber(w.due);
          const pays = toNumber(w.walletPays);
          return (
            <li key={w.id} className="wallet-row">
              <div className="min-w-0 flex-1">
                <p className="wallet-row-title"><Link href={`/portal/orders/${w.id}`}>{w.orderNo}</Link><span>{money(w.total)}{w.createdName ? ` · ${w.createdName}` : ""}</span></p>
                <p className="wallet-row-note">
                  {w.onCredit
                    ? pays > 0 ? "On credit but over your limit: your wallet can pay all of it now." : "On credit but over your limit. Your wallet doesn't hold enough to pay all of it."
                    : w.walletCovers ? `Your wallet pays the ${money(due)} still due.`
                      : pays > 0 ? `Your wallet pays ${money(pays)}; ${money(due - pays)} left to pay by bank or mobile money.`
                        : `${money(due)} still to pay.${available <= 0 ? " Nothing in your wallet is ready to use right now." : ""}`}
                </p>
              </div>
              <div className="wallet-row-end">
                {pays > 0 ? (
                  <Button variant="primary" size="sm" onClick={() => onPay({ id: w.id, orderNo: w.orderNo, total: w.total, due: w.onCredit ? w.total : w.due, walletPays: pays, onCredit: w.onCredit })}>
                    <WalletIcon />Pay {money(pays)}
                  </Button>
                ) : (
                  <Button size="sm" asChild><Link href={`/portal/orders/${w.id}`}>Open order<ArrowRight /></Link></Button>
                )}
              </div>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

/* ------------------------------------------------------------------ what is held */

function HeldPanel({ holds }: { holds: WalletHold[] }) {
  return (
    <section className="portal-panel wallet-section" aria-labelledby="wallet-held">
      <header className="wallet-section-head">
        <span className="wallet-section-icon is-violet" aria-hidden><LockKeyhole /></span>
        <div><h2 id="wallet-held">Set aside for your orders</h2><p>Kept for these orders until the cement is loaded. If you don't collect it in time, the money is ready to use again.</p></div>
      </header>
      {holds.length ? (
        <ul className="wallet-rows">
          {holds.map((h) => {
            const left = h.pickupDeadline ? (new Date(h.pickupDeadline).getTime() - Date.now()) / 3_600_000 : null;
            return (
              <li key={h.id} className="wallet-row">
                <div className="min-w-0 flex-1">
                  <p className="wallet-row-title">
                    {h.orderId ? <Link href={`/portal/orders/${h.orderId}`}>{h.orderNo}</Link> : <span className="font-semibold text-ink">{h.orderNo ?? "An order"}</span>}
                    {h.status ? <OrderBadge status={h.status as OrderStatus} portal /> : null}
                  </p>
                  <p className={cn("wallet-row-note", left !== null && left < 12 && "text-warn")}>
                    {h.pickupDeadline
                      ? <><Clock3 className="wallet-inline-icon" aria-hidden />Collect by {dateTime(h.pickupDeadline)}{left !== null ? ` · ${hoursLeft(left)}` : ""}</>
                      : `Held since ${relative(h.createdAt)}`}
                  </p>
                </div>
                <div className="wallet-row-end"><span className="wallet-row-amount tabular">{money(h.remaining)}</span></div>
              </li>
            );
          })}
        </ul>
      ) : (
        <p className="wallet-empty">Nothing is set aside: no order is waiting to be collected.</p>
      )}
    </section>
  );
}

const hoursLeft = (h: number) => h <= 0 ? "time's up" : h < 1 ? `${Math.max(1, Math.round(h * 60))} min left` : h < 48 ? `${Math.round(h)} h left` : `${Math.round(h / 24)} days left`;

/* ------------------------------------------------------------------ top-ups */

const TOP_UP_STATE: Record<WalletTopUp["status"], { label: string; tone: string; icon: React.ReactNode }> = {
  NEW: { label: "Being checked", tone: "is-wait", icon: <Clock3 /> },
  CONFIRMED: { label: "In your wallet", tone: "is-in", icon: <ArrowDownLeft /> },
  NOT_FOUND: { label: "Not found", tone: "is-bad", icon: <CircleAlert /> },
  REVERSED: { label: "Reversed", tone: "is-bad", icon: <Undo2 /> },
};

/** Top-ups the distributor reported, newest first: what the cashier made of each. */
function TopUps({ rows }: { rows: WalletTopUp[] }) {
  const first = rows[0];
  const waiting = rows.filter((t) => t.status === "NEW").length;
  return (
    <HistoryFold title="Your top-ups" noun="top-up" count={rows.length} icon={<Plus />}
      latest={first ? { text: `${money(first.amount)} ${TOP_UP_STATE[first.status].label.toLowerCase()}${waiting > 1 ? ` · ${waiting} being checked` : ""}`, at: first.createdAt } : null}>
      <ul className="wallet-moves">
        {rows.map((t) => {
          const state = TOP_UP_STATE[t.status];
          const found = t.status === "CONFIRMED" || t.status === "REVERSED";
          const amount = found && t.verifiedAmount != null ? t.verifiedAmount : t.amount;
          return (
            <li key={t.id} className={cn("wallet-move topup-row", state.tone)}>
              <span className="wallet-move-icon" aria-hidden>{state.icon}</span>
              <div className="min-w-0 flex-1">
                <p className="wallet-move-title">{PAYMENT_LABEL[t.method] ?? t.method}<span className={cn("topup-state", state.tone)}>{state.label}</span></p>
                <p className="wallet-move-detail">
                  Ref {t.reference}{t.paidOn ? ` · paid ${date(t.paidOn)}` : ""}{t.receiptNo ? ` · receipt ${t.receiptNo}` : ""}
                </p>
                {t.files?.length ? (
                  <div className="mt-2"><SentFiles files={t.files} size="sm" label={`Proof for ${t.reference}`} href={(id) => url(`/api/v1/portal/payment-notices/${t.id}/files/${id}`)} /></div>
                ) : null}
                {t.status === "NOT_FOUND" ? <p className="topup-why">{t.checkNote ? `The cashier: “${t.checkNote}”` : "The cashier couldn't find this payment."} Check the reference and send it again.</p> : null}
                {t.status === "REVERSED" ? <p className="topup-why">Finance reversed this payment, so it was taken back out of your wallet.</p> : null}
                <p className="wallet-move-when">Sent {dateTime(t.createdAt)}{t.raisedName ? ` by ${t.raisedName}` : ""}</p>
              </div>
              <div className="wallet-move-end">
                <p className="wallet-move-amount tabular">{t.status === "CONFIRMED" ? "+" : ""}{money(amount)}</p>
                {t.status === "CONFIRMED" && t.verifiedAmount != null && toNumber(t.verifiedAmount) !== toNumber(t.amount)
                  ? <p className="wallet-move-balance tabular">You reported {money(t.amount)}</p> : null}
              </div>
            </li>
          );
        })}
      </ul>
    </HistoryFold>
  );
}

/* ------------------------------------------------------------------ how it works */

function HowItWorks() {
  const steps = [
    { icon: <ArrowDownLeft />, title: "Money comes in", body: "Top up by bank or mobile money, or pay more than an order needs. Once the cashier finds the payment, it lands here." },
    { icon: <LockKeyhole />, title: "Set aside when approved", body: "When Golden Cement approves an order, its money is set aside for it. Collect the cement within 48 hours." },
    { icon: <LockKeyholeOpen />, title: "Ready again", body: "If you don't collect in time or the order is cancelled, the money for what you didn't collect is ready for another order." },
  ];
  return (
    <section className="wallet-how" aria-label="How your wallet works">
      {steps.map((s, i) => (
        <div key={s.title} className="wallet-how-step">
          <span className="wallet-how-icon" aria-hidden>{s.icon}</span>
          <p className="wallet-how-n">{i + 1}</p>
          <h3>{s.title}</h3>
          <p>{s.body}</p>
        </div>
      ))}
      <p className="wallet-how-foot"><ShieldCheck aria-hidden />Golden Cement finance sees the same figures. Questions about your wallet? Ask your sales officer.</p>
    </section>
  );
}

/* ------------------------------------------------------------------ history */

const MOVE_ICON: Record<WalletMove["kind"], React.ReactNode> = {
  PAID_IN: <ArrowDownLeft />, SPENT: <ArrowUpRight />, REVERSED: <Undo2 />, FREED: <LockKeyholeOpen />, IN: <CircleDollarSign />, OUT: <ArrowUpRight />,
};

function WalletHistory({ moves }: { moves: WalletMove[] }) {
  const first = moves[0];
  return (
    <HistoryFold title="Wallet history" noun="movement" count={moves.length} icon={<WalletIcon />}
      latest={first ? { text: `${first.title.toLowerCase()} ${first.kind === "FREED" ? "" : toNumber(first.amount) < 0 ? "−" : "+"}${money(Math.abs(toNumber(first.amount)))}`.replace("  ", " "), at: first.at } : null}
      empty="No money has come in yet">
      <ul className="wallet-moves">
        {moves.map((m) => {
          const amount = toNumber(m.amount);
          const tone = m.kind === "FREED" ? "is-freed" : amount < 0 ? "is-out" : "is-in";
          return (
            <li key={`${m.kind}:${m.id}`} className={cn("wallet-move", tone)}>
              <span className="wallet-move-icon" aria-hidden>{MOVE_ICON[m.kind]}</span>
              <div className="min-w-0 flex-1">
                <p className="wallet-move-title">{m.title}</p>
                <p className="wallet-move-detail">{moveDetail(m).map((part, i) => <React.Fragment key={i}>{i ? " · " : ""}{part}</React.Fragment>)}</p>
                <p className="wallet-move-when">{dateTime(m.at)}</p>
              </div>
              <div className="wallet-move-end">
                <p className="wallet-move-amount tabular">{m.kind === "FREED" ? "" : amount < 0 ? "−" : "+"}{money(Math.abs(amount))}</p>
                <p className="wallet-move-balance tabular">{m.balance != null ? `In wallet after: ${money(m.balance)}` : "Ready to use again"}</p>
              </div>
            </li>
          );
        })}
      </ul>
    </HistoryFold>
  );
}

/** What a movement was: how it was paid and its reference, why money came back, and the order it was for. */
function moveDetail(m: WalletMove): React.ReactNode[] {
  const parts: React.ReactNode[] = [];
  if (m.kind === "PAID_IN") {
    if (m.method) parts.push(PAYMENT_LABEL[m.method] ?? m.method.replace(/_/g, " ").toLowerCase());
    if (m.reference) parts.push(m.reference);
  }
  if (m.detail) parts.push(m.detail);
  if (m.orderNo) parts.push(m.orderId ? <Link href={`/portal/orders/${m.orderId}`}>{m.kind === "SPENT" ? `Order ${m.orderNo}` : m.orderNo}</Link> : `for ${m.orderNo}`);
  return parts;
}
