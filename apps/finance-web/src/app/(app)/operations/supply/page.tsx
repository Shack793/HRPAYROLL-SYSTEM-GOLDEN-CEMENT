import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Bulk discharges" };

export default async function Page() {
  await requirePageAccess("/operations/supply");
  return <View />;
}
