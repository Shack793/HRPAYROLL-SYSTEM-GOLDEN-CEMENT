"use client";

import { useParams, useSearchParams } from "next/navigation";
import { OrderDetailView } from "@/components/sales/order-detail";

export default function PortalOrderPage() {
  const { id } = useParams<{ id: string }>();
  const fromTeam=useSearchParams().get("from")==="team";
  return <OrderDetailView id={id} mode="portal" backHref={fromTeam?"/portal/team/orders":"/portal/orders"} />;
}
