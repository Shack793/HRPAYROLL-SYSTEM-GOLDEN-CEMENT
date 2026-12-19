// Server page for Purchase orders: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Purchase orders" };

export default async function Page() {
  await requirePageAccess("/procurement/orders");
  return <View />;
}
