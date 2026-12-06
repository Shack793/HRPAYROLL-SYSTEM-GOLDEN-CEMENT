"use client";

import { Button, cn, Dialog, Field, Input, money, NativeSelect, Segmented, Sheet, Textarea, toNumber } from "@pms/ui";
import { ArrowRight, Ban, Check, ClipboardCheck, Minus, PackageMinus, PackagePlus, Plus, ShoppingBag, Wrench } from "lucide-react";
import * as React from "react";
import { api, useAction } from "@/lib/api";
import type { CatalogItem } from "@/lib/sales";
import { perUnit, qty, signed, type StockProduct, unitWord } from "@/lib/stock";
import { Silo } from "./silo";

const STOCK = "/api/v1/portal/stock";
const REFRESH = ["/api/v1/portal/stock", "/api/v1/portal/home", "/api/v1/portal/retailer-orders", "/api/v1/portal/retailers"];

/** Whole bags only; tonnes to two places. */
function clean(v: string, uom: string): string {
  const s = v.replace(/[^\d.]/g, "");
  if (uom === "BAG") return s.replace(/\..*$/, "");
  const [a, b] = s.split(".");
  return b === undefined ? a! : `${a}.${b.slice(0, 2)}`;
}

/* ================================================================== count */

/**
 * The owner counts what is in the store. Each product shows what the record says; what they type replaces it, and the
 * difference goes in the record as a count. The first count opens the record.
 */
export function CountSheet({ open, onOpenChange, products, first }: {
  open: boolean; onOpenChange: (o: boolean) => void; products: StockProduct[]; first: boolean;
}) {
  const [counted, setCounted] = React.useState<Record<string, string>>({});
  const [note, setNote] = React.useState("");
  const [more, setMore] = React.useState(false);
  React.useEffect(() => { if (open) { setCounted({}); setNote(""); setMore(first); } }, [open, first]);

  const stocked = products.filter((p) => p.stocked);
  const shown = more || !stocked.length ? products : stocked;
  const entered = Object.entries(counted).filter(([, v]) => v.trim() !== "");
  const differ = entered.filter(([sku, v]) => toNumber(v) !== toNumber(products.find((p) => p.sku === sku)?.inStock ?? 0));

  const save = useAction(() => api(`${STOCK}/count`, { body: { lines: entered.map(([sku, v]) => ({ sku, counted: v })), note: note.trim() || null } }), {
    success: first ? "Your stock record is open. Retailers can order what's free." : differ.length ? `Count saved: ${differ.length} product${differ.length === 1 ? "" : "s"} corrected` : "Count saved: everything matched",
    invalidate: REFRESH, onSuccess: () => onOpenChange(false),
  });

  return (
    <Sheet open={open} onOpenChange={onOpenChange} width="max-w-xl"
      title={first ? "Count what's in your store" : "Count your stock"}
      subtitle={first ? "This opens your stock record. From now on, deliveries you confirm add to it and orders you hand over take from it."
        : "Type what you counted. Anything different from the record is corrected, and the difference is kept in the record."}>
      <div className="grid gap-3">
        {shown.map((p) => {
          const v = counted[p.sku] ?? "";
          const diff = v.trim() === "" ? null : toNumber(v) - toNumber(p.inStock);
          return (
            <div key={p.sku} className={cn("stock-count-row", diff != null && diff !== 0 && "is-diff", diff === 0 && "is-same")}>
              <div className="min-w-0">
                <p className="truncate text-[13.5px] font-semibold text-ink">{p.name}</p>
                <p className="text-[12px] text-muted">{p.stocked ? <>Record says <b className="tabular text-fg">{qty(p.inStock, p.uom)}</b></> : "Not in your record yet"}</p>
              </div>
              <div className="flex items-center gap-2">
                <div className="relative w-32">
                  <Input aria-label={`${p.name} counted`} inputMode={p.uom === "BAG" ? "numeric" : "decimal"} placeholder={p.stocked ? String(toNumber(p.inStock)) : "0"}
                    value={v} onChange={(e) => setCounted((c) => ({ ...c, [p.sku]: clean(e.target.value, p.uom) }))} className="pr-11 text-right tabular" />
                  <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-[11.5px] text-faint">{unitWord(p.uom)}</span>
                </div>
                <span className={cn("w-[70px] text-right text-[12px] font-semibold tabular", diff == null ? "text-faint" : diff === 0 ? "text-good" : diff > 0 ? "text-accent-ink" : "text-bad")}>
                  {diff == null ? "—" : diff === 0 ? <span className="inline-flex items-center gap-1"><Check className="size-3.5" />Same</span> : signed(diff)}
                </span>
              </div>
            </div>
          );
        })}
        {!more && stocked.length < products.length ? (
          <button type="button" onClick={() => setMore(true)} className="flex items-center gap-1.5 text-[12.5px] font-medium text-accent-ink hover:underline">
            <Plus className="size-3.5" />Add a product you haven't stocked before
          </button>
        ) : null}
        <Field label="Note (optional)">
          <Input value={note} onChange={(e) => setNote(e.target.value)} placeholder={first ? "Opening count" : "Month-end count"} maxLength={200} />
        </Field>
        <div className="sticky -bottom-5 -mx-6 mt-1 flex items-center justify-between gap-3 border-t border-border bg-surface/95 px-6 py-3 backdrop-blur">
          <p className="text-[12.5px] text-muted">{entered.length ? `${entered.length} counted · ${differ.length} different` : "Type at least one count"}</p>
          <Button variant="primary" disabled={!entered.length} loading={save.isPending} onClick={() => save.mutate(undefined)}>
            <ClipboardCheck />{first ? "Open my stock record" : "Save the count"}
          </Button>
        </div>
      </div>
    </Sheet>
  );
}

/* ================================================================== adjust */

const REASONS = [
  { value: "DAMAGED", label: "Damaged", icon: <Ban />, hint: "Bags torn, wet or hardened in your store." },
  { value: "SOLD_OUTSIDE", label: "Sold outside the app", icon: <ShoppingBag />, hint: "Walk-in customers and sales you didn't record here." },
  { value: "ADJUSTED", label: "Correction", icon: <Wrench />, hint: "Anything else: say what it was for." },
] as const;

/** Bags out of the store for a reason (damaged, sold outside the app), or a correction either way. */
export function AdjustDialog({ open, onOpenChange, products, sku: initial }: {
  open: boolean; onOpenChange: (o: boolean) => void; products: StockProduct[]; sku?: string | null;
}) {
  const stocked = products.filter((p) => p.stocked);
  const [sku, setSku] = React.useState<string>("");
  const [reason, setReason] = React.useState<(typeof REASONS)[number]["value"]>("DAMAGED");
  const [direction, setDirection] = React.useState<"OUT" | "IN">("OUT");
  const [amount, setAmount] = React.useState("");
  const [note, setNote] = React.useState("");
  React.useEffect(() => {
    if (!open) return;
    setSku(initial ?? stocked[0]?.sku ?? ""); setReason("DAMAGED"); setDirection("OUT"); setAmount(""); setNote("");
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const p = products.find((x) => x.sku === sku);
  const dir = reason === "ADJUSTED" ? direction : "OUT";
  const n = toNumber(amount);
  const before = toNumber(p?.inStock ?? 0);
  const after = before + (dir === "IN" ? n : -n);
  const problem = !p ? "Choose a product." : n <= 0 ? null : after < 0 ? `Your store has only ${qty(before, p.uom)}.` : reason === "ADJUSTED" && note.trim().length < 3 ? "Say what the correction is for." : null;

  const save = useAction(() => api(`${STOCK}/adjust`, { body: { sku, reason, direction: dir, quantity: amount, note: note.trim() || null } }), {
    success: () => `${p?.name}: ${dir === "IN" ? "added" : "taken out"} ${qty(n, p?.uom)}`, invalidate: REFRESH, onSuccess: () => onOpenChange(false),
  });

  return (
    <Dialog open={open} onOpenChange={onOpenChange} title="Record a change" description="Bags that left your store outside an order, or a correction."
      footer={<>
        <Button variant="ghost" onClick={() => onOpenChange(false)}>Cancel</Button>
        <Button variant="primary" disabled={!p || n <= 0 || !!problem} loading={save.isPending} onClick={() => save.mutate(undefined)}>
          {dir === "IN" ? <PackagePlus /> : <PackageMinus />}{dir === "IN" ? "Add to stock" : "Take out of stock"}
        </Button>
      </>}>
      <div className="grid gap-4">
        <Field label="Product">
          <NativeSelect value={sku} onChange={(e) => setSku(e.target.value)}>
            {(stocked.length ? stocked : products).map((x) => <option key={x.sku} value={x.sku}>{x.name} · {qty(x.inStock, x.uom)}</option>)}
          </NativeSelect>
        </Field>
        <div className="grid gap-2" role="radiogroup" aria-label="Why">
          {REASONS.map((r) => (
            <button key={r.value} type="button" role="radio" aria-checked={reason === r.value} onClick={() => setReason(r.value)}
              className={cn("stock-choice", reason === r.value && "is-on")}>
              <span className="stock-choice-icon">{r.icon}</span>
              <span className="min-w-0"><b>{r.label}</b><small>{r.hint}</small></span>
              <span className="stock-choice-dot" aria-hidden />
            </button>
          ))}
        </div>
        {reason === "ADJUSTED" ? (
          <Segmented value={direction} onChange={setDirection} options={[{ value: "OUT", label: "Take out" }, { value: "IN", label: "Add" }]} />
        ) : null}
        <Field label={`How many ${unitWord(p?.uom)}`} error={n > 0 && after < 0 ? problem ?? undefined : undefined}>
          <div className="flex items-center gap-2">
            <Button variant="secondary" size="icon" aria-label="Less" onClick={() => setAmount(String(Math.max(0, n - 1)))}><Minus /></Button>
            <Input inputMode={p?.uom === "BAG" ? "numeric" : "decimal"} value={amount} onChange={(e) => setAmount(clean(e.target.value, p?.uom ?? "BAG"))} className="text-center text-[16px] font-semibold tabular" placeholder="0" />
            <Button variant="secondary" size="icon" aria-label="More" onClick={() => setAmount(String(n + 1))}><Plus /></Button>
          </div>
        </Field>
        <Field label={reason === "ADJUSTED" ? "What it's for" : "Note (optional)"}>
          <Textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} maxLength={300}
            placeholder={reason === "DAMAGED" ? "Roof leak in the back store" : reason === "SOLD_OUTSIDE" ? "Walk-in customer, cash" : "Miscounted delivery on Monday"} />
        </Field>
        {p && n > 0 ? (
          <div className={cn("flex items-center justify-between gap-3 rounded-xl border px-3.5 py-2.5 text-[13px]", after < 0 ? "border-bad/30 bg-bad-soft text-bad" : "border-border bg-surface-2 text-fg")}>
            <span>Your store</span>
            <span className="flex items-center gap-2 font-semibold tabular">{qty(before, p.uom)}<ArrowRight className="size-3.5 opacity-60" />{qty(Math.max(after, 0), p.uom)}</span>
          </div>
        ) : null}
      </div>
    </Dialog>
  );
}

/* ================================================================== settings */

/** The owner's price to retailers, what they keep back from retailers, and when to warn them. */
export function SettingsSheet({ p, gc, onOpenChange }: { p: StockProduct | null; gc?: CatalogItem; onOpenChange: (o: boolean) => void }) {
  const [price, setPrice] = React.useState("");
  const [keep, setKeep] = React.useState("");
  const [alert, setAlert] = React.useState("");
  React.useEffect(() => {
    if (!p) return;
    setPrice(p.price != null ? String(toNumber(p.price)) : "");
    setKeep(toNumber(p.keepBack) ? String(toNumber(p.keepBack)) : "");
    setAlert(p.alertBelow != null ? String(toNumber(p.alertBelow)) : "");
  }, [p]);
  const gcPrice = gc ? toNumber(gc.unitPrice) * (1 + toNumber(gc.taxRate)) : null;
  const margin = price && gcPrice ? toNumber(price) - gcPrice : null;
  const pct = margin != null && gcPrice ? (margin / gcPrice) * 100 : null;
  const preview = p ? { ...p, keepBack: keep || 0, alertBelow: alert || null, low: alert !== "" && toNumber(p.inStock) - toNumber(p.setAside) < toNumber(alert) } : null;
  const freeAfter = p ? Math.max(0, toNumber(p.inStock) - toNumber(p.setAside) - toNumber(keep || 0)) : 0;

  const save = useAction(() => api(`${STOCK}/${encodeURIComponent(p!.sku)}`, { method: "PUT", body: { price: price || null, keepBack: keep || 0, alertBelow: alert || null } }), {
    success: () => `${p?.name} saved`, invalidate: REFRESH, onSuccess: () => onOpenChange(false),
  });

  return (
    <Sheet open={!!p} onOpenChange={onOpenChange} width="max-w-lg" title={p?.name ?? ""} subtitle="Your price to retailers, what you keep back for yourself, and when to warn you.">
      {p && preview ? (
        <div className="grid gap-5">
          <div className="flex items-center gap-4 rounded-2xl bg-surface-2 p-4">
            <Silo p={preview as StockProduct} size={92} />
            <div className="grid gap-0.5 text-[12.5px]">
              <p className="text-muted">Retailers can order</p>
              <p className="text-[22px] font-semibold tracking-[-0.03em] text-good tabular">{qty(freeAfter, p.uom)}</p>
              <p className="text-faint">of {qty(p.inStock, p.uom)} in your store</p>
            </div>
          </div>

          <Field label={`Your price ${perUnit(p.uom)}`} hint="What retailers pay you. Leave it empty and they see no price.">
            <div className="relative">
              <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-[13px] text-faint">GH₵</span>
              <Input inputMode="decimal" value={price} onChange={(e) => setPrice(clean(e.target.value, "TONNE"))} className="pl-12 text-[15px] font-semibold tabular" placeholder="0.00" />
            </div>
          </Field>
          {gcPrice ? (
            <div className="grid grid-cols-3 gap-2 text-center">
              <Figure label="Golden Cement" value={money(gcPrice)} />
              <Figure label="Your price" value={price ? money(toNumber(price)) : "—"} />
              <Figure label="You make" value={margin != null ? `${margin < 0 ? "−" : ""}${money(Math.abs(margin))}` : "—"} sub={pct != null ? `${pct.toFixed(1)}%` : undefined}
                tone={margin == null ? undefined : margin >= 0 ? "good" : "bad"} />
            </div>
          ) : null}
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Keep back" hint="Not offered to retailers.">
              <div className="relative"><Input inputMode="numeric" value={keep} onChange={(e) => setKeep(clean(e.target.value, p.uom))} placeholder="0" className="pr-12 tabular" />
                <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-[11.5px] text-faint">{unitWord(p.uom)}</span></div>
            </Field>
            <Field label="Warn me below" hint="Of stock not yet promised.">
              <div className="relative"><Input inputMode="numeric" value={alert} onChange={(e) => setAlert(clean(e.target.value, p.uom))} placeholder="No warning" className="pr-12 tabular" />
                <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-[11.5px] text-faint">{unitWord(p.uom)}</span></div>
            </Field>
          </div>
          <div className="sticky -bottom-5 -mx-6 flex justify-end gap-2 border-t border-border bg-surface/95 px-6 py-3 backdrop-blur">
            <Button variant="ghost" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button variant="primary" loading={save.isPending} onClick={() => save.mutate(undefined)}><Check />Save</Button>
          </div>
        </div>
      ) : null}
    </Sheet>
  );
}

function Figure({ label, value, sub, tone }: { label: string; value: string; sub?: string; tone?: "good" | "bad" }) {
  return (
    <div className="rounded-xl border border-border px-2 py-2.5">
      <p className="text-[11px] text-muted">{label}</p>
      <p className={cn("mt-0.5 text-[13.5px] font-semibold tabular", tone === "good" ? "text-good" : tone === "bad" ? "text-bad" : "text-ink")}>{value}</p>
      {sub ? <p className={cn("text-[11px] tabular", tone === "bad" ? "text-bad" : "text-good")}>{sub}</p> : null}
    </div>
  );
}
