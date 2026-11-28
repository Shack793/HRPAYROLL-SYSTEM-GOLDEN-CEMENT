"use client";

import { useParams } from "next/navigation";
import { OrderDetailView } from "@/components/sales/order-detail";

export default function SalesOrder() {
  const { id } = useParams<{ id: string }>();
  return <OrderDetailView id={id} mode="staff" backHref="/sales/orders" />;
}
