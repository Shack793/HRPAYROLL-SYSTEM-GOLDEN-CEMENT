import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Live tracking" };

export default async function Page() {
  await requirePageAccess("/plant/tracking");
  return <View />;
}
