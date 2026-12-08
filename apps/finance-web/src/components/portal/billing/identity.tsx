"use client";
import { Badge, Button } from "@pms/ui";
import { ArrowDownToLine, BadgeCheck, Building2, Copy, Landmark, Smartphone } from "lucide-react";
import { toast } from "@pms/ui";
import { url } from "@/lib/api";
import { BILLING, type Buyer, type Seller, type TradeAccount } from "@/lib/retailer-billing";

export function TradeIdentity({ seller, buyer, account, retailer }: { seller: Seller; buyer: Buyer; account: TradeAccount; retailer?: string }) {
  const active=buyer.active;
  return <section className="trade-identity" aria-label="Official retailer identity">
    <div className="trade-identity-seal"><BadgeCheck /></div>
    <div className="relative min-w-0 flex-1"><p className="text-[10px] font-semibold uppercase tracking-[0.18em] opacity-70">Your trade identity</p>
      <h2 className="mt-1 text-xl font-semibold tracking-tight">{buyer.name}</h2><p className="mt-1 text-sm">Official retailer of <strong>{seller.name}</strong></p>
      <div className="mt-3 flex flex-wrap items-center gap-2"><span className="font-mono text-xs">{account.account_no}</span><Badge tone={active?"good":"neutral"}>{active?"Active retailer":"Inactive retailer"}</Badge></div>
    </div>
    <Button asChild className="relative"><a href={url(`${BILLING}/card.pdf`,{retailer})} target="_blank" rel="noopener"><ArrowDownToLine />Trade card</a></Button>
  </section>;
}

export function PayDistributor({ seller, reference }: { seller: Seller; reference?: string }) {
  const copy=async (value:string) => { try { await navigator.clipboard.writeText(value);toast.success("Copied"); } catch { toast.error("Select and copy the details manually."); } };
  return <section className="portal-panel grid gap-4" aria-label="Pay your distributor">
    <div className="flex items-center gap-3"><span className="grid size-10 place-items-center rounded-xl bg-accent-soft text-accent"><Building2 className="size-5" /></span><div><p className="portal-eyebrow">Pay your distributor</p><h2 className="text-base font-semibold">{seller.name}</h2></div></div>
    {seller.bank_account?<div className="trade-destination"><Landmark className="size-4 text-accent" /><div className="min-w-0 flex-1"><p className="text-xs text-muted">{seller.bank_name}</p><p className="font-mono text-base font-semibold break-all">{seller.bank_account}</p><p className="text-xs text-muted">{seller.bank_holder}</p></div><Button size="icon-sm" variant="ghost" aria-label="Copy bank account" onClick={()=>void copy(seller.bank_account!)}><Copy /></Button></div>:null}
    {seller.momo_number?<div className="trade-destination"><Smartphone className="size-4 text-accent" /><div className="min-w-0 flex-1"><p className="text-xs text-muted">{seller.momo_network}</p><p className="font-mono text-base font-semibold">{seller.momo_number}</p><p className="text-xs text-muted">{seller.momo_holder}</p></div><Button size="icon-sm" variant="ghost" aria-label="Copy mobile money number" onClick={()=>void copy(seller.momo_number!)}><Copy /></Button></div>:null}
    {!seller.bank_account&&!seller.momo_number?<p className="rounded-xl bg-surface-2 p-3 text-sm text-muted">Contact {seller.name} for payment instructions. Cash is recorded by the distributor when received.</p>:null}
    {reference?<div className="flex items-center gap-2 rounded-xl border border-dashed border-accent/40 p-3"><div className="min-w-0 flex-1"><p className="text-xs text-muted">Use this payment reference</p><p className="break-all font-mono text-sm font-semibold text-accent-ink">{reference}</p></div><Button size="icon-sm" variant="ghost" aria-label="Copy payment reference" onClick={()=>void copy(reference)}><Copy /></Button></div>:null}
    {seller.payment_note?<p className="text-sm text-muted">{seller.payment_note}</p>:null}
    <p className="text-xs text-faint">Check the recipient name before sending. After paying, report the transaction so your distributor can verify it and issue your receipt.</p>
  </section>;
}
