"use client";

import { useGroupedField } from "@/components/grouped-field";
import { Badge, Button, Card, cn, Field, Input, NativeSelect, PageHeader, relative, Segmented, Skeleton, time, toast, toNumber } from "@pms/ui";
import {
  AlertTriangle, ArrowLeftRight, Ban, CircleCheck, Clock, Copy, Hourglass, ListChecks, Lock, Package, PencilLine, Radio, RotateCcw, Scale, ScanLine,
  ShieldAlert, Truck, Wand2, WifiOff, X,
} from "lucide-react";
import Link from "next/link";
import { parseAsString, useQueryState } from "nuqs";
import * as React from "react";
import { OutcomeBadge, party, TicketSheet } from "@/components/operations/ticket-sheet";
import { today } from "@/components/toolbar";
import { api, ApiError, newKey, useApi } from "@/lib/api";
import { useCan } from "@/lib/me";
import {
  BRIDGE, type Bridge, bridgeFor, type BridgesBoard, GROSS_REASON, type GrossReason, type Item, kg, OFFLOAD_BAY, type Operation, OPERATION, OPS, qty, REVIEW,
  type SlipLookup, type Supplier, type Ticket, type TruckLookup, weightName,
} from "@/lib/operations";
import { shortDay } from "@/lib/sales";
import { useQueryClient } from "@tanstack/react-query";

const QUEUE_KEY = "gc.weighbridge.manual-queue";
const OPEN_KEY = "gc.weighbridge.manual-open";
/** The bridge this screen stands at, remembered on the device. */
const STATION_KEY = "gc.weighbridge.station";
const REG = /^[A-Za-z0-9][A-Za-z0-9 -]{1,18}[A-Za-z0-9]$/;
const FROM_SLIP = "From the loading slip";
const FROM_HISTORY = "From the truck's history";
const FROM_BOOKING = "From the supplier booking";
const FROM_EXPECTED = "Empty weight plus the load";

/** A scanned or typed loading slip: its number, the token in its QR code, or the QR's check link. Anything else is a plate. */
function slipRef(text: string): string {
  const v = text.trim();
  const link = v.match(/\/verify\/([A-Za-z0-9_-]{16,128})\/?$/);
  if (link) return link[1];
  if (/^ls-\d{4}-\d{6}$/i.test(v)) return v.toUpperCase();
  return /^[0-9a-f]{32}$/i.test(v) ? v.toLowerCase() : "";
}

type Form = {
  vehicleReg: string; gross: string; tare: string; supplierId: string; itemCode: string; waybillNo: string;
  waybillKg: string; driverName: string; driverPhone: string; trailerNo: string;
  /** Why a typed loaded weight is off the expected one, past the tolerance. */
  grossReason: string; grossNote: string;
};
type Queued = { body: Record<string, unknown>; queuedAt: string };
type Weight = "gross" | "tare";
const sameTruck = (a: string | null | undefined, b: string | null | undefined) => !!a && !!b && a.replace(/[\s-]/g, "").toUpperCase() === b.replace(/[\s-]/g, "").toUpperCase();
const said = (w: Weight) => (w === "gross" ? "loaded" : "empty");

function emptyForm(keep: Partial<Form> = {}): Form {
  return {
    vehicleReg: "", gross: "", tare: "", supplierId: "", itemCode: "", waybillNo: "", waybillKg: "",
    driverName: "", driverPhone: "", trailerNo: "", grossReason: "", grossNote: "", ...keep,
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
 * The supervisor reviews it afterwards, without holding the truck. Offline, it is kept on this device and sent when the connection returns, in order and once.
 *
 * The truck number is what the operator types: it brings up the loading slip the truck is here for now (never one already
 * used) and the ticket it is part-way through. Each screen stands at one bridge, remembered on the device, and takes one
 * weighing in order. A cement truck is weighed empty at the entry bridge while the loaded weight and the net stay locked; at
 * the exit bridge its empty weight comes from the ticket, and the loaded weight opens once the loading bay has loaded it.
 * A delivery is the other way round: loaded at the entry, empty at the exit after offloading.
 */
export default function ManualEntry() {
  const can = useCan();
  const qc = useQueryClient();
  const [correct, setCorrect] = useQueryState("correct", parseAsString);
  // From a bridge's waiting list: the truck, and the bridge it is waiting at.
  const [askedReg, setAskedReg] = useQueryState("reg", parseAsString);
  const [askedBridge, setAskedBridge] = useQueryState("bridge", parseAsString);
  const [station, setStation] = React.useState<Bridge>("ENTRY");
  const [form, setForm] = React.useState<Form>(() => emptyForm());
  // Which fields were filled for the operator, and from where; typing over one clears it.
  const [filled, setFilled] = React.useState<Partial<Record<keyof Form, string>>>({});
  const [touched, setTouched] = React.useState<Partial<Record<keyof Form, boolean>>>({});
  const [regChecked, setRegChecked] = React.useState("");
  const [scanned, setScanned] = React.useState("");
  const [kind, setKind] = React.useState<Operation | null>(null);
  const [dupAck, setDupAck] = React.useState(false);
  const [busy, setBusy] = React.useState(false);
  const [error, setError] = React.useState("");
  const [created, setCreated] = React.useState<Ticket | null>(null);
  const [openTicket, setOpenTicket] = React.useState<string | null>(null);
  const [queue, setQueue] = React.useState<Queued[]>([]);
  const [online, setOnline] = React.useState(true);
  const [syncing, setSyncing] = React.useState(false);
  const [openAfter, setOpenAfter] = React.useState(false);
  const regInput = React.useRef<HTMLInputElement>(null);

  React.useEffect(() => {
    setQueue(readQueue());
    setOnline(navigator.onLine);
    try {
      setOpenAfter(localStorage.getItem(OPEN_KEY) === "true");
      const b = localStorage.getItem(STATION_KEY);
      if (b === "ENTRY" || b === "EXIT") setStation(b);
    } catch { /* defaults */ }
  }, []);
  React.useEffect(() => {
    if (!askedReg && !askedBridge) return;
    if (askedReg) setForm((f) => ({ ...f, vehicleReg: askedReg.toUpperCase().slice(0, 20) }));
    if (askedBridge === "ENTRY" || askedBridge === "EXIT") setStation(askedBridge); // this visit only; the device keeps its own
    void setAskedReg(null); void setAskedBridge(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [askedReg, askedBridge]);
  const chooseStation = (b: Bridge) => {
    setStation(b); setError("");
    try { localStorage.setItem(STATION_KEY, b); } catch { /* fine */ }
  };

  /* ---------------------------------------------------------------- correcting a wrong entry */
  const original = useApi<Ticket[]>(correct ? `${OPS}/weighbridge/tickets` : null, { q: correct ?? "", from: today(-30), to: today(), voided: true });
  const correcting = original.data?.find((t) => t.ticketNo === correct) ?? null;
  React.useEffect(() => {
    if (!correcting) return;
    setForm(emptyForm({
      vehicleReg: correcting.vehicleReg, supplierId: correcting.supplierId ?? "",
      waybillNo: correcting.waybillNo ?? "", waybillKg: correcting.waybillKg ?? "", driverName: correcting.driverName ?? "", driverPhone: correcting.driverPhone ?? "",
      trailerNo: correcting.trailerNo ?? "", gross: correcting.grossKg ? String(toNumber(correcting.grossKg)) : "", tare: correcting.tareKg ? String(toNumber(correcting.tareKg)) : "",
    }));
    setFilled({});
  }, [correcting]);

  /* ---------------------------------------------------------------- the truck, as it is typed */
  React.useEffect(() => {
    const t = setTimeout(() => setRegChecked(form.vehicleReg.trim().length >= 4 ? form.vehicleReg.trim() : ""), 450);
    return () => clearTimeout(t);
  }, [form.vehicleReg]);
  // Checked again every few seconds: the loading bay's go-ahead and sales' clearance arrive by themselves.
  const truck = useApi<TruckLookup>(regChecked ? `${OPS}/weighbridge/truck` : null, { reg: regChecked }, { refetchInterval: 10_000 });
  const waiting = useApi<BridgesBoard>(`${OPS}/weighbridge/bridges`, undefined, { refetchInterval: 15_000, keepPrevious: true });
  // A slip scanned into the truck box: its truck comes up, unless the slip is used.
  const scan = useApi<SlipLookup>(scanned ? `${OPS}/weighbridge/slip` : null, { ref: scanned });

  const lookedUp = truck.data && sameTruck(truck.data.reg, form.vehicleReg) ? truck.data : undefined;
  // The gate already knows why the truck came in: a supplier delivery is weighed loaded first, a cement truck empty first.
  const gatePurpose = form.vehicleReg.trim().length >= 4
    ? waiting.data?.toWeighIn.find((p) => sameTruck(p.vehicleReg, form.vehicleReg))?.purpose ?? null : null;
  const s = !correcting ? lookedUp?.cementSlip ?? null : null;
  const open = !correcting && lookedUp?.openTicket ? lookedUp.openTicket : null;
  // An unfinished ticket on an older slip isn't this visit's: the empty weight on the slip it is here for closes it.
  const visit = open && !(open.operation === "DISPATCH" && open.slipId && s && open.slipId !== s.id) ? open : null;
  const operation: Operation = correcting ? correcting.operation : visit ? visit.operation
    : kind ?? (s ? "DISPATCH" : lookedUp?.supplierDelivery || gatePurpose === "SUPPLIER_DELIVERY" ? "RECEIPT"
      : gatePurpose === "CEMENT_DISPATCH" || !lookedUp ? "DISPATCH" : "RECEIPT");
  // Until the truck is known (and the gate hasn't said), the screen doesn't guess which weight comes first.
  const undecided = !correcting && !visit && !kind && !lookedUp && !gatePurpose && !truck.error && online;
  // The weight this bridge takes: cement is weighed empty coming in and loaded going out; material the other way round.
  const takes: Weight = (operation === "DISPATCH") === (station === "EXIT") ? "gross" : "tare";
  const first: Weight = operation === "DISPATCH" ? "tare" : "gross";
  const onTicket = (w: Weight) => (visit ? (w === "gross" ? visit.grossKg : visit.tareKg) : null);
  const completing = !!visit && !onTicket(takes);
  const companyTruck = !!lookedUp?.companyTruck;
  const checking = !correcting && form.vehicleReg.trim().length >= 4 && !lookedUp && !truck.error;

  /** Why this bridge can't take a weighing for the truck now, in the order the plant checks. */
  const stop: { title: string; body?: string; switchTo?: Bridge } | null = correcting || !lookedUp ? null
    : visit?.refusedAt ? {
      title: `The warehouse refused this load${visit.refusalReason ? ` (${visit.refusalReason})` : ""}`,
      body: "It leaves loaded, without an empty weight: the gate lets it out.",
    }
    : visit && !completing ? {
      title: `Already weighed ${said(takes)} at ${time(visit[takes === "gross" ? "grossAt" : "tareAt"] ?? visit.weighedAt)} on ${visit.ticketNo}`,
      body: `Weigh it ${said(takes === "gross" ? "tare" : "gross")} at the ${BRIDGE[bridgeFor(operation, takes === "gross" ? "tare" : "gross")].toLowerCase()}.`,
      switchTo: bridgeFor(operation, takes === "gross" ? "tare" : "gross"),
    }
      : !visit && takes !== first && !(operation === "RECEIPT" && companyTruck) ? {
        title: `Not weighed ${said(first)} yet`, body: `${BRIDGE[bridgeFor(operation, first)]} first.`, switchTo: bridgeFor(operation, first),
      }
        : operation === "DISPATCH" && !s ? { title: `No open loading slip for ${lookedUp.reg}`, body: "Send the driver to the sales office." }
          : null;
  const bayWait = !stop && !correcting && operation === "DISPATCH" && takes === "gross" && !!s && lookedUp?.bayConfirms !== false && s.status !== "LOADED";
  // A delivery is weighed empty only once the warehouse has confirmed it offloaded, as cement waits for the loading bay.
  const offloadWait = !stop && !correcting && operation === "RECEIPT" && takes === "tare" && !!visit?.grossKg && !visit.offloadedAt;

  const suppliers = useApi<Supplier[]>(operation === "RECEIPT" ? `${OPS}/weighbridge/suppliers` : null);
  const items = useApi<Item[]>(operation === "RECEIPT" ? `${OPS}/inventory/items` : null);
  const recent = useApi<Ticket[]>(`${OPS}/weighbridge/tickets`, { source: "MANUAL", from: today(-1), to: today(), voided: true }, { refetchInterval: 30_000 });

  /** Fills what the operator hasn't typed, and says where it came from; every filled field stays editable. */
  const filledFrom = React.useRef(filled);
  React.useEffect(() => { filledFrom.current = filled; }, [filled]);
  const fillIn = (values: Partial<Form>, from: string) => {
    setForm((f) => {
      const patch: Partial<Form> = {};
      for (const [k, v] of Object.entries(values) as [keyof Form, string | undefined][]) {
        if (v && v !== f[k] && (!f[k].trim() || ((from === FROM_SLIP || from === FROM_BOOKING) && filledFrom.current[k] === FROM_HISTORY))) patch[k] = v;
      }
      if (!Object.keys(patch).length) return f;
      setFilled((x) => ({ ...x, ...Object.fromEntries(Object.keys(patch).map((k) => [k, from])) }));
      return { ...f, ...patch };
    });
  };

  // A booked supplier truck brings its supplier, material and driver; first, so the truck's history only fills what is left.
  const booking = !correcting && operation === "RECEIPT" && !companyTruck ? lookedUp?.supplierDelivery ?? null : null;
  React.useEffect(() => {
    if (!booking || completing) return;
    fillIn({
      supplierId: booking.supplierId, itemCode: booking.itemCode ?? undefined,
      driverName: booking.driverName ?? undefined, driverPhone: booking.driverPhone ?? undefined,
    }, FROM_BOOKING);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [booking?.appointmentNo, completing]);

  // The slip names the driver; the truck's history fills its usual empty weight where it is weighed empty, and its last driver.
  React.useEffect(() => {
    if (!s) return;
    fillIn({ driverName: s.driverName ?? undefined, driverPhone: s.driverPhone ?? undefined }, FROM_SLIP);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s?.id]);
  React.useEffect(() => {
    const info = lookedUp;
    if (!info || correcting) return;
    fillIn({
      tare: takes !== "tare" || stop || completing ? undefined : info.lastTare ? String(Math.round(toNumber(info.lastTare)))
        : info.companyTruck?.storedTareKg ? String(Math.round(toNumber(info.companyTruck.storedTareKg))) : undefined,
      driverName: info.lastDriver ?? undefined,
    }, FROM_HISTORY);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lookedUp?.reg, correcting, takes, !!stop, completing]);

  // A cement truck's loaded weight is prefilled with what it should weigh: its empty weight plus the load, as the loading bay
  // hands it on. The operator types over it when the scale reads otherwise; past the tolerance they say why.
  const expectedGross = !correcting && operation === "DISPATCH" && takes === "gross" && completing && !stop && !bayWait && lookedUp?.loadedGrossKg
    ? toNumber(lookedUp.loadedGrossKg) : null;
  React.useEffect(() => {
    if (expectedGross === null) return;
    setForm((f) => ({ ...f, gross: String(Math.round(expectedGross)), grossReason: "", grossNote: "" }));
    setFilled((x) => ({ ...x, gross: FROM_EXPECTED }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [expectedGross, visit?.id]);
  const grossTolerance = lookedUp?.grossToleranceKg != null ? toNumber(lookedUp.grossToleranceKg) : 100;
  const bagKg = s && s.uom === "BAG" && toNumber(s.quantity) > 0 ? (toNumber(s.tonnes) * 1000) / toNumber(s.quantity) : null;
  const grossReasons = (lookedUp?.grossReasons ?? GROSS_REASON) as Record<GrossReason, string>;

  // A scanned slip brings its truck up; a used one is refused here.
  const scanProblem = !scanned ? "" : scan.error ? (scan.error.status === 404 ? `There is no loading slip ${scanned}.` : scan.error.message)
    : scan.data?.cementSlip.status === "DISPATCHED"
      ? `Slip ${scan.data.cementSlip.slipNo} was used${scan.data.cementSlip.dispatchedAt ? ` on ${shortDay(scan.data.cementSlip.dispatchedAt)} at ${time(scan.data.cementSlip.dispatchedAt)}` : ""}${scan.data.cementSlip.weighbridgeTicket ? ` on ${scan.data.cementSlip.weighbridgeTicket}` : ""}: not valid.`
      : scan.data?.cementSlip.status === "CANCELLED" ? `Slip ${scan.data.cementSlip.slipNo} was cancelled: not valid.`
        : scan.data && !scan.data.cementSlip.vehicleReg ? `No truck is named on slip ${scan.data.cementSlip.slipNo} yet.` : "";
  React.useEffect(() => {
    const slip = scan.data?.cementSlip;
    if (!slip || !slip.vehicleReg || slip.status === "DISPATCHED" || slip.status === "CANCELLED") return;
    setForm((f) => ({ ...f, vehicleReg: slip.vehicleReg!.toUpperCase() }));
    setFilled((x) => ({ ...x, vehicleReg: FROM_SLIP }));
    setScanned("");
  }, [scan.data]);

  const set = (k: keyof Form, v: string) => {
    setForm((f) => ({ ...f, [k]: v }));
    setFilled((x) => (x[k] ? { ...x, [k]: undefined } : x));
    setError(""); // the last refusal no longer describes what is on screen
    if (k === "vehicleReg") { setDupAck(false); setKind(null); }
  };
  const typeTruck = (v: string) => {
    const ref = slipRef(v);
    if (ref) { setScanned(ref); set("vehicleReg", ""); return; }
    setScanned("");
    set("vehicleReg", v.toUpperCase());
  };
  const waybillField = useGroupedField(form.waybillKg, (v) => set("waybillKg", v), 3);

  /* ---------------------------------------------------------------- what's wrong, before sending */
  const gross = toNumber(form.gross), tare = toNumber(form.tare);
  // Nothing is typed before the truck is known, unless it can't be checked (offline): the server checks it when it is sent.
  const known = !!lookedUp || !!truck.error || !online;
  const typed = (w: Weight) => correcting ? true : known && !stop && !bayWait && !offloadWait && w === takes;
  const value = (w: Weight): number | null => typed(w) ? (form[w] ? (w === "gross" ? gross : tare) : null) : onTicket(w) ? toNumber(onTicket(w)) : null;
  // The typed loaded weight against the expected one.
  const grossDiff = expectedGross !== null && typed("gross") && form.gross ? Math.round((gross - expectedGross) * 10) / 10 : null;
  const grossOutside = grossDiff !== null && Math.abs(grossDiff) > grossTolerance;
  const grossNow = value("gross"), tareNow = value("tare");
  const net = grossNow !== null && tareNow !== null ? grossNow - tareNow : null;
  const companyPickup = operation === "RECEIPT" && companyTruck;
  const errors: Partial<Record<keyof Form, string>> = {};
  if (!REG.test(form.vehicleReg.trim())) errors.vehicleReg = "Enter the truck number as on the plate, for example GR 4410-24.";
  if (typed("gross")) { if (!form.gross) errors.gross = "Enter the loaded weight."; else if (gross < 500 || gross > 150000) errors.gross = "Between 500 and 150,000 kg."; }
  if (typed("tare")) { if (!form.tare) errors.tare = "Enter the empty weight."; else if (tare < 500 || tare > 150000) errors.tare = "Between 500 and 150,000 kg."; }
  if (net !== null && net <= 0) errors[correcting ? "gross" : takes] = correcting ? "The loaded weight must be more than the empty weight."
    : takes === "gross" ? `The loaded weight must be more than the empty weight of ${kg(tareNow)}.`
      : `The empty weight must be less than the loaded weight of ${kg(grossNow)}.`;
  if (grossOutside && !form.grossReason) errors.grossReason = "Pick why the loaded weight is off.";
  if (grossOutside && form.grossReason === "OTHER" && !form.grossNote.trim()) errors.grossNote = "Say in a few words why.";
  // Completing a delivery's ticket: its supplier and material came with the first weighing (or are matched on the ticket).
  if (operation === "RECEIPT" && !companyPickup && !completing && !form.supplierId) errors.supplierId = "Choose the supplier.";
  if (operation === "RECEIPT" && !companyPickup && !completing && !form.itemCode) errors.itemCode = "Choose the material.";
  const gate = operation === "DISPATCH" && !correcting ? lookedUp?.gate : undefined;
  const problems = gate?.problems ?? [];
  const slipBlocked = !!gate && !gate.mayEnter;
  // The truck's own first weighing minutes ago is not a duplicate of the weighing that completes it.
  const duplicate = lookedUp?.duplicate && !correcting && !(completing && lookedUp.duplicate.ticketNo === visit!.ticketNo) ? lookedUp.duplicate : null;
  const closing = operation === "DISPATCH" && takes === "tare" && !visit && !stop ? lookedUp?.supersedes ?? [] : [];
  const issues = Object.keys(errors).length;
  const canSubmit = !issues && !busy && !checking && !stop && !bayWait && !offloadWait && !slipBlocked && (!duplicate || dupAck) && can("WEIGHBRIDGE_RECORD");
  const show = (k: keyof Form) => touched[k] && errors[k] ? errors[k] : undefined;
  // The empty weight against the truck's usual one: a note for the operator, never a reason to refuse.
  const usual = lookedUp?.usualTare;
  const tareTyped = typed("tare") && form.tare ? tare : null;
  const tareOff = usual && tareTyped !== null && Math.abs(tareTyped - toNumber(usual.kg)) > toNumber(usual.tolerance) ? tareTyped - toNumber(usual.kg) : null;

  const body = (): Record<string, unknown> => ({
    vehicleReg: form.vehicleReg.trim(), operation, grossKg: typed("gross") ? form.gross : null, tareKg: typed("tare") ? form.tare : null,
    grossReason: grossOutside ? form.grossReason || null : null, grossNote: grossOutside ? form.grossNote.trim() || null : null,
    bridge: correcting ? null : station,
    // The slip it was weighed on: if it was used meanwhile (an entry kept offline), the server refuses it.
    loadingSlipRef: operation !== "DISPATCH" ? null : correcting ? correcting.slipNo : visit?.slipNo ?? s?.slipNo ?? null,
    supplierId: operation === "RECEIPT" && form.supplierId ? form.supplierId : null, itemCode: operation === "RECEIPT" && form.itemCode ? form.itemCode : null,
    waybillNo: operation === "RECEIPT" ? form.waybillNo.trim() || null : null, waybillKg: operation === "RECEIPT" && form.waybillKg ? form.waybillKg : null,
    driverName: form.driverName.trim() || null, driverPhone: form.driverPhone.trim() || null, trailerNo: form.trailerNo.trim() || null,
    correctsTicketNo: correcting?.ticketNo ?? null, duplicateAck: duplicate ? true : null, clientRef: newKey(), capturedAt: new Date().toISOString(),
  });

  const reset = () => {
    setForm(emptyForm());
    setFilled({}); setTouched({}); setDupAck(false); setError(""); setRegChecked(""); setScanned(""); setKind(null);
    if (correct) setCorrect(null);
    regInput.current?.focus();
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
      toast.success(`${t.ticketNo} logged`, { description: t.netKg ? `${t.vehicleReg} · net ${kg(t.netKg)}` : `${t.vehicleReg} · next: the ${BRIDGE[station === "ENTRY" ? "EXIT" : "ENTRY"].toLowerCase()}` });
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
        toast.warning("No connection: kept on this device", { description: "Sent when the connection returns." });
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

  // Trucks waiting at this bridge: let in by the gate for the entry bridge, weighed once for the exit bridge.
  const here = React.useMemo(() => {
    const d = waiting.data;
    if (!d) return [];
    const list = station === "ENTRY"
      ? d.toWeighIn.map((p) => ({ reg: p.vehicleReg, note: [p.party ?? p.slipNo, p.purpose === "SUPPLIER_DELIVERY" ? "weigh loaded" : p.purpose === "CEMENT_DISPATCH" ? "weigh empty" : null].filter(Boolean).join(" · ") }))
      : [];
    for (const w of d.toWeighOut) if (w.bridge === station) list.push({ reg: w.ticket.vehicleReg,
      note: w.ticket.operation === "RECEIPT" ? [w.ticket.supplierName, "weigh empty"].filter(Boolean).join(" · ")
        : w.stage === "READY" ? "Loaded" : w.ticket.customerName ?? "" });
    return list.filter((x, i, all) => all.findIndex((y) => sameTruck(y.reg, x.reg)) === i).slice(0, 10);
  }, [waiting.data, station]);

  /** One weight box: typed here, on the ticket from the other bridge, or locked until its turn. */
  const weightCell = (w: Weight) => {
    const bridge = bridgeFor(operation, w);
    const label = `${weightName(operation, w)}, kg`;
    if (typed(w) && w === "gross" && expectedGross !== null) {
      return <TypedGross key={w} label={label} bridge={BRIDGE[bridge]} value={form.gross} expected={expectedGross} tolerance={grossTolerance} bagKg={bagKg}
        loaded={s?.status === "LOADED"} error={show("gross")}
        onChange={(v) => { set("gross", v); if (v) setTouched((x) => ({ ...x, gross: true })); }} onBlur={() => setTouched((x) => ({ ...x, gross: true }))} />;
    }
    if (typed(w)) {
      return <WeightField key={w} label={label} sub={BRIDGE[bridge]} value={form[w]} filled={filled[w]} error={show(w)} autoFocus={!correcting && !!(lookedUp?.cementSlip || lookedUp?.openTicket)}
        history={w === "gross" ? lookedUp?.recentGrosses : lookedUp?.recentTares}
        onChange={(v) => set(w, v)} onBlur={() => setTouched((x) => ({ ...x, [w]: true }))} onPick={(v) => set(w, v)} />;
    }
    if (visit && onTicket(w)) return <OtherWeight key={w} operation={operation} weight={w} open={visit} />;
    const why = !known ? "Type the truck number"
      : w === takes ? (bayWait ? "Waiting for the loading bay" : offloadWait ? "Waiting for the warehouse" : `At the ${BRIDGE[bridge].toLowerCase()}`)
        : stop ? `At the ${BRIDGE[bridge].toLowerCase()}` : `Unlocks once the ${said(takes)} weight is logged`;
    return <LockedWeight key={w} label={label} bridge={BRIDGE[bridge]} note={why} wait={w === takes && (bayWait || offloadWait)} />;
  };
  const order: Weight[] = operation === "DISPATCH" ? ["tare", "gross"] : ["gross", "tare"];
  const action = correcting ? `Replace ${correcting.ticketNo}` : checking ? "Checking the truck…" : !online ? "Keep on this device" : `Log ${said(takes)} weight`;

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
          body={correcting ? `Logging this replaces ${correcting.ticketNo}, which is voided and linked to it. Both are kept.` : "Finding the weighing…"}
          action={<Button size="sm" variant="ghost" onClick={() => { setCorrect(null); setForm(emptyForm()); setFilled({}); }}>Cancel correction</Button>} />
      ) : null}
      {created ? (
        <Banner tone="good" icon={<CircleCheck />} title={`${created.ticketNo} logged`}
          body={<span>{created.vehicleReg} · {created.netKg ? `net ${kg(created.netKg)}` : `${created.tareKg ? "empty" : "loaded"} ${kg(created.tareKg ?? created.grossKg)}, next at the ${BRIDGE[created.tareKg ? bridgeFor(created.operation, "gross") : bridgeFor(created.operation, "tare")].toLowerCase()}`} · {party(created)} · <OutcomeBadge t={created} /></span>}
          action={<div className="flex gap-2">
            <Button size="sm" onClick={() => { void navigator.clipboard?.writeText(created.ticketNo); toast.success("Weighing number copied"); }}><Copy />Copy</Button>
            <Button size="sm" variant="primary" onClick={() => setOpenTicket(created.id)}>Open weighing</Button>
            <Button size="sm" variant="ghost" onClick={() => setCreated(null)} aria-label="Dismiss"><X /></Button>
          </div>} />
      ) : null}

      {!correcting ? (
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3">
          <div className="flex items-center gap-3">
            <span className="grid size-9 place-items-center rounded-xl bg-accent-soft text-accent-ink"><Scale className="size-[18px]" /></span>
            <div>
              <p className="text-[14px] font-semibold text-ink">This screen: {BRIDGE[station].toLowerCase()}</p>
              <p className="text-[12px] text-muted">{station === "ENTRY" ? "Cement trucks empty · deliveries loaded" : "Cement trucks loaded · deliveries empty"}</p>
            </div>
          </div>
          <Segmented<Bridge> value={station} onChange={chooseStation} className="w-full sm:w-auto [&>button]:flex-1 [&>button]:whitespace-nowrap"
            options={[{ value: "ENTRY", label: "Entry bridge" }, { value: "EXIT", label: "Exit bridge" }]} />
        </div>
      ) : null}

      <div className="flex flex-wrap items-start gap-5">
        <form className="grid min-w-0 flex-[1_1_520px] gap-4" onSubmit={(e) => { e.preventDefault(); void submit(); }} noValidate>
          <FormCard icon={<Truck />} title="Truck">
            <div className="grid items-start gap-4 sm:grid-cols-[1.3fr_1fr]">
              <Field label="Truck number" error={show("vehicleReg") ?? (scanProblem || undefined)} hint={filled.vehicleReg ?? "Type the plate, or scan the driver's slip"}>
                <Input ref={regInput} autoFocus={!correct} value={form.vehicleReg} onChange={(e) => typeTruck(e.target.value)} onBlur={() => setTouched((x) => ({ ...x, vehicleReg: true }))}
                  placeholder="GR 4410-24" className="h-12 font-mono text-[17px] font-semibold tracking-wide" maxLength={200} autoComplete="off" aria-invalid={!!scanProblem || undefined} />
              </Field>
              <Field label="Trailer (optional)"><Input value={form.trailerNo} onChange={(e) => set("trailerNo", e.target.value.toUpperCase())} className="h-12 font-mono" maxLength={30} /></Field>
            </div>
            {!form.vehicleReg.trim() && !correcting && here.length ? (
              <div className="-mt-1 grid gap-1.5">
                <p className="text-[11.5px] font-semibold uppercase tracking-[0.08em] text-faint">Waiting at this bridge</p>
                <div className="flex flex-wrap gap-1.5">
                  {here.map((x) => (
                    <button key={x.reg} type="button" onMouseDown={(e) => e.preventDefault()} onClick={() => typeTruck(x.reg)}
                      className="inline-flex max-w-full items-center gap-1.5 rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-[12.5px] hover:border-accent/40 hover:bg-accent-soft">
                      <span className="font-mono font-semibold text-ink">{x.reg}</span>{x.note ? <span className="truncate text-muted">{x.note}</span> : null}
                    </button>
                  ))}
                </div>
              </div>
            ) : null}
            {scanned && scan.isLoading ? <p className="-mt-2 text-[12px] text-faint">Reading the slip…</p> : null}
            {regChecked && truck.isFetching && !lookedUp ? <p className="-mt-2 text-[12px] text-faint">Checking the truck…</p> : lookedUp?.found || lookedUp?.companyTruck ? (
              <p className="-mt-2 flex flex-wrap items-center gap-1.5 text-[12px] text-muted"><Wand2 className="size-3.5 text-accent" />
                {lookedUp.companyTruck ? `Company truck ${lookedUp.companyTruck.fleetNo}` : "Last seen"}
                {lookedUp.lastSeenAt ? `${lookedUp.companyTruck ? " · last weighed" : ""} ${relative(lookedUp.lastSeenAt)}` : ""}
                {lookedUp.lastParty ? ` · ${lookedUp.lastParty}` : ""}</p>
            ) : null}
            {lookedUp?.supplierDelivery && form.vehicleReg.trim() && !visit && !correcting ? (
              <p className="flex items-center gap-2 rounded-lg border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] font-medium text-accent-ink">
                <Package className="size-4 shrink-0" />Material in: a delivery Procurement booked
              </p>
            ) : (lookedUp || truck.error || !online) && form.vehicleReg.trim() && !visit && !correcting ? (
              <Segmented<Operation> value={operation} onChange={setKind} className="w-full sm:w-auto [&>button]:flex-1 [&>button]:whitespace-nowrap"
                options={[{ value: "DISPATCH", label: "Cement out" }, { value: "RECEIPT", label: "Material in" }]} />
            ) : null}
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label="Driver" hint={filled.driverName}><Input value={form.driverName} onChange={(e) => set("driverName", e.target.value)} maxLength={120} /></Field>
              <Field label="Driver's phone" hint={filled.driverPhone}><Input value={form.driverPhone} onChange={(e) => set("driverPhone", e.target.value)} inputMode="tel" maxLength={20} /></Field>
            </div>
          </FormCard>

          {!lookedUp && !correcting ? null : operation === "DISPATCH" ? (
            <FormCard icon={<ScanLine />} title="Loading slip" aside={s && lookedUp?.moreSlips ? <Badge tone="neutral" dot={false}>{lookedUp.moreSlips} more after this one</Badge> : null}>
              {correcting ? (
                <p className="text-[13px] text-muted">On slip <span className="font-mono font-semibold text-ink">{correcting.slipNo ?? "—"}</span>, as on {correcting.ticketNo}.</p>
              ) : !s ? (
                <p className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad"><ShieldAlert className="mt-0.5 size-4 shrink-0" />No open loading slip for {lookedUp!.reg}. Send the driver to the sales office.</p>
              ) : (
                <div className="grid gap-2">
                  {slipBlocked && problems.length ? <div className="flex items-start gap-2 rounded-lg border border-bad/30 bg-bad-soft px-3 py-2 text-[13px] text-bad"><ShieldAlert className="mt-0.5 size-4 shrink-0" /><div>{problems.map((p) => <p key={p}>{p}</p>)}</div></div>
                    : <p className="flex items-center gap-2 rounded-lg border border-good/30 bg-good-soft px-3 py-2 text-[13px] text-good"><CircleCheck className="size-4 shrink-0" />Released by sales{s.status === "LOADED" ? " · loaded" : s.status === "WEIGHED_IN" ? " · weighed in" : ""}.</p>}
                  <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5 rounded-xl border border-border bg-surface-2 p-3 text-[12.5px] sm:grid-cols-[auto_1fr_auto_1fr]">
                    <SlipFact label="Slip" mono>{s.slipNo}</SlipFact>
                    <SlipFact label="Customer">{s.customerName}{s.customerCode ? <span className="ml-1.5 font-mono text-[11.5px] text-faint">{s.customerCode}</span> : null}</SlipFact>
                    <SlipFact label="Load">{qty(s.bagsLoaded ?? s.quantity, s.uom)} {s.product}</SlipFact>
                    <SlipFact label="Expected net">{kg(toNumber(s.tonnes) * 1000)}</SlipFact>
                    <SlipFact label="Order" mono>{s.orderNo}</SlipFact>
                    <SlipFact label="Loading">{s.loadingPoint ? `Point ${s.loadingPoint}` : "Any point"}{s.scheduledDate ? ` · ${shortDay(s.scheduledDate)}` : ""}</SlipFact>
                  </dl>
                  {closing.length ? (
                    <p className="flex items-start gap-2 rounded-lg border border-warn/40 bg-warn-soft px-3 py-2 text-[12.5px] text-warn"><AlertTriangle className="mt-0.5 size-4 shrink-0" />
                      <span>Logging this closes {closing.map((c) => `${c.ticket_no} (slip ${c.slip_no}, ${shortDay(c.weighed_at)})`).join(", ")}: weighed empty, never finished.</span></p>
                  ) : null}
                </div>
              )}
            </FormCard>
          ) : (
            <FormCard icon={<Package />} title="Supplier and material">
              {completing && !form.supplierId && !form.itemCode ? (
                <p className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] text-accent-ink">
                  {visit!.supplierName ? `From ${visit!.supplierName}${visit!.material ? `, ${visit!.material}` : ""}, as weighed at the first bridge.` : "Supplier and material are matched after logging."}
                </p>
              ) : companyPickup ? (
                <p className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] text-accent-ink">
                  {lookedUp?.pickup ? `On pickup ${lookedUp.pickup.apptNo}${lookedUp.pickup.supplierName ? ` from ${lookedUp.pickup.supplierName}` : ""}.`
                    : "No pickup booked. Matched to its supplier later."}
                </p>
              ) : (
                <div className="grid gap-4 sm:grid-cols-2">
                  {booking ? (
                    <p className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[13px] text-accent-ink sm:col-span-2">
                      Booked on <span className="font-mono font-semibold">{booking.appointmentNo}</span> for <span className="font-mono font-semibold">{booking.poNo}</span>
                      {booking.expectedQuantity ? ` · up to ${booking.unit === "TONNE" ? qty(booking.expectedQuantity, "TONNE") : `${toNumber(booking.expectedQuantity)} ${(booking.unit ?? "").toLowerCase()}`}` : ""}{booking.material ? ` of ${booking.material}` : ""}
                      {booking.onSite ? "" : ". Not let in at the gate yet."}
                    </p>
                  ) : null}
                  <Field label="Supplier" error={show("supplierId")} hint={filled.supplierId}>
                    <NativeSelect value={form.supplierId} onChange={(e) => set("supplierId", e.target.value)} onBlur={() => setTouched((x) => ({ ...x, supplierId: true }))}>
                      <option value="">Choose…</option>
                      {booking && !(suppliers.data ?? []).some((x) => x.id === booking.supplierId)
                        ? <option value={booking.supplierId}>{booking.supplierName}</option> : null}
                      {(suppliers.data ?? []).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
                    </NativeSelect>
                  </Field>
                  <Field label="Material" error={show("itemCode")} hint={filled.itemCode}>
                    <NativeSelect value={form.itemCode} onChange={(e) => set("itemCode", e.target.value)} onBlur={() => setTouched((x) => ({ ...x, itemCode: true }))}>
                      <option value="">Choose…</option>
                      {(items.data ?? []).filter((i) => (i.kind === "RAW_MATERIAL" && i.active) || i.code === booking?.itemCode)
                        .map((i) => <option key={i.id} value={i.code}>{i.name}</option>)}
                    </NativeSelect>
                  </Field>
                  <Field label="Waybill number (optional)"><Input value={form.waybillNo} onChange={(e) => set("waybillNo", e.target.value)} maxLength={60} /></Field>
                  <Field label="Waybill weight, kg (optional)"><Input {...waybillField} className="text-right tabular" /></Field>
                </div>
              )}
            </FormCard>
          )}

          <FormCard icon={<Scale />} title="Weights">
            {stop ? (
              <div className="flex flex-wrap items-center gap-3 rounded-xl border border-bad/30 bg-bad-soft px-3 py-2.5 text-[13px] text-bad">
                <Ban className="size-4 shrink-0" />
                <p className="min-w-0 flex-1"><span className="font-semibold">{stop.title}.</span>{stop.body ? ` ${stop.body}` : ""}</p>
                {stop.switchTo && stop.switchTo !== station ? (
                  <Button size="sm" variant="ghost" onClick={() => chooseStation(stop.switchTo!)}><ArrowLeftRight />Use this screen as the {BRIDGE[stop.switchTo].toLowerCase()}</Button>
                ) : null}
              </div>
            ) : bayWait ? (
              <p className="flex items-start gap-2 rounded-xl border border-warn/40 bg-warn-soft px-3 py-2.5 text-[13px] text-warn" aria-live="polite">
                <Hourglass className="mt-0.5 size-4 shrink-0" />Waiting for the loading bay to mark {s!.vehicleReg ?? "the truck"} loaded. This opens by itself.</p>
            ) : offloadWait ? (
              <p className="flex items-start gap-2 rounded-xl border border-warn/40 bg-warn-soft px-3 py-2.5 text-[13px] text-warn" aria-live="polite">
                <Hourglass className="mt-0.5 size-4 shrink-0" />Waiting for the warehouse to mark {visit!.vehicleReg} offloaded. This opens by itself.</p>
            ) : completing ? (
              <p className="flex flex-wrap items-center gap-1.5 rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-[12.5px] text-accent-ink">
                <Scale className="size-3.5 shrink-0" />
                <span>Weighed {said(takes === "gross" ? "tare" : "gross")} on <span className="font-mono font-semibold">{visit!.ticketNo}</span>, {relative(visit!.tareAt ?? visit!.grossAt ?? visit!.weighedAt)}: this weighing completes it.</span>
              </p>
            ) : null}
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
            {undecided ? (
              <p className="flex items-start gap-2 rounded-xl border border-dashed border-border bg-surface-2/70 px-3 py-3 text-[13px] text-muted" aria-live="polite">
                <Scale className="mt-0.5 size-4 shrink-0 text-faint" />
                <span>{checking ? "Checking the truck…" : "Type the truck number."} {station === "ENTRY"
                  ? "This bridge weighs a delivery loaded, before offloading, and a cement truck empty."
                  : "This bridge weighs a delivery empty, after offloading, and a cement truck loaded."}</span>
              </p>
            ) : (
              <>
                {!correcting && !companyPickup ? <VisitSteps operation={operation} refused={!!visit?.refusedAt} bay={visit?.offloadBay ? OFFLOAD_BAY[visit.offloadBay] : null}
                  step={!visit || !onTicket(first) ? 0 : operation === "DISPATCH" ? (bayWait ? 1 : 2) : visit.offloadedAt ? 2 : 1} /> : null}
                <div className="grid items-start gap-4 sm:grid-cols-2">{order.map(weightCell)}
                  {grossOutside && typed("gross") ? (
                    <GrossReasonPanel reasons={grossReasons} reason={form.grossReason} note={form.grossNote}
                      reasonError={touched.gross || touched.grossReason ? errors.grossReason : undefined} noteError={touched.grossNote ? errors.grossNote : undefined}
                      onReason={(r) => { set("grossReason", r); setTouched((x) => ({ ...x, grossReason: true })); }}
                      onNote={(v) => set("grossNote", v)} onNoteBlur={() => setTouched((x) => ({ ...x, grossNote: true }))} />
                  ) : null}
                </div>
              </>
            )}
            {usual && typed("tare") ? (
              <p className={cn("-mt-1 flex items-start gap-2 text-[12.5px]", tareOff !== null ? "rounded-xl border border-warn/40 bg-warn-soft px-3 py-2 font-medium text-warn" : "text-muted")} aria-live="polite">
                {tareOff !== null ? <AlertTriangle className="mt-0.5 size-4 shrink-0" /> : <Truck className="mt-0.5 size-3.5 shrink-0 text-faint" />}
                <span>{tareOff !== null
                  ? `${kg(Math.abs(tareOff))} ${tareOff > 0 ? "heavier" : "lighter"} than its usual empty weight of ${kg(usual.kg)} (${usual.basis}). ${tareOff > 0 ? (operation === "DISPATCH" ? "Check nothing extra is on board." : "Material may still be on board.") : "Check it is the same truck and trailer."} It is noted on the weighing, not refused.`
                  : `Usual empty weight ${kg(usual.kg)}, ${usual.basis}.`}</span>
              </p>
            ) : null}
            <NetHero net={net} expected={operation === "DISPATCH" && s ? toNumber(s.tonnes) * 1000 : null} reviewed={expectedGross !== null}
              locked={net === null && !correcting ? (completing ? `Shows as the ${said(takes)} weight is typed` : "Locked until both weights are in") : null} />
          </FormCard>
          {error ? <p role="alert" className="rounded-xl border border-bad/30 bg-bad-soft px-3 py-2.5 text-[13px] text-bad">{error}</p> : null}
        </form>

        <aside className="grid w-full min-w-0 gap-4 lg:w-auto lg:min-w-[280px] lg:max-w-[420px] lg:flex-[1_1_320px]">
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
                        <span className="font-mono">{t.vehicleReg}</span><span>· {OPERATION[t.operation]}</span>{t.netKg ? <span>· {kg(t.netKg)}</span> : <span>· {t.operation === "RECEIPT" && t.grossKg && !t.tareKg ? t.refusedAt ? "load refused" : t.offloadedAt ? "offloaded, to weigh empty" : "loaded, at the warehouse" : `${t.tareKg ? "empty" : "loaded"} only`}</span>}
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
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3 sm:px-5">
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
          <div className="hidden flex-1 sm:block" />
          <span className="hidden md:inline"><Pref checked={openAfter} onChange={(v) => pref(OPEN_KEY, v, setOpenAfter)} label="Open the weighing after logging" /></span>
          {issues && Object.keys(touched).length ? <span className="flex items-center gap-1.5 text-[12.5px] text-warn"><AlertTriangle className="size-4" />{issues} to fix</span> : null}
          <Button variant="primary" size="lg" className="w-full sm:w-auto" disabled={!canSubmit && !issues} loading={busy} onClick={() => void submit()}>
            {action}
            <kbd className="ml-1 hidden rounded border border-current/40 px-1.5 text-[10px] opacity-70 sm:inline">⌘⏎</kbd>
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

function FormCard({ icon, title, aside, className, children }: { icon: React.ReactNode; title: string; aside?: React.ReactNode; className?: string; children: React.ReactNode }) {
  return (
    <Card className={cn("grid gap-4 p-4 sm:p-5", className)}>
      <div className="flex flex-wrap items-center gap-3">
        <span className="grid size-9 place-items-center rounded-xl bg-accent-soft text-accent-ink [&_svg]:size-[18px]">{icon}</span>
        <p className="flex-1 text-[14px] font-semibold text-ink">{title}</p>
        {aside}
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

function WeightField({ label, sub, optional, value, filled, error, history, autoFocus, onChange, onBlur, onPick }: {
  label: string; sub?: string; optional?: boolean; value: string; filled?: string; error?: string; history?: string[]; autoFocus?: boolean;
  onChange: (v: string) => void; onBlur: () => void; onPick: (v: string) => void;
}) {
  const id = React.useId();
  const field = useGroupedField(value, onChange, 3);
  return (
    <Field htmlFor={id} label={<span className="flex flex-wrap items-center gap-2">{label}{sub ? <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{sub}</span> : null}{optional ? <span className="text-[11.5px] font-normal text-faint">optional</span> : null}{filled ? <span className="rounded-full bg-accent-soft px-1.5 text-[10.5px] font-medium text-accent-ink">from history</span> : null}</span>} error={error}>
      <div className="grid gap-1.5">
        <Input id={id} aria-label={label} {...field} onBlur={onBlur} autoFocus={autoFocus} className={cn("h-11 text-right text-[17px] font-semibold tabular", optional && !value && "border-dashed")} placeholder="0" />
        {history?.length ? <div className="flex flex-wrap gap-1">{history.slice(0, 4).map((h) => (
          <button key={h} type="button" onClick={() => onPick(String(Math.round(toNumber(h))))} className="rounded-md bg-surface-2 px-1.5 py-0.5 text-[11px] tabular text-muted hover:bg-surface-3 hover:text-ink">{kg(h)}</button>
        ))}</div> : null}
      </div>
    </Field>
  );
}

/**
 * A cement truck's loaded weight at the exit bridge: prefilled with its empty weight plus the load and typed over when the scale
 * reads otherwise. The difference shows as it is typed.
 */
function TypedGross({ label, bridge, value, expected, tolerance, bagKg, loaded, error, onChange, onBlur }: {
  label: string; bridge: string; value: string; expected: number; tolerance: number; bagKg: number | null; loaded: boolean; error?: string;
  onChange: (v: string) => void; onBlur: () => void;
}) {
  const id = React.useId();
  const field = useGroupedField(value, onChange, 3);
  const typedKg = value ? toNumber(value) : null;
  const diff = typedKg !== null ? Math.round((typedKg - expected) * 10) / 10 : null;
  const outside = diff !== null && Math.abs(diff) > tolerance;
  const changed = diff !== null && diff !== 0;
  const bags = diff !== null && bagKg ? Math.round(Math.abs(diff) / bagKg) : 0;
  return (
    <div className="grid gap-1.5">
      <Field htmlFor={id} error={error} label={<span className="flex flex-wrap items-center gap-2">{label}
        <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{bridge}</span></span>}>
        <div className="relative">
          <Input id={id} aria-label={label} aria-describedby={`${id}-diff`} {...field} onBlur={onBlur} autoFocus placeholder="0"
            className={cn("h-11 pl-24 text-right text-[17px] font-semibold tabular transition-colors",
              outside ? "border-warn/60 bg-warn-soft/40" : changed ? "border-good/50 bg-good-soft/30" : "border-accent/35 bg-accent-soft/40")} />
          <span className="pointer-events-none absolute inset-y-0 left-3 flex items-center gap-1 text-[11px] text-faint">
            <span className="rounded bg-surface/80 px-1 font-medium text-accent-ink">{loaded ? "bay" : "expected"}</span>
            <span className="tabular">{Math.round(expected).toLocaleString("en-GH")}</span>
          </span>
        </div>
      </Field>
      <p id={`${id}-diff`} aria-live="polite" className={cn("flex items-start gap-1.5 text-[12px] leading-snug", outside ? "font-medium text-warn" : changed ? "text-good" : "text-muted")}>
        {outside ? <AlertTriangle className="mt-px size-3.5 shrink-0" /> : changed ? <CircleCheck className="mt-px size-3.5 shrink-0" /> : <Scale className="mt-px size-3.5 shrink-0 text-faint" />}
        <span>{diff === null ? `Expected ${kg(expected)}: the empty weight plus the load.`
          : diff === 0 ? "The empty weight plus the load. Type over it if the scale reads otherwise."
            : <><span className="tabular">{diff > 0 ? "+" : "−"}{kg(Math.abs(diff))}</span> {diff > 0 ? "over" : "under"} expected{bags ? ` (about ${bags} bag${bags === 1 ? "" : "s"})` : ""}
              {outside ? `, more than the ${kg(tolerance)} allowed.` : ", within tolerance."}{" "}
              <button type="button" onClick={() => onChange(String(Math.round(expected)))}
                className="inline-flex items-center gap-0.5 whitespace-nowrap font-medium text-accent-ink underline-offset-2 hover:underline focus-visible:outline-2 focus-visible:outline-accent">
                <RotateCcw className="size-3" />Use {kg(expected)}</button></>}</span>
      </p>
    </div>
  );
}

/** Past the tolerance: why the typed loaded weight is off. The truck still leaves; the supervisor reviews the weighing. */
function GrossReasonPanel({ reasons, reason, note, reasonError, noteError, onReason, onNote, onNoteBlur }: {
  reasons: Record<GrossReason, string>; reason: string; note: string; reasonError?: string; noteError?: string;
  onReason: (r: GrossReason) => void; onNote: (v: string) => void; onNoteBlur: () => void;
}) {
  const keys = Object.keys(reasons) as GrossReason[];
  const pick = (e: React.KeyboardEvent, k: GrossReason) => {
    const i = keys.indexOf(k);
    const next = e.key === "ArrowRight" || e.key === "ArrowDown" ? keys[(i + 1) % keys.length] : e.key === "ArrowLeft" || e.key === "ArrowUp" ? keys[(i + keys.length - 1) % keys.length] : null;
    if (!next) return;
    e.preventDefault();
    onReason(next);
    (e.currentTarget.parentElement?.querySelector(`[data-reason="${next}"]`) as HTMLElement | null)?.focus();
  };
  return (
    <div className="grid gap-2.5 rounded-xl border border-warn/40 bg-warn-soft/70 p-3 sm:col-span-2 motion-safe:animate-[order-rise_180ms_ease-out]">
      <p className="flex items-center gap-1.5 text-[12.5px] font-medium text-warn"><AlertTriangle className="size-3.5 shrink-0" />
        Why is the loaded weight off? The truck still leaves; the supervisor reviews the weighing.</p>
      <div role="radiogroup" aria-label="Why the loaded weight is off" className="flex flex-wrap gap-1.5">
        {keys.map((k) => (
          <button key={k} type="button" role="radio" data-reason={k} aria-checked={reason === k} tabIndex={reason ? (reason === k ? 0 : -1) : k === keys[0] ? 0 : -1}
            onClick={() => onReason(k)} onKeyDown={(e) => pick(e, k)}
            className={cn("rounded-full border px-3 py-1.5 text-[12.5px] font-medium transition focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-warn",
              reason === k ? "border-warn bg-surface text-warn shadow-[0_0_0_1px_var(--warn)]" : "border-border bg-surface/70 text-fg hover:border-warn/60 hover:bg-surface")}>
            {reason === k ? <CircleCheck className="-ml-0.5 mr-1 inline size-3.5 align-[-2px]" /> : null}{reasons[k]}
          </button>
        ))}
      </div>
      {reasonError ? <p className="text-[11.5px] font-medium text-bad">{reasonError}</p> : null}
      {reason ? (
        <div className="grid gap-1">
          <Input aria-label={reason === "OTHER" ? "Why, in a few words" : "Note, optional"} value={note} maxLength={300}
            onChange={(e) => onNote(e.target.value)} onBlur={onNoteBlur} autoFocus={reason === "OTHER"}
            placeholder={reason === "OTHER" ? "Say why, in a few words" : "Note for the supervisor (optional)"} className="h-10 bg-surface text-[13px]" />
          {noteError ? <p className="text-[11.5px] font-medium text-bad">{noteError}</p> : null}
        </div>
      ) : null}
    </div>
  );
}

/** A weight that isn't this bridge's to take now: shown, never typed, with why. */
function LockedWeight({ label, bridge, note, wait }: { label: string; bridge: string; note: string; wait?: boolean }) {
  return (
    <div className="grid gap-1.5" aria-disabled="true">
      <span className="flex flex-wrap items-center gap-2 text-[13px] font-medium text-muted">{label}
        <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{bridge}</span></span>
      <div className={cn("flex h-11 items-center justify-between gap-3 rounded-lg border border-dashed px-3",
        wait ? "border-warn/50 bg-warn-soft/60 text-warn" : "border-border bg-surface-2/70 text-faint")}>
        <span className="flex min-w-0 items-center gap-1.5 text-[12px]">
          {wait ? <Hourglass className="size-3.5 shrink-0" /> : <Lock className="size-3.5 shrink-0" />}<span className="truncate">{note}</span>
        </span>
        <span className="text-[17px] font-semibold tabular">—</span>
      </div>
    </div>
  );
}

/**
 * A visit's steps in order: a delivery is weighed loaded, offloaded at the warehouse (done only once the warehouse confirms
 * it), then weighed empty; cement the other way round. A load the warehouse refused ends at the warehouse and leaves loaded.
 */
function VisitSteps({ operation, step, refused, bay }: { operation: Operation; step: 0 | 1 | 2; refused?: boolean; bay?: string | null }) {
  const steps = operation === "RECEIPT"
    ? refused
      ? [["Loaded weight", "Entry bridge"], ["Refused", "Warehouse"], ["Leaves loaded", "Gate"]]
      : [["Loaded weight", "Entry bridge"], [step > 1 ? "Offloaded" : "Offload", step > 1 && bay ? bay : "Warehouse"], ["Empty weight", "Exit bridge"]]
    : [["Empty weight", "Entry bridge"], ["Load", "Loading bay"], ["Loaded weight", "Exit bridge"]];
  return (
    <ol className="grid grid-cols-3 gap-2" aria-label={operation === "RECEIPT" ? "Material in: the steps" : "Cement out: the steps"}>
      {steps.map(([what, where], i) => {
        const bad = refused && i === 1;
        const done = !bad && i < (refused ? 1 : step), now = !bad && !refused && i === step;
        return (
          <li key={what} aria-current={now || bad ? "step" : undefined}
            className={cn("flex min-w-0 items-center gap-2 rounded-xl border px-2.5 py-2",
              bad ? "border-bad/40 bg-bad-soft" : now ? "border-accent/50 bg-accent-soft" : done ? "border-good/30 bg-good-soft" : "border-border bg-surface-2/70")}>
            <span className={cn("grid size-6 shrink-0 place-items-center rounded-full text-[11.5px] font-semibold",
              bad ? "bg-bad text-white" : now ? "bg-accent text-white" : done ? "bg-good text-white" : "bg-surface-3 text-muted")}>
              {bad ? <Ban className="size-3.5" /> : done ? <CircleCheck className="size-3.5" /> : now && i === 1 && operation === "RECEIPT" ? <Hourglass className="size-3.5" /> : i + 1}
            </span>
            <span className="min-w-0">
              <span className={cn("block truncate text-[12.5px] font-semibold", bad ? "text-bad" : now ? "text-accent-ink" : done ? "text-good" : "text-muted")}>{what}</span>
              <span className="block truncate text-[11px] text-faint">{where}</span>
            </span>
          </li>
        );
      })}
    </ol>
  );
}

/** The first bridge's weight, already on the truck's ticket: the net shows as the second is typed. */
function OtherWeight({ operation, weight, open }: { operation: Operation; weight: "gross" | "tare"; open: Ticket }) {
  const bridge = bridgeFor(operation, weight);
  const value = weight === "gross" ? open.grossKg : open.tareKg;
  const at = (weight === "gross" ? open.grossAt : open.tareAt) ?? open.weighedAt;
  const by = weight === "gross" ? open.grossBy : open.tareBy;
  const source = (weight === "gross" ? open.grossSource : open.tareSource) ?? open.source;
  return (
    <div className="grid gap-1.5" aria-label={`${weightName(operation, weight)} from the ${BRIDGE[bridge].toLowerCase()}`}>
      <span className="flex flex-wrap items-center gap-2 text-[13px] font-medium text-fg">{weightName(operation, weight)}, kg
        <span className="rounded-full bg-surface-3 px-1.5 text-[10.5px] font-medium text-muted">{BRIDGE[bridge]}</span></span>
      <div className="flex h-11 items-center justify-between gap-3 rounded-lg border border-border bg-surface-2 px-3">
        <span className="flex min-w-0 items-center gap-1.5 truncate text-[11.5px] text-faint">
          {source === "MANUAL" ? <PencilLine className="size-3.5 shrink-0 text-warn" /> : <Radio className="size-3.5 shrink-0 text-accent" />}
          <span className="truncate">{relative(at)}{by ? ` · ${by}` : ""}</span>
        </span>
        <span className="text-[17px] font-semibold tabular text-ink">{value ? Math.round(toNumber(value)).toLocaleString("en-GH") : "—"}</span>
      </div>
    </div>
  );
}

function NetHero({ net, expected, locked, reviewed }: { net: number | null; expected: number | null; locked?: string | null; reviewed?: boolean }) {
  const diff = net !== null && expected ? net - expected : null;
  const pct = diff !== null && expected ? Math.abs(diff) * 100 / expected : null;
  return (
    <div className={cn("flex flex-wrap items-end justify-between gap-3 rounded-2xl border p-4",
      net !== null && net <= 0 ? "border-bad/30 bg-bad-soft" : pct !== null && pct > 0.5 ? "border-warn/30 bg-warn-soft" : "border-border bg-surface-2")}>
      <div>
        <p className="text-[12px] font-medium text-muted">Net weight</p>
        <p className="text-[32px] font-semibold leading-none tabular text-ink">{net !== null ? kg(net) : "—"}</p>
        {locked && net === null ? <p className="mt-1.5 flex items-center gap-1.5 text-[12px] text-faint"><Lock className="size-3.5" />{locked}</p> : null}
      </div>
      {expected ? (
        <p className={cn("text-right text-[12.5px]", pct !== null && pct > 0.5 ? "font-medium text-warn" : "text-muted")}>
          Slip expects {kg(expected)}{diff !== null ? <><br />{diff === 0 ? "Exactly the slip" : `${kg(Math.abs(diff))} ${diff > 0 ? "over" : "under"} (${pct!.toFixed(1)}%)${pct! > 0.5 ? reviewed ? ": the supervisor reviews it" : ": may be held for the sales manager" : ""}`}</> : null}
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
