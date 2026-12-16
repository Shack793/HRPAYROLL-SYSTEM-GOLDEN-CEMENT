// Server page for Incidents: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Incidents" };

export default async function Page() {
  await requirePageAccess("/operations/hse/incidents");
  return <View />;
}
