"use client";

import { Badge, Button, cn, EmptyState, Field, Input, Meter, money, PageHeader, Skeleton, Textarea, toNumber } from "@pms/ui";
import { ArrowRight, Check, Minus, PackageOpen, Phone, Plus, RotateCcw, ShoppingCart, Store, Truck } from "lucide-react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import * as React from "react";
import { TERMS } from "@/lib/retailer-billing";
import { api, useAction, useApi } from "@/lib/api";
import { accraToday, dayWords, perUnit, qty, type RetailerOrderDetail, type Shop, type ShopProduct, unitWord } from "@/lib/stock";

const PICKS = [10, 50, 100, 200];

/**
 * The retailer's shop: what their distributor has free right now, at the distributor's price. The order goes to the
 * distributor only, and its bags are set aside for the retailer the moment it is placed.
 */
export function RetailerShop() {
  const router = useRouter();
  const params = useSearchParams();
  const shop = useApi<Shop>("/api/v1/portal/shop", undefined, { refetchInterval: 20_000 });
  const [picked, setPicked] = React.useState<Record<string, string>>({});
  const [handover, setHandover] = React.useState<"COLLECT" | "DELIVER">("COLLECT");
  const [deliverTo, setDeliverTo] = React.useState("");
  const [wanted, setWanted] = React.useState(accraToday());
  const [note, setNote] = React.useState("");
  const [done, setDone] = React.useState<RetailerOrderDetail | null>(null);
  const cart = React.useRef<HTMLDivElement>(null);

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
  const over = lines.filter((l) => l.over);
  const st = shop.data?.standing;
  const limit = st?.monthlyLimit != null ? toNumber(st.monthlyLimit) : null;
  const usedBefore = st ? (st.limitUnit === "GHS" ? toNumber(st.value ?? 0) : toNumber(st.tonnes)) : 0;
  const usedAfter = usedBefore + (st?.limitUnit === "GHS" ? (total ?? 0) : tonnes);
  const overLimit = limit != null && limit > 0 && usedAfter > limit;
  const problem = !lines.length ? "Choose how much you want." : over.length ? `${over[0]!.p.name}: only ${qty(over[0]!.p.available, over[0]!.p.uom)} free now.`
    : limit != null && st?.limitUnit === "GHS" && total == null ? "Ask your distributor to set prices before ordering against your money limit."
    : handover === "DELIVER" && deliverTo.trim().length < 3 ? "Say where to deliver it." : overLimit ? "This order is over your monthly limit." : null;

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

  if (done) return <Placed d={done} onMore={() => { setDone(null); router.replace("/portal/order"); }} />;

  return (
    <>
      <PageHeader eyebrow={`Order from ${distributor}`} title="Order cement"
        description={<>What {distributor} has free right now{s?.products.some((p) => p.price != null) ? ", at their prices" : ""}. Your order goes to them, and the bags are set aside for you at once.</>}
        actions={s?.lastOrder ? <Button onClick={() => s && again(s)}><RotateCcw />Same as last time</Button> : null} />
      {!s ? (
        <div className="shop-layout"><div className="shop-grid">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-[300px] rounded-[20px]" />)}</div><Skeleton className="h-[460px] rounded-[22px]" /></div>
      ) : !products.length ? (
        <EmptyState icon={<PackageOpen />} title={`${distributor} has no cement in stock yet`}
          description={<>Check back soon{s.distributor.phone ? <>, or call them on <a className="text-accent-ink" href={`tel:${s.distributor.phone}`}>{s.distributor.phone}</a></> : null}.</>} />
      ) : (
        <div className="shop-layout">
          <section className="shop-grid" aria-label="Products">
            {products.map((p, i) => <Tile key={p.sku} p={p} i={i} value={picked[p.sku] ?? ""} onSet={(v) => set(p.sku, v, p)} distributor={distributor} />)}
          </section>

          <aside className="shop-cart" ref={cart} aria-label="Your order">
            <div className="flex items-center justify-between">
              <h2 className="flex items-center gap-2 text-[16px] font-semibold text-ink"><ShoppingCart className="size-[18px] text-accent-ink" />Your order</h2>
              {lines.length ? <button type="button" className="text-[12px] text-muted hover:text-bad" onClick={() => setPicked({})}>Clear</button> : null}
            </div>
            {lines.length ? (
              <div className="grid gap-2">
                {lines.map((l) => (
                  <div key={l.p.sku} className="shop-cart-line">
                    <span className="min-w-0 truncate text-fg"><b className="tabular">{qty(l.n, l.p.uom)}</b> {l.p.name}</span>
                    <span className={cn("shrink-0 tabular", l.over ? "text-bad" : "text-ink")}>{l.amount != null ? money(l.amount) : `${l.tonnes.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t`}</span>
                  </div>
                ))}
                <div className="mt-1 flex items-baseline justify-between border-t border-dashed border-border pt-2">
                  <span className="text-[12.5px] text-muted">{tonnes.toLocaleString("en-GH", { maximumFractionDigits: 2 })} t</span>
                  {total != null ? <span className="text-[22px] font-semibold tracking-[-0.03em] text-ink tabular">{money(total)}</span> : <span className="text-[12px] text-muted">{distributor} confirms the price</span>}
                </div>
              </div>
            ) : <p className="rounded-xl bg-surface-2 px-3 py-4 text-center text-[12.5px] text-muted">Choose how much of each product you want.</p>}

            {limit != null && st ? (
              <div className="grid gap-1.5">
                <div className="flex justify-between text-[11.5px] text-muted"><span>Your limit this month</span>
                  <span className={cn("tabular", overLimit && "font-semibold text-bad")}>{st.limitUnit === "GHS" ? `${money(usedAfter, { decimals: false })} of ${money(limit, { decimals: false })}` : `${usedAfter.toLocaleString("en-GH", { maximumFractionDigits: 1 })} of ${limit.toLocaleString("en-GH")} t`}</span></div>
                <Meter value={limit ? (usedAfter / limit) * 100 : 0} />
              </div>
            ) : null}

            <div className="grid gap-2">
              <p className="text-[12.5px] font-medium text-fg">How you get it</p>
              <div className="shop-handover" role="radiogroup" aria-label="How you get it">
                <button type="button" role="radio" aria-checked={handover === "COLLECT"} onClick={() => setHandover("COLLECT")}><Store /><b>I&apos;ll collect it</b><small>From {distributor}&apos;s store</small></button>
                <button type="button" role="radio" aria-checked={handover === "DELIVER"} onClick={() => setHandover("DELIVER")}><Truck /><b>Deliver to me</b><small>{distributor} brings it</small></button>
              </div>
              {handover === "DELIVER" ? <Input aria-label="Deliver to" value={deliverTo} onChange={(e) => setDeliverTo(e.target.value)} maxLength={200} placeholder="Shop name, street and town" autoFocus={!deliverTo} /> : null}
            </div>

            <div className="grid gap-2">
              <p className="text-[12.5px] font-medium text-fg">When</p>
              <div className="shop-days" role="group" aria-label="When you want it">
                {Array.from({ length: 7 }, (_, i) => accraToday(i)).map((d, i) => {
                  const date = new Date(`${d}T12:00:00Z`);
                  return (
                    <button key={d} type="button" aria-pressed={wanted === d} onClick={() => setWanted(d)} aria-label={dayWords(d)}>
                      <small>{i === 0 ? "Today" : i === 1 ? "Tmrw" : date.toLocaleDateString("en-GB", { weekday: "short", timeZone: "UTC" })}</small>
                      <b>{date.getUTCDate()}</b>
                    </button>
                  );
                })}
              </div>
            </div>

            <Field label="Note for them (optional)">
              <Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Call me when it's ready" />
            </Field>

            {problem && lines.length ? <p className="rounded-xl bg-bad-soft px-3 py-2 text-[12.5px] text-bad" role="alert">{problem}</p> : null}
            <Button variant="primary" size="lg" className="w-full" disabled={!!problem} loading={place.isPending} onClick={() => place.mutate(undefined)}>
              Send to {distributor}<ArrowRight />
            </Button>
            {s.paymentTerms ? <div className="rounded-xl border border-border bg-surface-2 p-3"><p className="text-[12.5px] font-semibold">{TERMS[s.paymentTerms.terms].label}</p><p className="mt-1 text-[11.5px] text-muted">{TERMS[s.paymentTerms.terms].description}{s.paymentTerms.terms === "DEPOSIT" ? ` Deposit: ${s.paymentTerms.depositPercent}%.` : s.paymentTerms.terms === "CREDIT" ? ` Pay within ${s.paymentTerms.creditDays} days of invoice.` : ""}</p></div> : null}
            <p className="text-center text-[11.5px] text-faint">You pay {distributor} directly. You can cancel while it waits for them.</p>
          </aside>
        </div>
      )}

      {lines.length && !done ? (
        <div className="shop-mobile-bar">
          <div className="min-w-0 flex-1">
            <p className="truncate text-[13px] font-semibold">{lines.length} product{lines.length === 1 ? "" : "s"} · {tonnes.toLocaleString("en-GH", { maximumFractionDigits: 1 })} t</p>
            <p className="text-[12px] opacity-70">{total != null ? money(total) : "Price from your distributor"}</p>
          </div>
          <Button variant="primary" onClick={() => cart.current?.scrollIntoView({ behavior: "smooth", block: "start" })}>Review<ArrowRight /></Button>
        </div>
      ) : null}
    </>
  );
}

function Tile({ p, i, value, onSet, distributor }: { p: ShopProduct; i: number; value: string; onSet: (v: number | string) => void; distributor: string }) {
  const avail = toNumber(p.available);
  const n = toNumber(value);
  const out = p.state === "OUT";
  const kg = p.kgPerUnit ? toNumber(p.kgPerUnit) : null;
  return (
    <article className={cn("shop-tile", n > 0 && "is-picked", out && "is-out")} style={{ "--i": i } as React.CSSProperties} aria-label={p.name}>
      <div className="flex items-start gap-3">
        <span className={cn("shop-bag", p.uom === "TONNE" && "is-bulk")} aria-hidden><b>{p.uom === "TONNE" ? "BULK" : kg ? `${kg}KG` : "BAG"}</b></span>
        <div className="min-w-0 flex-1">
          <h3 className="text-[14.5px] font-semibold leading-snug text-ink">{p.name}</h3>
          {p.price != null ? <p className="mt-1 text-[13px] text-fg"><b className="tabular">{money(p.price)}</b> <span className="text-muted">{perUnit(p.uom)}</span></p>
            : <p className="mt-1 text-[12px] text-muted">Price from {distributor}</p>}
        </div>
        {n > 0 ? <span className="grid size-6 place-items-center rounded-full bg-accent text-accent-fg" aria-hidden><Check className="size-3.5" /></span> : null}
      </div>
      <div className="grid gap-1.5">
        <div className="flex items-baseline justify-between text-[12px]">
          <span className={cn("font-medium", out ? "text-bad" : p.state === "LOW" ? "text-warn" : "text-good")}>
            {out ? "Out of stock right now" : p.state === "LOW" ? `Only ${qty(avail, p.uom)} left` : `${qty(avail, p.uom)} free`}
          </span>
          {n > 0 && !out ? <span className="text-faint tabular">{Math.max(0, avail - n).toLocaleString("en-GH")} left after yours</span> : null}
        </div>
        <div className={cn("shop-avail", p.state === "LOW" && "is-low")}><span style={{ width: `${avail ? Math.max(4, Math.min(100, ((avail - Math.min(n, avail)) / avail) * 100)) : 0}%` }} /></div>
      </div>
      {out ? <Badge tone="neutral" dot={false}>Check back after their next delivery</Badge> : (
        <>
          <div className="shop-stepper">
            <button type="button" aria-label={`Less ${p.name}`} disabled={n <= 0} onClick={() => onSet(Math.max(0, n - (n > 50 ? 10 : 1)))}><Minus className="size-4" /></button>
            <input aria-label={`${p.name}, ${unitWord(p.uom)}`} inputMode={p.uom === "BAG" ? "numeric" : "decimal"} value={value} placeholder="0" onChange={(e) => onSet(e.target.value)} />
            <button type="button" aria-label={`More ${p.name}`} disabled={n >= avail} onClick={() => onSet(Math.min(avail, n + (n >= 50 ? 10 : 1)))}><Plus className="size-4" /></button>
          </div>
          {n > avail ? <p className="text-[12px] text-bad">Only {qty(avail, p.uom)} free. <button type="button" className="underline" onClick={() => onSet(avail)}>Take them all</button></p> : null}
          <div className="shop-picks">
            {PICKS.filter((k) => p.uom === "BAG" || k <= 50).map((k) => <button key={k} type="button" disabled={k > avail} onClick={() => onSet(k)}>{k} {unitWord(p.uom, k)}</button>)}
            <button type="button" onClick={() => onSet(avail)}>All {avail.toLocaleString("en-GH")}</button>
          </div>
        </>
      )}
    </article>
  );
}

const COLOURS = ["var(--gold-1)", "var(--good)", "var(--accent)", "var(--gold-2)", "var(--violet)"];

/** The order went to the distributor: what happens next, in their words. */
function Placed({ d, onMore }: { d: RetailerOrderDetail; onMore: () => void }) {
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
            {o.lines.map((l) => `${qty(l.quantity, l.uom)} ${l.description}`).join(", ")} set aside for you. {d.distributor.name} approves it next
            {o.handover === "DELIVER" ? `, then delivers to ${o.deliver_to}` : ", then you collect it"}. We&apos;ll email you at each step.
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
