"use client";

import { Badge, Button, Card, cn, EmptyState, Field, money, NativeSelect, number, Segmented, Skeleton, Input, Textarea, toNumber } from "@pms/ui";
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, Check, CalendarDays, CircleAlert, Factory, MapPin, PackageOpen, Send, ShieldCheck, Truck, Wallet, X } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import * as React from "react";
import { BulkTanker } from "@/components/sales/bulk-tanker";
import { CementBag } from "@/components/sales/cement-bag";
import { CompanyTransportPanel, matchLoads } from "@/components/sales/company-transport";
import { OrderReadyDialog, OrderReviewDialog, type OrderSection, type ReadyStep, type ReviewTruck } from "@/components/sales/order-review";
import { DistributorSearch, type DistributorOption } from "@/components/sales/distributor-search";
import { DayModeSwitch, DEFAULT_TRUCK_DAY_SPREAD, dayMap, dayProblem, daysRange, spreadOut, TruckDayRows } from "@/components/sales/truck-days";
import { SiteModeSwitch, siteMap, sitesSpread, TruckSiteRows } from "@/components/sales/truck-sites";
import { type BagPlan, fewestTankers, loadsText, planBags, tankerLoads } from "@/lib/truck-loads";
import { useMe } from "@/lib/me";
import { type PortalPreferences } from "@/lib/portal";
import { api, ApiError, isSigningOut, useAction, useApi } from "@/lib/api";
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
  /** What to start with, by product (the stock page's reorder): a quantity, or a number of full trucks. */
  start?: Record<string, { quantity?: number; trucks?: number }> | null;
  accountType: string | null;
  position: Position | null;
  /** Staff: the distributor picker. */
  onCustomerChange?: (id: string) => void;
  customers?: DistributorOption[];
  /** Portal: a retailer ordering through their distributor (no prices unless shown, no payment step). */
  retailer?: { distributor: string; pricesVisible: boolean } | null;
}) {
  const router = useRouter();
  const me = useMe();
  const prefs = usePortalPreferencesForForm(mode);
  const [review, setReview] = React.useState(false);
  const [completionOpen, setCompletionOpen] = React.useState(false);
  const [completionDismissed, setCompletionDismissed] = React.useState(false);
  const [visited, setVisited] = React.useState<Record<string, boolean>>({});
  const markVisited = (section: string) => setVisited(old => old[section] ? old : { ...old, [section]: true });
  const [draftReady, setDraftReady] = React.useState(false);
  const [recovered, setRecovered] = React.useState(false);
  const [draftSaved, setDraftSaved] = React.useState(false);
  const draftKey = mode === "portal" ? `golden-draft:${me.id}:${customerId}:${edit?.order.id ?? from?.order.id ?? "new"}` : null;
  const base = mode === "portal" ? "/api/v1/portal" : "/api/v1/sales";
  const catalog = useApi<CatalogItem[]>(customerId ? (mode === "portal" ? `${base}/catalog` : `${base}/catalog`) : null, mode === "staff" && customerId ? { customerId } : undefined);
  const sites = useApi<Site[]>(customerId ? (mode === "portal" ? `${base}/sites` : `${base}/distributors/${customerId}/sites`) : null);
  // Distributors pick their own trucks; sales staff don't, so their form never loads a fleet.
  const fleet = useApi<SavedTruck[]>(customerId && mode === "portal" ? `${base}/trucks` : null);
  const companyVehicles = useApi<{ regNo: string; kind: string; capacityT: string }[]>(mode === 'portal' ? `${base}/company-vehicles` : null, undefined, { refetchInterval: 30000 });
  const days = useApi<Day[]>(`${base}/availability`, { days: 21 });

  const seed = edit ?? from ?? null;
  const [transportSource, setTransportSource] = React.useState<'OWN' | 'COMPANY'>(seed?.order.transportSource ?? 'OWN');
  const [chosenVehicles, setChosenVehicles] = React.useState<Record<string,string>>(() => initialTruckChoices(edit ?? from ?? null));
  /** Bagged cement: bags, by product. */
  const [amounts, setAmounts] = React.useState<Record<string, number>>({});
  /** Bulk cement: tankers by size (tonnes), by product. */
  const [tankers, setTankers] = React.useState<Record<string, Record<string, number>>>({});
  const [collection, setCollection] = React.useState<"PICKUP" | "DELIVERY">(seed?.order.collection ?? "PICKUP");
  const [siteId, setSiteId] = React.useState<string | null>(seed?.order.siteId ?? null);
  /** A site for each truck instead of one site for all; the sites by truck ("sku:n"). */
  const [perTruckSite, setPerTruckSite] = React.useState<boolean>(() => sitesSpread(seed?.loadSites));
  const [slotSites, setSlotSites] = React.useState<Record<string, string>>(() => sitesSpread(seed?.loadSites) ? siteMap(seed?.loadSites) : {});
  const [date, setDate] = React.useState<string>(edit?.order.requestedDate ?? "");
  /** A day for each truck instead of one day for all; the days by truck ("sku:n"). */
  const [perTruck, setPerTruck] = React.useState<boolean>(() => spreadOut(edit?.loadDays));
  const [slotDays, setSlotDays] = React.useState<Record<string, string>>(() => spreadOut(edit?.loadDays) ? dayMap(edit?.loadDays) : {});
  const [payment, setPayment] = React.useState<string>(seed?.order.paymentMethod ?? "");
  const [notes, setNotes] = React.useState<string>(edit?.order.notes ?? "");

  // Start from the order being changed or copied, once the catalogue (with the truck sizes) is known.
  const seeded = React.useRef(false);
  React.useEffect(() => {
    if (seeded.current || !catalog.data || (!seed && !start)) return;
    seeded.current = true;
    const bags: Record<string, number> = {}, tanks: Record<string, Record<string, number>> = {};
    if (!seed && start) {
      for (const [sku, want] of Object.entries(start)) {
        const c = catalog.data.find((x) => x.sku === sku);
        if (!c) continue;
        const per = toNumber(c.perTruck);
        const quantity = want.quantity ?? (want.trucks ?? 1) * per;
        if (c.uom === "BAG") bags[sku] = Math.max(Math.round(quantity), Math.round(toNumber(c.leastPerTruck ?? per)));
        else tanks[sku] = fewestTankers(quantity, sizesOf(c)) ?? { [String(per)]: Math.max(1, Math.round(quantity / per)) };
      }
    }
    for (const l of seed?.lines.filter((x) => x.kind === "PRODUCT") ?? []) {
      if (l.uom === "BAG") { bags[l.sku] = Math.round(toNumber(l.quantity)); continue; }
      const loads = (l.loads ?? []).map(toNumber);
      const counts: Record<string, number> = {};
      for (const t of loads.length ? loads : [toNumber(l.quantity)]) counts[String(t)] = (counts[String(t)] ?? 0) + 1;
      tanks[l.sku] = counts;
    }
    setAmounts(bags);
    setTankers(tanks);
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
        // Drafts from before trucks of 800-1,000 bags (v1, counted in 600-bag trucks) keep everything but the products.
        if (d && typeof d === 'object' && (d.v === 2 || (d.trucks && typeof d.trucks === 'object'))) {
          if (d.v === 2 && d.amounts && typeof d.amounts === 'object' && !Array.isArray(d.amounts)) {
            setAmounts(Object.fromEntries(Object.entries(d.amounts).filter(([sku, n]) => sku.length < 80 && typeof n === 'number' && Number.isInteger(n) && n > 0 && n <= 200000)) as Record<string, number>);
          }
          if (d.v === 2 && d.tankers && typeof d.tankers === 'object' && !Array.isArray(d.tankers)) {
            setTankers(Object.fromEntries(Object.entries(d.tankers).filter(([sku, c]) => sku.length < 80 && c && typeof c === 'object' && !Array.isArray(c))
              .map(([sku, c]) => [sku, Object.fromEntries(Object.entries(c as Record<string, unknown>).filter(([size, n]) => Number(size) > 0 && typeof n === 'number' && Number.isInteger(n) && n >= 0 && n <= 200))])) as Record<string, Record<string, number>>);
          }
          seeded.current = true;
          if (['OWN','COMPANY'].includes(d.transportSource)) setTransportSource(d.transportSource);
          if (['PICKUP','DELIVERY'].includes(d.collection)) setCollection(d.collection);
          if (typeof d.siteId === 'string' || d.siteId === null) setSiteId(d.siteId);
          if (typeof d.date === 'string') setDate(d.date);
          if (typeof d.perTruck === 'boolean') setPerTruck(d.perTruck);
          if (typeof d.perTruckSite === 'boolean') setPerTruckSite(d.perTruckSite);
          if (d.slotSites && typeof d.slotSites === 'object' && !Array.isArray(d.slotSites)) setSlotSites(Object.fromEntries(Object.entries(d.slotSites).slice(0, 200).filter(([key, value]) => key.length < 160 && typeof value === 'string' && value.length < 80)) as Record<string, string>);
          if (d.slotDays && typeof d.slotDays === 'object' && !Array.isArray(d.slotDays)) setSlotDays(Object.fromEntries(Object.entries(d.slotDays).slice(0, 200).filter(([key, value]) => key.length < 160 && typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value))) as Record<string, string>);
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
      // Not once sign-out has wiped the draft: a save still waiting would bring it back.
      if (leaving.current || isSigningOut()) return;
      try {
        const any = Object.values(amounts).some(n => n > 0) || Object.values(tankers).some(c => Object.values(c).some(n => n > 0));
        if (!any && !notes) { localStorage.removeItem(draftKey); setDraftSaved(false); return; }
        localStorage.setItem(draftKey, JSON.stringify({ v: 2, amounts, tankers, transportSource, collection, siteId, date, payment, notes, chosenVehicles, perTruck, slotDays, perTruckSite, slotSites }));
        setDraftSaved(true);
      } catch { setDraftSaved(false); }
    },500);
    return () => clearTimeout(timer);
  },[draftKey,draftReady,amounts,tankers,transportSource,collection,siteId,date,payment,notes,chosenVehicles,perTruck,slotDays,perTruckSite,slotSites]);
  const appliedPreference = React.useRef(false);
  React.useEffect(() => {
    if (mode !== 'portal' || !draftReady || recovered || seed || !prefs.data || !sites.data || appliedPreference.current) return;
    appliedPreference.current = true;
    if (prefs.data.preferredSite && sites.data?.some(s => s.id === prefs.data?.preferredSite)) setSiteId(prefs.data.preferredSite);
  },[mode,draftReady,recovered,seed,prefs.data,sites.data]);

  // Each product's trucks, worked out as the server will: bags shared evenly, bulk in the tankers chosen.
  const plans: Record<string, BagPlan> = Object.fromEntries((catalog.data ?? []).map((c) => [c.sku, c.uom === "BAG"
    ? planBags(amounts[c.sku] ?? 0, toNumber(c.leastPerTruck ?? c.perTruck), toNumber(c.perTruck))
    : { ok: true as const, loads: tankerLoads(tankers[c.sku] ?? {}) }]));
  const plansValid = Object.values(plans).every((p) => p.ok);
  const lines = (catalog.data ?? []).flatMap((c) => {
    const p = plans[c.sku];
    if (!p?.ok || !p.loads.length) return [];
    return c.uom === "BAG" ? [{ sku: c.sku, quantity: amounts[c.sku] }] : [{ sku: c.sku, quantity: p.loads.reduce((a, b) => a + b, 0), loads: p.loads }];
  });
  const loadSlots = (catalog.data ?? []).flatMap((item) => {
    const p = plans[item.sku];
    if (!p?.ok) return [];
    return p.loads.map((load, i) => ({ sku: item.sku, index: i + 1, key: `${item.sku}:${i + 1}`, name: item.name, kind: item.uom === 'TONNE' ? 'TANKER' : 'FLATBED',
      quantity: load, uom: item.uom, tonnes: item.uom === 'TONNE' ? load : load * toNumber(item.kgPerUnit ?? 50) / 1000 }));
  });
  const eligible=(slot:typeof loadSlots[number],truck:SavedTruck)=>truck.kind===slot.kind&&toNumber(truck.capacity_t)>=slot.tonnes;
  // Company transport is requested for dispatch; distributor-owned selections stay separate.
  const plannedTrucks=mode!=='portal'||transportSource==='COMPANY'?[]:loadSlots.filter(s=>!!chosenVehicles[s.key]).map(s=>({sku:s.sku,loadIndex:s.index,truckId:chosenVehicles[s.key]}));
  const vehicleChoicesValid=mode!=='portal'||transportSource==='COMPANY'||plannedTrucks.length===new Set(plannedTrucks.map(s=>s.truckId)).size && loadSlots.every(s=>!chosenVehicles[s.key]||fleet.data?.some(t=>t.id===chosenVehicles[s.key]&&eligible(s,t)));
  const companyCapacity = [...matchLoads(loadSlots.map((slot, i) => ({ key: slot.key, n: i + 1, name: slot.name, load: "", kind: slot.kind, tonnes: slot.tonnes })),
    companyVehicles.data ?? []).values()].every((v) => !!v);
  const chooseTransport = (source: 'OWN' | 'COMPANY') => { setTransportSource(source); if (source === 'COMPANY') setCollection('DELIVERY'); };
  React.useEffect(() => { if (transportSource === 'COMPANY') setCollection('DELIVERY'); }, [transportSource]);
  // Trucks on different days: each truck's day, the first being the order's day. One truck, or one day: everything on {date}.
  const eachDay = perTruck && loadSlots.length > 1;
  const dayOfSlot = (key: string) => slotDays[key] || date;
  const truckDays = eachDay ? loadSlots.map((s) => ({ sku: s.sku, loadIndex: s.index, day: dayOfSlot(s.key) })) : [];
  const firstDay = eachDay ? truckDays.map((d) => d.day).filter(Boolean).sort()[0] ?? date : date;
  const daySpread = edit?.truckDaySpread ?? DEFAULT_TRUCK_DAY_SPREAD;
  const daysWrong = eachDay ? dayProblem(truckDays.map((d) => d.day), daySpread, days.data?.[0]?.date ?? firstDay) : null;
  // A delivery order's trucks to different sites: each truck's site, the first being the order's site.
  const eachSite = collection === "DELIVERY" && perTruckSite && loadSlots.length > 1 && (sites.data?.length ?? 0) > 1;
  const siteOfSlot = (key: string) => (slotSites[key] && sites.data?.some((s) => s.id === slotSites[key]) ? slotSites[key] : siteId) ?? "";
  const truckSites = eachSite ? loadSlots.map((s) => ({ sku: s.sku, loadIndex: s.index, siteId: siteOfSlot(s.key) })) : [];
  const mainSite = eachSite ? truckSites[0]?.siteId || siteId : siteId;
  const input: OrderInput = {
    customerId: mode === "staff" ? customerId : undefined, lines, collection, siteId: collection === "DELIVERY" ? mainSite : null,
    loadSites: eachSite ? truckSites : undefined, transportSource,
    requestedDate: firstDay, loadDays: eachDay ? truckDays : undefined, paymentMethod: retailer ? (seed?.order.paymentMethod ?? null) : payment || null, notes: notes.trim() || null, plannedTrucks: mode === "portal" ? plannedTrucks : undefined,
  };
  const ready = (mode !== 'portal' || transportSource !== 'COMPANY' || (!!companyVehicles.data && !companyVehicles.error && companyCapacity)) && plansValid && vehicleChoicesValid && !!customerId && lines.length > 0 && !!firstDay && !daysWrong
    && (collection === "PICKUP" || (!!mainSite && (!eachSite || truckSites.every((t) => !!t.siteId))));
  const quote = useQuery<Priced, ApiError>({
    queryKey: ["quote", base, JSON.stringify({ ...input, notes: null, plannedTrucks: undefined, loadDays: undefined })],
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

  const reviewReady = ready && (!!retailer || !!payment) && !!quote.data && !quote.error && !quote.isFetching;
  const completionKey = JSON.stringify(input);
  React.useEffect(() => {
    if (mode !== 'portal' || !reviewReady || review || completionDismissed || !visited.where || !visited.when || (!retailer && !visited.pay)) return;
    const timer = window.setTimeout(() => setCompletionOpen(true), 900);
    return () => window.clearTimeout(timer);
  }, [mode, reviewReady, review, completionDismissed, visited, retailer, completionKey]);
  React.useEffect(() => { if (!reviewReady) setCompletionOpen(false); }, [reviewReady]);
  const keepEditing = () => { setCompletionOpen(false); setReview(false); setCompletionDismissed(true); };
  const viewOrder = () => { setCompletionOpen(false); setCompletionDismissed(true); setReview(true); };
  // Back to one part of the form from either window: close it, bring the part into view and mark it briefly.
  const focusSection = (section: OrderSection) => {
    const el = document.getElementById(section)?.closest("section");
    if (!el) return;
    el.scrollIntoView({ behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "instant" : "smooth", block: "start" });
    el.classList.remove("order-section-flash"); void el.offsetWidth; el.classList.add("order-section-flash");
    window.setTimeout(() => el.classList.remove("order-section-flash"), 1800);
  };
  const jumpTo = (section: OrderSection) => { keepEditing(); window.setTimeout(() => focusSection(section), 220); };
  const siteName = (id: string | null | undefined) => sites.data?.find((s) => s.id === id)?.name ?? "Delivery site";
  const reviewTrucks: ReviewTruck[] = loadSlots.map((slot, i) => {
    const company = transportSource === "COMPANY";
    const registration = company ? null : fleet.data?.find((t) => t.id === chosenVehicles[slot.key])?.reg_no ?? null;
    return {
      key: slot.key, n: i + 1, sku: slot.sku, product: slot.name, load: qty(slot.quantity, slot.uom), tonnes: slot.tonnes, bulk: slot.kind === "TANKER",
      day: shortDay(eachDay ? dayOfSlot(slot.key) : firstDay), atPlant: collection === "PICKUP",
      place: collection === "PICKUP" ? "Collect at Tsopoli" : siteName(eachSite ? siteOfSlot(slot.key) : siteId),
      vehicle: company ? "Golden Cement truck" : registration ?? "Truck to assign later", registration, company,
    };
  });
  const readySteps: ReadyStep[] = [
    { id: "what", label: "Products", icon: PackageOpen, detail: `${lines.length} ${lines.length === 1 ? "product" : "products"}${quote.data ? ` · ${number(quote.data.tonnes)} t` : ""}` },
    { id: "where", label: "Transport", icon: Truck, detail: transportSource === "COMPANY" ? `Company vehicles · ${eachSite ? `${truckSites.length} sites` : siteName(mainSite)}`
      : collection === "PICKUP" ? "Collect at Tsopoli" : `Delivery · ${eachSite ? `${truckSites.length} sites` : siteName(mainSite)}` },
    { id: "when", label: "Schedule", icon: CalendarDays, detail: eachDay ? daysRange(truckDays.map((d) => d.day)) : shortDay(firstDay) },
    { id: "pay", label: retailer ? "Paid by" : "Payment", icon: Wallet, detail: retailer ? retailer.distributor : PAYMENT_LABEL[payment] ?? "Choose how to pay" },
  ];

  if (mode === "staff" && !customerId) {
    return (
      <Card className="p-6">
        <Field label="Distributor" hint="Type the name or the distributor ID. The sales manager approves the order.">
          <DistributorSearch options={customers ?? []} value={null} onChange={(id) => onCustomerChange?.(id)} autoFocus />
        </Field>
      </Card>
    );
  }

  return (
    <div className={cn("grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_360px]", mode === "portal" && "portal-form portal-enter order-studio order-review-flow")}>
      {mode === 'portal' ? <header className="order-welcome"><div><h1>{edit ? `Change ${edit.order.orderNo}` : from ? 'Order again' : 'Place an order'}</h1><p>Choose your cement. Plan your transport. We’ll take it from here.</p></div><div className="order-welcome-icon" aria-hidden="true"><Truck /><span>{loadSlots.length ? truckCount(loadSlots.length) : 'Made for your business'}</span></div></header> : null}
      {mode === 'portal' ? <nav className="order-wayfinder" aria-label="Order sections">{[
        { id: 'what', label: 'Products', icon: PackageOpen, done: plansValid && lines.length > 0, detail: lines.length ? `${lines.length} selected` : 'Choose your cement' },
        { id: 'where', label: 'Transport', icon: Truck, done: lines.length > 0 && (collection === 'PICKUP' || !!mainSite) && (transportSource === 'OWN' || companyCapacity), detail: transportSource === 'COMPANY' ? 'Company vehicles' : 'Your vehicles' },
        { id: 'when', label: 'Schedule', icon: CalendarDays, done: !!firstDay && !daysWrong, detail: firstDay ? shortDay(firstDay) : 'Choose a day' },
        { id: 'pay', label: 'Payment', icon: Wallet, done: !!payment, detail: PAYMENT_LABEL[payment] ?? 'Choose how to pay' },
      ].map((step,i) => <button type="button" key={step.id} onClick={() => document.getElementById(step.id)?.closest('section')?.scrollIntoView({ behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth', block: 'start' })} data-complete={step.done}><span className="order-wayfinder-node">{step.done ? <Check /> : <step.icon />}</span><span><strong><small>0{i+1}</small>{step.label}</strong><span>{step.detail}</span></span><ArrowRight className="order-wayfinder-arrow" /></button>)}</nav> : null}
      <div className="order-main grid min-w-0 gap-6">
        {mode === 'portal' ? <div className="order-draft flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-surface p-4"><p className="text-xs text-muted" role="status">{recovered ? 'Unfinished order restored.' : draftSaved ? 'Draft saved on this device.' : 'Saved on this device as you go.'}</p>{(recovered || draftSaved) ? <Button size="sm" onClick={() => { setAmounts({}); setTankers({}); setChosenVehicles({}); setNotes(''); setRecovered(false); setDraftSaved(false); if (draftKey) try { localStorage.removeItem(draftKey); } catch {} }}>Clear local draft</Button> : null}</div> : null}
        {mode === "staff" && !edit ? (
          <Card className="p-5">
            <Field label="Distributor">
              <DistributorSearch options={customers ?? []} value={customerId} onChange={(id) => onCustomerChange?.(id)} />
            </Field>
          </Card>
        ) : null}

        <section aria-labelledby="what" className="order-section order-section-what grid gap-3">
          <StepTitle id="what" n={1} title="What do you need?" />
          {!catalog.data ? <div className="grid gap-3 sm:grid-cols-2"><Skeleton className="h-40" /><Skeleton className="h-40" /></div> : catalog.data.length === 0 ? (
            <EmptyState icon={<PackageOpen />} title="Nothing to order yet" />
          ) : (
            <div className="order-catalog grid gap-3 sm:grid-cols-2">
              {catalog.data.map((c) => c.uom === "BAG" ? (
                <BagCard key={c.sku} item={c} bags={amounts[c.sku] ?? 0} plan={plans[c.sku]} priced={c.unitPrice != null} quoted={quotedFor(quote.data, c.sku)}
                  onChange={(n) => setAmounts((a) => ({ ...a, [c.sku]: n }))} />
              ) : (
                <BulkCard key={c.sku} item={c} counts={tankers[c.sku] ?? {}} priced={c.unitPrice != null} quoted={quotedFor(quote.data, c.sku)}
                  onChange={(size, n) => setTankers((t) => ({ ...t, [c.sku]: { ...(t[c.sku] ?? {}), [size]: n } }))} />
              ))}
            </div>
          )}
        </section>

        <section onClickCapture={() => markVisited('where')} onChangeCapture={() => markVisited('where')} aria-labelledby="where" className="order-section order-section-where grid gap-3">
          <StepTitle id="where" n={2} title="Pickup or delivery?" />
          <Segmented value={collection} onChange={(v) => { setCollection(v); if (v === 'PICKUP') setTransportSource('OWN'); }} options={[
            { value: "PICKUP", label: <span className="inline-flex items-center gap-1.5"><Factory className="size-3.5" />Collect at Tsopoli</span> },
            { value: "DELIVERY", label: <span className="inline-flex items-center gap-1.5"><Truck className="size-3.5" />Deliver to a site</span> },
          ]} />
          {collection === "PICKUP" ? null : !sites.data ? <Skeleton className="h-20" /> : sites.data.length === 0 ? (
            <div className="rounded-xl border border-dashed border-border-strong p-4 text-[13px] text-muted">
              No delivery sites yet. {mode === "portal" ? <Link href="/portal/trucks?tab=sites" className="font-medium text-accent hover:underline">Add a site</Link> : "Add one on the distributor's page."}
            </div>
          ) : (
            <>
            {loadSlots.length > 1 && sites.data.length > 1 ? (
              <SiteModeSwitch className="justify-self-start" perTruck={eachSite} onChange={(each) => {
                // Start every truck at the site already chosen; the distributor then changes the ones going elsewhere.
                if (each) setSlotSites((old) => Object.fromEntries(loadSlots.map((s) => [s.key, old[s.key] || siteId || sites.data![0].id])));
                setPerTruckSite(each);
              }} />
            ) : null}
            {eachSite ? (
              <TruckSiteRows sites={sites.data}
                slots={loadSlots.map((s, i) => ({ key: s.key, label: `Truck ${i + 1}`, detail: `${s.name} · ${qty(s.quantity, s.uom)}` }))}
                values={Object.fromEntries(loadSlots.map((s) => [s.key, siteOfSlot(s.key)]))}
                onChange={(key, id) => setSlotSites((old) => ({ ...old, [key]: id }))} />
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
            </>
          )}
          {mode!=='portal'?(
            <div className="mt-5 flex items-start gap-3 border-t border-border pt-5 text-[13px] text-muted">
              <Truck className="mt-0.5 size-4 shrink-0 text-accent"/>
              <p><span className="font-semibold text-ink">{transportSource === 'COMPANY' ? 'Company vehicles requested. Dispatch confirms the vehicle and schedule.' : 'The distributor brings their own trucks.'}</span></p>
            </div>
          ):<div className="mt-5 border-t border-border pt-5">
            <div className="mb-3 flex flex-wrap items-center justify-between gap-2"><h3 className="flex items-center gap-2 text-sm font-semibold"><Truck className="size-4 text-accent"/>Trucks to load</h3>{mode==='portal'?<Link className="text-xs font-medium text-accent hover:underline" href="/portal/trucks">Manage trucks</Link>:null}</div>
            <div className="order-transport-options mb-4 grid gap-3 sm:grid-cols-2" role="group" aria-label="Transport provider">{([
              ['OWN', 'Use my own vehicles', 'Choose your saved distributor trucks, or assign them later.'],
              ['COMPANY', 'Use company vehicles', 'Request Golden Cement transport to your delivery site.'],
            ] as const).map(([value,title,description]) => <button type="button" key={value} aria-pressed={transportSource === value} onClick={() => chooseTransport(value)} className={cn('rounded-xl border p-4 text-left transition-colors', transportSource === value ? 'border-accent bg-accent/5' : 'border-border bg-surface hover:bg-surface-2')}><span className="block text-sm font-semibold text-ink">{title}</span><span className="mt-1 block text-xs text-muted">{description}</span></button>)}</div>
            {transportSource === 'OWN' && fleet.data?.length === 0 ? <div className="mb-4 rounded-xl border border-border bg-surface-2 p-4"><p className="text-sm font-medium text-ink">No vehicles saved on your account</p><p className="mt-1 text-xs text-muted">Use available company vehicles for delivery, or add your own vehicle.</p><Button className="mt-3" size="sm" onClick={() => chooseTransport('COMPANY')}>Use company vehicles</Button></div> : null}
            {transportSource === 'COMPANY' ? <CompanyTransportPanel vehicles={companyVehicles} siteName={collection === "DELIVERY" ? (eachSite ? `${truckSites.length} sites` : sites.data?.find((x) => x.id === mainSite)?.name ?? null) : null}
              loads={loadSlots.map((slot, i) => ({ key: slot.key, n: i + 1, name: slot.name, load: qty(slot.quantity, slot.uom), kind: slot.kind, tonnes: slot.tonnes }))}
              onUseOwn={() => chooseTransport("OWN")} onAdjustLoads={() => focusSection("what")} onChooseSite={() => focusSection("where")} /> : <>
            {!loadSlots.length?<p className="text-sm text-muted">Choose a product load first.</p>:fleet.isLoading?<Skeleton className="h-24"/>:<div className="grid gap-3">
              {loadSlots.map((slot,n)=>{
                const selected=fleet.data?.find(t=>t.id===chosenVehicles[slot.key]);
                return <div key={slot.key} className={cn("rounded-xl border p-3.5 transition-colors",selected?"border-accent/30 bg-accent/5":"border-border bg-surface")}>
                  <Field label={`Truck ${n + 1} · ${slot.name} · ${qty(slot.quantity, slot.uom)}`}>
                    <NativeSelect aria-label={`Truck for ${slot.name} load ${slot.index}`} value={chosenVehicles[slot.key]??''} onChange={e=>setChosenVehicles(old=>({...old,[slot.key]:e.target.value}))}>
                      <option value="">Assign later</option>
                      {chosenVehicles[slot.key]&&!selected?<option value={chosenVehicles[slot.key]} disabled>Truck unavailable — choose another</option>:null}
                      {(fleet.data??[]).filter(t=>eligible(slot,t)).map(t=><option key={t.id} value={t.id} disabled={plannedTrucks.some(p=>p.truckId===t.id&&!(p.sku===slot.sku&&p.loadIndex===slot.index))}>{t.reg_no}{t.driver_name?` · ${t.driver_name}`:''} · {t.capacity_t} t</option>)}
                    </NativeSelect>
                  </Field>
                  {selected?<p className="mt-2 text-xs text-muted">{selected.driver_name??'Driver not yet assigned'}{selected.driver_phone?` · ${selected.driver_phone}`:''}{!eligible(slot,selected)?' · Choose a suitable truck for this load.':''}</p>:null}
                  <TooSmall slot={slot} fleet={fleet.data ?? []} />
                </div>;
              })}
              {!fleet.data?.length?<p className="text-xs text-muted">No saved trucks yet.</p>:null}
              {!vehicleChoicesValid?<p role="alert" className="text-sm text-bad">Choose a different, suitable saved truck for each selected load.</p>:null}
            </div>}
            </>}
          </div>}
        </section>

        {mode === 'portal' && siteId && collection === 'DELIVERY' && !eachSite ? <button type="button" className="justify-self-start text-xs font-medium text-accent-ink" disabled={prefs.save.isPending} onClick={() => prefs.save.mutate({ key:'preferredSite', value:siteId })}>{prefs.data?.preferredSite === siteId ? '✓ Preferred delivery site' : 'Use this site by default'}</button> : null}
        <section onClickCapture={() => markVisited('when')} onChangeCapture={() => markVisited('when')} aria-labelledby="when" className="order-section order-section-when grid gap-3">
          <StepTitle id="when" n={3} title={collection === "DELIVERY" ? "When should it arrive?" : "When will you collect?"} />
          {loadSlots.length > 1 ? (
            <DayModeSwitch className="justify-self-start" perTruck={eachDay} onChange={(each) => {
              // Start every truck on the day already chosen; the distributor then moves the ones that come later.
              if (each) setSlotDays((old) => Object.fromEntries(loadSlots.map((s) => [s.key, old[s.key] || date])));
              setPerTruck(each);
            }} />
          ) : null}
          {!days.data ? <Skeleton className="h-20" /> : eachDay ? (
            <TruckDayRows
              slots={loadSlots.map((s, i) => ({ key: s.key, sku: s.sku, index: s.index, label: `Truck ${i + 1}`, detail: `${s.name} · ${qty(s.quantity, s.uom)}` }))}
              values={Object.fromEntries(loadSlots.map((s) => [s.key, dayOfSlot(s.key)]))}
              onChange={(key, day) => setSlotDays((old) => ({ ...old, [key]: day }))}
              options={days.data} spread={daySpread} from={days.data[0]?.date ?? firstDay} problem={daysWrong} />
          ) : (
            <div className="order-date-strip -mx-1 flex snap-x gap-2 overflow-x-auto px-1 pb-2 scrollbar-thin" role="radiogroup" aria-label="Day">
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
          {eachDay ? null : <p className="flex flex-wrap gap-x-4 gap-y-1 text-[11.5px] text-faint">
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-good" />Open</span>
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-warn" />Busy</span>
            <span className="inline-flex items-center gap-1.5"><span className="h-1 w-4 rounded-full bg-bad" />Full: may move to the next open day</span>
          </p>}
        </section>

        <section onClickCapture={() => markVisited('pay')} onChangeCapture={() => markVisited('pay')} aria-labelledby="pay" className="order-section order-section-pay grid gap-3">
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
        {mode === 'portal' ? <div className="order-finish-actions"><p>{reviewReady ? 'Your order is ready to review.' : 'Complete your products, transport, schedule and payment to review your order.'}</p><div><Button variant="primary" disabled={!reviewReady} onClick={viewOrder}>View order<ArrowRight /></Button><Button disabled={!ready} loading={save.isPending && save.variables === false} onClick={() => save.mutate(false)}>Save as draft</Button></div></div> : null}
      </div>

      {mode !== 'portal' ? <aside id="order-summary" aria-label="Order summary" className="order-summary min-w-0 lg:sticky lg:top-[96px]">
        <Card className="order-summary-card overflow-hidden">
          <div className="order-summary-heading border-b border-border bg-surface-2 px-5 py-3.5">
            <p className="text-[11px] font-semibold uppercase tracking-[0.14em] text-faint">{edit ? `Changing ${edit.order.orderNo}` : "Your order"}</p><span><PackageOpen className="size-4" />{loadSlots.length ? truckCount(loadSlots.length) : "Let’s fill your order"}</span>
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
                  <Button variant="primary" size="lg" disabled={!ready || !!quote.error || quote.isFetching || !quote.data} loading={save.isPending && save.variables === true} onClick={() => save.mutate(true)}>
                    <Send />{sendLabel}
                  </Button>
                  <Button disabled={!ready} loading={save.isPending && save.variables === false} onClick={() => save.mutate(false)}>Save as draft</Button>
                </>
              ) : (
                <Button variant="primary" size="lg" disabled={!ready || !!quote.error || quote.isFetching || !quote.data} loading={save.isPending} onClick={() => save.mutate(false)}>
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
        {lines.length ? <div className="order-summary-plan"><div><Truck /><span>{transportSource === 'COMPANY' ? 'Company transport' : collection === 'PICKUP' ? 'Collect at Tsopoli' : 'Your delivery vehicles'}</span></div>{collection === 'DELIVERY' && mainSite ? <div><MapPin /><span>{eachSite ? `${truckSites.length} delivery destinations` : sites.data?.find(s => s.id === mainSite)?.name}</span></div> : null}</div> : null}
        {firstDay ? <p className="mt-3 flex items-center justify-center gap-1.5 text-[12px] text-faint"><CalendarDays className="size-3.5" />{eachDay ? daysRange(truckDays.map((d) => d.day)) : shortDay(firstDay)}</p> : null}
      </aside> : null}
      {mode === "portal" ? <>
        <OrderReadyDialog open={completionOpen} steps={readySteps} onView={viewOrder} onKeepEditing={keepEditing} onJump={jumpTo}
          total={priced && quote.data ? money(quote.data.total) : null}
          summary={quote.data ? `${number(quote.data.tonnes)} t · ${truckCount(quote.data.trucks)}${priced ? " · incl. tax" : ""}` : ""} />
        <OrderReviewDialog open={review} onOpenChange={(open) => { if (open) setReview(true); else keepEditing(); }} onKeepEditing={keepEditing} onJump={jumpTo}
          sendsTo={toDistributor ? `Sends to ${retailer!.distributor} for approval.` : "Sends to the sales manager for approval."}
          quote={quote.data} priced={priced} trucks={reviewTrucks}
          transport={transportSource === "COMPANY" ? "Company vehicles" : collection === "PICKUP" ? "Collect at Tsopoli" : "Your delivery vehicles"}
          payment={retailer ? { code: null, label: retailer.distributor } : { code: payment || null, label: PAYMENT_LABEL[payment] ?? "Choose how to pay" }}
          paymentLabel={retailer ? "Paid by" : "Payment"} notes={notes.trim()}
          canSend={reviewReady} sending={save.isPending} onSend={() => save.mutate(!edit || ["DRAFT", "RETURNED"].includes(edit.order.status))} />
      </> : null}
    </div>
  );
}

function StepTitle({ id, n, title, hint }: { id: string; n: number; title: string; hint?: string }) {
  return (
    <div className="order-step-heading flex items-start gap-3">
      <span className="grid size-7 shrink-0 place-items-center rounded-full bg-accent-soft text-[12.5px] font-semibold text-accent-ink tabular" aria-hidden>{n}</span>
      <div>
        <h2 id={id} className="text-[16px] font-semibold text-ink">{title}</h2>
        {hint ? <p className="text-[12.5px] text-muted">{hint}</p> : null}
      </div>
    </div>
  );
}

/** What the order's price check gave one product: the price that will be charged, quantity breaks included. */
type Quoted = { quantity: number; unitPrice: string; total: number };
function quotedFor(priced: Priced | undefined, sku: string): Quoted | undefined {
  const lines = priced?.lines.filter((l) => l.sku === sku && l.kind === "PRODUCT") ?? [];
  if (!lines.length) return undefined;
  return { quantity: lines.reduce((a, l) => a + toNumber(l.quantity), 0), unitPrice: lines[0].unitPrice,
    total: lines.reduce((a, l) => a + toNumber(l.net) + toNumber(l.tax), 0) };
}

/** Bagged cement: type the bags; the split over trucks shows as you type. */
function BagCard({ item, bags, plan, priced = true, quoted, onChange }: { item: CatalogItem; bags: number; plan: BagPlan | undefined; priced?: boolean; quoted?: Quoted; onChange: (n: number) => void }) {
  const least = Math.round(toNumber(item.leastPerTruck ?? item.perTruck));
  const most = Math.round(toNumber(item.perTruck));
  const kg = toNumber(item.kgPerUnit ?? 50);
  const [text, setText] = React.useState(bags ? bags.toLocaleString("en-GH") : "");
  React.useEffect(() => { setText((t) => (Number(t.replace(/[^\d]/g, "")) === bags ? t : bags ? bags.toLocaleString("en-GH") : "")); }, [bags]);
  const loads = plan?.ok ? plan.loads : [];
  // Once the order is priced for these bags, show that price, so the card and the review always agree.
  const live = quoted && quoted.quantity === bags ? quoted : undefined;
  const unitPrice = live?.unitPrice ?? item.unitPrice;
  const unitValue = toNumber(item.unitPrice) * (1 + toNumber(item.taxRate));
  const estimate = live ? live.total : unitValue * bags;
  const set = (n: number) => { setText(n ? n.toLocaleString("en-GH") : ""); onChange(n); };
  const inputId = `bags-${item.sku}`;
  return (
    <div data-selected={bags > 0 && !!plan?.ok} className={cn("portal-product grid gap-3 rounded-xl border bg-surface p-4 shadow-card transition-[border,box-shadow]", bags > 0 ? (plan?.ok ? "border-accent ring-2 ring-accent/15" : "border-bad ring-2 ring-bad/15") : "border-border")}>
      <div className="cbag-stage"><CementBag name={item.name} kg={kg} stack={Math.min(3, loads.length)} bump={bags} /></div>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-[11px] font-semibold uppercase tracking-[0.12em] text-faint">{kg} kg bags</p>
          <p className="mt-0.5 font-semibold leading-snug text-ink">{item.name}</p>
          <StockBadge word={item.stock} />
        </div>
        {priced ? <span className="shrink-0 text-right text-[13px] text-muted"><span className="block font-semibold text-fg tabular">{money(unitPrice)}</span>a bag</span> : null}
      </div>
      <div className="grid gap-2 border-t border-border pt-3">
        <label htmlFor={inputId} className="flex items-baseline justify-between text-[12.5px] text-muted">
          <span className="font-medium text-fg">Bags</span>
          <span className="text-faint">{number(least)}–{number(most)} a truck</span>
        </label>
        <Input id={inputId} inputMode="numeric" autoComplete="off" placeholder={`e.g. ${number(most)}`} value={text}
          aria-describedby={`${inputId}-plan`} aria-invalid={bags > 0 && plan?.ok === false}
          className="h-11 text-[17px] font-semibold tabular"
          onChange={(e) => { const digits = e.target.value.replace(/[^\d]/g, "").slice(0, 6); setText(digits ? Number(digits).toLocaleString("en-GH") : ""); onChange(digits ? Number(digits) : 0); }} />
        <div className="flex flex-wrap gap-1.5" role="group" aria-label={`Quick amounts of ${item.name}`}>
          {[1, 2, 3].map((t) => (
            <button key={t} type="button" onClick={() => set(most * t)}
              className={cn("rounded-full border px-2.5 py-1 text-[12px] font-medium transition-colors", bags === most * t ? "border-accent bg-accent-soft text-accent-ink" : "border-border text-muted hover:border-accent/50 hover:text-fg")}>
              {t} {t === 1 ? "truck" : "trucks"} · {number(most * t)}
            </button>
          ))}
          {bags ? <button type="button" onClick={() => set(0)} className="rounded-full px-2 py-1 text-[12px] text-faint hover:text-fg">Clear</button> : null}
        </div>
        <div id={`${inputId}-plan`} aria-live="polite" className="min-h-[38px] text-[12.5px]">
          {!bags ? <span className="text-faint">Each truck carries {number(least)} to {number(most)} bags.</span>
            : plan && !plan.ok ? (
              <div className="grid gap-1.5">
                <span className="flex items-start gap-1.5 text-bad"><CircleAlert className="mt-0.5 size-3.5 shrink-0" />{plan.message}</span>
                <span className="flex flex-wrap gap-1.5">{plan.suggestions.filter((x) => x.bags > 0).map((x) => (
                  <button key={x.bags} type="button" onClick={() => set(x.bags)} className="rounded-full border border-accent/40 bg-accent-soft px-2.5 py-0.5 text-[12px] font-medium text-accent-ink hover:border-accent">
                    {number(x.bags)} bags · {truckCount(x.trucks)}
                  </button>
                ))}</span>
              </div>
            ) : (
              <div className="flex items-start justify-between gap-2">
                <span className="text-fg"><span className="flex items-center gap-1.5 font-medium"><Truck className="size-3.5 text-accent" />{truckCount(loads.length)}</span>
                  <span className="text-muted">{loadsText(loads, "bags")} · {number(bags * kg / 1000)} t</span></span>
                {priced ? <span className="text-right text-muted">≈ <span className="font-medium text-fg">{money(estimate, { decimals: false })}</span></span> : null}
              </div>
            )}
        </div>
      </div>
    </div>
  );
}

/** Bulk cement: how many tankers of each size. */
function BulkCard({ item, counts, priced = true, quoted, onChange }: { item: CatalogItem; counts: Record<string, number>; priced?: boolean; quoted?: Quoted; onChange: (size: string, n: number) => void }) {
  const sizes = sizesOf(item);
  // Sizes no longer offered stay visible on an order made before, so it can be changed.
  const earlier = Object.keys(counts).map(Number).filter((t) => counts[String(t)] > 0 && !sizes.includes(t));
  const loads = tankerLoads(counts);
  const tonnes = loads.reduce((a, b) => a + b, 0);
  const live = quoted && quoted.quantity === tonnes ? quoted : undefined;
  const unitPrice = live?.unitPrice ?? item.unitPrice;
  const unitValue = toNumber(item.unitPrice) * (1 + toNumber(item.taxRate));
  const estimate = live ? live.total : unitValue * tonnes;
  return (
    <div data-selected={tonnes > 0} className={cn("portal-product grid gap-3 rounded-xl border bg-surface p-4 shadow-card transition-[border,box-shadow]", tonnes > 0 ? "border-accent ring-2 ring-accent/15" : "border-border")}>
      <BulkTanker loaded={tonnes > 0} />
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <p className="text-[11px] font-semibold uppercase tracking-[0.12em] text-faint">Bulk tankers</p>
          <p className="mt-0.5 font-semibold leading-snug text-ink">{item.name}</p>
          <StockBadge word={item.stock} />
        </div>
        {priced ? <span className="shrink-0 text-right text-[13px] text-muted"><span className="block font-semibold text-fg tabular">{money(unitPrice)}</span>a tonne</span>
          : <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-violet-soft text-violet"><Factory className="size-4" /></span>}
      </div>
      <div className="grid gap-2 border-t border-border pt-3">
        {[...sizes, ...earlier].sort((a, b) => b - a).map((t) => {
          const key = String(t), n = counts[key] ?? 0, id = `tankers-${item.sku}-${key}`;
          return (
            <div key={key} className="flex items-center justify-between gap-3">
              <label htmlFor={id} className="text-[13px] text-fg"><span className="font-semibold tabular">{number(t)} t</span> <span className="text-muted">tanker{sizes.includes(t) ? "" : " (earlier size)"}</span></label>
              <Input id={id} inputMode="numeric" autoComplete="off" placeholder="0" value={n ? String(n) : ""} className="h-9 w-20 text-right font-semibold tabular"
                aria-label={`${number(t)} tonne tankers of ${item.name}`}
                onChange={(e) => { const d = e.target.value.replace(/[^\d]/g, "").slice(0, 3); onChange(key, d ? Math.min(200, Number(d)) : 0); }} />
            </div>
          );
        })}
        <div aria-live="polite" className="flex min-h-[20px] items-start justify-between gap-2 text-[12.5px]">
          {tonnes ? <>
            <span className="text-fg"><span className="font-medium">{number(tonnes)} t</span> <span className="text-muted">· {truckCount(loads.length)}</span></span>
            {priced ? <span className="text-muted">≈ <span className="font-medium text-fg">{money(estimate, { decimals: false })}</span></span> : null}
          </> : <span className="text-faint">Tankers of {sizes.map((t) => `${number(t)} t`).join(" or ")}.</span>}
        </div>
      </div>
    </div>
  );
}

/** Saved trucks of the right kind that are too small for this load: say which, so the distributor can fix the capacity. */
function TooSmall({ slot, fleet }: { slot: { kind: string; tonnes: number }; fleet: SavedTruck[] }) {
  const small = fleet.filter((t) => t.kind === slot.kind && toNumber(t.capacity_t) < slot.tonnes);
  if (!small.length) return null;
  const names = small.slice(0, 3).map((t) => `${t.reg_no} (${number(toNumber(t.capacity_t))} t)`).join(", ");
  return (
    <p className="mt-1.5 text-[12px] text-faint">
      Too small for {number(slot.tonnes)} t: {names}{small.length > 3 ? ` and ${small.length - 3} more` : ""}. <Link href="/portal/trucks" className="font-medium text-accent-ink hover:underline">Update capacity</Link>
    </p>
  );
}

function sizesOf(item: CatalogItem): number[] {
  const s = (item.loadSizes ?? []).map(toNumber).filter((t) => t > 0);
  return s.length ? [...new Set(s)].sort((a, b) => b - a) : [toNumber(item.perTruck)];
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
