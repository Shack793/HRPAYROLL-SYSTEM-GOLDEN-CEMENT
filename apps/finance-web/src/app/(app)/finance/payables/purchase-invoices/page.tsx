import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "../../../procurement/invoices/view";

export const metadata: Metadata = { title: "Purchase invoices" };
export default async function Page() {
  await requirePageAccess("/finance/payables/purchase-invoices");
  return <View />;
}
