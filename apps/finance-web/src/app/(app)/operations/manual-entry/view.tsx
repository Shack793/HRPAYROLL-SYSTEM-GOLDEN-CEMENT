"use client";

import { useGroupedField } from "@/components/grouped-field";
import { Badge, Button, Card, cn, Field, Input, NativeSelect, PageHeader, relative, Skeleton, toast, toNumber } from "@pms/ui";
import {
  AlertTriangle, Ban, CircleCheck, Clock, Copy, ListChecks, Package, PencilLine, Radio, Scale, ScanLine, ShieldAlert, Truck, Wand2, WifiOff, X,
} from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { SlipSearch } from "@/components/operations/slip-search";
import { OutcomeBadge, party, TicketSheet } from "@/components/operations/ticket-sheet";
import { today } from "@/components/toolbar";
import { api, ApiError, newKey, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  BRIDGE, type Bridge, bridgeFor, type Item, kg, type Operation, OPERATION, OPS, qty, REVIEW, type SlipLookup, type Supplier,
  type Ticket, type TruckLookup, weightName,
} from "@/lib/operations";
import { shortDay } from "@/lib/sales";
import { useQueryClient } from "@tanstack/react-query";

const QUEUE_KEY = "gc.weighbridge.manual-queue";
const OPEN_KEY = "gc.weighbridge.manual-open";
const REG = /^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$/;
const FROM_SLIP = "From the loading slip";
const FROM_HISTORY = "From the truck's history";

/** A whole loading slip reference: its number, the token in its QR code, or the QR's check link. Anything shorter is a search. */
function slipRef(text: string): string {
  const v = text.trim();
  const link = v.match(/\/verify\/([0-9a-f]{32})\b/i);
  if (link) return link[1].toLowerCase();
  if (/^ls-\d{4}-\d{6}$/i.test(v)) return v.toUpperCase();
  return /^[0-9a-f]{32}$/i.test(v) ? v.toLowerCase() : "";
}

type Form = {
  vehicleReg: string; gross: string; tare: string; loadingSlipRef: string; supplierId: string; itemCode: string; waybillNo: string;
  waybillKg: string; driverName: string; driverPhone: string; trailerNo: string;
};
type Queued = { body: Record<string, unknown>; queuedAt: string };
/** Both weights at once (a correction replaces a whole ticket), or one weighing at one bridge. */
type Weighing = "BOTH" | Bridge;
const sameTruck = (a: string | null | undefined, b: string | null | undefined) => !!a && !!b && a.replace(/[\s-]/g, "").toUpperCase() === b.replace(/[\s-]/g, "").toUpperCase();

function emptyForm(keep: Partial<Form> = {}): Form {
  return {
    vehicleReg: "", gross: "", tare: "", loadingSlipRef: "", supplierId: "", itemCode: "", waybillNo: "", waybillKg: "",
    driverName: "", driverPhone: "", trailerNo: "", ...keep,
  };
}

function readQueue(): Queued[] {
  try { return JSON.parse(localStorage.getItem(QUEUE_KEY) ?? "[]"); } catch { return []; }
}
function writeQueue(q: Queued[]) {
  try { localStorage.setItem(QUEUE_KEY, JSON.stringify(q)); } catch { /* storage full or blocked */ }
}

/**
 * Manual Entry, the SmartPort way: a weighing logged by hand when the scale, its camera or the weighbridge software is down.
 * It is approved as it is logged. Offline, it is kept on this device and sent when the connection returns, in order and once.
 * The operator scans or types the driver's loading slip, which fills in the truck and driver, then types the one weight the
 * truck is at the bridge for: the page works out which from the truck's visit. A truck not yet weighed on this visit is
 * weighed empty at the entry bridge; one already weighed empty is weighed loaded at the exit bridge, completing its ticket.
 */
export default function ManualEntry() {
  const can = useCan();
  const qc = useQueryClient();
  const [correct, setCorrect] = useQueryState("correct", parseAsString);
  // From a bridge's waiting list: the truck, and the bridge it is waiting at (until its visit is looked up).
  const [askedReg, setAskedReg] = useQueryState("reg", parseAsString);
  const [askedBridge, setAskedBridge] = useQueryState("bridge", parseAsString);
  const [form, setForm] = React.useState<Form>(() => emptyForm());
  // Which fields were filled for the operator, and from where; typing over one clears it.
  const [filled, setFilled] = React.useState<Partial<Record<keyof Form, string>>>({});
  const [touched, setTouched] = React.useState<Partial<Record<keyof Form, boolean>>>({});
  const [regChecked, setRegChecked] = React.useState("");
  const [slipChecked, setSlipChecked] = React.useState("");
  const [hint, setHint] = React.useState<Bridge | null>(null);
  const [dupAck, setDupAck] = React.useState(false);
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState("");
  const [created, setCreated] = React.useState<Ticket | null>(null);
  const [openTicket, setOpenTicket] = React.useState<string | null>(null);
  const [queue, setQueue] = React.useState<Queued[]>([]);
  const [online, setOnline] = React.useState(true);
  const [syncing, setSyncing] = React.useState(false);
  const [openAfter, setOpenAfter] = React.useState(false);
  const slipInput = React.useRef<HTMLInputElement>(null);
  const regInput = React.useRef<HTMLInputElement>(null);

  React.useEffect(() => {
    setQueue(readQueue());
    setOnline(navigator.onLine);
    try { setOpenAfter(localStorage.getItem(OPEN_KEY) === "true"); } catch { /* default */ }
  }, []);
  React.useEffect(() => {
    if (!askedReg && !askedBridge) return;
    if (askedReg) setForm((f) => ({ ...f, vehicleReg: askedReg.toUpperCase().slice(0, 20) }));
    if (askedBridge === "ENTRY" || askedBridge === "EXIT") setHint(askedBridge);
    void setAskedReg(null); void setAskedBridge(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [askedReg, askedBridge]);

  /* ---------------------------------------------------------------- correcting a wrong entry */
  const original = useApi<Ticket[]>(correct ? `${OPS}/weighbridge/tickets` : null, { q: correct ?? "", from: today(-30), to: today(), voided: true });
  const correcting = original.data?.find((t) => t.ticketNo === correct) ?? null;
  React.useEffect(() => {
    if (!correcting) return;
    setForm(emptyForm({
      vehicleReg: correcting.vehicleReg, loadingSlipRef: correcting.slipNo ?? "", supplierId: correcting.supplierId ?? "",
      waybillNo: correcting.waybillNo ?? "", waybillKg: correcting.waybillKg ?? "", driverName: correcting.driverName ?? "", driverPhone: correcting.driverPhone ?? "",
      trailerNo: correcting.trailerNo ?? "", gross: correcting.grossKg ? String(toNumber(correcting.grossKg)) : "", tare: correcting.tareKg ? String(toNumber(correcting.tareKg)) : "",
    }));
    setFilled({});
  }, [correcting]);

  /* ---------------------------------------------------------------- lookups while typing */
  React.useEffect(() => {
    const t = setTimeout(() => setRegChecked(form.vehicleReg.trim().length >= 4 ? form.vehicleReg.trim() : ""), 450);
    return () => clearTimeout(t);
  }, [form.vehicleReg]);
  React.useEffect(() => {
    const t = setTimeout(() => setSlipChecked(slipRef(form.loadingSlipRef)), 350);
    return () => clearTimeout(t);
  }, [form.loadingSlipRef]);
  const truck = useApi<TruckLookup>(regChecked ? `${OPS}/weighbridge/truck` : null, { reg: regChecked });

  // The truck's visit says what this weighing is: a correction replaces both weights of the ticket it corrects; a truck weighed
  // once already takes the other bridge's weight on the same ticket; a company truck on a booked pickup brings material in;
  // any other truck is collecting cement and is weighed empty at the entry bridge.
  const lookedUp = truck.data && sameTruck(truck.data.reg, form.vehicleReg) ? truck.data : undefined;
  const open = !correcting && lookedUp?.openTicket ? lookedUp.openTicket : null;
  const operation: Operation = correcting ? correcting.operation : open ? open.operation
    : lookedUp?.companyTruck && lookedUp.pickup && !form.loadingSlipRef.trim() ? "RECEIPT" : "DISPATCH";
  const single: Weighing = correcting ? "BOTH" : open ? bridgeFor(open.operation, open.tareKg ? "gross" : "tare") : !lookedUp && hint ? hint : bridgeFor(operation, operation === "DISPATCH" ? "tare" : "gross");
  // The weighing is known once the truck's visit is: until then, nothing is sent.
  const checking = !correcting && form.vehicleReg.trim().length >= 4 && !lookedUp && !truck.error;

  // Checked again every few seconds: once the cashier verifies the payment, the truck clears here by itself.
  const slip = useApi<SlipLookup>(operation === "DISPATCH" && slipChecked ? `${OPS}/weighbridge/slip` : null, { ref: slipChecked }, { refetchInterval: 10_000 });
  const suppliers = useApi<Supplier[]>(operation === "RECEIPT" ? `${OPS}/weighbridge/suppliers` : null);
  const items = useApi<Item[]>(operation === "RECEIPT" ? `${OPS}/inventory/items` : null);
  const recent = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { source: "MANUAL", from: today(-1), to: today(), voided: true }, { refetchInterval: 30_000 });

  /**
   * Fills what the operator hasn't typed, and says where it came from; every filled field stays editable. The loading slip is
   * the better word on its truck and driver, so it replaces what the truck's history filled in.
   */
  const filledFrom = React.useRef(filled);
  React.useEffect(() => { filledFrom.current = filled; }, [filled]);
  const fillIn = (values: Partial<Form>, from: string) => {
    setForm((f) => {
      const patch: Partial<Form> = {};
      for (const [k, v] of Object.entries(values) as [keyof Form, string | undefined][]) {
        if (v && v !== f[k] && (!f[k].trim() || (from === FROM_SLIP && filledFrom.current[k] === FROM_HISTORY))) patch[k] = v;
      }
      if (!Object.keys(patch).length) return f;
      setFilled((x) => ({ ...x, ...Object.fromEntries(Object.keys(patch).map((k) => [k, from])) }));
      return { ...f, ...patch };
    });
  };

  // The loading slip names the truck and its driver.
  const s = slip.data?.cementSlip;
  React.useEffect(() => {
    if (!s || correcting) return;
    fillIn({ vehicleReg: s.vehicleReg?.toUpperCase() ?? undefined, driverName: s.driverName ?? undefined, driverPhone: s.driverPhone ?? undefined }, FROM_SLIP);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s?.id, s?.vehicleReg, s?.driverName, s?.driverPhone, correcting]);

  // The truck's history: its usual empty weight, its last driver, the slip it was released on, the ticket it is half way through.
  React.useEffect(() => {
    const info = truck.data;
    if (!info || correcting) return;
    const o = info.openTicket;
    fillIn({
      tare: info.lastTare ? String(Math.round(toNumber(info.lastTare))) : info.companyTruck?.storedTareKg ? String(Math.round(toNumber(info.companyTruck.storedTareKg))) : undefined,
      driverName: info.lastDriver ?? info.cementSlip?.driverName ?? undefined,
      driverPhone: info.cementSlip?.driverPhone ?? undefined,
      loadingSlipRef: (o?.operation === "DISPATCH" ? o.slipNo : null) ?? (!info.pickup ? info.cementSlip?.slipNo : null) ?? undefined,
    }, FROM_HISTORY);
    if (o?.operation === "DISPATCH" && o.slipNo) setSlipChecked((c) => c || o.slipNo!);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [truck.data, correcting]);

  const set = (k: keyof Form, v: string) => {
    setForm((f) => ({ ...f, [k]: v }));
    setFilled((x) => (x[k] ? { ...x, [k]: undefined } : x));
    setError(""); // the last refusal no longer describes what is on screen
    if (k === "vehicleReg") setDupAck(false);
  };
  const waybillField = useGroupedField(form.waybillKg, (v) => set("waybillKg", v), 3);

  /* ---------------------------------------------------------------- what's wrong, before sending */
  const gross = toNumber(form.gross), tare = toNumber(form.tare);
  // The one weight this weighing takes: cement goes out loaded, material comes in loaded.
  const one: "gross" | "tare" | null = single === "BOTH" ? null : (operation === "DISPATCH") === (single === "EXIT") ? "gross" : "tare";
  const other = one === "gross" ? "tare" : one === "tare" ? "gross" : null;
  const completing = !!one && !!open && !(one === "gross" ? open.grossKg : open.tareKg);
  const grossNow = one === "tare" ? (completing && open!.grossKg ? toNumber(open!.grossKg) : null) : form.gross ? gross : null;
  const tareNow = one === "gross" ? (completing && open!.tareKg ? toNumber(open!.tareKg) : null) : form.tare ? tare : null;
  const net = grossNow !== null && tareNow !== null ? grossNow - tareNow : null;
  const companyPickup = operation === "RECEIPT" && !!lookedUp?.companyTruck;
  const errors: Partial<Record<keyof Form, string>> = {};
  if (!REG.test(form.vehicleReg.trim())) errors.vehicleReg = "Enter the registration as on the plate, for example GR 4410-24.";
  if (one !== "tare") { if (!form.gross) errors.gross = "Enter the loaded weight."; else if (gross < 500 || gross > 150000) errors.gross = "Between 500 and 150,000 kg."; }
  if (one !== "gross") { if (!form.tare) errors.tare = "Enter the empty weight."; else if (tare < 500 || tare > 150000) errors.tare = "Between 500 and 150,000 kg."; }
  if (net !== null && net <= 0) errors[one ?? "gross"] = completing
    ? `The loaded weight must be more than the empty weight of ${kg(tareNow)}.`
    : "The loaded weight must be more than the empty weight.";
  if (operation === "DISPATCH" && !form.loadingSlipRef.trim()) errors.loadingSlipRef = "Scan or type the driver's loading slip.";
  else if (operation === "DISPATCH" && !slipRef(form.loadingSlipRef)) errors.loadingSlipRef = "Choose the loading slip from the list.";
  // Completing a delivery's ticket: its supplier and material came with the first weighing (or are matched on the ticket).
  if (operation === "RECEIPT" && !companyPickup && !completing && !form.supplierId) errors.supplierId = "Choose the supplier.";
  if (operation === "RECEIPT" && !companyPickup && !completing && !form.itemCode) errors.itemCode = "Choose the material.";
  const slipBlocked = operation === "DISPATCH" && !!slip.data && !slip.data.gate.mayEnter && !(correcting && correcting.slipId === s?.id);
  const gate = operation === "DISPATCH" ? slip.data?.gate : undefined;
  const problems = gate?.problems ?? [];
  const regMismatch = !!s?.vehicleReg && !!form.vehicleReg.trim() && !sameTruck(s.vehicleReg, form.vehicleReg);
  if (completing && open!.slipId && s && s.id !== open!.slipId) errors.loadingSlipRef = `${open!.vehicleReg} was weighed empty on slip ${open!.slipNo}, not ${s.slipNo}.`;
  // The truck's own first weighing minutes ago is not a duplicate of the weighing that completes it.
  const duplicate = truck.data?.duplicate && !correcting && !(completing && truck.data.duplicate.ticketNo === open!.ticketNo) ? truck.data.duplicate : null;
  const issues = Object.keys(errors).length;
  const canSubmit = !issues && !busy && !checking && !slipBlocked && !regMismatch && (!duplicate || dupAck) && can("WEIGHBRIDGE_RECORD");
  const show = (k: keyof Form) => touched[k] && errors[k] ? errors[k] : undefined;
  // The empty weight against the truck's usual one: a note for the operator, never a reason to refuse.
  const usual = lookedUp?.usualTare;
  const tareTyped = one === "gross" ? null : form.tare ? tare : null;
  const tareOff = usual && tareTyped !== null && Math.abs(tareTyped - toNumber(usual.kg)) > toNumber(usual.tolerance) ? tareTyped - toNumber(usual.kg) : null;

  const body = (): Record<string, unknown> => ({
    vehicleReg: form.vehicleReg.trim(), operation, grossKg: one === "tare" ? null : form.gross, tareKg: one === "gross" ? null : form.tare,
    bridge: single === "BOTH" ? null : single,
    loadingSlipRef: operation === "DISPATCH" ? slipRef(form.loadingSlipRef) || form.loadingSlipRef.trim() : null,
    supplierId: operation === "RECEIPT" && form.supplierId ? form.supplierId : null, itemCode: operation === "RECEIPT" && form.itemCode ? form.itemCode : null,
    waybillNo: operation === "RECEIPT" ? form.waybillNo.trim() || null : null, waybillKg: operation === "RECEIPT" && form.waybillKg ? form.waybillKg : null,
    driverName: form.driverName.trim() || null, driverPhone: form.driverPhone.trim() || null, trailerNo: form.trailerNo.trim() || null,
    correctsTicketNo: correcting?.ticketNo ?? null, duplicateAck: duplicate ? true : null, clientRef: newKey(), capturedAt: new Date().toISOString(),
  });

  const reset = () => {
    setForm(emptyForm());
    setFilled({}); setTouched({}); setDupAck(false); setError(""); setRegChecked(""); setSlipChecked(""); setHint(null);
    if (correct) setCorrect(null);
    slipInput.current?.focus();
  };

  const refresh = () => qc.invalidateQueries({ predicate: (x) => typeof x.queryKey[0] === "string" && (x.queryKey[0] as string).startsWith("/api/v1/operations") });

  const submit = async () => {
    setError("");
    if (issues) {
      setTouched(Object.fromEntries(Object.keys(errors).map((k) => [k, true])));
      setError(Object.values(errors)[0]!);
      return;
    }
    if (!canSubmit) return;
    const b = body();
    setBusy(true);
    try {
      if (!navigator.onLine) throw new TypeError("offline");
      const t = await api<Ticket>(`${OPS}/weighbridge/manual`, { body: b });
      toast.success(`${t.ticketNo} logged`, { description: t.netKg ? `${t.vehicleReg} · net ${kg(t.netKg)}` : `${t.vehicleReg} · waiting for the other bridge` });
      setCreated(t);
      if (openAfter) setOpenTicket(t.id);
      reset();
      refresh();
    } catch (e) {
      if (e instanceof ApiError) {
        setError(e.problem.detail ?? e.message);
      } else {
        const q = [...readQueue(), { body: b, queuedAt: new Date().toISOString() }];
        writeQueue(q); setQueue(q);
        toast.warning("No connection: kept on this device", { description: "It will be sent, with its own time, as soon as the connection returns." });
        reset();
      }
    } finally {
      setBusy(false);
    }
  };

  /* ---------------------------------------------------------------- the offline queue */
  const sync = React.useCallback(async () => {
    const q = readQueue();
    if (!q.length || !navigator.onLine) return;
    setSyncing(true);
    let sent = 0;
    try {
      while (readQueue().length) {
        const [head, ...rest] = readQueue();
        try {
          await api<Ticket>(`${OPS}/weighbridge/manual`, { body: head.body });
          sent++;
          writeQueue(rest);
        } catch (e) {
          if (e instanceof ApiError) {
            toast.error(`A queued entry for ${String(head.body.vehicleReg)} was refused`, { description: e.problem.detail ?? e.message });
            writeQueue(rest);
          } else {
            break;
          }
        }
      }
    } finally {
      setQueue(readQueue());
      setSyncing(false);
      if (sent) { toast.success(`${sent} queued ${sent === 1 ? "entry" : "entries"} sent`); refresh(); }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  React.useEffect(() => {
    const up = () => { setOnline(true); void sync(); };
    const down = () => setOnline(false);
    window.addEventListener("online", up);
    window.addEventListener("offline", down);
    void sync();
    return () => { window.removeEventListener("online", up); window.removeEventListener("offline", down); };
  }, [sync]);

  React.useEffect(() => {
    const key = (e: KeyboardEvent) => { if ((e.metaKey || e.ctrlKey) && e.key === "Enter") { e.preventDefault(); void submit(); } };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  });

  const pref = (key: string, v: boolean, setter: (v: boolean) => void) => { setter(v); try { localStorage.setItem(key, String(v)); } catch { /* fine */ } };
  const onBridge = single === "BOTH" ? null : single;

  return (
    <div>
      <PageHeader eyebrow="Plant operations" title="Manual entry"
        actions={<Button asChild><Link href="/operations/manual-records"><ListChecks />Manual records</Link></Button>} />

      {!online ? <Banner tone="warn" icon={<WifiOff />} title="No connection: entries are kept on this device" /> : null}
      {queue.length ? (
        <Banner tone="warn" icon={<Clock />} title={`${queue.length} ${queue.length === 1 ? "entry" : "entries"} waiting to be sent`}
          action={<Button size="sm" onClick={() => void sync()} loading={syncing} disabled={!online}>Send now</Button>} />
      ) : null}
      {correct ? (
        <Banner tone="accent" icon={<PencilLine />} title={correcting ? `Correcting ${correcting.ticketNo}` : `Correcting ${correct}`}
          body={correcting ? `Logging this replaces ${correcting.ticketNo}, which is voided and linked to it. Both are kept.` : "Finding the ticket…"}
          action={<Button size="sm" variant="ghost" onClick={() => { setCorrect(null); setForm(emptyForm()); setFilled({}); }}>Cancel correction</Button>} />
      ) : null}
      {created ? (
        <Banner tone="good" icon={<CircleCheck />} title={`${created.ticketNo} logged`}
          body={<span>{created.vehicleReg} · {created.netKg ? `net ${kg(created.netKg)}` : `${created.tareKg ? "empty" : "loaded"} ${kg(created.tareKg ?? created.grossKg)}, waiting for the other bridge`} · {party(created)} · <OutcomeBadge t={created} /></span>}
          action={<div className="flex gap-2">
            <Button size="sm" onClick={() => { void navigator.clipboard?.writeText(created.ticketNo); toast.success("Ticket number copied"); }}><Copy />Copy</Button>
            <Button size="sm" variant="primary" onClick={() => setOpenTicket(created.id)}>Open ticket</Button>
            <Button size="sm" variant="ghost" onClick={() => setCreated(null)} aria-label="Dismiss"><X /></Button>
          </div>} />
      ) : null}

      <div className="flex flex-wrap items-start gap-5">
        <form className="grid min-w-0 flex-[1_1_520px] gap-4" onSubmit={(e) => { e.preventDefault(); void submit(); }} noValidate>
          {/* Collecting cement, the slip comes first and fills in the rest; bringing material in, the truck does. */}
          <FormCard icon={operation === "DISPATCH" ? <ScanLine /> : <Package />} title={operation === "DISPATCH" ? "Loading slip" : "Supplier and material"}
            className={operation === "DISPATCH" ? "order-first" : "order-2"}>
            {operation === "DISPATCH" ? (
              <>
                <Field label="Loading slip" htmlFor="slip-search" error={show("loadingSlipRef")} hint={filled.loadingSlipRef}>
                  <SlipSearch id="slip-search" inputRef={slipInput} autoFocus={!correct} value={form.loadingSlipRef} invalid={!!show("loadingSlipRef")}
                    onChange={(v) => set("loadingSlipRef", v)} onBlur={() => setTouched((x) => ({ ...x, loadingSlipRef: true }))}
                    onPick={(m) => { set("loadingSlipRef", m.slip.slipNo); setSlipChecked(m.slip.slipNo); }}
                    onEnter={(v) => setSlipChecked(slipRef(v))} openOnFocus={false} />
                </Field>
                {slipChecked && slip.isLoading ? <Skeleton className="h-28" /> : slip.error ? (
                  <p className="rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad">{slip.error.status === 404 ? `There is no loading slip ${slipChecked}.` : slip.error.message}</p>
                ) : s && slip.data ? (
                  <div className="grid gap-2">
                    {regMismatch ? <p className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad"><ShieldAlert className="mt-0.5 size-4 shrink-0" />Slip {s.slipNo} is for {s.vehicleReg}, not {form.vehicleReg}.</p>
                      : slipBlocked && problems.length ? <div className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad"><ShieldAlert className="mt-0.5 size-4 shrink-0" /><div>{problems.map((p) => <p key={p}>{p}</p>)}</div></div>
                        : !slipBlocked ? <p className="flex items-center gap-2 rounded-lg border border-good/30 bg-good-soft px-3 py-2 text-[13px] text-good"><CircleCheck className="size-4 shrink-0" />Released by sales{s.status !== "ISSUED" ? ` · ${s.status === "WEIGHED_IN" ? "already weighed in" : s.status.toLowerCase().replace("_", " ")}` : ""}.</p> : null}
                    <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5 rounded-xl border border-border bg-surface-2 p-3 text-[12.5px] sm:grid-cols-[auto_1fr_auto_1fr]">
                      <SlipFact label="Customer">{s.customerName}{s.customerCode ? <span className="ml-1.5 font-mono text-[11.5px] text-faint">{s.customerCode}</span> : null}</SlipFact>
                      <SlipFact label="Order" mono>{s.orderNo}</SlipFact>
                      <SlipFact label="Load">{qty(s.quantity, s.uom)} {s.product}</SlipFact>
                      <SlipFact label="Expected net">{kg(toNumber(s.tonnes) * 1000)}</SlipFact>
                      <SlipFact label="Collection">{s.collection === "DELIVERY" ? "Delivery to site" : "Pickup at the plant"}</SlipFact>
                      <SlipFact label="Loading">{s.loadingPoint ? `Point ${s.loadingPoint}` : "Any point"}{s.scheduledDate ? ` · ${shortDay(s.scheduledDate)}` : ""}</SlipFact>
                      <SlipFact label="Truck on the slip" mono>{s.vehicleReg ?? "Not named yet"}</SlipFact>
                      <SlipFact label="Driver">{s.driverName ?? "Not named yet"}{s.driverPhone ? <span className="ml-1.5 text-faint">{s.driverPhone}</span> : null}</SlipFact>
                    </dl>
                  </div>
                ) : null}
              </>
            ) : completing && !form.supplierId && !form.itemCode ? (
              <p className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] text-accent-ink">
                {open!.supplierName ? `From ${open!.supplierName}${open!.material ? `, ${open!.material}` : ""}, as weighed at the first bridge.` : "The supplier and material are matched on the ticket after it is logged."}
              </p>
            ) : companyPickup ? (
              <p className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] text-accent-ink">
                {lookedUp?.pickup ? `On pickup ${lookedUp.pickup.apptNo}${lookedUp.pickup.supplierName ? ` from ${lookedUp.pickup.supplierName}` : ""}: the supplier and material come from the booking.`
                  : "A company truck with no pickup booked: the ticket is recorded and matched to its supplier afterwards."}
              </p>
            ) : (
              <div className="grid gap-4 sm:grid-cols-2">
                <Field label="Supplier" error={show("supplierId")}>
                  <NativeSelect value={form.supplierId} onChange={(e) => set("supplierId", e.target.value)} onBlur={() => setTouched((x) => ({ ...x, supplierId: true }))}>
                    <option value="">Choose…</option>
                    {(suppliers.data ?? []).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Material" error={show("itemCode")}>
                  <NativeSelect value={form.itemCode} onChange={(e) => set("itemCode", e.target.value)} onBlur={() => setTouched((x) => ({ ...x, itemCode: true }))}>
                    <option value="">Choose…</option>
                    {(items.data ?? []).filter((i) => i.kind === "RAW_MATERIAL" && i.active).map((i) => <option key={i.id} value={i.code}>{i.name}</option>)}
                  </NativeSelect>
                </Field>
                <Field label="Waybill number (optional)"><Input value={form.waybillNo} onChange={(e) => set("waybillNo", e.target.value)} maxLength={60} /></Field>
                <Field label="Waybill weight, kg (optional)"><Input {...waybillField} className="text-right tabular" /></Field>
              </div>
            )}
          </FormCard>

          <FormCard icon={<Truck />} title="Truck and weight" className="order-1">
            <div className="grid gap-4 sm:grid-cols-[1.3fr_1fr]">
              <Field label="Vehicle registration" error={show("vehicleReg")} hint={filled.vehicleReg}>
                <Input ref={regInput} autoFocus={!!correct} value={form.vehicleReg} onChange={(e) => set("vehicleReg", e.target.value.toUpperCase())} onBlur={() => setTouched((x) => ({ ...x, vehicleReg: true }))}
                  placeholder="GR 4410-24" className="h-11 font-mono text-[15px]" maxLength={20} autoComplete="off" />
              </Field>
              <Field label="Trailer (optional)"><Input value={form.trailerNo} onChange={(e) => set("trailerNo", e.target.value.toUpperCase())} className="h-11 font-mono" maxLength={30} /></Field>
            </div>
            {regChecked && truck.isFetching && !lookedUp ? <p className="-mt-2 text-[12px] text-faint">Checking the truck's visit…</p> : lookedUp?.found || lookedUp?.companyTruck ? (
              <p className="-mt-2 flex flex-wrap items-center gap-1.5 text-[12px] text-muted"><Wand2 className="size-3.5 text-accent" />
                {lookedUp.companyTruck ? `Company truck ${lookedUp.companyTruck.fleetNo}` : "Last seen"}
                {lookedUp.lastSeenAt ? `${lookedUp.companyTruck ? " · last weighed" : ""} ${relative(lookedUp.lastSeenAt)}` : ""}
                {lookedUp.lastParty ? ` · ${lookedUp.lastParty}` : ""}</p>
            ) : null}
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label="Driver" hint={filled.driverName}><Input value={form.driverName} onChange={(e) => set("driverName", e.target.value)} maxLength={120} /></Field>
              <Field label="Driver's phone" hint={filled.driverPhone}><Input value={form.driverPhone} onChange={(e) => set("driverPhone", e.target.value)} inputMode="tel" maxLength={20} /></Field>
            </div>
            {duplicate ? (
              <div className="rounded-xl border border-warn/40 bg-warn-soft p-3 text-[13px] text-warn">
                <p className="flex items-start gap-2 font-medium"><AlertTriangle className="mt-0.5 size-4 shrink-0" />
                  {form.vehicleReg} was {duplicate.source === "SCALE" ? "weighed by the scale" : "logged by hand"} {duplicate.minutesAgo} minute{duplicate.minutesAgo === 1 ? "" : "s"} ago on {duplicate.ticketNo}{duplicate.netKg ? ` (net ${kg(duplicate.netKg)})` : ""}.</p>
                <label className="mt-2 flex items-center gap-2 text-[12.5px] text-fg">
                  <input type="checkbox" checked={dupAck} onChange={(e) => setDupAck(e.target.checked)} className="size-4 accent-[var(--accent)]" />
                  This is a different weighing: log it anyway
                </label>
              </div>
            ) : null}
            {open ? (
              <p className="flex flex-wrap items-center gap-1.5 rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[12.5px] text-accent-ink">
                <Scale className="size-3.5 shrink-0" />
                <span>Weighed {open.tareKg ? "empty" : "loaded"} at the {BRIDGE[open.tareBridge ?? open.grossBridge ?? bridgeFor(open.operation, open.tareKg ? "tare" : "gross")].toLowerCase()}
                  {" "}on <span className="font-mono font-semibold">{open.ticketNo}</span>, {relative(open.tareAt ?? open.grossAt ?? open.weighedAt)}: this weighing completes it.</span>
              </p>
            ) : null}
            {one ? (
              <div className="grid gap-4 sm:grid-cols-2">
                {one === "gross"
                  ? <WeightField label={`${weightName(operation, "gross")}, kg`} sub={onBridge ? BRIDGE[onBridge] : undefined} value={form.gross} filled={filled.gross} error={show("gross")} history={lookedUp?.recentGrosses}
                      onChange={(v) => set("gross", v)} onBlur={() => setTouched((x) => ({ ...x, gross: true }))} onPick={(v) => set("gross", v)} />
                  : <WeightField label={`${weightName(operation, "tare")}, kg`} sub={onBridge ? BRIDGE[onBridge] : undefined} value={form.tare} filled={filled.tare} error={show("tare")} history={lookedUp?.recentTares}
                      onChange={(v) => set("tare", v)} onBlur={() => setTouched((x) => ({ ...x, tare: true }))} onPick={(v) => set("tare", v)} />}
                <OtherWeight operation={operation} weight={other!} open={completing ? open : null} />
              </div>
            ) : (
              <div className="grid gap-4 sm:grid-cols-2">
                <WeightField label="Gross, loaded (kg)" value={form.gross} filled={filled.gross} error={show("gross")} history={truck.data?.recentGrosses}
                  onChange={(v) => set("gross", v)} onBlur={() => setTouched((x) => ({ ...x, gross: true }))} onPick={(v) => set("gross", v)} />
                <WeightField label="Tare, empty (kg)" value={form.tare} filled={filled.tare} error={show("tare")} history={truck.data?.recentTares}
                  onChange={(v) => set("tare", v)} onBlur={() => setTouched((x) => ({ ...x, tare: true }))} onPick={(v) => set("tare", v)} />
              </div>
            )}
            {usual && one !== "gross" ? (
              <p className={cn("-mt-1 flex items-start gap-2 text-[12.5px]", tareOff !== null ? "rounded-xl border border-warn/40 bg-warn-soft px-3 py-2 font-medium text-warn" : "text-muted")} aria-live="polite">
                {tareOff !== null ? <AlertTriangle className="mt-0.5 size-4 shrink-0" /> : <Truck className="mt-0.5 size-3.5 shrink-0 text-faint" />}
                <span>{tareOff !== null
                  ? `${kg(Math.abs(tareOff))} ${tareOff > 0 ? "heavier" : "lighter"} than its usual empty weight of ${kg(usual.kg)} (${usual.basis}). ${tareOff > 0 ? (operation === "DISPATCH" ? "Check nothing extra is on board." : "Material may still be on board.") : "Check it is the same truck and trailer."} It is noted on the ticket, not refused.`
                  : `Usual empty weight ${kg(usual.kg)}, ${usual.basis}.`}</span>
              </p>
            ) : null}
            <NetHero net={net} expected={operation === "DISPATCH" && s ? toNumber(s.tonnes) * 1000 : null}
              waiting={one && !completing ? `The ${other === "gross" ? "loaded" : "empty"} weight comes from the ${BRIDGE[bridgeFor(operation, other!)].toLowerCase()}.` : null} />
          </FormCard>
          {error ? <p role="alert" className="order-3 rounded-xl border border-bad/30 bg-bad-soft px-3 py-2.5 text-[13px] text-bad">{error}</p> : null}
        </form>

        <aside className="grid min-w-[280px] max-w-[420px] flex-[1_1_320px] gap-4">
          <Card className="p-4">
            <p className="mb-3 text-[11.5px] font-semibold uppercase tracking-[0.08em] text-faint">Recent manual entries</p>
            {!recent.data ? <Skeleton className="h-40" /> : !recent.data.length ? (
              <p className="py-6 text-center text-[13px] text-muted">None yet.</p>
            ) : (
              <ul className="grid max-h-[560px] gap-2 overflow-y-auto">
                {recent.data.slice(0, 14).map((t) => (
                  <li key={t.id}>
                    <button onClick={() => setOpenTicket(t.id)} className={cn("w-full rounded-xl bg-surface-2 px-3 py-2 text-left text-[12.5px] hover:bg-surface-3", t.voidedAt && "opacity-60")}>
                      <span className="flex items-center justify-between gap-2">
                        <span className={cn("font-mono text-[12px] font-semibold text-ink", t.voidedAt && "line-through")}>{t.ticketNo}</span>
                        <span className="text-[11px] text-faint">{relative(t.createdAt)}</span>
                      </span>
                      <span className="mt-1 flex flex-wrap items-center gap-2 text-muted">
                        <span className="font-mono">{t.vehicleReg}</span><span>· {OPERATION[t.operation]}</span>{t.netKg ? <span>· {kg(t.netKg)}</span> : null}
                        {t.voidedAt ? <Badge tone="neutral" dot={false}>Voided</Badge> : t.reviewStatus && t.reviewStatus !== "APPROVED" ? <Badge tone={REVIEW[t.reviewStatus][1]} dot={false}>{REVIEW[t.reviewStatus][0]}</Badge> : null}
                      </span>
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </aside>
      </div>

      <div className="sticky bottom-0 z-20 mt-5 rounded-2xl border border-border bg-surface/95 shadow-[0_-8px_24px_-16px_#153a2b40] backdrop-blur">
        <div className="flex flex-wrap items-center gap-4 px-5 py-3">
          <div className="flex items-baseline gap-2">
            <span className="text-[11px] font-semibold uppercase tracking-[0.08em] text-faint">Net</span>
            <span className={cn("text-[22px] font-semibold tabular", net !== null && net <= 0 ? "text-bad" : "text-ink")}>{net !== null ? kg(net) : "—"}</span>
          </div>
          {gate && s ? (
            <span className={cn("inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-[12.5px] font-semibold ring-1",
              !slipBlocked ? "bg-good-soft text-good ring-good/25" : "bg-bad-soft text-bad ring-bad/25")}>
              {!slipBlocked ? <CircleCheck className="size-3.5" /> : <Ban className="size-3.5" />}
              {!slipBlocked ? "Cleared to load" : "Don't load"}
            </span>
          ) : null}
          <div className="flex-1" />
          <Pref checked={openAfter} onChange={(v) => pref(OPEN_KEY, v, setOpenAfter)} label="Open the ticket after logging" />
          {issues && Object.keys(touched).length ? <span className="flex items-center gap-1.5 text-[12.5px] text-warn"><AlertTriangle className="size-4" />{issues} to fix</span> : null}
          <Button variant="primary" size="lg" disabled={!canSubmit && !issues} loading={busy} onClick={() => void submit()}>
            {correcting ? `Replace ${correcting.ticketNo}` : checking ? "Checking the truck…" : !online ? "Keep on this device" : one ? `Log ${one === "gross" ? "loaded" : "empty"} weight` : "Log ticket"}
            <kbd className="ml-1 rounded border border-current/40 px-1.5 text-[10px] opacity-70">⌘⏎</kbd>
          </Button>
        </div>
      </div>
      <TicketSheet id={openTicket} onClose={() => setOpenTicket(null)} />
    </div>
  );
}

function Banner({ tone, icon, title, body, action }: { tone: "warn" | "accent" | "good"; icon: React.ReactNode; title: string; body?: React.ReactNode; action?: React.ReactNode }) {
  return (
    <div className={cn("mb-4 flex flex-wrap items-center gap-3 rounded-xl border p-3.5 [&>svg]:size-5",
      tone === "warn" ? "border-warn/30 bg-warn-soft text-warn" : tone === "good" ? "border-good/30 bg-good-soft text-good" : "border-accent/30 bg-accent-soft text-accent-ink")}>
      {icon}
      <div className="min-w-[220px] flex-1"><p className="text-[13.5px] font-semibold text-ink">{title}</p>{body ? <div className="text-[12.5px] text-fg/80">{body}</div> : null}</div>
      {action}
    </div>
  );
}

function FormCard({ icon, title, className, children }: { icon: React.ReactNode; title: string; className?: string; children: React.ReactNode }) {
  return (
    <Card className={cn("grid gap-4 p-5", className)}>
      <div className="flex items-center gap-3">
        <span className="grid size-9 place-items-center rounded-xl bg-accent-soft text-accent-ink [&_svg]:size-[18px]">{icon}</span>
        <p className="text-[14px] font-semibold text-ink">{title}</p>
      </div>
      {children}
    </Card>
  );
}

function SlipFact({ label, mono, children }: { label: string; mono?: boolean; children: React.ReactNode }) {
  return (
    <>
      <dt className="text-muted">{label}</dt>
      <dd className={cn("min-w-0 break-words font-medium text-ink", mono && "font-mono")}>{children}</dd>
    </>
  );
}

function WeightField({ label, sub, value, filled, error, history, onChange, onBlur, onPick }: {
  label: string; sub?: string; value: string; filled?: string; error?: string; history?: string[]; onChange: (v: string) => void; onBlur: () => void; onPick: (v: string) => void;
}) {
  const id = React.useId();
  const field = useGroupedField(value, onChange, 3);
  return (
    <Field htmlFor={id} label={<span className="flex flex-wrap items-center gap-2">{label}{sub ? <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{sub}</span> : null}{filled ? <span className="rounded-full bg-accent-soft px-1.5 text-[10.5px] font-medium text-accent-ink">from history</span> : null}</span>} error={error}>
      <div className="grid gap-1.5">
        <Input id={id} aria-label={label} {...field} onBlur={onBlur} className="h-11 text-right text-[17px] font-semibold tabular" placeholder="0" />
        {history?.length ? <div className="flex flex-wrap gap-1">{history.slice(0, 4).map((h) => (
          <button key={h} type="button" onClick={() => onPick(String(Math.round(toNumber(h))))} className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[11px] tabular text-muted hover:bg-surface-3 hover:text-ink">{kg(h)}</button>
        ))}</div> : null}
      </div>
    </Field>
  );
}

/**
 * The weight this weighing does not take: the first bridge's, already on the truck's ticket (so the net shows as the second is
 * typed), or the other bridge's, still to come.
 */
function OtherWeight({ operation, weight, open }: { operation: Operation; weight: "gross" | "tare"; open: Ticket | null }) {
  const bridge = bridgeFor(operation, weight);
  const value = open ? (weight === "gross" ? open.grossKg : open.tareKg) : null;
  const at = open ? (weight === "gross" ? open.grossAt : open.tareAt) ?? open.weighedAt : null;
  const by = open ? (weight === "gross" ? open.grossBy : open.tareBy) : null;
  const source = open ? (weight === "gross" ? open.grossSource : open.tareSource) ?? open.source : null;
  return (
    <div className="grid gap-1.5" aria-label={`${weightName(operation, weight)} from the ${BRIDGE[bridge].toLowerCase()}`}>
      <span className="flex flex-wrap items-center gap-2 text-[13px] font-medium text-fg">{weightName(operation, weight)}, kg
        <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{BRIDGE[bridge]}</span></span>
      {value ? (
        <div className="flex h-11 items-center justify-between gap-3 rounded-lg border border-border bg-surface-2 px-3">
          <span className="flex min-w-0 items-center gap-1.5 truncate text-[11.5px] text-faint">
            {source === "MANUAL" ? <PencilLine className="size-3.5 shrink-0 text-warn" /> : <Radio className="size-3.5 shrink-0 text-accent" />}
            <span className="truncate">{relative(at!)}{by ? ` · ${by}` : ""}</span>
          </span>
          <span className="text-[17px] font-semibold tabular text-ink">{Math.round(toNumber(value)).toLocaleString("en-GH")}</span>
        </div>
      ) : (
        <div className="flex h-11 items-center rounded-lg border border-dashed border-border px-3 text-[12.5px] text-faint">
          {operation === "DISPATCH" ? (weight === "gross" ? "Weighed loaded as it leaves" : "Weighed empty as it comes in") : weight === "gross" ? "Weighed loaded as it arrives" : "Weighed empty as it leaves"}
        </div>
      )}
    </div>
  );
}

function NetHero({ net, expected, waiting }: { net: number | null; expected: number | null; waiting?: string | null }) {
  const diff = net !== null && expected ? net - expected : null;
  const pct = diff !== null && expected ? Math.abs(diff) * 100 / expected : null;
  return (
    <div className={cn("flex flex-wrap items-end justify-between gap-3 rounded-2xl border p-4",
      net !== null && net <= 0 ? "border-bad/30 bg-bad-soft" : pct !== null && pct > 0.5 ? "border-warn/30 bg-warn-soft" : "border-border bg-surface-2")}>
      <div>
        <p className="text-[12px] font-medium text-muted">Net weight</p>
        <p className="text-[32px] font-semibold leading-none tabular text-ink">{net !== null ? kg(net) : "—"}</p>
        {waiting && net === null ? <p className="mt-1.5 text-[12px] text-faint">{waiting}</p> : null}
      </div>
      {expected ? (
        <p className={cn("text-right text-[12.5px]", pct !== null && pct > 0.5 ? "font-medium text-warn" : "text-muted")}>
          Slip expects {kg(expected)}{diff !== null ? <><br />{diff === 0 ? "Exactly the slip" : `${kg(Math.abs(diff))} ${diff > 0 ? "over" : "under"} (${pct!.toFixed(1)}%)${pct! > 0.5 ? ": may be held for the sales manager" : ""}`}</> : null}
        </p>
      ) : null}
    </div>
  );
}

function Pref({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <label className="flex cursor-pointer items-center gap-2">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} className="size-4 accent-[var(--accent)]" />
      <span className="text-[12.5px] font-medium text-fg">{label}</span>
    </label>
  );
}
