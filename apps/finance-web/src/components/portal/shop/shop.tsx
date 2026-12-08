"use client";

import { Button, cn, EmptyState, Input, Meter, money, PageHeader, Skeleton, Textarea, toNumber } from "@pms/ui";
import { ArrowRight, CalendarDays, Check, Clock3, MapPin, Minus, PackageOpen, Phone, Plus, RotateCcw, ShoppingCart, Store, Truck, Wallet } from "lucide-react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { useGroupedField } from "@/components/grouped-field";
import { TERMS } from "@/lib/retailer-billing";
import { api, useAction, useApi } from "@/lib/api";
import { accraToday, dayWords, initials, perUnit, qty, type RetailerOrderDetail, type RetailerOrderList, type Shop, type ShopProduct, unitWord } from "@/lib/stock";

const PICKS = [10, 50, 100, 200];
const NOTES = {
  COLLECT: ["Call me when it's ready", "My driver will collect", "I'll come in the morning"],
  DELIVER: ["Call me before you come", "Please deliver before noon", "Offload at the back of the shop"],
} as const;

/** "Tema Depot Distributors'" / "Kofi Mensah's". */
const owns = (name: string) => (/s$/i.test(name) ? `${name}'` : `${name}'s`);
const tonnesWords = (t: number) => `${t.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t`;

/** "Today, Mon 7 Dec" / "Wed 9 Dec". */
function fullDay(iso: string) {
  const label = new Date(`${iso}T12:00:00Z`).toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" });
  const w = dayWords(iso);
  return w === "Today" || w === "Tomorrow" ? `${w}, ${label}` : label;
}

/** "today" / "tomorrow" / "on Wed 9 Dec". */
function onDay(iso: string) {
  const w = dayWords(iso);
  return w === "Today" || w === "Tomorrow" ? w.toLowerCase() : `on ${w}`;
}

/** A number that glides to its new value (and jumps straight there for people who prefer less motion). */
function useGlide(target: number, ms = 450) {
  const [shown, setShown] = React.useState(target);
  const from = React.useRef(target);
  React.useEffect(() => {
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) { from.current = target; setShown(target); return; }
    const a = from.current;
    const start = performance.now();
    let frame = 0;
    const step = (now: number) => {
      const k = Math.min(1, (now - start) / ms);
      const v = a + (target - a) * (1 - Math.pow(1 - k, 3));
      from.current = v;
      setShown(v);
      if (k < 1) frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [target, ms]);
  return shown;
}

/**
 * The retailer's shop: what their distributor has free right now, at the distributor's price. The order goes to the
 * distributor only, and its bags are set aside for the retailer once they have paid (or on approval, on credit terms).
 */
export function RetailerShop() {
  const router = useRouter();
  const params = useSearchParams();
  const shop = useApi<Shop>("/api/v1/portal/shop", undefined, { refetchInterval: 20_000 });
  const open = useApi<RetailerOrderList>("/api/v1/portal/retailer-orders", { view: "OPEN" }, { refetchInterval: 30_000 });
  const [picked, setPicked] = React.useState<Record<string, string>>({});
  const [handover, setHandover] = React.useState<"COLLECT" | "DELIVER">("COLLECT");
  const [deliverTo, setDeliverTo] = React.useState("");
  const [wanted, setWanted] = React.useState(accraToday());
  const [note, setNote] = React.useState("");
  const [done, setDone] = React.useState<RetailerOrderDetail | null>(null);
  const cart = React.useRef<HTMLElement>(null);
  const days = React.useMemo(() => Array.from({ length: 7 }, (_, i) => accraToday(i)), []);
  // On a phone the summary sits below the steps; the floating bar points to it until it is on screen.
  const [cartSeen, setCartSeen] = React.useState(false);
  const hasProducts = !!shop.data?.products.length;
  React.useEffect(() => {
    const el = cart.current;
    if (!el || typeof IntersectionObserver === "undefined") return;
    const watch = new IntersectionObserver(([e]) => setCartSeen(!!e?.isIntersecting), { threshold: 0.12 });
    watch.observe(el);
    return () => watch.disconnect();
  }, [hasProducts, done]);

  // Order again (?again=<order id>, or the last order): its products and how it was handed over, as far as the stock allows.
  const againId = params.get("again");
  const earlier = useApi<RetailerOrderDetail>(againId && againId !== "1" ? `/api/v1/portal/retailer-orders/${againId}` : null);
  const seeded = React.useRef(false);
  const fill = React.useCallback((s: Shop, from: { lines: { sku: string; quantity: string | number }[]; handover: string; deliver_to: string | null } | null) => {
    if (!from) return;
    const next: Record<string, string> = {};
    for (const l of from.lines) {
      const p = s.products.find((x) => x.sku === l.sku);
      const n = Math.min(toNumber(l.quantity), toNumber(p?.available ?? 0));
      if (p && n > 0) next[l.sku] = String(n);
    }
    setPicked(next);
    if (from.handover === "DELIVER") { setHandover("DELIVER"); setDeliverTo(from.deliver_to ?? s.lastDeliverTo ?? ""); } else setHandover("COLLECT");
  }, []);
  const again = (s: Shop) => fill(s, s.lastOrder);
  React.useEffect(() => {
    const s = shop.data;
    if (!s || seeded.current || (againId && againId !== "1" && !earlier.data && !earlier.error)) return;
    seeded.current = true;
    if (s.lastDeliverTo) setDeliverTo(s.lastDeliverTo);
    if (earlier.data) fill(s, earlier.data.order);
    else if (againId) fill(s, s.lastOrder);
  }, [shop.data, earlier.data, earlier.error, againId, fill]);

  const products = shop.data?.products ?? [];
  const lines = products.filter((p) => toNumber(picked[p.sku] ?? 0) > 0).map((p) => {
    const n = toNumber(picked[p.sku]);
    const price = p.price != null ? toNumber(p.price) : null;
    const tonnes = p.uom === "TONNE" ? n : (n * toNumber(p.kgPerUnit ?? 50)) / 1000;
    return { p, n, price, amount: price != null ? price * n : null, tonnes, over: n > toNumber(p.available) };
  });
  const tonnes = lines.reduce((s, l) => s + l.tonnes, 0);
  const priced = lines.length > 0 && lines.every((l) => l.amount != null);
  const total = priced ? lines.reduce((s, l) => s + (l.amount ?? 0), 0) : null;
  const shownTotal = useGlide(total ?? 0);
  const over = lines.filter((l) => l.over);
  const st = shop.data?.standing;
  const limit = st?.monthlyLimit != null ? toNumber(st.monthlyLimit) : null;
  const usedBefore = st ? (st.limitUnit === "GHS" ? toNumber(st.value ?? 0) : toNumber(st.tonnes)) : 0;
  const usedAfter = usedBefore + (st?.limitUnit === "GHS" ? (total ?? 0) : tonnes);
  const overLimit = limit != null && limit > 0 && usedAfter > limit;
  const addressed = deliverTo.trim().length >= 3;
  const problem = !lines.length ? "Choose how much you want." : over.length ? `${over[0]!.p.name}: only ${qty(over[0]!.p.available, over[0]!.p.uom)} free now.`
    : limit != null && st?.limitUnit === "GHS" && total == null ? "Ask your distributor to set prices before ordering against your money limit."
    : handover === "DELIVER" && !addressed ? "Say where to deliver it." : overLimit ? "This order is over your monthly limit." : null;

  const place = useAction(() => api<RetailerOrderDetail>("/api/v1/portal/shop/orders", { body: {
    lines: lines.map((l) => ({ sku: l.p.sku, quantity: String(l.n) })), handover, deliverTo: handover === "DELIVER" ? deliverTo.trim() : null, wantedOn: wanted, note: note.trim() || null,
  } }), {
    invalidate: ["/api/v1/portal"],
    onSuccess: (d) => { setDone(d); setPicked({}); setNote(""); window.scrollTo({ top: 0, behavior: "smooth" }); },
  });

  const set = (sku: string, v: number | string, p: ShopProduct) => {
    if (typeof v === "string") {
      // Typed: keep what they type (whole bags; tonnes to two places) so "12." can become "12.5".
      let typed = v.replace(/[^\d.]/g, "");
      if (p.uom === "BAG") typed = typed.replace(/\..*$/, "");
      else { const [a, b] = typed.split("."); typed = b === undefined ? a! : `${a}.${b.slice(0, 2)}`; }
      setPicked((c) => ({ ...c, [sku]: typed.replace(/^0+(?=\d)/, "") }));
      return;
    }
    const clean = p.uom === "BAG" ? Math.max(0, Math.floor(v)) : Math.max(0, Math.round(v * 100) / 100);
    setPicked((c) => ({ ...c, [sku]: clean ? String(clean) : "" }));
  };

  if (shop.error) return <EmptyState title="Your distributor's stock couldn't be loaded" description={shop.error.message} action={<Button onClick={() => void shop.refetch()}>Try again</Button>} />;
  const s = shop.data;
  const distributor = s?.distributor.name ?? "your distributor";

  if (done) return <Placed d={done} credit={s?.paymentTerms?.terms === "CREDIT"} onMore={() => { setDone(null); router.replace("/portal/order"); }} />;

  const waiting = open.data?.counts.waiting ?? 0;
  const terms = s?.paymentTerms ? TERMS[s.paymentTerms.terms] : null;
  const termsMore = termsExtra(s?.paymentTerms);
  const last = s?.lastOrder ? s.lastOrder.lines.map((l) => qty(l.quantity, s.products.find((p) => p.sku === l.sku)?.uom ?? "BAG")).join(" + ") : null;
  const notes = NOTES[handover];
  // Payment comes first; only approved credit lets the bags go before it.
  const handoverDone = handover === "DELIVER" ? `deliver it ${onDay(wanted)}.` : `collect it ${onDay(wanted)}.`;
  const handoverStep = s?.paymentTerms?.terms === "CREDIT" ? `${handover === "DELIVER" ? "They" : "You"} ${handoverDone}`
    : `Once they have your payment, ${handover === "DELIVER" ? "they" : "you"} ${handoverDone}`;

  return (
    <>
      <PageHeader eyebrow="New order" title="Order cement" />
      {!s ? (
        <div className="shop-layout">
          <div className="shop-main"><Skeleton className="h-[88px] rounded-[22px]" /><Skeleton className="h-[260px] rounded-[22px]" /><Skeleton className="h-[220px] rounded-[22px]" /></div>
          <Skeleton className="h-[520px] rounded-[24px]" />
        </div>
      ) : !products.length ? (
        <EmptyState icon={<PackageOpen />} title={`${distributor} has no cement in stock yet`}
          description={<>Check back soon{s.distributor.phone ? <>, or call them on <a className="text-accent-ink" href={`tel:${s.distributor.phone}`}>{s.distributor.phone}</a></> : null}.</>} />
      ) : (
        <div className="shop-layout">
          <div className="shop-main">
            <SupplierStrip distributor={s.distributor} terms={s.paymentTerms}>
              {waiting ? <Link className="shop-chip is-warn" href="/portal/retailer-orders?view=OPEN"><Clock3 />{waiting} order{waiting === 1 ? "" : "s"} waiting for them</Link> : null}
            </SupplierStrip>

            <section className="shop-step" style={{ "--i": 1 } as React.CSSProperties} aria-labelledby="shop-what">
              <StepHead id="shop-what" n={1} done={lines.length > 0 && !over.length} title="What do you need?"
                hint={`${products.length} product${products.length === 1 ? "" : "s"} in ${owns(distributor)} store`}
                action={s.lastOrder && last ? (
                  <button type="button" className="shop-again" onClick={() => again(s)}>
                    <RotateCcw aria-hidden /><span><b>Same as last time</b><small>{s.lastOrder.order_no} · {last}</small></span>
                  </button>
                ) : null} />
              <div className="shop-list">
                {products.map((p, i) => <Item key={p.sku} p={p} i={i} value={picked[p.sku] ?? ""} onSet={(v) => set(p.sku, v, p)} distributor={distributor} />)}
              </div>
            </section>

            <div className="shop-pair">
              <section className="shop-step" style={{ "--i": 2 } as React.CSSProperties} aria-labelledby="shop-how">
                <StepHead id="shop-how" n={2} done={handover === "COLLECT" || addressed} title="How do you get it?" />
                <div className="shop-handover" role="radiogroup" aria-label="How you get it">
                  <button type="button" role="radio" aria-checked={handover === "COLLECT"} onClick={() => setHandover("COLLECT")}>
                    <span className="shop-handover-icon"><Store /></span><b>I&apos;ll collect it</b><small>From {owns(distributor)} store</small>
                  </button>
                  <button type="button" role="radio" aria-checked={handover === "DELIVER"} onClick={() => setHandover("DELIVER")}>
                    <span className="shop-handover-icon"><Truck /></span><b>Deliver to me</b><small>{distributor} brings it</small>
                  </button>
                </div>
                {handover === "DELIVER" ? (
                  <div className="shop-address">
                    <MapPin aria-hidden />
                    <Input aria-label="Deliver to" value={deliverTo} onChange={(e) => setDeliverTo(e.target.value)} maxLength={200} placeholder="Shop name, street and town" autoFocus={!deliverTo} />
                  </div>
                ) : null}
                {handover === "DELIVER" && s.lastDeliverTo && deliverTo.trim() !== s.lastDeliverTo ? (
                  <button type="button" className="shop-last-address" onClick={() => setDeliverTo(s.lastDeliverTo ?? "")}>Use your last address: <b>{s.lastDeliverTo}</b></button>
                ) : null}
              </section>

              <section className="shop-step" style={{ "--i": 3 } as React.CSSProperties} aria-labelledby="shop-when">
                <StepHead id="shop-when" n={3} done title={handover === "DELIVER" ? "When should it arrive?" : "When will you collect?"} hint={fullDay(wanted)} />
                <div className="shop-days" role="radiogroup" aria-label="When you want it">
                  {days.map((d, i) => {
                    const date = new Date(`${d}T12:00:00Z`);
                    return (
                      <button key={d} type="button" role="radio" aria-checked={wanted === d} onClick={() => setWanted(d)} aria-label={fullDay(d)}>
                        <small>{i === 0 ? "Today" : i === 1 ? "Tmrw" : date.toLocaleDateString("en-GB", { weekday: "short", timeZone: "UTC" })}</small>
                        <b>{date.getUTCDate()}</b>
                        <span>{date.toLocaleDateString("en-GB", { month: "short", timeZone: "UTC" })}</span>
                      </button>
                    );
                  })}
                </div>
              </section>
            </div>

            <section className="shop-step" style={{ "--i": 4 } as React.CSSProperties} aria-labelledby="shop-note">
              <StepHead id="shop-note" n={4} done={!!note.trim()} title="Anything they should know?" hint="Optional" />
              <Textarea aria-label="Note for them" rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder={notes[0]} />
              <div className="shop-suggest" aria-label="Quick notes">
                {notes.filter((t) => !note.includes(t)).map((t) => (
                  <button key={t} type="button" onClick={() => setNote((n) => (n.trim() ? `${n.trim().replace(/[.]$/, "")}. ${t}` : t).slice(0, 500))}><Plus aria-hidden />{t}</button>
                ))}
              </div>
            </section>
          </div>

          <aside className="shop-cart" ref={cart} aria-label="Your order">
            <div className="flex items-center justify-between gap-2">
              <h2 className="flex items-center gap-2 text-[16px] font-semibold text-ink">
                <ShoppingCart className="size-[18px] text-accent-ink" aria-hidden />Your order
                {lines.length ? <span className="shop-cart-count">{lines.length}</span> : null}
              </h2>
              {lines.length ? <button type="button" className="text-[12px] text-muted hover:text-bad" onClick={() => setPicked({})}>Clear</button> : null}
            </div>

            {lines.length ? (
              <div className="grid gap-3">
                <ul className="shop-receipt">
                  {lines.map((l) => (
                    <li key={l.p.sku}>
                      <span className="min-w-0">
                        <b className="block truncate text-[13px] font-medium text-ink">{l.p.name}</b>
                        <small className={cn(l.over && "is-over")}>{qty(l.n, l.p.uom)}{l.price != null ? ` × ${money(l.price)}` : ""} · {tonnesWords(l.tonnes)}</small>
                      </span>
                      <span className={cn("shrink-0 text-[13px] font-medium tabular", l.over ? "text-bad" : "text-ink")}>{l.amount != null ? money(l.amount) : tonnesWords(l.tonnes)}</span>
                    </li>
                  ))}
                </ul>
                <div className="shop-total">
                  <span className="grid"><small>Total</small><span className="text-[12px] text-muted tabular">{tonnesWords(tonnes)}</span></span>
                  {total != null ? <b>{money(shownTotal)}</b> : <span className="text-right text-[12px] text-muted">{distributor} confirms the price</span>}
                </div>
              </div>
            ) : (
              <div className="shop-empty-cart">
                <span aria-hidden><ShoppingCart /></span>
                <p className="text-[13px] font-medium text-ink">Nothing in your order yet</p>
                <p className="text-[12px] text-muted">Choose how many bags you want from {owns(distributor)} store.</p>
              </div>
            )}

            <dl className="shop-facts">
              <div>
                {handover === "DELIVER" ? <Truck aria-hidden /> : <Store aria-hidden />}
                <span className="min-w-0"><dt>{handover === "DELIVER" ? "Delivered to" : "You collect from"}</dt>
                  <dd className={cn(handover === "DELIVER" && !addressed && "is-missing")}>{handover === "DELIVER" ? (addressed ? deliverTo.trim() : "Add the address in step 2") : `${owns(distributor)} store`}</dd></span>
              </div>
              <div><CalendarDays aria-hidden /><span><dt>{handover === "DELIVER" ? "Arriving" : "Collecting"}</dt><dd>{fullDay(wanted)}</dd></span></div>
              {terms ? <div><Wallet aria-hidden /><span><dt>Payment</dt><dd>{terms.label}</dd><p className="mt-0.5 text-[11.5px] text-muted">{terms.description}{termsMore ? ` ${termsMore}` : ""}</p></span></div> : null}
            </dl>

            {limit != null && st ? (
              <div className="grid gap-1.5">
                <div className="flex justify-between text-[11.5px] text-muted"><span>Your limit this month</span>
                  <span className={cn("tabular", overLimit && "font-semibold text-bad")}>{st.limitUnit === "GHS" ? `${money(usedAfter, { decimals: false })} of ${money(limit, { decimals: false })}` : `${usedAfter.toLocaleString("en-GH", { maximumFractionDigits: 1 })} of ${limit.toLocaleString("en-GH")} t`}</span></div>
                <Meter value={limit ? (usedAfter / limit) * 100 : 0} />
              </div>
            ) : null}

            {problem && lines.length ? <p className="rounded-xl bg-bad-soft px-3 py-2 text-[12.5px] text-bad" role="alert">{problem}</p> : null}
            <Button variant="primary" size="lg" className="w-full" disabled={!!problem} loading={place.isPending} onClick={() => place.mutate(undefined)}>
              Send to {distributor}<ArrowRight />
            </Button>

            <div className="grid gap-2.5">
              <p className="portal-eyebrow">What happens next</p>
              <ol className="shop-next">
                <li>{distributor} approves it. You can cancel while it waits for them.</li>
                <li>{s.paymentTerms?.terms === "CREDIT" ? `It goes on your credit with ${distributor}, and the bags are held for you. Pay by the invoice due date.`
                  : s.paymentTerms?.terms === "DEPOSIT" ? `You pay ${distributor} the ${s.paymentTerms.depositPercent}% deposit first, and the rest before handover. The bags are held for you once it's paid in full.`
                  : `You pay ${distributor}. The bags are held for you once you have paid: until then others can still buy them.`}</li>
                <li>{handoverStep}</li>
              </ol>
            </div>
          </aside>
        </div>
      )}

      {lines.length && !done && !cartSeen ? (
        <div className="shop-mobile-bar">
          <div className="min-w-0 flex-1">
            <p className="truncate text-[13px] font-semibold">{lines.length} product{lines.length === 1 ? "" : "s"} · {tonnesWords(tonnes)}</p>
            <p className="text-[12px] opacity-70">{total != null ? money(total) : "Price from your distributor"}</p>
          </div>
          <Button variant="primary" onClick={() => cart.current?.scrollIntoView({ behavior: "smooth", block: "start" })}>Review<ArrowRight /></Button>
        </div>
      ) : null}
    </>
  );
}

function termsExtra(t: Shop["paymentTerms"]) {
  return !t ? "" : t.terms === "DEPOSIT" ? `Deposit: ${t.depositPercent}%.` : t.terms === "CREDIT" ? `Pay within ${t.creditDays} days of invoice.` : "";
}

/** Who the retailer buys from: name, code and phone, how they want paying, and a call button. */
export function SupplierStrip({ distributor, terms, children }: { distributor: Shop["distributor"]; terms?: Shop["paymentTerms"]; children?: React.ReactNode }) {
  const t = terms ? TERMS[terms.terms] : null;
  const more = termsExtra(terms);
  return (
    <section className="shop-supplier" aria-label="Your supplier">
      <span className="shop-supplier-mark" aria-hidden>{initials(distributor.name)}</span>
      <div className="min-w-0">
        <p className="portal-eyebrow">Your supplier</p>
        <h2 className="truncate">{distributor.name}</h2>
        <p className="text-[12px] text-muted">{[distributor.code, distributor.phone].filter(Boolean).join(" · ") || "Orders go to them for approval"}</p>
      </div>
      <div className="shop-supplier-facts">
        {t ? <span className="shop-chip" title={`${t.description}${more ? ` ${more}` : ""}`}><Wallet />{t.label}</span> : null}
        {children}
        {distributor.phone ? <a className="shop-chip" href={`tel:${distributor.phone}`}><Phone />Call</a> : null}
      </div>
    </section>
  );
}

function StepHead({ id, n, done, title, hint, action }: { id: string; n: number; done: boolean; title: string; hint?: string; action?: React.ReactNode }) {
  return (
    <header className="shop-step-head">
      <span className={cn("shop-step-n", done && "is-done")} aria-hidden>{done ? <Check key="done" /> : n}</span>
      <div className="min-w-0 flex-1">
        <h2 id={id}>{title}</h2>
        {hint ? <p>{hint}</p> : null}
      </div>
      {action}
    </header>
  );
}

function Item({ p, i, value, onSet, distributor }: { p: ShopProduct; i: number; value: string; onSet: (v: number | string) => void; distributor: string }) {
  const avail = toNumber(p.available);
  const n = toNumber(value);
  const out = p.state === "OUT";
  const kg = p.kgPerUnit ? toNumber(p.kgPerUnit) : null;
  const price = p.price != null ? toNumber(p.price) : null;
  const t = p.uom === "TONNE" ? n : (n * (kg ?? 50)) / 1000;
  const picks = PICKS.filter((k) => (p.uom === "BAG" || k <= 50) && k < avail);
  const field = useGroupedField(value, (typed) => onSet(typed), p.uom === "BAG" ? 0 : 2);
  return (
    <article className={cn("shop-item", n > 0 && "is-picked", out && "is-out")} style={{ "--i": i } as React.CSSProperties} aria-label={p.name}>
      <div className="shop-item-main">
        <span className={cn("shop-bag", p.uom === "TONNE" && "is-bulk")} aria-hidden>
          <b>{p.uom === "TONNE" ? "BULK" : kg ? `${kg}KG` : "BAG"}</b>
          {n > 0 && !out ? <i className="shop-bag-tick"><Check /></i> : null}
        </span>
        <div className="grid min-w-0 flex-1 gap-3">
          <div>
            <h3>{p.name}</h3>
            {price != null ? <p className="shop-item-price"><b>{money(price)}</b> {perUnit(p.uom)}</p>
              : <p className="mt-1 text-[12px] text-muted">Price from {distributor}</p>}
          </div>
          <div className="grid gap-1.5">
            <div className="flex flex-wrap items-baseline justify-between gap-x-3 text-[12px]">
              <span className={cn("font-medium", out ? "text-bad" : p.state === "LOW" ? "text-warn" : "text-good")}>
                {out ? "Out of stock right now" : p.state === "LOW" ? `Only ${qty(avail, p.uom)} left` : `${qty(avail, p.uom)} free`}
              </span>
              {n > 0 && !out && n <= avail ? <span className="text-faint tabular">{qty(avail - n, p.uom)} left after yours</span> : null}
            </div>
            <div className={cn("shop-avail", p.state === "LOW" && "is-low")}><span style={{ width: `${avail ? Math.max(4, Math.min(100, ((avail - Math.min(n, avail)) / avail) * 100)) : 0}%` }} /></div>
          </div>
        </div>
      </div>
      <div className="shop-item-qty">
        {out ? <p className="shop-item-out">Check back after their next delivery.</p> : (
          <>
            <div className="shop-stepper">
              <button type="button" aria-label={`Less ${p.name}`} disabled={n <= 0} onClick={() => onSet(Math.max(0, n - (n > 50 ? 10 : 1)))}><Minus className="size-4" /></button>
              <label className="shop-stepper-field">
                <input aria-label={`${p.name}, ${unitWord(p.uom)}`} placeholder="0" {...field}
                  style={{ width: `calc(${Math.max(1, (field.value || "0").length)}ch + 6px)` }} />
                <span>{unitWord(p.uom, n || 2)}</span>
              </label>
              <button type="button" aria-label={`More ${p.name}`} disabled={n >= avail} onClick={() => onSet(Math.min(avail, n + (n >= 50 ? 10 : 1)))}><Plus className="size-4" /></button>
            </div>
            <div className="shop-picks">
              {picks.map((k) => <button key={k} type="button" aria-pressed={n === k} onClick={() => onSet(k)}>{k} {unitWord(p.uom, k)}</button>)}
              <button type="button" aria-pressed={n === avail} onClick={() => onSet(avail)}>All {avail.toLocaleString("en-GH")}</button>
            </div>
            {n > avail ? <p className="text-[12px] text-bad">Only {qty(avail, p.uom)} free. <button type="button" className="underline" onClick={() => onSet(avail)}>Take them all</button></p>
              : n > 0 ? <p className="shop-item-sum"><span>{tonnesWords(t)}</span><b>{price != null ? money(price * n) : "Price from them"}</b></p> : null}
          </>
        )}
      </div>
    </article>
  );
}

const COLOURS = ["var(--gold-1)", "var(--good)", "var(--accent)", "var(--gold-2)", "var(--violet)"];

/** The order went to the distributor: what happens next, in their words. */
function Placed({ d, credit, onMore }: { d: RetailerOrderDetail; credit: boolean; onMore: () => void }) {
  const o = d.order;
  const bits = React.useMemo(() => Array.from({ length: 36 }, (_, i) => ({ x: (i * 37) % 100, d: (i * 53) % 500, r: (i * 71) % 360, c: COLOURS[i % COLOURS.length] })), []);
  return (
    <section className="portal-panel relative overflow-hidden">
      <div className="shop-confetti" aria-hidden>{bits.map((b, i) => <i key={i} style={{ "--x": b.x, "--d": b.d, "--r": b.r, "--c": b.c } as React.CSSProperties} />)}</div>
      <div className="shop-done">
        <svg className="shop-done-mark" viewBox="0 0 84 84" aria-hidden>
          <circle cx="42" cy="42" r="38" fill="none" stroke="var(--good)" strokeWidth="4" />
          <path d="M26 43 l11 11 l22 -24" fill="none" stroke="var(--good)" strokeWidth="5" strokeLinecap="round" strokeLinejoin="round" />
        </svg>
        <div className="grid gap-1.5">
          <p className="portal-eyebrow">Sent to {d.distributor.name}</p>
          <h2 className="text-[26px] font-semibold tracking-[-0.03em] text-ink">Order {o.order_no} is in</h2>
          <p className="mx-auto max-w-md text-[13.5px] text-muted">
            {o.lines.map((l) => `${qty(l.quantity, l.uom)} ${l.description}`).join(", ")}. {d.distributor.name} approves it next.{credit ? " It goes on your credit, and the bags are held for you once it's approved. Then" : " The bags are held for you once you have paid, so pay soon: until then others can still buy them. Once paid,"}
            {o.handover === "DELIVER" ? ` they deliver to ${o.deliver_to}` : " you collect it"}. We&apos;ll email you at each step.
          </p>
        </div>
        <div className="flex flex-wrap justify-center gap-2">
          <Button variant="primary" asChild><Link href={`/portal/retailer-orders/${o.id}`}>Follow this order<ArrowRight /></Link></Button>
          <Button onClick={onMore}>Order something else</Button>
          {d.distributor.phone ? <Button variant="ghost" asChild><a href={`tel:${d.distributor.phone}`}><Phone />Call {d.distributor.name}</a></Button> : null}
        </div>
      </div>
    </section>
  );
}
