import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Warehouse" };

export default async function Page() {
  await requirePageAccess("/plant/warehouse");
  return <View />;
}
