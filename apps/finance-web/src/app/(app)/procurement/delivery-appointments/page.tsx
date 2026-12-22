import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";
export const metadata: Metadata = { title: "Supplier deliveries" };
export default async function Page() {
  await requirePageAccess("/procurement/delivery-appointments");
  return <View />;
}
