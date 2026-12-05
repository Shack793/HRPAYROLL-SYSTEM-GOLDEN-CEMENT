"use client";

import { useParams, useSearchParams } from "next/navigation";
import { OrderDetailView } from "@/components/sales/order-detail";

export default function PortalOrderPage() {
  const { id } = useParams<{ id: string }>();
  const from=useSearchParams().get("from");
  const fromTeam=from==="team";
  return <OrderDetailView id={id} mode="portal" backHref={from==="dashboard"?"/portal/team/dashboard":fromTeam?"/portal/team/orders":"/portal/orders"} />;
}
