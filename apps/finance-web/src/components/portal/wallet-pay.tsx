"use client";

import { Button, Dialog, money, toNumber } from "@pms/ui";
import { Wallet } from "lucide-react";
import * as React from "react";
import { api, useAction } from "@/lib/api";
import type { OrderView } from "@/lib/sales";

/** What paying an order from the wallet needs to know: the order, what is still due, and what the wallet can pay now. */
export type WalletPayment = { id: string; orderNo: string; total: string | number; due: string | number; walletPays: string | number; onCredit?: boolean;
  /** Golden Cement's trucks deliver it, so there is nothing to collect and no deadline. */
  delivered?: boolean };

/**
 * Confirms paying an approved order that is waiting for payment from the wallet's free money. When the wallet pays all
 * of it the order is confirmed and its loading slips are issued at once; otherwise the rest is paid by bank or MoMo.
 */
export function PayFromWalletDialog({ payment, onClose }: { payment: WalletPayment | null; onClose: () => void }) {
  const last = React.useRef(payment);
  if (payment) last.current = payment;
  const p = payment ?? last.current;
  const due = toNumber(p?.due);
  const pays = Math.min(toNumber(p?.walletPays), due);
  const left = Math.max(0, due - pays);
  const pay = useAction(() => api<OrderView>(`/api/v1/portal/orders/${p!.id}/pay-from-wallet`, { method: "POST" }), {
    success: (o) => o.status === "CONFIRMED" ? `${o.orderNo} is paid and confirmed: your loading slips are ready` : `Paid ${money(pays)} toward ${o.orderNo} from your wallet`,
    invalidate: ["/api/v1/portal"],
    onSuccess: onClose,
  });
  return (
    <Dialog open={!!payment} onOpenChange={(v) => !v && onClose()} title={p ? `Pay ${p.orderNo} from your wallet` : "Pay from your wallet"}
      description={left > 0 ? "Your wallet pays part now. Pay the rest, then tap “I've paid”."
        : "Your wallet pays it all. The order is confirmed at once."}
      footer={<><Button variant="ghost" onClick={onClose}>Back</Button>
        <Button variant="primary" loading={pay.isPending} disabled={!p || pays <= 0} onClick={() => pay.mutate(undefined)}><Wallet />Pay {money(pays)}</Button></>}>
      {p ? (
        <div className="grid gap-4">
          <dl className="wallet-pay-sum">
            <div><dt>Order total</dt><dd>{money(p.total)}</dd></div>
            <div><dt>Still to pay</dt><dd>{money(due)}</dd></div>
            <div className="is-wallet"><dt>From your wallet</dt><dd>−{money(pays)}</dd></div>
            <div className="is-total"><dt>Left to pay</dt><dd>{money(left)}</dd></div>
          </dl>
          <p className="text-[13px] text-muted">
            {p.onCredit ? "Moves off credit to your wallet. " : ""}
            {left > 0 ? "Held for this order. It loads once the rest is verified."
              : p.delivered ? "Golden Cement books a truck for each load and delivers it." : "Collect within 48 hours or it returns to your wallet."}
          </p>
        </div>
      ) : null}
    </Dialog>
  );
}
