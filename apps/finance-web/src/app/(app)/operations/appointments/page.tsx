import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Truck appointments" };

export default async function Page() {
  await requirePageAccess("/operations/appointments");
  return <View />;
}
