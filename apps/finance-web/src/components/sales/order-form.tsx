"use client";

import { Badge, Button, Card, cn, EmptyState, Dialog, Field, money, NativeSelect, number, Segmented, Skeleton, Input, Textarea, toNumber } from "@pms/ui";
import { useQuery } from "@tanstack/react-query";
import { CalendarDays, CircleAlert, Factory, MapPin, Minus, PackageOpen, Plus, Send, ShieldCheck, Truck, Wallet, X } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { TruckArt } from "@/components/portal/widgets";
import { useMe } from "@/lib/me";
import { type PortalPreferences } from "@/lib/portal";
import { api, ApiError, useAction, useApi } from "@/lib/api";
import {
  type CatalogItem, type Day, type StockWord, type OrderDetail, type OrderInput, type OrderView, PAYMENT_BY_TYPE, PAYMENT_LABEL, type Position, type Priced,
  qty, shortDay, type Site, type Truck as SavedTruck, truckCount, type WalletSummary,
} from "@/lib/sales";

type Mode = "portal" | "staff";

/**
 * Builds an order by the truckload: products, pickup or delivery, the day (with how busy the plant
 * is), how it will be paid, and a summary priced by the server as you go.
 */
export function OrderForm({ mode, customerId, edit, from, start = null, accountType, position, onCustomerChange, customers, retailer = null }: {
  mode: Mode;
  customerId: string | null;
  /** An order being changed. */
  edit?: OrderDetail | null;
  /** An earlier order to copy (order again). */
  from?: OrderDetail | null;
  /** Trucks to start with, by product (the stock page's reorder). */
  start?: Record<string, number> | null;
  accountType: string | null;
  position: Position | null;
  /** Staff: the distributor picker. */
  onCustomerChange?: (id: string) => void;
  customers?: { id: string; name: string; code: string }[];
  /** Portal: a retailer ordering through their distributor (no prices unless shown, no payment step). */
  retailer?: { distributor: string; pricesVisible: boolean } | null;
}) {
  const router = useRouter();
  const me = useMe();
  const prefs = usePortalPreferencesForForm(mode);
  const [review, setReview] = React.useState(false);
  const [draftReady, setDraftReady] = React.useState(false);
  const [recovered, setRecovered] = React.useState(false);
  const [draftSaved, setDraftSaved] = React.useState(false);
  const draftKey = mode === "portal" ? `golden-draft:${me.id}:${customerId}:${edit?.order.id ?? from?.order.id ?? "new"}` : null;
  const base = mode === "portal" ? "/api/v1/portal" : "/api/v1/sales";
  const catalog = useApi<CatalogItem[]>(customerId ? (mode === "portal" ? `${base}/catalog` : `${base}/catalog`) : null, mode === "staff" && customerId ? { customerId } : undefined);
  const sites = useApi<Site[]>(customerId ? (mode === "portal" ? `${base}/sites` : `${base}/distributors/${customerId}/sites`) : null);
  // Distributors pick their own trucks; sales staff don't, so their form never loads a fleet.
  const fleet = useApi<SavedTruck[]>(customerId && mode === "portal" ? `${base}/trucks` : null);
  const days = useApi<Day[]>(`${base}/availability`, { days: 21 });

  const seed = edit ?? from ?? null;
  const [chosenVehicles, setChosenVehicles] = React.useState<Record<string,string>>(() => initialTruckChoices(edit ?? from ?? null));
  const [trucks, setTrucks] = React.useState<Record<string, number>>({});
  const [collection, setCollection] = React.useState<"PICKUP" | "DELIVERY">(seed?.order.collection ?? "PICKUP");
  const [siteId, setSiteId] = React.useState<string | null>(seed?.order.siteId ?? null);
  const [date, setDate] = React.useState<string>(edit?.order.requestedDate ?? "");
  const [payment, setPayment] = React.useState<string>(seed?.order.paymentMethod ?? "");
  const [notes, setNotes] = React.useState<string>(edit?.order.notes ?? "");

  // Start from the order being changed or copied, once the catalogue (with the truck sizes) is known.
  const seeded = React.useRef(false);
  React.useEffect(() => {
    if (seeded.current || !catalog.data || (!seed && !start)) return;
    seeded.current = true;
    if (!seed && start) {
      setTrucks(Object.fromEntries(Object.entries(start).filter(([sku, n]) => n > 0 && catalog.data!.some((c) => c.sku === sku))));
      return;
    }
    if (!seed) return;
    const t: Record<string, number> = {};
    for (const l of seed.lines.filter((x) => x.kind === "PRODUCT")) {
      const per = toNumber(catalog.data.find((c) => c.sku === l.sku)?.perTruck ?? l.perTruck ?? 600) || 600;
      t[l.sku] = toNumber(l.quantity) / per;
    }
    setTrucks(t);
  }, [catalog.data, seed, start]);
  React.useEffect(() => {
    if (!date && days.data?.length) setDate((days.data.find((d, i) => i > 0 && d.level !== "full") ?? days.data[1] ?? days.data[0]).date);
  }, [days.data, date]);
  const methods = PAYMENT_BY_TYPE[accountType ?? ""] ?? ["BANK_TRANSFER", "MOMO"];
  React.useEffect(() => {
    if (!payment || !methods.includes(payment)) setPayment(methods[0]);
  }, [accountType]); // eslint-disable-line react-hooks/exhaustive-deps
  React.useEffect(() => {
    if (collection === "DELIVERY" && !siteId && sites.data?.length) setSiteId(sites.data[0].id);
  }, [collection, siteId, sites.data]);

  React.useEffect(() => {
    if (!draftKey) return;
    try {
      const raw = localStorage.getItem(draftKey);
      if (raw) {
        const d = JSON.parse(raw);
        if (d && typeof d === 'object' && d.trucks && typeof d.trucks === 'object' && !Array.isArray(d.trucks)) {
          const restored = Object.fromEntries(Object.entries(d.trucks).filter(([sku,n]) => typeof sku === 'string' && typeof n === 'number' && Number.isFinite(n) && n >= 0 && n <= 20));
          setTrucks(restored as Record<string, number>); seeded.current = true;
          if (['PICKUP','DELIVERY'].includes(d.collection)) setCollection(d.collection);
          if (typeof d.siteId === 'string' || d.siteId === null) setSiteId(d.siteId);
          if (typeof d.date === 'string') setDate(d.date);
          if (typeof d.payment === 'string') setPayment(d.payment);
          if(d.chosenVehicles && typeof d.chosenVehicles==='object' && !Array.isArray(d.chosenVehicles)) setChosenVehicles(Object.fromEntries(Object.entries(d.chosenVehicles).slice(0,200).filter(([key,value])=>key.length<160&&typeof value==='string'&&value.length===36)) as Record<string,string>);
          if (typeof d.notes === 'string') setNotes(d.notes.slice(0,500));
          setRecovered(true);
        }
      }
    } catch { /* Draft storage is optional. */ }
    setDraftReady(true);
  }, [draftKey]);
  // Set by Cancel: a pending autosave must not write the dropped changes back.
  const leaving = React.useRef(false);
  React.useEffect(() => {
    if (!draftReady || !draftKey) return;
    const timer = setTimeout(() => {
      if (leaving.current) return;
      try {
        if (!Object.values(trucks).some(n => n > 0) && !notes) { localStorage.removeItem(draftKey); setDraftSaved(false); return; }
        localStorage.setItem(draftKey, JSON.stringify({ trucks,collection,siteId,date,payment,notes,chosenVehicles }));
        setDraftSaved(true);
      } catch { setDraftSaved(false); }
    },500);
    return () => clearTimeout(timer);
  },[draftKey,draftReady,trucks,collection,siteId,date,payment,notes,chosenVehicles]);
  const appliedPreference = React.useRef(false);
  React.useEffect(() => {
    if (mode !== 'portal' || !draftReady || recovered || seed || !prefs.data || !sites.data || appliedPreference.current) return;
    appliedPreference.current = true;
    if (prefs.data.preferredSite && sites.data?.some(s => s.id === prefs.data?.preferredSite)) setSiteId(prefs.data.preferredSite);
  },[mode,draftReady,recovered,seed,prefs.data,sites.data]);

  const lines = Object.entries(trucks).filter(([, n]) => n > 0).map(([sku, n]) => {
    const c = catalog.data?.find((x) => x.sku === sku);
    return { sku, quantity: c?.uom === "BAG" ? Math.round(n * toNumber(c.perTruck)) : n * toNumber(c?.perTruck ?? 600) };
  });
  const loadSlots=Object.entries(trucks).flatMap(([sku,count])=>Array.from({length:Math.ceil(count)},(_,i)=>{
    const item=catalog.data?.find(c=>c.sku===sku);
    return {sku,index:i+1,key:`${sku}:${i+1}`,name:item?.name ?? sku,kind:item?.uom==='TONNE'?'TANKER':'FLATBED',tonnes:item?.uom==='TONNE'?toNumber(item.perTruck):Math.min(1,count-i)*toNumber(item?.perTruck ?? 600)*toNumber(item?.kgPerUnit ?? 50)/1000};
  }));
  const eligible=(slot:typeof loadSlots[number],truck:SavedTruck)=>truck.kind===slot.kind&&toNumber(truck.capacity_t)>=slot.tonnes;
  // The distributor's own trucks carry every order they place, collected or delivered; sales staff don't choose them.
  const plannedTrucks=mode!=='portal'?[]:loadSlots.filter(s=>!!chosenVehicles[s.key]).map(s=>({sku:s.sku,loadIndex:s.index,truckId:chosenVehicles[s.key]}));
  const vehicleChoicesValid=mode!=='portal'||plannedTrucks.length===new Set(plannedTrucks.map(s=>s.truckId)).size && loadSlots.every(s=>!chosenVehicles[s.key]||fleet.data?.some(t=>t.id===chosenVehicles[s.key]&&eligible(s,t)));
  const input: OrderInput = {
    customerId: mode === "staff" ? customerId : undefined, lines, collection, siteId: collection === "DELIVERY" ? siteId : null,
    requestedDate: date, paymentMethod: retailer ? (seed?.order.paymentMethod ?? null) : payment || null, notes: notes.trim() || null, plannedTrucks: mode === "portal" ? plannedTrucks : undefined,
  };
  const ready = vehicleChoicesValid && !!customerId && lines.length > 0 && !!date && (collection === "PICKUP" || !!siteId);
  const quote = useQuery<Priced, ApiError>({
    queryKey: ["quote", base, JSON.stringify({ ...input, notes: null, plannedTrucks: undefined })],
    queryFn: () => api<Priced>(`${base}/quote`, { method: "POST", body: input }),
    enabled: ready,
    placeholderData: (prev) => prev,
    staleTime: 30_000,
  });

  const save = useAction(
    (submit: boolean) => edit
      ? api<OrderView>(`${base}/orders/${edit.order.id}`, { method: "PUT", body: { ...input, submit } })
      : api<OrderView>(`${base}/orders`, { body: { ...input, submit } }),
    {
      success: (o, submit) => o.reviewStatus === "PENDING" && retailer ? `${o.orderNo} sent to ${retailer.distributor} for approval`
        : submit || o.status === "SUBMITTED" ? `${o.orderNo} sent for approval` : `${o.orderNo} saved`,
      invalidate: [base, "/api/v1/sales", "/api/v1/portal"],
      onSuccess: (o) => { if (draftKey) { try { localStorage.removeItem(draftKey); } catch {} } router.push(mode === "portal" ? `/portal/orders/${o.id}` : `/sales/orders/${o.id}`); },
    },
  );

  const total = quote.data ? toNumber(quote.data.total) : 0;
  const available = position ? toNumber(position.available) : null;
  // The distributor's wallet: free money pays an order that isn't on credit as soon as it is approved.
  const wallet = useApi<WalletSummary>(mode === "portal" && !retailer ? "/api/v1/portal/wallet/summary" : null);
  const walletFree = wallet.data ? Math.max(0, toNumber(wallet.data.available)) : null;
  const short = available !== null && ready && quote.data ? total - Math.max(0, available) : 0;
  const editingAfterApproval = edit && ["CONFIRMED", "CREDIT_HOLD"].includes(edit.order.status);
  // Prices come back empty for a retailer whose distributor keeps them hidden.
  const priced = !retailer || (quote.data ? quote.data.total != null : retailer.pricesVisible);
  // A retailer's order always goes to their distributor first; Golden Cement sees it once they approve.
  const toDistributor = !!retailer;
  const sendLabel = toDistributor ? `Send to ${retailer!.distributor}` : "Send for approval";
  const orderPage = edit ? (mode === "portal" ? `/portal/orders/${edit.order.id}` : `/sales/orders/${edit.order.id}`) : null;
  const dropEdits = () => { leaving.current = true; if (draftKey) { try { localStorage.removeItem(draftKey); } catch {} } };

  if (mode === "staff" && !customerId) {
    return (
      <Card className="p-6">
        <Field label="Distributor" hint="Officers see the distributors they look after.">
          <NativeSelect value="" onChange={(e) => onCustomerChange?.(e.target.value)} aria-label="Distributor">
            <option value="" disabled>Choose a distributor…</option>
            {(customers ?? []).map((c) => <option key={c.id} value={c.id}>{c.name} · {c.code}</option>)}
          </NativeSelect>
        </Field>
      </Card>
    );
  }

  return (
    <div className={cn("grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_360px]", mode === "portal" && "portal-form portal-enter")}>
      <div className="grid min-w-0 gap-6">
        {mode === 'portal' ? <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-surface p-4"><p className="text-xs text-muted" role="status">{recovered ? 'Unfinished order restored.' : draftSaved ? 'Draft saved on this device.' : 'Saved on this device as you go.'}</p>{(recovered || draftSaved) ? <Button size="sm" onClick={() => { setTrucks({}); setChosenVehicles({}); setNotes(''); setRecovered(false); setDraftSaved(false); if (draftKey) try { localStorage.removeItem(draftKey); } catch {} }}>Clear local draft</Button> : null}</div> : null}
        {mode === "staff" && !edit ? (
          <Card className="p-5">
            <Field label="Distributor">
              <NativeSelect value={customerId ?? ""} onChange={(e) => onCustomerChange?.(e.target.value)} aria-label="Distributor">
                {(customers ?? []).map((c) => <option key={c.id} value={c.id}>{c.name} · {c.code}</option>)}
              </NativeSelect>
            </Field>
          </Card>
        ) : null}

        <section aria-labelledby="what" className="grid gap-3">
          <StepTitle id="what" n={1} title="What do you need?" />
          {!catalog.data ? <div className="grid gap-3 sm:grid-cols-2"><Skeleton className="h-40" /><Skeleton className="h-40" /></div> : catalog.data.length === 0 ? (
            <EmptyState icon={<PackageOpen />} title="Nothing to order yet" />
          ) : (
            <div className="grid gap-3 sm:grid-cols-2">
              {catalog.data.map((c) => (
                <div key={c.sku} className="grid gap-2"><ProductCard item={c} trucks={trucks[c.sku] ?? 0} priced={c.unitPrice != null} onChange={(n) => setTrucks((t) => ({ ...t, [c.sku]: Math.max(0, Math.min(20, n)) }))} />{c.uom === "BAG" ? <Field label="Or enter bags" hint="Whole bags; a full truck is not required"><Input type="number" inputMode="numeric" min={0} max={20 * toNumber(c.perTruck)} step={1} placeholder="Bags" value={Math.round((trucks[c.sku] ?? 0) * toNumber(c.perTruck)) || ""} onChange={e => { const bags = e.target.value === "" ? 0 : Number(e.target.value); if (Number.isInteger(bags) && bags >= 0) setTrucks(t => ({ ...t, [c.sku]: Math.min(20, bags / toNumber(c.perTruck)) })); }} /></Field> : null}</div>
              ))}
            </div>
          )}
        </section>

        <section aria-labelledby="where" className="grid gap-3">
          <StepTitle id="where" n={2} title="Pickup or delivery?" />
          <Segmented value={collection} onChange={(v) => setCollection(v)} options={[
            { value: "PICKUP", label: <span className="inline-flex items-center gap-1.5"><Factory className="size-3.5" />Collect at Tsopoli</span> },
            { value: "DELIVERY", label: <span className="inline-flex items-center gap-1.5"><Truck className="size-3.5" />Deliver to a site</span> },
          ]} />
          {collection === "PICKUP" ? null : !sites.data ? <Skeleton className="h-20" /> : sites.data.length === 0 ? (
            <div className="rounded-xl border border-dashed border-border-strong p-4 text-[13px] text-muted">
              No delivery sites yet. {mode === "portal" ? <Link href="/portal/trucks?tab=sites" className="font-medium text-accent hover:underline">Add a site</Link> : "Add one on the distributor's page."}
            </div>
          ) : (
            <div className="grid gap-2.5 sm:grid-cols-2" role="radiogroup" aria-label="Delivery site">
              {sites.data.map((s) => (
                <button key={s.id} type="button" role="radio" aria-checked={siteId === s.id} onClick={() => setSiteId(s.id)}
                  className={cn("flex items-start gap-3 rounded-xl border bg-surface p-3.5 text-left transition-[border,box-shadow]",
                    siteId === s.id ? "border-accent ring-2 ring-accent/20" : "border-border hover:border-border-strong")}>
                  <MapPin className={cn("mt-0.5 size-4 shrink-0", siteId === s.id ? "text-accent" : "text-faint")} />
                  <span className="min-w-0">
                    <span className="block font-medium text-fg">{s.name}</span>
                    <span className="block truncate text-[12.5px] text-muted">{s.address}</span>
                    <span className="mt-1 block text-[11.5px] text-faint">Zone {s.zone}{s.digital_address ? ` · ${s.digital_address}` : ""}</span>
                  </span>
                </button>
              ))}
            </div>
          )}
          {mode!=='portal'?(
            <div className="mt-5 flex items-start gap-3 border-t border-border pt-5 text-[13px] text-muted">
              <Truck className="mt-0.5 size-4 shrink-0 text-accent"/>
              <p><span className="font-semibold text-ink">The distributor brings their own trucks.</span></p>
            </div>
          ):<div className="mt-5 border-t border-border pt-5">
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2"><h3 className="flex items-center gap-2 text-sm font-semibold"><Truck className="size-4 text-accent"/>Trucks to load</h3>{mode==='portal'?<Link className="text-xs font-medium text-accent hover:underline" href="/portal/trucks">Manage trucks</Link>:null}</div>
            {!loadSlots.length?<p className="text-sm text-muted">Choose a product load first.</p>:fleet.isLoading?<Skeleton className="h-24"/>:<div className="grid gap-3">
              {loadSlots.map((slot)=>{
                const selected=fleet.data?.find(t=>t.id===chosenVehicles[slot.key]);
                return <div key={slot.key} className={cn("rounded-xl border p-3.5 transition-colors",selected?"border-accent/30 bg-accent/5":"border-border bg-surface")}>
                  <Field label={`${slot.name} · Load ${slot.index}`}>
                    <NativeSelect aria-label={`Truck for ${slot.name} load ${slot.index}`} value={chosenVehicles[slot.key]??''} onChange={e=>setChosenVehicles(old=>({...old,[slot.key]:e.target.value}))}>
                      <option value="">Assign later</option>
                      {chosenVehicles[slot.key]&&!selected?<option value={chosenVehicles[slot.key]} disabled>Truck unavailable — choose another</option>:null}
                      {(fleet.data??[]).filter(t=>eligible(slot,t)).map(t=><option key={t.id} value={t.id} disabled={plannedTrucks.some(p=>p.truckId===t.id&&!(p.sku===slot.sku&&p.loadIndex===slot.index))}>{t.reg_no}{t.driver_name?` · ${t.driver_name}`:''} · {t.capacity_t} t</option>)}
                    </NativeSelect>
                  </Field>
                  {selected?<p className="mt-2 text-xs text-muted">{selected.driver_name??'Driver not yet assigned'}{selected.driver_phone?` · ${selected.driver_phone}`:''}{!eligible(slot,selected)?' · Choose a suitable truck for this load.':''}</p>:null}
                </div>;
              })}
              {!fleet.data?.length?<p className="text-xs text-muted">No saved trucks yet.</p>:null}
              {!vehicleChoicesValid?<p role="alert" className="text-sm text-bad">Choose a different, suitable saved truck for each selected load.</p>:null}
            </div>}
          </div>}
        </section>

        {mode === 'portal' && siteId && collection === 'DELIVERY' ? <button type="button" className="justify-self-start text-xs font-medium text-accent-ink" disabled={prefs.save.isPending} onClick={() => prefs.save.mutate({ key:'preferredSite', value:siteId })}>{prefs.data?.preferredSite === siteId ? '✓ Preferred delivery site' : 'Use this site by default'}</button> : null}
        <section aria-labelledby="when" className="grid gap-3">
          <StepTitle id="when" n={3} title={collection === "DELIVERY" ? "When should it arrive?" : "When will you collect?"} />
          {!days.data ? <Skeleton className="h-20" /> : (
            <div className="-mx-1 flex snap-x gap-2 overflow-x-auto px-1 pb-2 scrollbar-thin" role="radiogroup" aria-label="Day">
              {days.data.slice(0, 15).map((d) => {
                const dt = new Date(`${d.date}T12:00:00Z`);
                const full = d.level === "full";
                return (
                  <button key={d.date} type="button" role="radio" aria-checked={date === d.date} onClick={() => setDate(d.date)}
                    title={`${d.booked} of ${d.capacity} truck slots booked`} aria-label={`${d.date}, ${d.level}, ${Math.max(0,d.capacity-d.booked)} slots available`}
                    className={cn("grid w-[68px] shrink-0 snap-start justify-items-center gap-0.5 rounded-xl border bg-surface px-2 py-2.5 transition-[border,box-shadow]",
                      date === d.date ? "border-accent ring-2 ring-accent/20" : "border-border hover:border-border-strong", full && "opacity-60")}>
                    <span className="text-[11px] font-semibold uppercase tracking-wide text-faint">{dt.toLocaleDateString("en-GB", { weekday: "short", timeZone: "Africa/Accra" })}</span>
                    <span className="text-[19px] font-semibold leading-none text-ink tabular">{dt.getUTCDate()}</span>
                    <span className="text-[11px] text-muted">{dt.toLocaleDateString("en-GB", { month: "short", timeZone: "Africa/Accra" })}</span>
                    <span className={cn("mt-1 h-1 w-6 rounded-full", d.level === "open" ? "bg-good" : d.level === "busy" ? "bg-warn" : "bg-bad")} aria-label={d.level} />
                  </button>
                );
              })}
            </div>
          )}
          <p className="flex flex-wrap gap-x-4 gap-y-1 text-[11.5px] text-faint">
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-good" />Open</span>
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-warn" />Busy</span>
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-bad" />Full: may move to the next open day</span>
          </p>
        </section>

        <section aria-labelledby="pay" className="grid gap-3">
          <StepTitle id="pay" n={4} title={retailer ? "Anything else?" : "How will you pay?"} hint={retailer ? `${retailer.distributor} pays Golden Cement for this order from their account.` : undefined} />
          {retailer ? null : <div className="grid gap-2.5 sm:grid-cols-[repeat(auto-fit,minmax(150px,1fr))]" role="radiogroup" aria-label="Payment">
            {methods.map((m) => (
              <button key={m} type="button" role="radio" aria-checked={payment === m} onClick={() => setPayment(m)}
                className={cn("rounded-xl border bg-surface px-3.5 py-3 text-left text-[13px] font-medium transition-[border,box-shadow]",
                  payment === m ? "border-accent text-ink ring-2 ring-accent/20" : "border-border text-fg hover:border-border-strong")}>
                {PAYMENT_LABEL[m] ?? m}
                {m === "WALLET" && walletFree !== null ? <span className="mt-0.5 block text-[11.5px] font-normal tabular text-muted">{money(walletFree)} ready</span> : null}
              </button>
            ))}
          </div>}
          <Field label="Notes for the plant (optional)">
            <Textarea rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={500} placeholder={retailer ? "Gate times, who will collect, anything your distributor should know" : "Gate times, who will collect, anything we should know"} />
          </Field>
        </section>
      </div>

      <aside className="min-w-0 lg:sticky lg:top-[96px]">
        <Card className="overflow-hidden">
          <div className="border-b border-border bg-surface-2 px-5 py-3.5">
            <p className="text-[11px] font-semibold uppercase tracking-[0.14em] text-faint">{edit ? `Changing ${edit.order.orderNo}` : "Your order"}</p>
          </div>
          <div className="grid gap-4 p-5">
            {!lines.length ? (
              <p className="text-[13px] text-muted">{priced ? "Add a truckload to see the price." : "Add a truckload to see what it weighs."}</p>
            ) : (
              <>
                <ul className="grid gap-2.5">
                  {(quote.data?.lines ?? lines.map((l) => ({ sku: l.sku, description: catalog.data?.find((c) => c.sku === l.sku)?.name ?? l.sku, quantity: String(l.quantity), uom: catalog.data?.find((c) => c.sku === l.sku)?.uom ?? "BAG", net: "", kind: "PRODUCT" }))).map((l) => (
                    <li key={l.sku} className="flex items-start justify-between gap-3 text-[13px]">
                      <span className="min-w-0"><span className="block truncate font-medium text-fg">{l.description}</span>
                        <span className="text-[12px] text-muted">{l.kind === "DELIVERY" ? `${qty(l.quantity, "TONNE")} delivered` : qty(l.quantity, l.uom)}</span></span>
                      {priced ? <span className="shrink-0 tabular text-fg">{l.net ? money(l.net) : "…"}</span> : null}
                    </li>
                  ))}
                </ul>
                {!priced ? (
                  <div className="grid gap-1 border-t border-border pt-3 text-[13px]">
                    <div className="flex items-end justify-between">
                      <span className="font-semibold text-ink">Load</span>
                      <span className={cn("text-[24px] font-semibold leading-none tabular text-ink", quote.isFetching && "opacity-60")}>{quote.data ? `${toNumber(quote.data.tonnes).toLocaleString("en-GH")} t` : "…"}</span>
                    </div>
                    {quote.data ? <p className="text-right text-[12px] text-faint">{truckCount(quote.data.trucks)}</p> : null}
                  </div>
                ) : <div className="grid gap-1.5 border-t border-border pt-3 text-[13px]">
                  <div className="flex justify-between text-muted"><span>Before tax</span><span className="tabular">{quote.data ? money(quote.data.net) : "…"}</span></div>
                  <div className="flex justify-between text-muted"><span>VAT and levies</span><span className="tabular">{quote.data ? money(quote.data.tax) : "…"}</span></div>
                  <div className="mt-1 flex items-end justify-between">
                    <span className="font-semibold text-ink">Total</span>
                    <span className={cn("text-[24px] font-semibold leading-none tabular text-ink", quote.isFetching && "opacity-60")}>{quote.data ? money(quote.data.total) : "…"}</span>
                  </div>
                  {quote.data ? <p className="text-right text-[12px] text-faint">{toNumber(quote.data.tonnes).toLocaleString("en-GH")} t · {truckCount(quote.data.trucks)}</p> : null}
                </div>}
              </>
            )}
            {quote.error ? <p className="flex gap-2 rounded-lg bg-bad-soft px-3 py-2 text-[12.5px] text-bad"><CircleAlert className="mt-0.5 size-4 shrink-0" />{quote.error.problem.detail ?? quote.error.message}</p> : null}

            {walletFree !== null && payment !== "CREDIT" && lines.length && quote.data ? (
              <div className={cn("rounded-lg px-3 py-2.5 text-[12.5px]", walletFree >= total ? "bg-good-soft text-good" : walletFree > 0 ? "bg-accent-soft text-accent-ink" : "bg-surface-2 text-muted")}>
                <p className="flex items-center gap-1.5 font-semibold"><Wallet className="size-3.5 shrink-0" />Ready in your wallet: {money(walletFree)}</p>
                <p className="mt-0.5 opacity-90">{walletFree >= total
                  ? `It pays all of this on approval. ${money(walletFree - total)} stays in the wallet.`
                  : walletFree > 0 ? `It pays ${money(walletFree)} on approval; pay the other ${money(total - walletFree)} by bank or mobile money.`
                    : "Empty. Pay by bank or mobile money once approved."}</p>
              </div>
            ) : position && lines.length ? (
              <div className={cn("rounded-lg px-3 py-2.5 text-[12.5px]", short > 0 ? "bg-warn-soft text-warn" : "bg-good-soft text-good")}>
                <p className="font-semibold">{position.accountType === "ACCOUNT" ? "Credit available" : "Paid in, not yet used"}: {money(Math.max(0, available ?? 0))}</p>
                <p className="mt-0.5 opacity-90">{short > 0
                  ? position.accountType === "ACCOUNT"
                    ? `This order is ${money(short)} over. Once approved it waits for a payment or a credit decision from finance.`
                    : `Pay in ${money(short)} more and the order is confirmed as soon as it arrives.`
                  : `This order is covered. ${money(Math.max(0,(available ?? 0)-total))} would remain available.`}</p>
                {payment === "CREDIT" && walletFree !== null && total > 0 && walletFree >= total && methods.includes("WALLET") ? (
                  <button type="button" onClick={() => setPayment("WALLET")} className="mt-1.5 inline-flex items-center gap-1.5 font-semibold text-accent-ink underline-offset-2 hover:underline">
                    <Wallet className="size-3.5" />Your wallet has {money(walletFree)} ready: pay from it instead
                  </button>
                ) : null}
              </div>
            ) : null}

            <p className="flex items-start gap-2 text-[12px] text-faint"><ShieldCheck className="mt-0.5 size-3.5 shrink-0" />
              {toDistributor ? `${retailer!.distributor} approves it first.`
                : editingAfterApproval ? "Changes go back to the sales manager for approval." : "Prices are held for 7 days."}</p>

            <div className="grid gap-2">
              {!edit || ["DRAFT", "RETURNED"].includes(edit.order.status) ? (
                <>
                  <Button variant="primary" size="lg" disabled={!ready || !!quote.error || quote.isFetching || !quote.data} loading={save.isPending && save.variables === true} onClick={() => mode === "portal" ? setReview(true) : save.mutate(true)}>
                    <Send />{sendLabel}
                  </Button>
                  <Button disabled={!ready} loading={save.isPending && save.variables === false} onClick={() => save.mutate(false)}>Save as draft</Button>
                </>
              ) : (
                <Button variant="primary" size="lg" disabled={!ready || !!quote.error || quote.isFetching || !quote.data} loading={save.isPending} onClick={() => mode === "portal" ? setReview(true) : save.mutate(false)}>
                  <Send />Save and send again
                </Button>
              )}
              {orderPage ? (
                <Button variant="ghost" asChild>
                  <Link href={orderPage} onClick={dropEdits}><X />Cancel</Link>
                </Button>
              ) : null}
            </div>
          </div>
        </Card>
        {date ? <p className="mt-3 flex items-center justify-center gap-1.5 text-[12px] text-faint"><CalendarDays className="size-3.5" />{shortDay(date)}</p> : null}
      </aside>
      <Dialog open={review} onOpenChange={setReview} title="Review your order" description={toDistributor ? `Sends to ${retailer!.distributor} for approval.` : "Sends to the sales manager for approval."}
        footer={<><Button variant="ghost" onClick={() => setReview(false)}>Keep editing</Button><Button variant="primary" disabled={!ready || quote.isFetching || !!quote.error || !quote.data} loading={save.isPending} onClick={() => save.mutate(!edit || ['DRAFT','RETURNED'].includes(edit.order.status))}><Send />Confirm and send</Button></>}>
        <dl className="grid gap-4 text-sm"><div><dt className="text-muted">Load</dt><dd className="mt-1 text-ink">{quote.data ? `${number(quote.data.tonnes)} t · ${truckCount(quote.data.trucks)}` : 'Calculating…'}</dd></div><div><dt className="text-muted">Day & destination</dt><dd className="mt-1 text-ink">{shortDay(date)} · {collection === 'PICKUP' ? 'Collect at Tsopoli' : sites.data?.find(s => s.id === siteId)?.name}</dd></div><div><dt className="text-muted">Trucks</dt><dd className="mt-1 text-ink">{plannedTrucks.length?plannedTrucks.map(p=>fleet.data?.find(t=>t.id===p.truckId)?.reg_no).join(', '):'Assign later'}{plannedTrucks.length>0&&plannedTrucks.length<loadSlots.length?` · ${loadSlots.length-plannedTrucks.length} to assign later`:''}</dd></div>{retailer ? <div><dt className="text-muted">Paid by</dt><dd className="mt-1 text-ink">{retailer.distributor}</dd></div> : <div><dt className="text-muted">Payment</dt><dd className="mt-1 text-ink">{PAYMENT_LABEL[payment]}</dd></div>}{priced ? <div className="border-t border-border pt-4"><dt className="text-muted">Total including tax</dt><dd className="mt-1 text-2xl font-semibold text-ink">{quote.data ? money(quote.data.total) : '…'}</dd></div> : null}</dl>
      </Dialog>
    </div>
  );
}

function StepTitle({ id, n, title, hint }: { id: string; n: number; title: string; hint?: string }) {
  return (
    <div className="flex items-start gap-3">
      <span className="grid size-7 shrink-0 place-items-center rounded-full bg-accent-soft text-[12.5px] font-semibold text-accent-ink tabular" aria-hidden>{n}</span>
      <div>
        <h2 id={id} className="text-[16px] font-semibold text-ink">{title}</h2>
        {hint ? <p className="text-[12.5px] text-muted">{hint}</p> : null}
      </div>
    </div>
  );
}

function ProductCard({ item, trucks, priced = true, onChange }: { item: CatalogItem; trucks: number; priced?: boolean; onChange: (n: number) => void }) {
  const bulk = item.category === "CEMENT_BULK";
  const per = toNumber(item.perTruck);
  const perTruckValue = toNumber(item.unitPrice) * per * (1 + toNumber(item.taxRate));
  return (
    <div className={cn("portal-product grid gap-3 rounded-xl border bg-surface p-4 shadow-card transition-[border,box-shadow]", trucks > 0 ? "border-accent ring-2 ring-accent/15" : "border-border")}>
      <div className="portal-product-art"><TruckArt bulk={bulk} /></div>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-[11px] font-semibold uppercase tracking-[0.12em] text-faint">{bulk ? "Bulk" : "50 kg bags"}</p>
          <p className="mt-0.5 font-semibold leading-snug text-ink">{item.name}</p>
          <StockBadge word={item.stock} />
        </div>
        <span className={cn("grid size-9 shrink-0 place-items-center rounded-lg", bulk ? "bg-violet-soft text-violet" : "bg-accent-soft text-accent-ink")}>
          {bulk ? <Factory className="size-4" /> : <PackageOpen className="size-4" />}
        </span>
      </div>
      <div className="flex items-baseline justify-between gap-2 text-[13px]">
        {priced ? <span className="text-muted"><span className="font-semibold text-fg tabular">{money(item.unitPrice)}</span> per {bulk ? "tonne" : "bag"}</span>
          : <span className="text-muted">{bulk ? "Loose, by the tonne" : `${toNumber(item.kgPerUnit ?? 50)} kg a bag`}</span>}
        <span className="text-[12px] text-faint">{qty(per, item.uom)} a truck</span>
      </div>
      <div className="flex items-center justify-between gap-3 border-t border-border pt-3">
        <div className="flex items-center gap-1">
          <Button size="icon-sm" variant="secondary" aria-label={`One truck fewer of ${item.name}`} disabled={trucks === 0} onClick={() => onChange(trucks - 1)}><Minus /></Button>
          <span className="w-10 text-center text-[17px] font-semibold tabular text-ink" aria-live="polite">{Number(trucks.toFixed(3))}</span>
          <Button size="icon-sm" variant={trucks ? "primary" : "secondary"} aria-label={`One more truck of ${item.name}`} onClick={() => onChange(trucks + 1)}><Plus /></Button>
          <span className="ml-1.5 text-[12.5px] text-muted">{trucks === 1 ? "truck" : "trucks"}</span>
        </div>
        {priced ? <span className="text-right text-[12px] text-muted">{trucks ? <><span className="block font-medium text-fg">{qty(trucks * per, item.uom)}</span>≈ {money(perTruckValue * trucks, { decimals: false })}</> : <>≈ {money(perTruckValue, { decimals: false })} a truck</>}</span>
          : <span className="text-right text-[12px] text-muted">{trucks ? <span className="block font-medium text-fg">{qty(trucks * per, item.uom)}</span> : null}{item.uom === "TONNE" ? null : `${tonnesOf(item, trucks || 1)} t${trucks ? "" : " a truck"}`}</span>}
      </div>
    </div>
  );
}

const STOCK: Record<StockWord, { label: string; tone: "good" | "warn" | "accent"; hint: string }> = {
  AVAILABLE: { label: "In stock", tone: "good", hint: "Ready in the store" },
  LIMITED: { label: "Limited stock", tone: "warn", hint: "Running low: order early" },
  MADE_TO_ORDER: { label: "Made to order", tone: "accent", hint: "The plant makes it before it loads; the loading day may move" },
};

/** In stock, limited or made to order: what distributors and retailers see instead of quantities. */
function StockBadge({ word }: { word: StockWord | null | undefined }) {
  const s = word ? STOCK[word] : null;
  if (!s) return null;
  return <span className="mt-1.5 inline-flex" title={s.hint}><Badge tone={s.tone}>{s.label}</Badge></span>;
}

function tonnesOf(item: CatalogItem, trucks: number) {
  const per = toNumber(item.perTruck) * trucks;
  const t = item.uom === "TONNE" ? per : per * toNumber(item.kgPerUnit ?? 50) / 1000;
  return Number(t.toFixed(2)).toLocaleString("en-GH");
}

function usePortalPreferencesForForm(mode: Mode) {
  const query = useApi<PortalPreferences>(mode === 'portal' ? '/api/v1/portal/preferences' : null);
  const save = useAction((change: { key: keyof PortalPreferences; value: unknown }) => api<PortalPreferences>(`/api/v1/portal/preferences/${change.key}`, {method:'PUT',body:{value:change.value}}),{invalidate:['/api/v1/portal/preferences']});
  return {...query,save};
}

function initialTruckChoices(seed:OrderDetail|null):Record<string,string>{
  const result=Object.fromEntries((seed?.plannedTrucks??[]).map(p=>[`${p.sku}:${p.loadIndex}`,p.truckId]));
  const indices:Record<string,number>={};
  for(const slip of [...(seed?.slips??[])].filter(s=>s.status!=='CANCELLED').sort((a,b)=>a.truckSeq-b.truckSeq)){
    const index=(indices[slip.sku]??0)+1;indices[slip.sku]=index;
    if(slip.truckId)result[`${slip.sku}:${index}`]=slip.truckId;else delete result[`${slip.sku}:${index}`];
  }
  return result;
}
