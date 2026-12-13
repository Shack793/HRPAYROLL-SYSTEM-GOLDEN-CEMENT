import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Fuel" };

export default async function Page() {
  await requirePageAccess("/driver/fuel");
  return <View />;
}
